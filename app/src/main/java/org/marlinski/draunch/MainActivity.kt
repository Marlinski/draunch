package org.marlinski.draunch

import android.content.Intent
import android.graphics.Color
import android.graphics.Rect
import android.os.Bundle
import android.view.HapticFeedbackConstants
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.draw.blur
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.cancel

class MainActivity : ComponentActivity() {
    private val scope = MainScope()
    private lateinit var launcher: Launcher

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge(SystemBarStyle.dark(Color.TRANSPARENT), SystemBarStyle.dark(Color.TRANSPARENT))
        launcher = Launcher(this, scope)
        setContent { DraunchTheme { Screen(launcher) } }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        launcher.home()
    }

    override fun onResume() {
        super.onResume()
        launcher.status.start()
        launcher.checkNotifications()
        launcher.checkFiles()
    }

    override fun onPause() {
        super.onPause()
        launcher.status.stop()
    }

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }
}

@Composable
private fun Screen(l: Launcher) {
    val view = LocalView.current
    val density = LocalDensity.current
    val arc = remember { WheelState() }
    val ink = remember { InkState() }
    val dockBounds = remember { mutableStateOf(androidx.compose.ui.geometry.Rect.Zero) }
    val clockBounds = remember { mutableStateOf(androidx.compose.ui.geometry.Rect.Zero) }
    val size = remember { mutableStateOf(IntSize.Zero) }
    val favorites = l.favorites

    // a launcher never closes on back: it just puts the home back
    BackHandler(true) { ink.dismiss(); l.home() }

    val handlers = remember(favorites) {
        GestureHandlers(
            onHold = { p ->
                val dock = dockBounds.value
                if (dock.contains(p)) {
                    // long-press on the dock: change that slot
                    val slot = ((p.x - dock.left) / (dock.width / 4f)).toInt().coerceIn(0, 3)
                    view.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
                    l.picking = SlotRef(false, slot)
                } else if (clockBounds.value.contains(p)) {
                    // long-press on the clock: Draunch's settings
                    view.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
                    l.settingsOpen = true
                } else if (favorites.isNotEmpty()) {
                    with(density) { arc.openAt(p, size.value, favorites.size, 128.dp.toPx(), 34.dp.toPx()) }
                    view.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
                }
            },
            onHoldMove = { p ->
                if (arc.open) {
                    val was = arc.cancelling
                    val changed = with(density) { arc.track(p, 64.dp.toPx(), 14.dp.toPx()) }
                    if ((changed && arc.hovered >= 0) || (arc.cancelling && !was))
                        view.performHapticFeedback(HapticFeedbackConstants.SEGMENT_FREQUENT_TICK)
                }
            },
            onHoldRelease = {
                val i = arc.hovered
                if (arc.open && i >= 0 && arc.moved) {
                    val s = arc.slots[i]
                    val r = with(density) { 29.dp.toPx() }.toInt()
                    view.performHapticFeedback(HapticFeedbackConstants.CONFIRM)
                    l.launchFavorite(favorites[i], view, Rect(s.x.toInt() - r, s.y.toInt() - r, s.x.toInt() + r, s.y.toInt() + r))
                    view.postDelayed({ arc.open = false }, 220)
                } else if (arc.open) {
                    if (arc.moved) view.performHapticFeedback(HapticFeedbackConstants.REJECT)
                    arc.open = false
                }
            },
            onDrawerDrag = { dy -> l.drawer.drag(dy, size.value.height * .6f) },
            onDrawerEnd = { vy -> l.drawer.settle(vy, size.value.height * .6f) },
            onSwipeDown = { l.expandShade() },
            onRail = { y ->
                if (!l.rail.active) {
                    ink.dismiss()
                    l.drawer.snapOpen()
                    l.rail.active = true
                }
                l.rail.y = y
            },
            onRailEnd = { l.rail.active = false },
            onDraw = { p -> if (!ink.drawing) ink.start(p) else ink.points += p },
            onDrawEnd = { ink.end(view) { l.recognize(ink) } },
            drawEverywhere = { ink.showing || ink.waiting },
            railAllowed = { !ink.waiting },
            onTap = { p ->
                if (ink.showing) ink.dismiss()
                else if (clockBounds.value.contains(p)) l.openClock()
            },
            onDoubleTap = {},
        )
    }

    Box(Modifier.fillMaxSize().onSizeChanged { size.value = it }) {
        l.background?.let {
            androidx.compose.foundation.Image(it, null, Modifier.fillMaxSize().blur((16 * l.drawer.p).dp), contentScale = androidx.compose.ui.layout.ContentScale.Crop)
        }
        Home(l, Modifier.blur((16 * l.drawer.p).dp).launcherGestures(handlers), onClock = { clockBounds.value = it }) { dockBounds.value = it }
        RailHint(Modifier.align(Alignment.CenterEnd).graphicsLayer { alpha = 1f - l.drawer.p })
        InkOverlay(ink, l)
        WheelOverlay(arc, favorites) { l.apps.icon(it) }
        Drawer(l)
        AppMenu(l)
        SettingsScreen(l)
        TeachScreen(l)
        AppPicker(l)
    }
}
