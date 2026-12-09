package org.marlinski.draunch

import android.Manifest
import android.annotation.SuppressLint
import android.app.Activity
import android.content.ClipData
import android.content.ClipboardManager
import android.content.ComponentName
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Rect
import android.net.Uri
import android.provider.ContactsContract
import android.provider.Settings
import android.view.View
import android.widget.Toast
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.asImageBitmap
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import uniffi.draunch_core.Engine
import uniffi.draunch_core.Entry
import uniffi.draunch_core.EntryKind
import uniffi.draunch_core.Point
import androidx.compose.runtime.mutableFloatStateOf
import java.io.File

/** The arc's seven slots, thumb side first. Missing apps are skipped. */
val DEFAULT_FAVORITES = listOf(
    "sh.haven.app",
    "org.thoughtcrime.securesms",
    "com.spotify.music",
    "com.kunzisoft.keepass.libre",
    "app.grapheneos.camera",
    "com.google.android.apps.maps",
    "com.whatsapp",
)

/** The dock's four slots by default: the first installed app of each list. */
val DEFAULT_DOCK = listOf(
    listOf("com.whatsapp"),
    listOf("com.google.android.contacts", "com.android.contacts"),
    listOf("app.vanadium.browser", "org.mozilla.firefox", "com.android.chrome"),
    listOf("app.grapheneos.camera", "com.android.camera2"),
)

enum class Kind { App, Action, Contact, Answer, Web }

class Result(val id: String, val title: String, val subtitle: String, val kind: Kind)

class Action(val id: String, val title: String, val subtitle: String, val glyph: String, val keywords: List<String>, val run: () -> Unit)

class Launcher(private val activity: Activity, private val scope: CoroutineScope) {
    val status = Status(activity, scope)
    private val engine = Engine(File(activity.filesDir, "usage.json").path)
    private var contacts: List<Pair<String, String>> = emptyList()

    val drawer = DrawerState(scope)
    /**
     * What Draunch draws behind the home: its own image (files/background.png if present, else the
     * built-in mountains), or null to show the system wallpaper.
     */
    var background by mutableStateOf<androidx.compose.ui.graphics.ImageBitmap?>(null)
        private set

    private fun loadBackground() {
        scope.launch {
            background = withContext(Dispatchers.IO) {
                if (activity.getSharedPreferences("draunch", 0).getBoolean("system_wallpaper", false)) return@withContext null
                val own = File(activity.filesDir, "background.png").takeIf { it.exists() }
                    ?.let { android.graphics.BitmapFactory.decodeFile(it.path) }
                (own ?: android.graphics.BitmapFactory.decodeResource(activity.resources, R.drawable.default_background))?.asImageBitmap()
            }
        }
    }

    init {
        loadBackground()
    }

    fun useSystemWallpaper(on: Boolean) {
        activity.getSharedPreferences("draunch", 0).edit().putBoolean("system_wallpaper", on).apply()
        loadBackground()
    }
    /** a slide on the home's right edge, driving the drawer's alphabet rail */
    val rail = RailInput()
    /** bumps when the search index changes, so open results refresh */
    var indexVersion by mutableIntStateOf(0)
        private set

    val apps = Apps(activity) { reindex() }

    val favorites get() = DEFAULT_FAVORITES.mapNotNull { apps.byPackage(it) }

    private val prefs = activity.getSharedPreferences("draunch", 0)
    /** app ids per dock slot ("" for an empty slot); null until chosen, then the defaults apply */
    private var dockIds by mutableStateOf(prefs.getString("dock", null)?.split("|"))
    /** the dock slot being changed, if any */
    var editingDock by mutableStateOf<Int?>(null)

    val dock: List<AppEntry?>
        get() = dockIds?.map { id -> if (id.isEmpty()) null else apps.byId(id) }
            ?: DEFAULT_DOCK.map { pkgs -> pkgs.firstNotNullOfOrNull { apps.byPackage(it) } }

    fun setDock(slot: Int, app: AppEntry?) {
        val ids = dock.map { it?.id ?: "" }.toMutableList()
        ids[slot] = app?.id ?: ""
        dockIds = ids
        prefs.edit().putString("dock", ids.joinToString("|")).apply()
        editingDock = null
    }

    private fun openPackage(pkg: String) {
        val app = apps.byPackage(pkg) ?: return toast(tr("$pkg isn't installed", "$pkg n'est pas installé"))
        apps.launch(app, activity.window.decorView, null)
    }

    private fun startSafely(intent: Intent) = try {
        activity.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    } catch (_: Exception) {
        toast(tr("Nothing can open that", "Aucune appli ne peut ouvrir ça"))
    }

    val actions: List<Action> = listOf(
        Action("act:ssh", "ssh", "Haven", ">_", listOf("terminal", "haven", "shell")) { openPackage("sh.haven.app") },
        Action("act:vpn", "vpn", "WireGuard", "◈", listOf("mesh", "wireguard", "tunnel")) { openPackage("com.wireguard.android") },
        Action("act:sync", "sync", "Syncthing", "⇅", listOf("syncthing", "keepass")) { openPackage("com.github.catfriend1.syncthingfork") },
        Action("act:wifi", "wifi", tr("Internet panel", "Panneau Internet"), "≋", listOf("internet", "reseau", "network")) {
            startSafely(Intent(Settings.Panel.ACTION_INTERNET_CONNECTIVITY))
        },
        Action("act:bt", "bluetooth", tr("Settings", "Paramètres"), "ᛒ", listOf("bt", "casque", "headphones")) {
            startSafely(Intent(Settings.ACTION_BLUETOOTH_SETTINGS))
        },
        Action("act:battery", tr("battery", "batterie"), tr("Settings", "Paramètres"), "▮", listOf("battery", "batterie", "power")) {
            startSafely(Intent(Intent.ACTION_POWER_USAGE_SUMMARY))
        },
        Action("act:notif-access", tr("Draunch: notification access", "Draunch : accès aux notifications"), tr("For the player and unread count", "Pour le lecteur et les non-lus"), "◐", listOf("draunch", "settings")) {
            notificationAccess()
        },
        Action("act:wallpaper", tr("Draunch: system wallpaper", "Draunch : fond d'écran du système"), tr("Show your own wallpaper behind the home", "Afficher ton fond d'écran"), "▦", listOf("wallpaper", "background", "fond")) {
            useSystemWallpaper(true)
        },
        Action("act:mountains", tr("Draunch: mountains background", "Draunch : fond montagnes"), tr("Draunch's black and white background", "Le fond noir et blanc de Draunch"), "◭", listOf("wallpaper", "background", "fond")) {
            useSystemWallpaper(false)
        },
        Action("act:home-app", tr("Draunch: default home app", "Draunch : appli d'accueil"), tr("Settings", "Paramètres"), "⌂", listOf("draunch", "launcher", "home")) {
            startSafely(Intent(Settings.ACTION_HOME_SETTINGS))
        },
    )

    fun notificationAccess() = startSafely(
        Intent(Settings.ACTION_NOTIFICATION_LISTENER_DETAIL_SETTINGS)
            .putExtra(Settings.EXTRA_NOTIFICATION_LISTENER_COMPONENT_NAME, ComponentName(activity, NotificationService::class.java).flattenToString())
    )

    fun reindex() {
        scope.launch {
            val list = withContext(Dispatchers.IO) {
                if (contacts.isEmpty()) contacts = loadContacts()
                apps.list.map { Entry(it.id, it.label, "", EntryKind.APP, listOf(it.pkg.substringAfterLast('.'))) } +
                    actions.map { Entry(it.id, it.title, it.subtitle, EntryKind.ACTION, it.keywords) } +
                    contacts.map { (id, name) -> Entry(id, name, tr("Contact", "Contact"), EntryKind.CONTACT, emptyList()) }
            }
            engine.setEntries(list)
            indexVersion++
        }
    }

    private fun loadContacts(): List<Pair<String, String>> {
        if (activity.checkSelfPermission(Manifest.permission.READ_CONTACTS) != PackageManager.PERMISSION_GRANTED) return emptyList()
        val out = ArrayList<Pair<String, String>>()
        val cols = arrayOf(ContactsContract.Contacts._ID, ContactsContract.Contacts.LOOKUP_KEY, ContactsContract.Contacts.DISPLAY_NAME_PRIMARY)
        activity.contentResolver.query(ContactsContract.Contacts.CONTENT_URI, cols, null, null, null)?.use { c ->
            while (c.moveToNext()) {
                val name = c.getString(2) ?: continue
                out += "contact:${c.getLong(0)}/${c.getString(1)}" to name
            }
        }
        return out
    }

    fun search(query: String): List<Result> {
        val hits = engine.search(query, 40u).map {
            Result(it.id, it.title, it.subtitle, when (it.kind) {
                EntryKind.APP -> Kind.App
                EntryKind.ACTION -> Kind.Action
                EntryKind.CONTACT -> Kind.Contact
                EntryKind.ANSWER -> Kind.Answer
            })
        }
        if (query.isBlank()) return hits
        return hits + Result("web", query.trim(), tr("Search the web", "Chercher sur le web"), Kind.Web)
    }

    fun glyph(r: Result): String = when (r.kind) {
        Kind.Action -> actions.firstOrNull { it.id == r.id }?.glyph ?: "•"
        Kind.Contact -> r.title.trim().take(1).uppercase()
        Kind.Answer -> "="
        Kind.Web -> "↗"
        Kind.App -> ""
    }

    fun run(r: Result, query: String, view: View, from: Rect? = null) {
        if (r.kind != Kind.Web && r.kind != Kind.Answer) engine.recordLaunch(r.id, query)
        when (r.kind) {
            Kind.App -> apps.byId(r.id)?.let { apps.launch(it, view, from) }
            Kind.Action -> actions.firstOrNull { it.id == r.id }?.run?.invoke()
            Kind.Contact -> {
                val (id, key) = r.id.removePrefix("contact:").split("/", limit = 2)
                startSafely(Intent(Intent.ACTION_VIEW, ContactsContract.Contacts.getLookupUri(id.toLong(), key)))
            }
            Kind.Answer -> {
                activity.getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("Draunch", r.title))
                toast(tr("${r.title} copied", "${r.title} copié"))
                return
            }
            Kind.Web -> startSafely(Intent(Intent.ACTION_VIEW, Uri.parse("https://duckduckgo.com/?q=" + Uri.encode(r.title))))
        }
        view.postDelayed({ drawer.close() }, 350)
    }

    /** The apps a stroke just drawn suggests, best first. */
    fun recognize(ink: InkState) {
        ink.stroke = ink.points.toList()
        val hits = engine.suggest(ink.stroke.map { Point(it.x, it.y) }, 8u)
        ink.suggestions = hits.mapNotNull { h -> apps.byId(h.id)?.let { it to h.subtitle } }.distinctBy { it.first.label }
        ink.showing = true
    }

    /** Launching from a stroke teaches it: the stroke becomes yours for that app's letter. */
    fun pickFromLetter(ink: InkState, app: AppEntry, letter: String, view: View, from: Rect) {
        engine.learnStroke(letter, ink.stroke.map { Point(it.x, it.y) })
        engine.recordLaunch(app.id, letter)
        apps.launch(app, view, from)
        view.postDelayed({ ink.dismiss() }, 300)
    }

    fun launchFavorite(app: AppEntry, view: View, from: Rect) {
        engine.recordLaunch(app.id, "")
        apps.launch(app, view, from)
    }

    fun home() = drawer.close()

    fun toast(msg: String) = Toast.makeText(activity, msg, Toast.LENGTH_SHORT).show()

    /** Pull the notification shade down, like swiping from the status bar. */
    @SuppressLint("WrongConstant")
    fun expandShade() {
        try {
            val sbm = activity.getSystemService("statusbar")
            Class.forName("android.app.StatusBarManager").getMethod("expandNotificationsPanel").invoke(sbm)
        } catch (_: Exception) {
        }
    }
}

class RailInput {
    var active by mutableStateOf(false)
    /** finger y in window coordinates */
    var y by mutableFloatStateOf(0f)
}
