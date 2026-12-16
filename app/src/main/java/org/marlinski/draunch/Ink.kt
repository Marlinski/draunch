@file:OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)

package org.marlinski.draunch

import android.graphics.Rect
import android.view.HapticFeedbackConstants
import android.view.View
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/** A letter being drawn (one or more strokes), then the apps it suggests. */
class InkState {
    val points = mutableStateListOf<Offset>()
    /** indexes in points where a new stroke starts (a T's bar, an X's second line) */
    val breaks = mutableStateListOf<Int>()
    var drawing by mutableStateOf(false)
    /** finger lifted, letter maybe unfinished: a new stroke soon continues it */
    var waiting by mutableStateOf(false)
    var showing by mutableStateOf(false)
    /** each app with the letter that brought it */
    var suggestions by mutableStateOf<List<Pair<AppEntry, String>>>(emptyList())
    /** the strokes that produced the current suggestions, kept to learn from the pick */
    var strokes: List<List<Offset>> = emptyList()

    /** the points split into strokes */
    fun split(): List<List<Offset>> {
        val pts = points.toList()
        val starts = (listOf(0) + breaks + pts.size).distinct().sorted()
        return starts.zipWithNext { a, b -> pts.subList(a, b) }.filter { it.isNotEmpty() }
    }
    private var pending: Runnable? = null
    private var host: View? = null

    fun start(p: Offset) {
        pending?.let { host?.removeCallbacks(it) }
        pending = null
        if (waiting) {
            breaks += points.size
        } else {
            points.clear()
            breaks.clear()
        }
        points += p
        drawing = true
        waiting = false
        showing = false
    }

    /** Finger up: recognise after a short pause, unless another stroke starts first. */
    fun end(view: View, recognize: () -> Unit) {
        drawing = false
        if (points.size < 4) return
        waiting = true
        host = view
        val r = Runnable {
            waiting = false
            pending = null
            recognize()
        }
        pending = r
        view.postDelayed(r, 380)
    }

    fun dismiss() {
        showing = false
    }

    /** Forget the letter entirely: the suggestions, and one still being recognised. */
    fun reset() {
        pending?.let { host?.removeCallbacks(it) }
        pending = null
        drawing = false
        waiting = false
        showing = false
        points.clear()
        breaks.clear()
    }

    /** A letter is on screen (being finished or showing its apps): the home behind ignores taps. */
    val active get() = drawing || waiting || showing
}

@Composable
fun InkOverlay(ink: InkState, l: Launcher) {
    val accent = LocalAccent.current
    val fade = remember { Animatable(0f) }
    val inking = ink.drawing || ink.waiting
    LaunchedEffect(inking) {
        if (inking) fade.snapTo(1f) else fade.animateTo(0f, tween(520))
    }
    if (fade.value > 0f && ink.points.size > 1) {
        Canvas(Modifier.fillMaxSize()) {
            // quadratic curves through midpoints: a smooth line even from coarse touch samples
            val path = Path().apply {
                val pts = ink.points
                val starts = (listOf(0) + ink.breaks + pts.size).distinct().sorted()
                for (k in 0 until starts.size - 1) {
                    val from = starts[k]
                    val to = starts[k + 1] - 1
                    moveTo(pts[from].x, pts[from].y)
                    for (i in from + 1 until to) {
                        val m = (pts[i] + pts[i + 1]) / 2f
                        quadraticTo(pts[i].x, pts[i].y, m.x, m.y)
                    }
                    lineTo(pts[to].x, pts[to].y)
                }
            }
            val a = fade.value
            drawPath(path, accent.copy(alpha = .18f * a), style = Stroke(30.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
            drawPath(path, accent.copy(alpha = .45f * a), style = Stroke(14.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
            drawPath(path, Color.White.copy(alpha = .95f * a), style = Stroke(4.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
        }
    }

    AnimatedVisibility(
        ink.showing,
        enter = fadeIn(tween(160)),
        exit = fadeOut(tween(160)),
    ) {
        Box(
            Modifier
                .fillMaxSize()
                .background(Color(0xFF05060A).copy(alpha = .62f)),
            contentAlignment = Alignment.BottomCenter,
        ) { Suggestions(ink, l) }
    }
}

@Composable
private fun Suggestions(ink: InkState, l: Launcher) {
    val accent = LocalAccent.current
    val view = LocalView.current
    Column(
        Modifier
            .fillMaxWidth()
            .navigationBarsPadding()
            .padding(start = 20.dp, end = 20.dp, top = 32.dp, bottom = 112.dp), // clear of the dock
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        if (ink.suggestions.isEmpty()) {
            Text(tr("Nothing matched, try again", "Rien trouvé, réessaie"), style = text(17.sp, color = Ink.Mute))
        }
        FlowRow(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceEvenly,
            verticalArrangement = Arrangement.spacedBy(20.dp),
            maxItemsInEachRow = 4,
        ) {
            ink.suggestions.forEachIndexed { i, (app, letter) ->
                AnimatedVisibility(
                    true,
                    enter = scaleIn(spring(dampingRatio = .55f, stiffness = 420f), initialScale = .4f) + fadeIn(),
                    exit = scaleOut() + fadeOut(),
                ) { AppBubble(l, app, first = i == 0, accent = accent) { from -> l.pickFromLetter(ink, app, letter, view, from) } }
            }
        }
    }
}

@Composable
private fun AppBubble(l: Launcher, app: AppEntry, first: Boolean, accent: Color, onPick: (Rect) -> Unit) {
    var bounds by remember { mutableStateOf(Rect()) }
    Column(
        Modifier
            .width(80.dp)
            .onGloballyPositioned { c ->
                val b = c.boundsInWindow()
                bounds = Rect(b.left.toInt(), b.top.toInt(), b.right.toInt(), b.bottom.toInt())
            }
            .combinedClickable(remember { MutableInteractionSource() }, null, onLongClick = { l.menuApp = app }) { onPick(bounds) },
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        val ic = l.apps.icon(app)
        val size = if (first) 66.dp else 58.dp
        val box = Modifier.size(size).clip(CircleShape)
        if (ic.themed) Box(box.background(if (first) accent else Color(0xEB16181F)), contentAlignment = Alignment.Center) {
            Image(ic.bitmap, app.label, Modifier.size(if (first) 34.dp else 30.dp), colorFilter = if (first) androidx.compose.ui.graphics.ColorFilter.tint(Color(0xFF101114)) else null)
        } else Image(ic.bitmap, app.label, box)
        Spacer(Modifier.height(8.dp))
        Text(
            app.label,
            style = text(13.sp, if (first) FontWeight.SemiBold else FontWeight.Medium, if (first) Ink.Main else Ink.Soft),
            textAlign = TextAlign.Center,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

fun View.tick() = performHapticFeedback(HapticFeedbackConstants.SEGMENT_FREQUENT_TICK)
