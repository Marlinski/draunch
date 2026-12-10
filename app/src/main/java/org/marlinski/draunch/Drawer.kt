@file:OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)

package org.marlinski.draunch

import android.view.HapticFeedbackConstants
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.platform.AndroidUiDispatcher
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.Velocity
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import java.text.Normalizer
import kotlin.math.exp
import kotlin.math.pow
import kotlin.math.roundToInt

/** 0 = closed, 1 = open. Follows the finger while dragged, springs with the release velocity. */
class DrawerState(private val scope: CoroutineScope) {
    var p by mutableFloatStateOf(0f)
        private set
    var open by mutableStateOf(false)
        private set
    private var job: Job? = null

    /** dy in px, travel = px for a full open */
    fun drag(dy: Float, travel: Float) {
        job?.cancel()
        p = (p - dy / travel).coerceIn(0f, 1f)
        open = true
    }

    fun settle(vy: Float, travel: Float) = to(
        when {
            vy < -600f -> 1f
            vy > 600f -> 0f
            p > .4f -> 1f
            else -> 0f
        },
        -vy / travel,
    )

    fun show() = to(1f)

    /** Open with no animation: the alphabet rail needs the list in place under the finger. */
    fun snapOpen() {
        job?.cancel()
        p = 1f
        open = true
    }
    fun close() = to(0f)

    private fun to(target: Float, velocity: Float = 0f) {
        job?.cancel()
        open = target == 1f
        // Compose animations need its frame clock, which the UI dispatcher carries
        job = scope.launch(AndroidUiDispatcher.Main) {
            animate(p, target, velocity, spring(dampingRatio = .88f, stiffness = 380f)) { v, _ -> p = v }
        }
    }
}

private class Row_(val app: AppEntry, val letter: String)

private fun letterOf(label: String): String {
    val s = Normalizer.normalize(label.trim().take(1), Normalizer.Form.NFD).replace(Regex("\\p{M}"), "").uppercase()
    return if (s.isNotEmpty() && s[0].isLetter()) s else "#"
}

@Composable
fun Drawer(l: Launcher) {
    val d = l.drawer
    val p = d.p
    if (p <= .001f && !d.open) return
    val view = LocalView.current
    val scope = rememberCoroutineScope()
    val focus = LocalFocusManager.current
    val keyboard = LocalSoftwareKeyboardController.current
    var height by remember { mutableFloatStateOf(2000f) }
    var query by remember { mutableStateOf("") }
    var scrub by remember { mutableStateOf<String?>(null) }
    val list = rememberLazyListState()
    val travel = height * .6f

    val rows = remember(l.apps.list) {
        l.apps.list.map { Row_(it, letterOf(it.label)) }
            .sortedWith(compareBy({ if (it.letter == "#") "~" else it.letter }, { it.app.label.lowercase() }))
    }
    val letters = remember(rows) { rows.map { it.letter }.distinct() }
    val firstIndex = remember(rows) { rows.withIndex().groupBy({ it.value.letter }, { it.index }).mapValues { it.value.first() } }

    LaunchedEffect(d.open) {
        if (!d.open) {
            keyboard?.hide()
            focus.clearFocus()
            query = ""
        }
    }

    // pull the list down from its top to close, push it back up to reopen
    val nested = remember(d, travel) {
        object : NestedScrollConnection {
            override fun onPreScroll(available: Offset, source: NestedScrollSource): Offset {
                if (available.y < 0 && d.p < 1f) {
                    d.drag(available.y, travel)
                    return Offset(0f, available.y)
                }
                return Offset.Zero
            }

            override fun onPostScroll(consumed: Offset, available: Offset, source: NestedScrollSource): Offset {
                if (available.y > 0 && source == NestedScrollSource.UserInput) {
                    d.drag(available.y, travel)
                    return Offset(0f, available.y)
                }
                return Offset.Zero
            }

            override suspend fun onPreFling(available: Velocity): Velocity {
                if (d.p < 1f) {
                    d.settle(available.y, travel)
                    return available
                }
                return Velocity.Zero
            }
        }
    }

    fun launch(app: AppEntry) {
        l.run(Result(app.id, app.label, "", Kind.App), "", view)
    }

    Box(Modifier.fillMaxSize().onSizeChanged { height = it.height.toFloat() }) {
        Box(Modifier.fillMaxSize().background(Color(0xFF05060A).copy(alpha = .66f * p)))
        Column(
            Modifier
                .fillMaxSize()
                .graphicsLayer {
                    translationY = (1f - p) * travel
                    alpha = (p * 1.6f).coerceIn(0f, 1f)
                }
                .pointerInput(Unit) { awaitEachGesture { awaitFirstDown(requireUnconsumed = false) } }
                .statusBarsPadding()
                .navigationBarsPadding()
                .imePadding()
                .nestedScroll(nested)
        ) {
            Box(Modifier.weight(1f).fillMaxWidth()) {
                if (query.isEmpty()) {
                    AppList(l, rows, list, scrub, ::launch)
                    Text(
                        "⚙",
                        style = text(22.sp, FontWeight.Light, Ink.Soft),
                        modifier = Modifier
                            .align(Alignment.TopEnd)
                            .padding(top = 4.dp, end = 10.dp)
                            .clip(CircleShape)
                            .clickable { l.settingsOpen = true }
                            .padding(10.dp),
                    )
                    val rowPx = with(LocalDensity.current) { 60.dp.roundToPx() }
                    AlphabetRail(
                        letters,
                        l.rail,
                        Modifier.align(Alignment.CenterEnd).fillMaxHeight(.82f),
                    ) { s ->
                        scrub = s
                        if (s != null) firstIndex[s]?.let { first ->
                            // centre the letter's group in the list, not at its top
                            val count = rows.count { it.letter == s }
                            val group = count * rowPx
                            val viewport = list.layoutInfo.viewportSize.height
                            val offset = ((viewport - group) / 2).coerceAtLeast(0)
                            scope.launch { list.scrollToItem(first, -offset) }
                        }
                    }
                } else {
                    val results = remember(query, l.indexVersion) { l.search(query) }
                    // the best match sits by the field; the rest grouped by kind, the group with
                    // the better matches nearer the thumb, labelled when there's more than one kind
                    val groups = remember(results) { results.drop(1).groupBy { it.kind }.toList() }
                    val labelled = results.map { it.kind }.distinct().size > 1
                    val pick = { r: Result -> keyboard?.hide(); l.run(r, query, view) }
                    LazyColumn(Modifier.fillMaxSize().padding(horizontal = 14.dp), reverseLayout = true) {
                        results.firstOrNull()?.let { best -> item(key = "best") { ResultRow(l, best, true) { pick(best) } } }
                        for ((kind, list) in groups) {
                            items(list.size, key = { list[it].id + list[it].kind }) { i -> ResultRow(l, list[i], false) { pick(list[i]) } }
                            if (labelled) item(key = "label-$kind") { GroupLabel(kind) }
                        }
                    }
                }
            }
            SearchPill(query, { query = it }, onWeb = { keyboard?.hide(); l.searchWeb(query, view) }) {
                keyboard?.hide()
                val top = l.search(query).firstOrNull()
                if (top != null) l.run(top, query, view) else if (query.isNotBlank()) l.searchWeb(query, view)
            }
        }
    }
}

@Composable
private fun AppList(l: Launcher, rows: List<Row_>, list: LazyListState, scrub: String?, launch: (AppEntry) -> Unit) {
    val view = LocalView.current
    LazyColumn(
        Modifier.fillMaxSize(),
        state = list,
        contentPadding = PaddingValues(top = 28.dp, bottom = 16.dp, end = 48.dp),
    ) {
        items(rows.size, key = { rows[it].app.id }) { i ->
            val r = rows[i]
            val lit by animateFloatAsState(if (scrub == null || scrub == r.letter) 1f else .28f, spring(stiffness = 600f), label = "dim")
            val ic = l.apps.icon(r.app)
            Row(
                Modifier
                    .fillMaxWidth()
                    .height(60.dp)
                    .graphicsLayer { alpha = lit }
                    .combinedClickable(onLongClick = { view.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS); l.menuApp = r.app }) { launch(r.app) }
                    .padding(start = 26.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                val box = Modifier.size(40.dp).clip(CircleShape)
                if (ic.themed) Box(box.background(Color(0xFF1B1E26)), contentAlignment = Alignment.Center) { Image(ic.bitmap, null, Modifier.size(22.dp)) }
                else Image(ic.bitmap, null, box)
                Spacer(Modifier.width(18.dp))
                Text(r.app.label, style = text(21.sp, FontWeight.Light), maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}

/** Letters down the right edge. Under the finger they swell and lean out like a wave. */
@Composable
private fun AlphabetRail(letters: List<String>, external: RailInput, modifier: Modifier, onLetter: (String?) -> Unit) {
    val view = LocalView.current
    val scope = rememberCoroutineScope()
    val accent = LocalAccent.current
    val active = remember { Animatable(0f) }
    var fingerY by remember { mutableFloatStateOf(-1f) }
    var current by remember { mutableStateOf<String?>(null) }
    var railH by remember { mutableFloatStateOf(1f) }
    var railTop by remember { mutableFloatStateOf(0f) }
    val n = letters.size.coerceAtLeast(1)

    fun update(y: Float) {
        fingerY = y.coerceIn(0f, railH)
        val s = letters.getOrNull((fingerY / (railH / n)).toInt().coerceIn(0, n - 1)) ?: return
        if (s != current) {
            current = s
            view.performHapticFeedback(HapticFeedbackConstants.SEGMENT_FREQUENT_TICK)
            onLetter(s)
        }
    }

    fun release() {
        onLetter(null)
        scope.launch {
            active.animateTo(0f, spring(stiffness = 420f))
            current = null
        }
    }

    // the same wave when the slide started on the home's right edge
    LaunchedEffect(external) {
        var was = false
        snapshotFlow { external.active to external.y }.collect { (on, y) ->
            if (on) {
                if (!was) scope.launch { active.animateTo(1f, spring(dampingRatio = .7f, stiffness = 500f)) }
                update(y - railTop)
            } else if (was) release()
            was = on
        }
    }

    Box(modifier.width(200.dp)) {
        val step = railH / n
        letters.forEachIndexed { i, s ->
            val y = step * (i + .5f)
            val w = if (fingerY < 0) 0f else exp(-((fingerY - y) / (step * 2.6f)).pow(2)) * active.value
            Text(
                s,
                style = text(12.sp, FontWeight.Medium, lerp(Ink.Mute, Ink.Main, w)),
                textAlign = TextAlign.Center,
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .offset { IntOffset((-48.dp.toPx() * w).roundToInt(), (y - 8.dp.toPx()).roundToInt()) }
                    .width(36.dp)
                    .graphicsLayer { scaleX = 1f + 1.1f * w; scaleY = 1f + 1.1f * w },
            )
        }
        current?.let { s ->
            Box(
                Modifier
                    .align(Alignment.TopEnd)
                    .offset { IntOffset(-128.dp.roundToPx(), (fingerY - 34.dp.toPx()).roundToInt()) }
                    .size(68.dp)
                    .graphicsLayer { scaleX = active.value; scaleY = active.value; alpha = active.value }
                    .clip(CircleShape)
                    .background(accent),
                contentAlignment = Alignment.Center,
            ) { Text(s, style = text(32.sp, FontWeight.Medium, Color(0xFF101114)).copy(shadow = null)) }
        }
        Box(
            Modifier
                .align(Alignment.TopEnd)
                .fillMaxHeight()
                .width(40.dp)
                .onSizeChanged { railH = it.height.toFloat() }
                .onGloballyPositioned { railTop = it.positionInWindow().y }
                .pointerInput(letters) {
                    awaitEachGesture {
                        val down = awaitFirstDown()
                        down.consume()
                        scope.launch { active.animateTo(1f, spring(dampingRatio = .7f, stiffness = 500f)) }
                        update(down.position.y)
                        while (true) {
                            val c = awaitPointerEvent().changes.firstOrNull { it.id == down.id } ?: break
                            if (!c.pressed) break
                            c.consume()
                            update(c.position.y)
                        }
                        release()
                    }
                },
        )
    }
}

@Composable
private fun GroupLabel(kind: Kind) {
    val label = when (kind) {
        Kind.App -> tr("Apps", "Applis")
        Kind.Contact -> tr("People", "Contacts")
        Kind.File -> tr("Files", "Fichiers")
        Kind.Action -> tr("Actions", "Actions")
        else -> return
    }
    Text(
        label.uppercase(),
        style = text(11.sp, FontWeight.SemiBold, Ink.Mute).copy(shadow = null, letterSpacing = 1.6.sp),
        modifier = Modifier.padding(start = 14.dp, top = 18.dp, bottom = 4.dp),
    )
}

@Composable
private fun SearchPill(query: String, onChange: (String) -> Unit, onWeb: () -> Unit, onGo: () -> Unit) {
    val accent = LocalAccent.current
    var focused by remember { mutableStateOf(false) }
    val shape = RoundedCornerShape(24.dp)
    BasicTextField(
        value = query,
        onValueChange = onChange,
        singleLine = true,
        textStyle = text(18.sp).copy(shadow = null),
        cursorBrush = SolidColor(accent),
        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Go, autoCorrectEnabled = false),
        keyboardActions = KeyboardActions(onGo = { onGo() }),
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 10.dp)
            .onFocusChanged { focused = it.isFocused },
        decorationBox = { field ->
            Box(
                Modifier
                    .fillMaxWidth()
                    .clip(shape)
                    .background(Color(0xE6121419))
                    .border(1.dp, if (focused) accent.copy(alpha = .6f) else Ink.GlassEdge, shape)
                    .padding(horizontal = 20.dp, vertical = 14.dp)
            ) {
                if (query.isEmpty()) Text(tr("Search apps, people, files", "Chercher applis, gens, fichiers"), style = text(18.sp, color = Ink.Mute).copy(shadow = null))
                Box(Modifier.padding(end = if (query.isBlank()) 0.dp else 72.dp)) { field() }
                if (query.isNotBlank()) Text(
                    "↗ " + tr("Web", "Web"),
                    style = text(14.sp, FontWeight.Medium, Ink.Soft).copy(shadow = null),
                    modifier = Modifier
                        .align(Alignment.CenterEnd)
                        .clip(CircleShape)
                        .border(1.dp, Ink.GlassEdge, CircleShape)
                        .clickable(onClick = onWeb)
                        .padding(horizontal = 12.dp, vertical = 5.dp),
                )
            }
        },
    )
}

@Composable
private fun ResultRow(l: Launcher, r: Result, top: Boolean, onClick: () -> Unit) {
    val accent = LocalAccent.current
    Row(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .background(if (top) accent.copy(alpha = .2f) else Color.Transparent)
            .combinedClickable(onLongClick = {
                when (r.kind) {
                    Kind.App -> l.apps.byId(r.id)?.let { l.menuApp = it }
                    Kind.File -> l.shareFile(r.id)
                    else -> {}
                }
            }, onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 9.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        val box = Modifier.size(40.dp).clip(CircleShape)
        val app = if (r.kind == Kind.App) l.apps.byId(r.id) else null
        if (app != null) {
            val ic = l.apps.icon(app)
            if (ic.themed) Box(box.background(Color(0xFF1B1E26)), contentAlignment = Alignment.Center) { Image(ic.bitmap, null, Modifier.size(22.dp)) }
            else Image(ic.bitmap, null, box)
        } else {
            // people are filled circles, files rounded squares, actions an outline
            val shape = if (r.kind == Kind.File) RoundedCornerShape(10.dp) else CircleShape
            val bg = when (r.kind) {
                Kind.Contact -> accent.copy(alpha = .28f)
                Kind.Answer -> accent
                Kind.Action -> Color.Transparent
                else -> Color(0xFF1B1E26)
            }
            val badge = Modifier.size(40.dp).clip(shape).background(bg)
                .then(if (r.kind == Kind.Action) Modifier.border(1.dp, Ink.GlassEdge, shape) else Modifier)
            Box(badge, contentAlignment = Alignment.Center) {
                Text(l.glyph(r), style = text(if (r.kind == Kind.File) 10.sp else 16.sp, FontWeight.SemiBold, if (r.kind == Kind.Answer) Color(0xFF101114) else Ink.Main).copy(shadow = null))
            }
        }
        Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f)) {
            Text(r.title, style = text(17.sp, FontWeight.Medium), maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (r.subtitle.isNotEmpty()) Text(r.subtitle, style = text(13.sp, color = Ink.Mute), maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        if (top) Text("↵", style = text(18.sp, FontWeight.Medium, accent))
    }
}
