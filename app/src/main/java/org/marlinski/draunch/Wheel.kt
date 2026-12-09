package org.marlinski.draunch

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sin

/** The orbital wheel: favourites on a ring at a fixed spot, a cancel hub in the middle. */
private const val GAIN = 1.25f

class WheelState {
    var open by mutableStateOf(false)
    var center by mutableStateOf(Offset.Zero)
    var finger by mutableStateOf(Offset.Zero)
    var hovered by mutableIntStateOf(-1)
    /** finger in the hub: releasing cancels */
    var cancelling by mutableStateOf(false)
    var radius = 0f
        private set
    private var hub = 0f
    private var start = Offset.Zero
    /** releasing only launches once the finger has travelled, so a hold-and-let-go never opens an app */
    var moved = false
        private set
    var slots: List<Offset> = emptyList()
        private set

    fun openAt(p: Offset, screen: IntSize, n: Int, radius: Float, hub: Float) {
        this.radius = radius
        this.hub = hub
        center = Offset(screen.width / 2f, screen.height * .55f)
        slots = List(n) { i ->
            val a = -PI / 2 + 2 * PI * i / n
            center + Offset((cos(a) * radius).toFloat(), (sin(a) * radius).toFloat())
        }
        start = p
        finger = center
        moved = false
        hovered = -1
        cancelling = false
        open = true
    }

    /**
     * The thumb steers a pointer that starts at the wheel's centre: moving it from where it
     * pressed moves the pointer the same way (a little further), so the wheel can stay centred
     * while the thumb stays where it is. Back to the start is the hub, i.e. cancel.
     */
    fun track(thumb: Offset, reach: Float, slop: Float): Boolean {
        val f = center + (thumb - start) * GAIN
        finger = f
        if ((thumb - start).getDistance() > slop) moved = true
        val fromCenter = (f - center).getDistance()
        cancelling = fromCenter < hub
        val nearest = slots.indices.minByOrNull { (slots[it] - f).getDistance() } ?: -1
        val next = if (cancelling || nearest < 0 || (slots[nearest] - f).getDistance() > reach) -1 else nearest
        val changed = next != hovered
        hovered = next
        return changed
    }
}

@Composable
fun WheelOverlay(state: WheelState, apps: List<AppEntry>, icon: (AppEntry) -> Icon) {
    val accent = LocalAccent.current
    val appear = remember { List(12) { Animatable(0f) } }
    val scrim = remember { Animatable(0f) }

    LaunchedEffect(state.open) {
        if (state.open) {
            launch { scrim.animateTo(1f, tween(160)) }
            appear.forEachIndexed { i, a ->
                launch {
                    a.snapTo(0f)
                    delay(i * 20L)
                    a.animateTo(1f, spring(dampingRatio = .5f, stiffness = 360f))
                }
            }
        } else {
            launch { scrim.animateTo(0f, tween(180)) }
            appear.forEach { a -> launch { a.animateTo(0f, spring(dampingRatio = 1f, stiffness = 900f)) } }
        }
    }

    if (!state.open && scrim.value <= .001f) return
    val density = LocalDensity.current
    val slot = 58.dp
    val slotPx = with(density) { slot.toPx() }
    // the lens: wide enough that the neighbours swell too, like a magnifying glass
    val sigma = with(density) { 92.dp.toPx() }
    val hubSize = 64.dp
    // straight from the thumb, no easing: the lens is exactly where the thumb points
    val f = state.finger
    val c = state.center
    val live = if (state.open) 1f else 0f

    Box(Modifier.fillMaxSize()) {
        Canvas(Modifier.fillMaxSize()) {
            drawRect(Color(0xFF05060A).copy(alpha = .62f * scrim.value))
            drawCircle(Color.White.copy(alpha = .07f * scrim.value), state.radius, c, style = Stroke(1.dp.toPx()))
        }

        // name of what's under the thumb, above the ring
        val label = when {
            state.cancelling -> tr("Cancel", "Annuler")
            state.hovered >= 0 -> apps.getOrNull(state.hovered)?.label ?: ""
            else -> ""
        }
        Text(
            label,
            style = text(26.sp, FontWeight.Light),
            textAlign = TextAlign.Center,
            maxLines = 1,
            modifier = Modifier
                .fillMaxWidth()
                .offset { IntOffset(0, (c.y - state.radius - 96.dp.toPx()).roundToInt()) }
                .graphicsLayer { alpha = scrim.value },
        )

        // the hub: release here to cancel
        val hubW = exp(-((f - c).getDistance() / sigma).pow(2)) * live
        Box(
            Modifier
                .offset { IntOffset((c.x - hubSize.toPx() / 2).roundToInt(), (c.y - hubSize.toPx() / 2).roundToInt()) }
                .size(hubSize)
                .graphicsLayer { val s = appear[0].value * (1f + .3f * hubW); scaleX = s; scaleY = s }
                .clip(CircleShape)
                .background(lerp(Color(0xCC16181F), Color(0xCCB3261E), hubW))
                .border(1.dp, Color(0x1FFFFFFF), CircleShape),
            contentAlignment = Alignment.Center,
        ) { Text("×", style = text(26.sp, FontWeight.Light, lerp(Ink.Mute, Ink.Main, hubW)).copy(shadow = null)) }

        state.slots.forEachIndexed { i, base ->
            val app = apps.getOrNull(i) ?: return@forEachIndexed
            val a = appear.getOrNull(i + 1)?.value ?: 1f
            // closeness to the lens, 0..1, continuous: drives size and colour
            val w = exp(-((f - base).getDistance() / sigma).pow(2)) * live
            val pos = c + (base - c) * a
            val scale = a * (1f + .8f * w)
            val ic = icon(app)
            Box(
                Modifier
                    .offset { IntOffset((pos.x - slotPx / 2).roundToInt(), (pos.y - slotPx / 2).roundToInt()) }
                    .size(slot)
                    .graphicsLayer { scaleX = scale; scaleY = scale }
                    .clip(CircleShape)
                    .background(if (i == state.hovered) lerp(Color(0xEB16181F), accent, (.35f + w).coerceAtMost(1f)) else lerp(Color(0xEB16181F), Color(0xF22A2E39), w))
                    .border(1.dp, Color(0x1FFFFFFF), CircleShape),
                contentAlignment = Alignment.Center,
            ) {
                if (ic.themed) Image(ic.bitmap, app.label, Modifier.size(30.dp), colorFilter = ColorFilter.tint(if (i == state.hovered) lerp(Ink.Main, Color(0xFF101114), (.35f + w).coerceAtMost(1f)) else Ink.Main))
                else Image(ic.bitmap, app.label, Modifier.size(slot).clip(CircleShape))
            }
        }
    }
}
