package org.marlinski.draunch

import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.AwaitPointerEventScope
import androidx.compose.ui.input.pointer.PointerId
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.unit.dp
import kotlin.math.abs

class GestureHandlers(
    val onHold: (Offset) -> Unit,
    val onHoldMove: (Offset) -> Unit,
    val onHoldRelease: () -> Unit,
    val onDrawerDrag: (Float) -> Unit,
    val onDrawerEnd: (Float) -> Unit,
    val onSwipeDown: () -> Unit,
    val onRail: (Float) -> Unit,
    val onRailEnd: () -> Unit,
    val onDraw: (Offset) -> Unit,
    val onDrawEnd: () -> Unit,
    /** a letter is on screen or unfinished: any stroke draws, whatever the zone */
    val drawEverywhere: () -> Boolean,
    /** the right edge stays the alphabet, except while a letter may still get another stroke */
    val railAllowed: () -> Boolean,
    val onTap: (Offset) -> Unit,
    val onDoubleTap: () -> Unit,
)

val RAIL_EDGE = 44.dp

private const val TAP = 1
private const val DRAG = 2
private const val GONE = 0

/** Lifts within the hold delay are taps, moves past the slop are swipes, and staying put opens the arc. */
private suspend fun AwaitPointerEventScope.classify(id: PointerId, start: Offset, slop: Float): Int {
    while (true) {
        val c = awaitPointerEvent().changes.firstOrNull { it.id == id } ?: return GONE
        if (c.isConsumed) return GONE // a child took it (swiping the player away)
        if (!c.pressed) return TAP
        if ((c.position - start).getDistance() > slop) return DRAG
    }
}

/** Anywhere else: a letter, one stroke at a time, until the finger lifts. */
private suspend fun AwaitPointerEventScope.draw(h: GestureHandlers, id: PointerId, start: Offset) {
    h.onDraw(start)
    while (true) {
        val c = awaitPointerEvent().changes.firstOrNull { it.id == id } ?: break
        if (!c.pressed) break
        c.consume()
        h.onDraw(c.position)
    }
    h.onDrawEnd()
}

fun Modifier.launcherGestures(h: GestureHandlers): Modifier = pointerInput(h) {
    var lastTap = 0L
    var lastTapAt = Offset.Zero
    awaitEachGesture {
        val down = awaitFirstDown(requireUnconsumed = false)
        val start = down.position
        // the right edge is the alphabet: it answers at once, no hold, no wheel
        if (start.x > size.width - RAIL_EDGE.toPx() && h.railAllowed()) {
            h.onRail(start.y)
            while (true) {
                val c = awaitPointerEvent().changes.firstOrNull { it.id == down.id } ?: break
                if (!c.pressed) break
                c.consume()
                h.onRail(c.position.y)
            }
            h.onRailEnd()
            return@awaitEachGesture
        }
        val outcome = withTimeoutOrNull(260L) { classify(down.id, start, viewConfiguration.touchSlop) }
        when (outcome) {
            null -> {
                h.onHold(start)
                while (true) {
                    val c = awaitPointerEvent().changes.firstOrNull { it.id == down.id } ?: break
                    c.consume()
                    if (!c.pressed) break
                    h.onHoldMove(c.position)
                }
                h.onHoldRelease()
            }
            DRAG -> {
                // where the finger went down decides what a move means
                when {
                    h.drawEverywhere() -> draw(h, down.id, start)
                    start.y > size.height * .82f || start.y < size.height * .12f -> {
                        val fromBottom = start.y > size.height / 2
                        val velocity = VelocityTracker()
                        velocity.addPosition(down.uptimeMillis, start)
                        var last = start
                        var opening = false
                        while (true) {
                            val c = awaitPointerEvent().changes.firstOrNull { it.id == down.id } ?: break
                            velocity.addPosition(c.uptimeMillis, c.position)
                            if (!c.pressed) break
                            val d = c.position - start
                            if (fromBottom && !opening && d.y < 0 && abs(d.y) > abs(d.x)) opening = true
                            if (!fromBottom && d.y > 56.dp.toPx() && abs(d.y) > abs(d.x)) {
                                h.onSwipeDown()
                                while (awaitPointerEvent().changes.any { it.pressed }) Unit
                                break
                            }
                            if (opening) {
                                h.onDrawerDrag(c.position.y - last.y)
                                c.consume()
                            }
                            last = c.position
                        }
                        if (opening) h.onDrawerEnd(velocity.calculateVelocity().y)
                    }
                    else -> draw(h, down.id, start)
                }
            }
            TAP -> {
                h.onTap(start)
                if (down.uptimeMillis - lastTap < 320 && (start - lastTapAt).getDistance() < 64.dp.toPx()) {
                    h.onDoubleTap()
                    lastTap = 0
                } else {
                    lastTap = down.uptimeMillis
                    lastTapAt = start
                }
            }
        }
    }
}
