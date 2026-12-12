package org.marlinski.draunch

import android.app.Activity
import android.app.ActivityOptions
import android.content.BroadcastReceiver
import android.content.Intent
import android.content.IntentFilter
import android.os.Build
import android.os.UserManager
import android.content.ComponentName
import android.content.Context
import android.content.pm.LauncherActivityInfo
import android.content.pm.LauncherApps
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.PorterDuff
import android.graphics.PorterDuffColorFilter
import android.graphics.Rect
import android.graphics.drawable.AdaptiveIconDrawable
import android.os.Handler
import android.os.Looper
import android.os.Process
import android.os.UserHandle
import android.view.View
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors

/** An app to launch. `private` apps live in the private space and need it unlocked to open. */
class AppEntry(val info: LauncherActivityInfo, val private: Boolean = false) {
    val component: ComponentName = info.componentName
    val pkg: String = component.packageName
    val user: UserHandle = info.user
    val label: String = info.label.toString()
    val id = "app:" + component.flattenToShortString() + if (private) "#private" else ""
}

/** An icon, either the app's monochrome layer (drawn white, like themed icons) or its full colours. */
class Icon(val bitmap: ImageBitmap, val themed: Boolean)

class Apps(private val ctx: Context, private val onChange: () -> Unit) {
    private val launcherApps = ctx.getSystemService(LauncherApps::class.java)
    private val io = Executors.newSingleThreadExecutor()
    private val main = Handler(Looper.getMainLooper())
    private val icons = ConcurrentHashMap<String, Icon>()
    private val users = ctx.getSystemService(UserManager::class.java)

    /** The private space, if there is one (Android 15+, needs ACCESS_HIDDEN_PROFILES and being the home app). */
    var privateSpace: UserHandle? = null
        private set
    var privateLocked by mutableStateOf(true)
        private set

    /** What to do once the private space is unlocked (open the app that asked for it). */
    private var afterUnlock: (() -> Unit)? = null

    var list by mutableStateOf<List<AppEntry>>(emptyList())
        private set

    init {
        launcherApps.registerCallback(object : LauncherApps.Callback() {
            override fun onPackageRemoved(p: String, u: UserHandle) = changed(p)
            override fun onPackageAdded(p: String, u: UserHandle) = changed(p)
            override fun onPackageChanged(p: String, u: UserHandle) = changed(p)
            override fun onPackagesAvailable(p: Array<out String>, u: UserHandle, r: Boolean) = load()
            override fun onPackagesUnavailable(p: Array<out String>, u: UserHandle, r: Boolean) = load()
        }, main)
        val filter = IntentFilter().apply {
            addAction(Intent.ACTION_PROFILE_AVAILABLE)
            addAction(Intent.ACTION_PROFILE_UNAVAILABLE)
        }
        ctx.registerReceiver(object : BroadcastReceiver() {
            override fun onReceive(c: Context, i: Intent) {
                load()
                if (i.action == Intent.ACTION_PROFILE_AVAILABLE) {
                    afterUnlock?.invoke()
                    afterUnlock = null
                }
            }
        }, filter, Context.RECEIVER_NOT_EXPORTED)
        load()
    }

    private fun findPrivateSpace(): UserHandle? {
        if (Build.VERSION.SDK_INT < 35) return null
        return launcherApps.profiles.firstOrNull {
            it != Process.myUserHandle() && launcherApps.getLauncherUserInfo(it)?.userType == UserManager.USER_TYPE_PROFILE_PRIVATE
        }
    }

    /** Unlock the private space (Android asks for the code or fingerprint), then run [then]. */
    fun unlockPrivate(then: (() -> Unit)? = null) {
        val user = privateSpace ?: return
        if (!users.isQuietModeEnabled(user)) return then?.invoke() ?: Unit
        afterUnlock = then
        users.requestQuietModeEnabled(false, user)
    }

    fun lockPrivate() {
        privateSpace?.let { users.requestQuietModeEnabled(true, it) }
    }

    /** The app store (GrapheneOS Apps, F-Droid, ...) inside the private space, to install apps there. */
    fun installInPrivate(activity: Activity) = unlockPrivate {
        val user = privateSpace ?: return@unlockPrivate
        val sender = if (Build.VERSION.SDK_INT >= 35) launcherApps.getAppMarketActivityIntent(null, user) else null
        if (sender != null) activity.startIntentSender(sender, null, 0, 0, 0)
    }

    private fun changed(pkg: String) {
        icons.keys.removeAll { it.contains(pkg) }
        load()
    }

    fun load() = io.execute {
        val space = findPrivateSpace()
        val locked = space == null || users.isQuietModeEnabled(space)
        val mine = launcherApps.getActivityList(null, Process.myUserHandle())
            .filter { it.componentName.packageName != ctx.packageName }
            .map { AppEntry(it) }
        val hidden = space?.let { launcherApps.getActivityList(null, it) }.orEmpty().map { AppEntry(it, private = true) }
        val apps = (mine + hidden).sortedBy { it.label.lowercase() }
        apps.forEach { icon(it) }
        main.post { privateSpace = space; privateLocked = locked; list = apps; onChange() }
    }

    fun byPackage(pkg: String) = list.firstOrNull { it.pkg == pkg && !it.private } ?: list.firstOrNull { it.pkg == pkg }
    fun byId(id: String) = list.firstOrNull { it.id == id }

    fun icon(app: AppEntry): Icon = icons.getOrPut(app.id) {
        val px = (ctx.resources.displayMetrics.density * 48).toInt()
        val bmp = Bitmap.createBitmap(px, px, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)
        val d = app.info.getIcon(ctx.resources.displayMetrics.densityDpi)
        val mono = (d as? AdaptiveIconDrawable)?.monochrome
        if (mono != null) {
            // the monochrome layer is 108dp with a 72dp safe zone: crop to the safe zone
            val pad = px / 4
            mono.setBounds(-pad, -pad, px + pad, px + pad)
            mono.colorFilter = PorterDuffColorFilter(android.graphics.Color.WHITE, PorterDuff.Mode.SRC_IN)
            mono.draw(canvas)
            Icon(bmp.asImageBitmap(), true)
        } else {
            // no monochrome layer: keep the shape, drop the colour, so every icon stays black and white
            d.setBounds(0, 0, px, px)
            d.colorFilter = android.graphics.ColorMatrixColorFilter(android.graphics.ColorMatrix().apply { setSaturation(0f) })
            d.draw(canvas)
            d.colorFilter = null
            Icon(bmp.asImageBitmap(), false)
        }
    }

    fun launch(app: AppEntry, view: View, from: Rect?) {
        val opts = if (from != null)
            ActivityOptions.makeScaleUpAnimation(view, from.left, from.top, from.width(), from.height()).toBundle()
        else null
        if (app.private && privateSpace?.let(users::isQuietModeEnabled) == true) {
            unlockPrivate { launcherApps.startMainActivity(app.component, app.user, from, null) }
            return
        }
        launcherApps.startMainActivity(app.component, app.user, from, opts)
    }
}
