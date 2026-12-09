package org.marlinski.draunch

import android.app.ActivityOptions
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

class AppEntry(val info: LauncherActivityInfo) {
    val component: ComponentName = info.componentName
    val pkg: String = component.packageName
    val user: UserHandle = info.user
    val label: String = info.label.toString()
    val id = "app:" + component.flattenToShortString()
}

/** An icon, either the app's monochrome layer (drawn white, like themed icons) or its full colours. */
class Icon(val bitmap: ImageBitmap, val themed: Boolean)

class Apps(private val ctx: Context, private val onChange: () -> Unit) {
    private val launcherApps = ctx.getSystemService(LauncherApps::class.java)
    private val io = Executors.newSingleThreadExecutor()
    private val main = Handler(Looper.getMainLooper())
    private val icons = ConcurrentHashMap<String, Icon>()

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
        load()
    }

    private fun changed(pkg: String) {
        icons.keys.removeAll { it.contains(pkg) }
        load()
    }

    fun load() = io.execute {
        val apps = launcherApps.getActivityList(null, Process.myUserHandle())
            .filter { it.componentName.packageName != ctx.packageName }
            .map(::AppEntry)
            .sortedBy { it.label.lowercase() }
        apps.forEach { icon(it) }
        main.post { list = apps; onChange() }
    }

    fun byPackage(pkg: String) = list.firstOrNull { it.pkg == pkg }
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
        launcherApps.startMainActivity(app.component, app.user, from, opts)
    }
}
