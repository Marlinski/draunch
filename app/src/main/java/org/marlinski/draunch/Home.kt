package org.marlinski.draunch

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.layout.onSizeChanged
import kotlinx.coroutines.launch
import kotlin.math.abs
import android.app.ActivityOptions
import android.content.Context
import android.content.Intent
import android.text.format.DateFormat
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale

@Composable
fun Home(l: Launcher, modifier: Modifier = Modifier, onClock: (androidx.compose.ui.geometry.Rect) -> Unit = {}, onBounds: (androidx.compose.ui.geometry.Rect) -> Unit = {}) {
    Column(
        modifier
            .fillMaxSize()
            .statusBarsPadding()
            .navigationBarsPadding()
            .padding(horizontal = 28.dp)
    ) {
        Spacer(Modifier.height(64.dp))
        Column(Modifier.onGloballyPositioned { onClock(it.boundsInRoot()) }) { Clock() }
        Spacer(Modifier.height(14.dp))
        Chips(l)
        Spacer(Modifier.height(22.dp))
        val media = l.status.media
        AnimatedVisibility(media != null, enter = fadeIn() + slideInVertically { -it / 4 }, exit = fadeOut()) {
            media?.let { NowPlaying(it, enabled = !l.ink.active) { l.status.dismissMedia() } }
        }
        Spacer(Modifier.weight(1f))
        Dock(l, onBounds)
        Spacer(Modifier.height(10.dp))
    }
}

/** Four apps one tap away. Long-press a slot to change it. */
@Composable
private fun Dock(l: Launcher, onBounds: (androidx.compose.ui.geometry.Rect) -> Unit) {
    val view = androidx.compose.ui.platform.LocalView.current
    Row(
        Modifier
            .fillMaxWidth()
            .onGloballyPositioned { onBounds(it.boundsInRoot()) }
            .padding(vertical = 6.dp),
        horizontalArrangement = Arrangement.SpaceEvenly,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        l.dock.forEachIndexed { i, app ->
            var bounds by remember { mutableStateOf(android.graphics.Rect()) }
            val shape = CircleShape
            Box(
                Modifier
                    .size(58.dp)
                    .onGloballyPositioned { c ->
                        val b = c.boundsInWindow()
                        bounds = android.graphics.Rect(b.left.toInt(), b.top.toInt(), b.right.toInt(), b.bottom.toInt())
                    }
                    .clip(shape)
                    .background(if (app != null) Ink.Glass else Color.Transparent)
                    .border(1.dp, if (app != null) Ink.GlassEdge else Ink.Mute.copy(alpha = .5f), shape)
                    .clickable(enabled = !l.ink.active) {
                        if (app != null) l.launchFavorite(app, view, bounds) else l.picking = SlotRef(false, i)
                    },
                contentAlignment = Alignment.Center,
            ) {
                if (app == null) Text("+", style = text(24.sp, FontWeight.Light, Ink.Mute).copy(shadow = null))
                else {
                    val ic = l.apps.icon(app)
                    if (ic.themed) Image(ic.bitmap, app.label, Modifier.size(28.dp))
                    else Image(ic.bitmap, app.label, Modifier.size(58.dp).clip(shape))
                }
            }
        }
    }
}

/** A faint line on the right edge: slide here for the alphabet. */
@Composable
fun RailHint(modifier: Modifier = Modifier) {
    Box(
        modifier
            .padding(end = 5.dp)
            .size(3.dp, 132.dp)
            .clip(CircleShape)
            .background(Color.White.copy(alpha = .28f))
    )
}

@Composable
private fun Clock() {
    val ctx = LocalContext.current
    var now by remember { mutableStateOf(LocalDateTime.now()) }
    LaunchedEffect(Unit) {
        while (true) {
            now = LocalDateTime.now()
            delay(60_000L - System.currentTimeMillis() % 60_000L + 30)
        }
    }
    val time = now.format(DateTimeFormatter.ofPattern(if (DateFormat.is24HourFormat(ctx)) "HH:mm" else "h:mm"))
    val date = now.format(DateTimeFormatter.ofPattern("EEEE d MMMM", Locale.getDefault()))
        .replaceFirstChar { it.titlecase(Locale.getDefault()) }
    Text(time, style = text(104.sp, FontWeight.ExtraLight, tracking = (-4).sp).copy(fontFeatureSettings = "tnum", lineHeight = 104.sp))
    Text(date, style = text(19.sp, FontWeight.Normal, Ink.Soft))
}

@Composable
private fun Chips(l: Launcher) {
    val unread by NotificationService.unread.collectAsState()
    val event = l.status.nextEvent
    if (event != null) {
        Text(event, style = text(17.sp, FontWeight.Medium), maxLines = 1, overflow = TextOverflow.Ellipsis)
        Spacer(Modifier.height(14.dp))
    }
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (!l.notificationsAllowed) Chip(tr("Allow notifications", "Autoriser les notifications"), Ink.Mute, !l.ink.active) { l.notificationAccess() }
        else if (unread > 0) Chip(if (unread == 1) "1 notification" else "$unread notifications", LocalAccent.current, !l.ink.active) { l.expandShade() }
    }
}

@Composable
private fun Chip(label: String, dot: Color, enabled: Boolean, onClick: () -> Unit) {
    Row(
        Modifier
            .clip(CircleShape)
            .background(Ink.Glass)
            .border(1.dp, Ink.GlassEdge, CircleShape)
            .clickable(enabled = enabled, onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 7.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(7.dp).clip(CircleShape).background(dot))
        Spacer(Modifier.width(7.dp))
        Text(label, style = text(13.sp, FontWeight.Medium, Ink.Soft).copy(shadow = null))
    }
}

@Composable
private fun NowPlaying(m: Media, enabled: Boolean, onDismiss: () -> Unit) {
    val accent = LocalAccent.current
    val ctx = LocalContext.current
    val shape = RoundedCornerShape(26.dp)
    val scope = rememberCoroutineScope()
    val dx = remember { Animatable(0f) }
    var width by remember { mutableFloatStateOf(1f) }
    Column(
        Modifier
            .fillMaxWidth()
            .onSizeChanged { width = it.width.toFloat() }
            .graphicsLayer {
                translationX = dx.value
                alpha = 1f - (abs(dx.value) / width).coerceIn(0f, 1f)
            }
            // swipe it aside, like a notification
            .then(if (!enabled) Modifier else Modifier.pointerInput(Unit) {
                val velocity = VelocityTracker()
                detectHorizontalDragGestures(
                    onDragStart = { velocity.resetTracking() },
                    onHorizontalDrag = { change, amount ->
                        change.consume()
                        velocity.addPosition(change.uptimeMillis, change.position)
                        scope.launch { dx.snapTo(dx.value + amount) }
                    },
                    onDragEnd = {
                        val v = velocity.calculateVelocity().x
                        scope.launch {
                            if (abs(dx.value) > width * .35f || abs(v) > 1800f) {
                                val dir = if (dx.value + v * .1f >= 0) 1f else -1f
                                dx.animateTo(dir * width, tween(180))
                                onDismiss()
                            } else dx.animateTo(0f, spring(stiffness = 500f))
                        }
                    },
                    onDragCancel = { scope.launch { dx.animateTo(0f, spring(stiffness = 500f)) } },
                )
            })
            .clip(shape)
            .background(Ink.Glass)
            .border(1.dp, Ink.GlassEdge, shape)
            .then(if (enabled) Modifier.clickable(remember { MutableInteractionSource() }, null) { openPlayer(ctx, m) } else Modifier)
            .padding(14.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            val art = Modifier.size(52.dp).clip(RoundedCornerShape(12.dp))
            if (m.art != null) Image(m.art, null, art, contentScale = ContentScale.Crop)
            else Box(art.background(Brush.linearGradient(listOf(accent, accent.copy(alpha = .35f)))))
            Spacer(Modifier.width(14.dp))
            Column(Modifier.weight(1f)) {
                Text(m.title, style = text(16.sp, FontWeight.Medium).copy(shadow = null), maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(m.artist, style = text(14.sp, color = Ink.Mute).copy(shadow = null), maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
        Spacer(Modifier.height(10.dp))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly, verticalAlignment = Alignment.CenterVertically) {
            val t = m.controller.transportControls
            MediaButton(G.Prev, false, enabled) { t.skipToPrevious() }
            MediaButton(if (m.playing) G.Pause else G.Play, true, enabled) { if (m.playing) t.pause() else t.play() }
            MediaButton(G.Next, false, enabled) { t.skipToNext() }
        }
    }
}

@Composable
private fun MediaButton(g: G, main: Boolean, enabled: Boolean, onClick: () -> Unit) {
    Box(
        Modifier
            .size(if (main) 52.dp else 46.dp)
            .clip(CircleShape)
            .background(if (main) Ink.Main else Color.Transparent)
            .then(if (enabled) Modifier.clickable(remember { MutableInteractionSource() }, null, onClick = onClick) else Modifier),
        contentAlignment = Alignment.Center,
    ) { Glyph(g, if (main) Color(0xFF0D0E12) else Ink.Main, 22.dp) }
}

/**
 * Open the app that is playing (Spotify, YouTube, ...): its own "now playing" screen if it gives
 * one, else its main screen. Since Android 14 the sender of another app's PendingIntent must
 * say it lends its right to start activities, or the system silently drops the start.
 */
private fun openPlayer(ctx: Context, m: Media) {
    val opts = ActivityOptions.makeBasic()
        .setPendingIntentBackgroundActivityStartMode(ActivityOptions.MODE_BACKGROUND_ACTIVITY_START_ALLOWED)
        .toBundle()
    val session = m.controller.sessionActivity
    if (session != null) {
        try {
            session.send(ctx, 0, null, null, null, null, opts)
            return
        } catch (_: Exception) {
        }
    }
    ctx.packageManager.getLaunchIntentForPackage(m.controller.packageName)?.let {
        try { ctx.startActivity(it.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) } catch (_: Exception) {}
    }
}
