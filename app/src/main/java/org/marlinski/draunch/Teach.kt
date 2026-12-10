package org.marlinski.draunch

import android.view.HapticFeedbackConstants
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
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
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay

/**
 * "Teach my handwriting": draw each letter, capital and small, as it comes. Every drawing
 * becomes one of your examples for that letter, and is kept (handwriting.json) to measure how
 * well the recognizer reads you. Before learning it, the page shows what it read.
 */
@Composable
fun TeachScreen(l: Launcher) {
    AnimatedVisibility(l.teaching, enter = fadeIn(tween(160)), exit = fadeOut(tween(140))) {
        BackHandler { l.teaching = false }
        val view = LocalView.current
        val accent = LocalAccent.current
        val order = remember {
            ("ABCDEFGHIJKLMNOPQRSTUVWXYZ".toList() + "abcdefghijklmnopqrstuvwxyz".toList()).shuffled()
        }
        var index by remember { mutableIntStateOf(0) }
        var right by remember { mutableIntStateOf(0) }
        val strokes = remember { mutableStateListOf<List<Offset>>() }
        val current = remember { mutableStateListOf<Offset>() }
        var lifts by remember { mutableIntStateOf(0) }
        var touching by remember { mutableStateOf(false) }
        var verdict by remember { mutableStateOf<Pair<Boolean, String>?>(null) }
        val done = index >= order.size

        // a pause after the finger lifts ends the letter (a T or an X needs a second stroke)
        LaunchedEffect(lifts) {
            if (lifts == 0 || done) return@LaunchedEffect
            delay(650)
            if (touching || strokes.isEmpty()) return@LaunchedEffect
            val letter = order[index]
            val drawn = strokes.toList()
            val read = l.read(drawn)
            val ok = read.firstOrNull()?.letter == letter.lowercase()
            if (ok) right++
            verdict = ok to read.joinToString("   ") { "${it.letter.uppercase()} ${(it.probability * 100).toInt()}%" }
            view.performHapticFeedback(if (ok) HapticFeedbackConstants.CONFIRM else HapticFeedbackConstants.REJECT)
            l.teach(letter, drawn)
            delay(900)
            strokes.clear()
            verdict = null
            index++
        }

        Column(
            Modifier
                .fillMaxSize()
                .background(Color(0xFA05060A))
                .clickable(remember { MutableInteractionSource() }, null) {}
                .statusBarsPadding()
                .navigationBarsPadding()
                .padding(horizontal = 26.dp, vertical = 24.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(tr("Teach my handwriting", "Apprendre mon écriture"), style = text(24.sp, FontWeight.Light), modifier = Modifier.weight(1f))
                Text("${minOf(index, order.size)} / ${order.size}", style = text(15.sp, color = Ink.Mute).copy(shadow = null))
            }
            Spacer(Modifier.height(8.dp))
            if (done) {
                Spacer(Modifier.height(60.dp))
                Text(tr("Done", "Terminé"), style = text(48.sp, FontWeight.ExtraLight))
                Text(
                    tr("Read right the first time: $right of ${order.size}. Draunch now knows your letters.", "Lu du premier coup : $right sur ${order.size}. Draunch connaît maintenant tes lettres."),
                    style = text(17.sp, color = Ink.Soft).copy(shadow = null),
                )
                Spacer(Modifier.weight(1f))
                TeachButton(tr("Close", "Fermer"), filled = true) { l.teaching = false }
                return@Column
            }
            Text(
                tr("Draw this letter the way you usually do", "Dessine cette lettre comme d'habitude"),
                style = text(15.sp, color = Ink.Mute).copy(shadow = null),
            )
            Box(
                Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .padding(vertical = 16.dp)
                    .clip(RoundedCornerShape(28.dp))
                    .border(1.dp, Ink.GlassEdge, RoundedCornerShape(28.dp))
                    .pointerInput(index) {
                        awaitEachGesture {
                            val down = awaitFirstDown()
                            if (verdict != null) return@awaitEachGesture
                            touching = true
                            current.clear()
                            current += down.position
                            while (true) {
                                val ev = awaitPointerEvent()
                                val c = ev.changes.firstOrNull { it.id == down.id } ?: break
                                if (!c.pressed) break
                                if (c.positionChange() != Offset.Zero) current += c.position
                                c.consume()
                            }
                            touching = false
                            if (current.size >= 2) strokes += current.toList()
                            current.clear()
                            lifts++
                        }
                    },
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    order[index].toString(),
                    style = text(220.sp, FontWeight.ExtraLight, Color.White.copy(alpha = .07f)).copy(shadow = null),
                )
                Canvas(Modifier.fillMaxSize()) {
                    val ink = Stroke(width = 5.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round)
                    val color = when (verdict?.first) {
                        true -> accent
                        false -> Ink.Bad
                        null -> Color.White
                    }
                    (strokes + listOf(current.toList())).forEach { st ->
                        if (st.size < 2) return@forEach
                        val p = Path().apply {
                            moveTo(st[0].x, st[0].y)
                            st.drop(1).forEach { lineTo(it.x, it.y) }
                        }
                        drawPath(p, color, style = ink)
                    }
                }
                verdict?.let { (_, read) ->
                    Text(
                        tr("Read: ", "Lu : ") + read,
                        style = text(15.sp, color = Ink.Soft).copy(shadow = null),
                        modifier = Modifier.align(Alignment.BottomCenter).padding(bottom = 18.dp),
                    )
                }
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                TeachButton(tr("Redraw", "Refaire")) { strokes.clear(); current.clear() }
                TeachButton(tr("Skip", "Passer")) { strokes.clear(); index++ }
                Spacer(Modifier.weight(1f))
                TeachButton(tr("Stop", "Arrêter")) { l.teaching = false }
            }
        }
    }
}

@Composable
private fun TeachButton(label: String, filled: Boolean = false, onClick: () -> Unit) {
    val accent = LocalAccent.current
    Text(
        label,
        style = text(16.sp, FontWeight.Medium, if (filled) Color(0xFF101114) else Ink.Soft).copy(shadow = null),
        modifier = Modifier
            .clip(CircleShape)
            .background(if (filled) accent else Color.Transparent)
            .border(1.dp, if (filled) accent else Ink.GlassEdge, CircleShape)
            .clickable(onClick = onClick)
            .padding(horizontal = 20.dp, vertical = 11.dp),
    )
}
