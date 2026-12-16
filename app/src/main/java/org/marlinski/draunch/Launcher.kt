package org.marlinski.draunch

import android.Manifest
import android.annotation.SuppressLint
import android.app.Activity
import androidx.compose.ui.geometry.Offset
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

enum class Kind { App, Action, Contact, Answer, Web, File }

class Result(val id: String, val title: String, val subtitle: String, val kind: Kind)

class Action(val id: String, val title: String, val subtitle: String, val glyph: String, val keywords: List<String>, val run: () -> Unit)

class Launcher(private val activity: Activity, private val scope: CoroutineScope) {
    val status = Status(activity, scope)
    private val engine = Engine(File(activity.filesDir, "usage.json").path)
    private var contacts: List<Pair<String, String>> = emptyList()

    val drawer = DrawerState(scope)
    /** What Draunch draws behind the home; null shows the system wallpaper. */
    var background by mutableStateOf<androidx.compose.ui.graphics.ImageBitmap?>(null)
        private set
    var backgroundMode by mutableStateOf(BackgroundMode.Mountains)
        private set

    private fun loadBackground() {
        val prefs = activity.getSharedPreferences("draunch", 0)
        backgroundMode = BackgroundMode.entries.firstOrNull { it.name == prefs.getString("background", null) }
            ?: if (prefs.getBoolean("system_wallpaper", false)) BackgroundMode.Wallpaper else BackgroundMode.Mountains
        scope.launch {
            background = withContext(Dispatchers.IO) {
                // a background.png dropped in the app's files wins (used for screenshots)
                val forced = File(activity.filesDir, "background.png").takeIf { it.exists() }
                when {
                    forced != null -> android.graphics.BitmapFactory.decodeFile(forced.path)
                    backgroundMode == BackgroundMode.Wallpaper -> null
                    backgroundMode == BackgroundMode.Photo ->
                        File(activity.filesDir, "photo.jpg").takeIf { it.exists() }?.let { android.graphics.BitmapFactory.decodeFile(it.path) }
                    else -> android.graphics.BitmapFactory.decodeResource(activity.resources, R.drawable.default_background)
                }?.asImageBitmap()
            }
        }
    }

    init {
        loadBackground()
    }

    fun setBackground(mode: BackgroundMode) {
        activity.getSharedPreferences("draunch", 0).edit().putString("background", mode.name).apply()
        loadBackground()
    }

    /** Keep a copy of the picked photo, scaled to the screen, and use it. */
    fun usePhoto(uri: Uri) {
        scope.launch {
            val ok = withContext(Dispatchers.IO) {
                try {
                    val h = activity.resources.displayMetrics.heightPixels
                    val src = android.graphics.ImageDecoder.createSource(activity.contentResolver, uri)
                    val bmp = android.graphics.ImageDecoder.decodeBitmap(src) { d, info, _ ->
                        val scale = (h.toFloat() / info.size.height).coerceAtMost(1f)
                        d.setTargetSize((info.size.width * scale).toInt().coerceAtLeast(1), (info.size.height * scale).toInt().coerceAtLeast(1))
                        d.allocator = android.graphics.ImageDecoder.ALLOCATOR_SOFTWARE
                    }
                    File(activity.filesDir, "photo.jpg").outputStream().use { bmp.compress(android.graphics.Bitmap.CompressFormat.JPEG, 92, it) }
                    true
                } catch (_: Exception) {
                    false
                }
            }
            if (ok) setBackground(BackgroundMode.Photo) else toast(tr("Couldn't read that image", "Impossible de lire cette image"))
        }
    }

    /** a slide on the home's right edge, driving the drawer's alphabet rail */
    val rail = RailInput()
    /** bumps when the search index changes, so open results refresh */
    var indexVersion by mutableIntStateOf(0)
        private set

    val apps = Apps(activity) { reindex() }

    private val prefs = activity.getSharedPreferences("draunch", 0)

    private fun savedIds(key: String) = prefs.getString(key, null)?.split("|")
    private var dockIds by mutableStateOf(savedIds("dock"))
    private var wheelIds by mutableStateOf(savedIds("wheel"))

    /** the four dock slots; null is an empty slot */
    val dock: List<AppEntry?>
        get() = dockIds?.map { id -> if (id.isEmpty()) null else apps.byId(id) }
            ?: DEFAULT_DOCK.map { pkgs -> pkgs.firstNotNullOfOrNull { apps.byPackage(it) } }

    /** the wheel's seven slots; null is an empty slot */
    val wheel: List<AppEntry?>
        get() = wheelIds?.map { id -> if (id.isEmpty()) null else apps.byId(id) }
            ?: DEFAULT_FAVORITES.map { apps.byPackage(it) }

    /** what the wheel shows: its filled slots */
    val favorites get() = wheel.filterNotNull()

    /** the slot being chosen in the app picker */
    var picking by mutableStateOf<SlotRef?>(null)
    /** the app whose long-press menu is open */
    var menuApp by mutableStateOf<AppEntry?>(null)
    /** the letter being drawn on the home, and the apps it suggests */
    val ink = InkState()
    var settingsOpen by mutableStateOf(false)
    var teaching by mutableStateOf(false)

    fun setSlot(ref: SlotRef, app: AppEntry?) {
        val ids = (if (ref.wheel) wheel else dock).map { it?.id ?: "" }.toMutableList()
        ids[ref.index] = app?.id ?: ""
        val key = if (ref.wheel) "wheel" else "dock"
        if (ref.wheel) wheelIds = ids else dockIds = ids
        prefs.edit().putString(key, ids.joinToString("|")).apply()
        picking = null
    }

    fun appInfo(app: AppEntry) = activity.getSystemService(android.content.pm.LauncherApps::class.java)
        .startAppDetailsActivity(app.component, app.user, null, null)

    fun uninstall(app: AppEntry) = startSafely(Intent(Intent.ACTION_DELETE, Uri.parse("package:" + app.pkg)).putExtra(Intent.EXTRA_USER, app.user))
    fun installInPrivate() = apps.installInPrivate(activity)

    fun forgetHandwriting() = engine.forgetStrokes()

    /** A drawing made on the "teach" page: learn it, and keep it to measure the recognizer. */
    fun teach(letter: Char, strokes: List<List<Offset>>) {
        engine.learn(letter.toString(), strokes.toPoints())
        scope.launch(Dispatchers.IO) {
            val f = File(activity.filesDir, "handwriting.json")
            val all = try { org.json.JSONArray(f.readText()) } catch (_: Exception) { org.json.JSONArray() }
            all.put(org.json.JSONObject().put("letter", letter.toString()).put("strokes", org.json.JSONArray(strokes.map { st -> org.json.JSONArray(st.map { org.json.JSONArray(listOf(it.x.toDouble(), it.y.toDouble())) }) })))
            f.writeText(all.toString())
        }
    }

    /** The letters the network reads in a drawing, likeliest first, as "a 92%". */
    fun read(strokes: List<List<Offset>>) = engine.recognize(strokes.toPoints()).take(3)

    val version: String = activity.packageManager.getPackageInfo(activity.packageName, 0).versionName ?: ""

    fun openUrl(url: String) = startSafely(Intent(Intent.ACTION_VIEW, Uri.parse(url)))

    /**
     * The default clock app, as a tap on the time opens it. Asking for its alarms screen needs
     * the SET_ALARM permission, so find which app answers it and open that app's main screen.
     */
    fun openClock() {
        val pkg = activity.packageManager.resolveActivity(Intent(android.provider.AlarmClock.ACTION_SHOW_ALARMS), 0)
            ?.activityInfo?.packageName ?: "com.android.deskclock"
        activity.packageManager.getLaunchIntentForPackage(pkg)?.let(::startSafely)
            ?: toast(tr("No clock app", "Pas d'appli horloge"))
    }
    fun homeSettings() = startSafely(Intent(Settings.ACTION_HOME_SETTINGS))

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
        Action("act:settings", tr("Draunch settings", "Réglages de Draunch"), tr("Background, wheel, dock…", "Fond, roue, dock…"), "⚙", listOf("settings", "reglages", "parametres", "wallpaper", "background", "fond", "draunch")) {
            settingsOpen = true
        },
        Action("act:home-app", tr("Draunch: default home app", "Draunch : appli d'accueil"), tr("Settings", "Paramètres"), "⌂", listOf("draunch", "launcher", "home")) {
            startSafely(Intent(Settings.ACTION_HOME_SETTINGS))
        },
    )

    /** Whether notification access is granted (the service itself may connect a bit later). */
    var notificationsAllowed by mutableStateOf(false)
        private set

    /** Check notification access; if granted but the service isn't connected (after an update), ask for it again. */
    fun checkNotifications() {
        val me = ComponentName(activity, NotificationService::class.java)
        notificationsAllowed = activity.getSystemService(android.app.NotificationManager::class.java).isNotificationListenerAccessGranted(me)
        if (notificationsAllowed && !NotificationService.connected.value) {
            android.service.notification.NotificationListenerService.requestRebind(me)
        }
    }

    /** Save the drawings from the teach page where the user chooses (to measure and retrain the recognizer). */
    fun exportHandwriting(uri: Uri) {
        scope.launch(Dispatchers.IO) {
            val f = File(activity.filesDir, "handwriting.json")
            val ok = f.exists() && runCatching {
                activity.contentResolver.openOutputStream(uri)?.use { out -> f.inputStream().use { it.copyTo(out) } }
            }.isSuccess
            withContext(Dispatchers.Main) {
                toast(if (ok) tr("Drawings saved", "Dessins enregistrés") else tr("No drawings yet", "Pas encore de dessins"))
            }
        }
    }

    fun notificationAccess() = startSafely(
        Intent(Settings.ACTION_NOTIFICATION_LISTENER_DETAIL_SETTINGS)
            .putExtra(Settings.EXTRA_NOTIFICATION_LISTENER_COMPONENT_NAME, ComponentName(activity, NotificationService::class.java).flattenToString())
    )

    val files = Files(activity)
    /** files the search can find, by entry id */
    private var found: Map<String, FoundFile> = emptyMap()
    var filesAllowed by mutableStateOf(false)
        private set
    var fileCount by mutableIntStateOf(0)
        private set
    private var filesGeneration = -1L

    /** On return to the home: index the files again if access changed or a file changed. */
    fun checkFiles() {
        scope.launch {
            val (allowed, gen) = withContext(Dispatchers.IO) { files.allowed to files.generation() }
            if (allowed != filesAllowed || (allowed && gen != filesGeneration)) {
                filesAllowed = allowed
                filesGeneration = gen
                reindex()
            }
        }
    }

    fun filesAccess() = startSafely(
        Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION, Uri.parse("package:" + activity.packageName))
    )

    fun shareFile(id: String) {
        found[id]?.let { startSafely(files.share(it)) }
    }

    fun reindex() {
        scope.launch {
            val list = withContext(Dispatchers.IO) {
                if (contacts.isEmpty()) contacts = loadContacts()
                val fs = files.load()
                found = fs.associateBy { it.key }
                withContext(Dispatchers.Main) { fileCount = fs.size }
                apps.list.map { Entry(it.id, it.label, "", EntryKind.APP, listOf(it.pkg.substringAfterLast('.'))) } +
                    actions.map { Entry(it.id, it.title, it.subtitle, EntryKind.ACTION, it.keywords) } +
                    contacts.map { (id, name) -> Entry(id, name, tr("Contact", "Contact"), EntryKind.CONTACT, emptyList()) } +
                    fs.map { Entry(it.key, it.name, files.describe(it), EntryKind.FILE, listOf(it.extension, it.folder.trimEnd('/').substringAfterLast('/'))) }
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
                EntryKind.FILE -> Kind.File
            })
        }
        return hits
    }

    fun searchWeb(query: String, view: View) = run(Result("web", query.trim(), "", Kind.Web), query, view)

    fun glyph(r: Result): String = when (r.kind) {
        Kind.Action -> actions.firstOrNull { it.id == r.id }?.glyph ?: "•"
        Kind.Contact -> r.title.trim().take(1).uppercase()
        Kind.Answer -> "="
        Kind.Web -> "↗"
        Kind.App -> ""
        Kind.File -> found[r.id]?.extension?.take(3)?.uppercase()?.ifEmpty { null } ?: "▤"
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
            Kind.File -> found[r.id]?.let { startSafely(files.open(it)) }
        }
        view.postDelayed({ drawer.close() }, 350)
    }

    /** The apps a stroke just drawn suggests, best first. */
    fun recognize(ink: InkState) {
        ink.strokes = ink.split()
        val hits = engine.suggest(ink.strokes.toPoints(), 8u)
        ink.suggestions = hits.mapNotNull { h -> apps.byId(h.id)?.let { it to h.subtitle } }.distinctBy { it.first.label }
        ink.showing = true
    }

    /** Launching from a stroke teaches it: the stroke becomes yours for that app's letter. */
    fun pickFromLetter(ink: InkState, app: AppEntry, letter: String, view: View, from: Rect) {
        engine.learn(letter, ink.strokes.toPoints())
        engine.recordLaunch(app.id, letter)
        apps.launch(app, view, from)
        view.postDelayed({ ink.dismiss() }, 300)
    }

    fun launchFavorite(app: AppEntry, view: View, from: Rect) {
        engine.recordLaunch(app.id, "")
        apps.launch(app, view, from)
    }

    fun home() {
        ink.reset()
        drawer.close()
        menuApp = null
        picking = null
        settingsOpen = false
    }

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

enum class BackgroundMode { Mountains, Wallpaper, Photo }

/** A dock or wheel slot. */
data class SlotRef(val wheel: Boolean, val index: Int)

private fun List<List<androidx.compose.ui.geometry.Offset>>.toPoints() = map { st -> st.map { Point(it.x, it.y) } }
