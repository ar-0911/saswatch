package dev.saswatch.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.PagerState
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.rotary.onRotaryScrollEvent
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.wear.compose.foundation.lazy.ScalingLazyColumn
import androidx.wear.compose.foundation.lazy.ScalingLazyListState
import androidx.wear.compose.foundation.lazy.items
import androidx.wear.compose.foundation.lazy.rememberScalingLazyListState
import androidx.wear.compose.material.Icon
import androidx.wear.compose.material.Text
import dev.saswatch.Allowlist
import dev.saswatch.BridgeLog
import dev.saswatch.Inbox
import dev.saswatch.MessageActivity
import dev.saswatch.PlaylistStore
import dev.saswatch.ble.Ams
import dev.saswatch.ble.AmsClient
import dev.saswatch.health.HealthGlance
import dev.saswatch.health.Measure
import dev.saswatch.health.WorkoutService
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin

/** What the screens need from the activity (permission dialogs live there). */
class WatchActions(
    val startBridge: () -> Unit,
    val stopBridge: () -> Unit,
    val toggleHealth: () -> Unit,
    val startWorkout: (String) -> Unit,
)

private enum class Sub { Playlists, Apps, Logs }

private const val PAGES = 6 // Now playing, Inbox, Health, Workout, Measure, Settings

/**
 * The whole watch app: four pages you swipe between (like browser tabs), plus
 * a few sub-screens (Playlists, Apps, Logs) that the back button closes.
 */
@Composable
fun WatchApp(actions: WatchActions, healthOn: Boolean, healthWaiting: Int) {
    val pager = rememberPagerState { PAGES }
    val scope = rememberCoroutineScope()
    var sub by remember { mutableStateOf<Sub?>(null) }

    BackHandler(enabled = sub != null) { sub = null }
    BackHandler(enabled = sub == null && pager.currentPage != 0) { scope.launch { pager.animateScrollToPage(0) } }

    Box(Modifier.fillMaxSize().background(Hud.Bg)) {
        when (sub) {
            Sub.Playlists -> PlaylistsScreen()
            Sub.Apps -> AppsScreen()
            Sub.Logs -> LogsScreen()
            null -> {
                HorizontalPager(state = pager, modifier = Modifier.fillMaxSize()) { page ->
                    val active = pager.currentPage == page
                    when (page) {
                        0 -> NowPlayingPage(active, onPlaylists = { sub = Sub.Playlists })
                        1 -> InboxPage(active)
                        2 -> HealthPage(healthOn, healthWaiting)
                        3 -> WorkoutPage(actions)
                        4 -> MeasurePage()
                        else -> SettingsPage(active, actions, healthOn, healthWaiting, open = { sub = it })
                    }
                }
                PageDots(pager, Modifier.align(Alignment.TopCenter).padding(top = 8.dp))
            }
        }
    }
}

@Composable
private fun PageDots(pager: PagerState, modifier: Modifier) {
    Row(modifier, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        repeat(PAGES) { i ->
            val on = i == pager.currentPage
            Box(
                Modifier.size(if (on) 10.dp else 4.dp, 4.dp)
                    .background(if (on) Hud.Orange else Hud.Line2, CircleShape),
            )
        }
    }
}

/**
 * Lists start at the top (not centred) and keep cards well inside the round
 * screen: full-width rectangles would have their corners cut off by the circle.
 */
private val HudListPadding = PaddingValues(start = 24.dp, end = 24.dp, top = 26.dp, bottom = 40.dp)

@Composable
private fun rememberHudListState() = rememberScalingLazyListState(initialCenterItemIndex = 0)

/** Gives a page the bezel while it's the visible one. */
@Composable
private fun rememberBezel(active: Boolean): FocusRequester {
    val fr = remember { FocusRequester() }
    LaunchedEffect(active) { if (active) runCatching { fr.requestFocus() } }
    return fr
}

/** Bezel scrolls a list. */
@Composable
private fun Modifier.bezelScroll(active: Boolean, state: ScalingLazyListState): Modifier {
    val fr = rememberBezel(active)
    val scope = rememberCoroutineScope()
    return this
        .onRotaryScrollEvent { e -> scope.launch { state.scrollBy(e.verticalScrollPixels) }; true }
        .focusRequester(fr)
        .focusable()
}

// ---------------------------------------------------------------- Now playing

@Composable
private fun NowPlayingPage(active: Boolean, onPlaylists: () -> Unit) {
    val m by AmsClient.state.collectAsState()
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(m.playing, active) {
        while (m.playing && active) { now = System.currentTimeMillis(); delay(500) }
        now = System.currentTimeMillis()
    }
    val pos = m.positionAt(now).coerceAtLeast(0f)
    val progress = if (m.duration > 0f) (pos / m.duration).coerceIn(0f, 1f) else 0f

    // Bezel = volume. Each ~"click" of the bezel sends one volume step to the iPhone.
    val fr = rememberBezel(active)
    var acc by remember { mutableFloatStateOf(0f) }

    Box(
        Modifier.fillMaxSize()
            .onRotaryScrollEvent { e ->
                acc += e.verticalScrollPixels
                while (acc > 40f) { AmsClient.send(Ams.CMD_VOLUME_UP); acc -= 40f }
                while (acc < -40f) { AmsClient.send(Ams.CMD_VOLUME_DOWN); acc += 40f }
                true
            }
            .focusRequester(fr)
            .focusable(),
    ) {
        ProgressRing(progress)
        Column(
            Modifier.fillMaxSize().padding(top = 22.dp, start = 22.dp, end = 22.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            if (m.connected) {
                Label("● iPhone · ${m.player.ifBlank { "media" }}", color = Hud.OrangeText, size = 8.sp)
            } else {
                Label("○ iPhone not linked", color = Hud.Dim, size = 8.sp)
            }
            Spacer(Modifier.height(6.dp))
            Text(
                m.title.ifBlank { "Nothing playing" },
                color = Hud.Text, fontSize = 16.sp, fontWeight = FontWeight.SemiBold,
                maxLines = 1, overflow = TextOverflow.Ellipsis, textAlign = TextAlign.Center,
                modifier = Modifier.fillMaxWidth(0.85f),
            )
            Text(
                m.artist.ifBlank { " " }, color = Hud.Muted, fontSize = 12.sp,
                maxLines = 1, overflow = TextOverflow.Ellipsis, textAlign = TextAlign.Center,
                modifier = Modifier.fillMaxWidth(0.8f),
            )
            Label(
                if (m.duration > 0f) "${mmss(pos)} / ${mmss(m.duration)}" else " ",
                color = Hud.Dim, size = 8.sp,
            )
            Spacer(Modifier.height(8.dp))
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                RoundButton(Glyph.Prev, 44.dp) { AmsClient.send(Ams.CMD_PREVIOUS) }
                RoundButton(if (m.playing) Glyph.Pause else Glyph.Play, 58.dp, primary = true) {
                    AmsClient.send(Ams.CMD_TOGGLE)
                }
                RoundButton(Glyph.Next, 44.dp) { AmsClient.send(Ams.CMD_NEXT) }
            }
            Spacer(Modifier.height(6.dp))
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Row(
                    Modifier.height(30.dp).clip(RoundedCornerShape(15.dp)).background(Hud.Panel)
                        .border(1.dp, Hud.Line2, RoundedCornerShape(15.dp))
                        .clickable(onClick = onPlaylists).padding(horizontal = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(5.dp),
                ) {
                    GlyphIcon(Glyph.List, 12.dp, Hud.Text)
                    Label("Playlists", color = Hud.Text, size = 8.sp)
                }
                if (Ams.CMD_LIKE in m.commands) RoundButton(Glyph.Heart, 30.dp, tint = Hud.Orange) { AmsClient.send(Ams.CMD_LIKE) }
            }
            Spacer(Modifier.height(4.dp))
            Label(
                m.volume?.let { "Vol ${(it * 100).roundToInt()}" } ?: "Bezel · vol",
                size = 7.sp,
            )
        }
    }
}

private fun mmss(sec: Float): String {
    val s = sec.toInt()
    return "%d:%02d".format(s / 60, s % 60)
}

@Composable
private fun ProgressRing(progress: Float) {
    Canvas(Modifier.fillMaxSize()) {
        val w = 3.dp.toPx()
        val inset = 4.dp.toPx() + w / 2
        val tl = Offset(inset, inset)
        val sz = Size(size.width - 2 * inset, size.height - 2 * inset)
        drawArc(Hud.Line, 0f, 360f, false, tl, sz, style = Stroke(w))
        if (progress <= 0f) return@Canvas
        val sweep = 360f * progress
        // Soft glow: the same arc, wider and faint, under the sharp one.
        drawArc(Hud.Orange.copy(alpha = 0.25f), -90f, sweep, false, tl, sz, style = Stroke(w * 3, cap = StrokeCap.Round))
        drawArc(Hud.Orange, -90f, sweep, false, tl, sz, style = Stroke(w, cap = StrokeCap.Round))
        val a = (-90f + sweep) * PI.toFloat() / 180f
        val r = sz.width / 2
        drawCircle(Hud.OrangeHi, 3.5.dp.toPx(), Offset(center.x + r * cos(a), center.y + r * sin(a)))
    }
}

@Composable
private fun RoundButton(glyph: Glyph, size: Dp, primary: Boolean = false, tint: Color = Hud.Text, onClick: () -> Unit) {
    val base = Modifier.size(size)
    val styled = if (primary) {
        base.shadow(14.dp, CircleShape, ambientColor = Hud.Orange, spotColor = Hud.Orange)
            .background(Hud.Orange, CircleShape).border(1.dp, Hud.OrangeHi, CircleShape)
    } else {
        base.background(Hud.Panel, CircleShape).border(1.dp, Hud.Line2, CircleShape)
    }
    Box(styled.clip(CircleShape).clickable(onClick = onClick), contentAlignment = Alignment.Center) {
        GlyphIcon(glyph, size * 0.4f, if (primary) Color.Black else tint, stroke = if (primary) 2.6f else 2f)
    }
}

// ---------------------------------------------------------------- Playlists

@Composable
private fun PlaylistsScreen() {
    val st by PlaylistStore.state.collectAsState()
    val m by AmsClient.state.collectAsState()
    val state = rememberHudListState()
    LaunchedEffect(Unit) { PlaylistStore.request() }

    ScalingLazyColumn(
        state = state,
        modifier = Modifier.fillMaxSize().bezelScroll(true, state),
        verticalArrangement = Arrangement.spacedBy(6.dp),
        contentPadding = HudListPadding,
        autoCentering = null,
    ) {
        item { Label("Playlists", color = Hud.Text, size = 10.sp) }
        item {
            Label(
                when {
                    st.loading -> "Asking iPhone…"
                    st.error != null -> st.error!!
                    else -> "Via iPhone · ${st.items.size}"
                },
                color = if (st.error != null) Hud.OrangeText else Hud.Muted, size = 7.sp,
            )
        }
        items(st.items, key = { it.uri }) { p ->
            val active = p.uri == st.playing
            Column(
                Modifier.fillMaxWidth().hudPanel(brackets = active).clip(Hud.Corner)
                    .background(if (active) Hud.Orange.copy(alpha = 0.08f) else Color.Transparent)
                    .clickable { PlaylistStore.play(p) }.padding(horizontal = 10.dp, vertical = 8.dp),
            ) {
                Text(p.name, color = Hud.Text, fontSize = 13.sp, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Label("${p.tracks} songs${if (p.own) "" else " · followed"}", size = 7.sp, align = TextAlign.Start)
                    if (active) Label(if (m.playing) "Playing" else "Starting", color = Hud.OrangeText, size = 7.sp)
                }
            }
        }
        item {
            GridButton("Refresh", Modifier.fillMaxWidth(0.7f), muted = true) { PlaylistStore.request() }
        }
    }
}

// ---------------------------------------------------------------- Inbox

@Composable
private fun InboxPage(active: Boolean) {
    val items by Inbox.items.collectAsState()
    val ctx = LocalContext.current
    val state = rememberHudListState()
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(active) { while (active) { now = System.currentTimeMillis(); delay(30_000) } }

    ScalingLazyColumn(
        state = state,
        modifier = Modifier.fillMaxSize().bezelScroll(active, state),
        verticalArrangement = Arrangement.spacedBy(6.dp),
        contentPadding = HudListPadding,
        autoCentering = null,
    ) {
        item { Label("Inbox · %02d".format(items.size), color = Hud.Text, size = 10.sp) }
        if (items.isEmpty()) {
            item { Label("No messages yet", size = 8.sp, modifier = Modifier.padding(top = 20.dp)) }
        }
        items(items, key = { it.n.uid }) { item ->
            InboxCard(item, now) { ctx.startActivity(MessageActivity.intent(ctx, item.n, item.style, item.canClear)) }
        }
        item { Label("Tap to read", size = 7.sp) }
    }
}

@Composable
private fun InboxCard(item: Inbox.Item, now: Long, onClick: () -> Unit) {
    val body = listOf(item.n.subtitle, item.n.message).firstOrNull { it.isNotBlank() }.orEmpty()
    Row(
        Modifier.fillMaxWidth().hudPanel().clip(Hud.Corner).clickable(onClick = onClick).padding(8.dp),
        horizontalArrangement = Arrangement.spacedBy(7.dp),
    ) {
        Box(Modifier.size(22.dp).background(Color(item.style.color), CircleShape), contentAlignment = Alignment.Center) {
            Icon(painterResource(item.style.icon), contentDescription = null, tint = Color.White, modifier = Modifier.size(13.dp))
        }
        Column(Modifier.weight(1f)) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Label(item.style.label, size = 7.sp, align = TextAlign.Start, modifier = Modifier.weight(1f))
                Label(ago(now - item.at), color = Hud.Dim, size = 7.sp)
            }
            Text(
                item.n.title.ifBlank { item.style.label }, color = Hud.Text, fontSize = 12.sp,
                fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis,
            )
            if (body.isNotBlank()) {
                Text(body, color = Color(0xFFB4B4BC), fontSize = 10.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}

private fun ago(ms: Long): String {
    val m = ms / 60_000
    return when {
        m < 1 -> "now"
        m < 60 -> "${m}m"
        else -> "${m / 60}h"
    }
}

// ---------------------------------------------------------------- Health

@Composable
private fun HealthPage(healthOn: Boolean, waiting: Int) {
    val g by HealthGlance.state.collectAsState()
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(Unit) { while (true) { now = System.currentTimeMillis(); delay(30_000) } }

    Box(Modifier.fillMaxSize()) {
        // 40 ticks over the top 270°, lit in proportion to heart rate (40..180 bpm).
        val lit = g.hr?.let { (((it - 40).coerceIn(0, 140)) / 140f * 40).roundToInt() } ?: 0
        Canvas(Modifier.fillMaxSize()) {
            val r1 = size.width / 2 - 14.dp.toPx()
            val r2 = size.width / 2 - 7.dp.toPx()
            for (i in 0 until 40) {
                if (i in 18..21) continue // gap at the top for the page dots
                val a = (-PI * 0.75 - PI / 2 + i * (1.5 * PI / 39)).toFloat()
                val c = if (i < lit) Hud.Orange else Hud.Line
                drawLine(
                    c, Offset(center.x + r1 * cos(a), center.y + r1 * sin(a)),
                    Offset(center.x + r2 * cos(a), center.y + r2 * sin(a)), 2.5.dp.toPx(), StrokeCap.Round,
                )
            }
        }
        Column(
            Modifier.fillMaxSize().padding(top = 40.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Label("Heart rate", size = 8.sp)
            Numeral(g.hr?.toString() ?: "--", 46.sp)
            Label(
                if (g.hr == null) "waiting for a reading" else "bpm · ${ago(now - g.hrAt)} ago".replace("now ago", "now"),
                color = Hud.OrangeText, size = 8.sp,
            )
            Spacer(Modifier.height(10.dp))
            Row(Modifier.hudPanel(brackets = false).height(42.dp), verticalAlignment = Alignment.CenterVertically) {
                Stat("HRV", g.hrvMs?.roundToInt()?.toString() ?: "--", "ms")
                Divider()
                Stat("Steps", g.steps?.let { if (it >= 10_000) "%.1fK".format(it / 1000f) else it.toString() } ?: "--", "")
                Divider()
                Stat("Skin", g.skinC?.let { "%.1f°".format(it) } ?: "--", "")
            }
            Spacer(Modifier.height(10.dp))
            Label(
                when {
                    !healthOn -> "Health sync off · settings"
                    g.syncedAt == 0L -> "$waiting waiting for iPhone"
                    else -> "Synced ${ago(now - g.syncedAt)} ago · ${g.syncedVia}".replace("now ago", "now")
                },
                size = 7.sp,
            )
        }
    }
}

@Composable
private fun Stat(label: String, value: String, unit: String) {
    Column(Modifier.width(46.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Label(label, size = 6.sp)
        Row(verticalAlignment = Alignment.Bottom) {
            Numeral(value, 13.sp)
            if (unit.isNotEmpty()) Label(unit, size = 6.sp)
        }
    }
}

@Composable
private fun Divider() = Box(Modifier.width(1.dp).height(42.dp).background(Hud.Line))

// ---------------------------------------------------------------- Workout

@Composable
private fun WorkoutPage(actions: WatchActions) {
    val w by WorkoutService.live.collectAsState()
    val ctx = LocalContext.current
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    var armed by remember { mutableStateOf(false) }
    LaunchedEffect(w.active) { while (w.active) { now = System.currentTimeMillis(); delay(1000) } }
    LaunchedEffect(armed) { if (armed) { delay(3000); armed = false } }

    Column(
        Modifier.fillMaxSize().padding(top = 30.dp, start = 26.dp, end = 26.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        if (!w.active) {
            Label("Workout", color = Hud.Text, size = 10.sp)
            Spacer(Modifier.height(4.dp))
            Label(w.error ?: "GPS · pace · heart rate", color = if (w.error != null) Hud.OrangeText else Hud.Muted, size = 7.sp)
            Spacer(Modifier.height(10.dp))
            WorkoutService.TYPES.chunked(2).forEach { row ->
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    row.forEach { (id, name) -> GridButton(name, Modifier.weight(1f).height(44.dp)) { actions.startWorkout(id) } }
                }
                Spacer(Modifier.height(6.dp))
            }
        } else {
            val secs = (now - w.startMs) / 1000
            Label("${WorkoutService.TYPES.firstOrNull { it.first == w.type }?.second ?: "Workout"} · ${if (w.gps) "GPS ✓" else "GPS…"}",
                color = if (w.gps) Hud.OrangeText else Hud.Muted, size = 8.sp)
            Numeral("%d:%02d:%02d".format(secs / 3600, (secs / 60) % 60, secs % 60), 30.sp)
            Spacer(Modifier.height(6.dp))
            Row(Modifier.hudPanel(brackets = false).height(42.dp), verticalAlignment = Alignment.CenterVertically) {
                Stat("HR", w.hr?.toString() ?: "--", "")
                Divider()
                Stat("Km", "%.2f".format(w.distanceM / 1000), "")
                Divider()
                Stat("Pace", w.paceSecPerKm(now)?.let { "%d:%02d".format(it / 60, it % 60) } ?: "--", "")
            }
            Spacer(Modifier.height(10.dp))
            Box(
                Modifier.size(width = 110.dp, height = 40.dp).clip(RoundedCornerShape(20.dp))
                    .background(if (armed) Hud.Orange else Hud.Panel)
                    .border(1.dp, Hud.Orange, RoundedCornerShape(20.dp))
                    .clickable { if (armed) WorkoutService.stop(ctx) else armed = true },
                contentAlignment = Alignment.Center,
            ) { Label(if (armed) "Tap to save" else "Stop", color = if (armed) Color.Black else Hud.Text, size = 9.sp) }
        }
    }
}

// ---------------------------------------------------------------- Measure

/** Spot checks: blood oxygen and body composition (Samsung's on-demand sensors). */
@Composable
private fun MeasurePage() {
    val st by Measure.state.collectAsState()
    val ctx = LocalContext.current
    val view = LocalView.current
    val running = st is Measure.State.Running && !(st as Measure.State.Running).auto
    // Keep the screen on while measuring, and swallow the back key: for body
    // composition your fingers rest on the side keys, and a light press mustn't quit.
    DisposableEffect(running) {
        view.keepScreenOn = running
        onDispose { view.keepScreenOn = false }
    }
    BackHandler(enabled = running) {}

    Column(
        Modifier.fillMaxSize().padding(top = 30.dp, start = 24.dp, end = 24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        when (val s = st) {
            is Measure.State.Running -> {
                Label(if (s.kind == Measure.Kind.SPO2) "Blood oxygen" else "Body composition", color = Hud.Text, size = 10.sp)
                Spacer(Modifier.height(8.dp))
                Numeral("${(s.progress * 100).roundToInt()}%", 30.sp)
                Spacer(Modifier.height(6.dp))
                Box(Modifier.fillMaxWidth(0.8f).height(4.dp).background(Hud.Line, CircleShape)) {
                    Box(Modifier.fillMaxWidth(s.progress.coerceIn(0.02f, 1f)).height(4.dp).background(Hud.Orange, CircleShape))
                }
                Spacer(Modifier.height(10.dp))
                Hint(
                    s.hint ?: when {
                        s.auto -> "Overnight reading"
                        s.kind == Measure.Kind.SPO2 -> "Rest your arm, wrist at heart level. Keep still."
                        else -> "Rest middle finger on the top key, ring finger on the bottom key. Don't press."
                    },
                    warn = s.hint != null,
                )
            }
            is Measure.State.Done -> {
                Label(if (s.kind == Measure.Kind.SPO2) "Blood oxygen" else "Body composition", color = Hud.Text, size = 10.sp)
                Spacer(Modifier.height(8.dp))
                Column(Modifier.fillMaxWidth().hudPanel(brackets = false).padding(horizontal = 10.dp, vertical = 6.dp)) {
                    s.lines.forEach { (k, v) ->
                        Row(Modifier.fillMaxWidth().padding(vertical = 2.dp), verticalAlignment = Alignment.CenterVertically) {
                            Label(k, size = 7.sp, align = TextAlign.Start, modifier = Modifier.weight(1f))
                            Label(v, color = Hud.OrangeHi, size = 9.sp)
                        }
                    }
                }
                Spacer(Modifier.height(8.dp))
                GridButton("Done", Modifier.fillMaxWidth(0.6f)) { Measure.dismiss() }
            }
            is Measure.State.Failed -> {
                Label(if (s.kind == Measure.Kind.SPO2) "Blood oxygen" else "Body composition", color = Hud.Text, size = 10.sp)
                Spacer(Modifier.height(10.dp))
                Hint(s.message, warn = true)
                Spacer(Modifier.height(10.dp))
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    GridButton("Back", Modifier.weight(1f), muted = true) { Measure.dismiss() }
                    GridButton("Retry", Modifier.weight(1f)) { Measure.dismiss(); Measure.start(ctx, s.kind) }
                }
            }
            Measure.State.Idle -> {
                val glance by HealthGlance.state.collectAsState()
                val profile = remember(st) { Measure.profile(ctx) }
                Label("Measure", color = Hud.Text, size = 10.sp)
                Spacer(Modifier.height(4.dp))
                Label(glance.spo2?.let { "Last SpO2 $it%" } ?: "SpO2 · body composition", size = 7.sp)
                Spacer(Modifier.height(10.dp))
                GridButton("SpO2 · 30 s", Modifier.fillMaxWidth().height(44.dp)) { Measure.start(ctx, Measure.Kind.SPO2) }
                Spacer(Modifier.height(6.dp))
                GridButton("Body · 15 s", Modifier.fillMaxWidth().height(44.dp)) { Measure.start(ctx, Measure.Kind.BODY) }
                Spacer(Modifier.height(6.dp))
                Label(
                    profile?.let { "${it.heightCm.roundToInt()} cm · ${"%.1f".format(it.weightKg)} kg" } ?: "Profile: open iPhone app",
                    color = if (profile == null) Hud.OrangeText else Hud.Muted, size = 7.sp,
                )
            }
        }
    }
}

@Composable
private fun Hint(text: String, warn: Boolean) = Text(
    text = text,
    color = if (warn) Hud.OrangeText else Hud.Muted,
    fontSize = 12.sp,
    textAlign = TextAlign.Center,
    maxLines = 3,
    overflow = TextOverflow.Ellipsis,
    modifier = Modifier.fillMaxWidth(),
)

// ---------------------------------------------------------------- Settings

@Composable
private fun SettingsPage(active: Boolean, actions: WatchActions, healthOn: Boolean, waiting: Int, open: (Sub) -> Unit) {
    val status by BridgeLog.status.collectAsState()
    val allowed by Allowlist.allowed.collectAsState()
    val bridgeOn = status != "Stopped"
    val good = status.startsWith("ANCS ready") || status.startsWith("Connected")
    val state = rememberHudListState()

    ScalingLazyColumn(
        state = state,
        modifier = Modifier.fillMaxSize().bezelScroll(active, state),
        verticalArrangement = Arrangement.spacedBy(6.dp),
        contentPadding = HudListPadding,
        autoCentering = null,
    ) {
        item { Label("Settings", color = Hud.Text, size = 10.sp) }
        item {
            Row(
                Modifier.height(22.dp).border(1.dp, if (good) Hud.OrangeDeep else Hud.Line2, RoundedCornerShape(11.dp))
                    .padding(horizontal = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Box(Modifier.size(5.dp).background(if (good) Hud.Orange else if (bridgeOn) Hud.Muted else Hud.Red, CircleShape))
                Label(
                    if (good) "iPhone · linked" else if (bridgeOn) "iPhone · searching" else "Bridge off",
                    color = if (good) Hud.OrangeHi else Hud.Muted, size = 8.sp,
                )
            }
        }
        item {
            Text(status, color = Hud.Dim, fontSize = 9.sp, textAlign = TextAlign.Center, maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
        item { ToggleRow("Bridge", if (bridgeOn) "iPhone link on" else "Tap to start", bridgeOn) { if (bridgeOn) actions.stopBridge() else actions.startBridge() } }
        item { ToggleRow("Health sync", if (healthOn) "$waiting waiting" else "Tap to turn on", healthOn, actions.toggleHealth) }
        item {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                GridButton("Apps · ${allowed.size}", Modifier.weight(1f)) { open(Sub.Apps) }
                GridButton("Logs", Modifier.weight(1f), muted = true) { open(Sub.Logs) }
            }
        }
    }
}

@Composable
private fun ToggleRow(title: String, sub: String, on: Boolean, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().height(46.dp).hudPanel(brackets = false).clip(Hud.Corner)
            .clickable(onClick = onClick).padding(horizontal = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(title, color = Hud.Text, fontSize = 12.sp, fontWeight = FontWeight.Medium)
            Label(sub, size = 6.sp, align = TextAlign.Start)
        }
        Switch(on)
    }
}

@Composable
private fun Switch(on: Boolean) {
    Box(
        Modifier.size(28.dp, 16.dp)
            .background(if (on) Hud.Orange else Hud.Line, RoundedCornerShape(8.dp)),
        contentAlignment = if (on) Alignment.CenterEnd else Alignment.CenterStart,
    ) {
        Box(Modifier.padding(2.dp).size(12.dp).background(if (on) Color.Black else Hud.Dim, CircleShape))
    }
}

@Composable
private fun GridButton(text: String, modifier: Modifier, muted: Boolean = false, onClick: () -> Unit) {
    Box(
        modifier.height(36.dp).background(Hud.Panel, Hud.Corner).border(1.dp, Hud.Line2, Hud.Corner)
            .clip(Hud.Corner).clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) { Label(text, color = if (muted) Hud.Muted else Hud.Text, size = 8.sp) }
}

// ---------------------------------------------------------------- Apps + Logs

@Composable
private fun AppsScreen() {
    val allowed by Allowlist.allowed.collectAsState()
    val seen by Allowlist.seen.collectAsState()
    val state = rememberHudListState()
    ScalingLazyColumn(
        state = state,
        modifier = Modifier.fillMaxSize().bezelScroll(true, state),
        verticalArrangement = Arrangement.spacedBy(6.dp),
        contentPadding = HudListPadding,
        autoCentering = null,
    ) {
        item { Label("Notify me from", color = Hud.Text, size = 10.sp) }
        items(seen.sortedBy { Allowlist.label(it) }) { appId ->
            val on = appId in allowed
            ToggleRow(Allowlist.label(appId), if (on) "Pops up on the watch" else "Hidden", on) {
                Allowlist.setAllowed(appId, !on)
            }
        }
        item { Label("Apps appear after they first notify", size = 6.sp) }
    }
}

@Composable
private fun LogsScreen() {
    val lines by BridgeLog.lines.collectAsState()
    val state = rememberHudListState()
    ScalingLazyColumn(
        state = state,
        modifier = Modifier.fillMaxSize().bezelScroll(true, state),
        contentPadding = HudListPadding,
        autoCentering = null,
    ) {
        item { Label("Logs · newest first", color = Hud.Text, size = 10.sp) }
        items(lines.reversed()) { line ->
            Text(
                line, color = if (line.contains("⚠")) Hud.OrangeText else Hud.Muted,
                fontFamily = Hud.Mono, fontSize = 8.sp, modifier = Modifier.fillMaxWidth(),
            )
        }
    }
}
