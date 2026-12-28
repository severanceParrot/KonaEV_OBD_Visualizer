package com.akki.konatrip

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.provider.Settings
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.roundToInt
import kotlin.math.sqrt

/**
 * The app's screens: four [TABS], and the pages opened from them. Each has its own studio light ([tint], [glow])
 * and place for the car: [top] is where its picture starts, [seq] the camera move from home, null = the car leaves.
 */
enum class Page(val title: String, val tint: Color, val glow: Float, val top: Float = 38f, val seq: String? = null) {
    HOME("Live", Color(0xFF9FB6D4), .20f),
    TRIPS("Trips", Blue, .28f),
    HEALTH("Health", Green, .28f, 8f, "battery"),
    CARE("Maintenance", Amber, .27f, 8f, "service"),
    /** What Live shows while you drive. */
    DRIVE("Live", Blue, .30f, 122f, "drive"),
    CHARGE("Charging", Green, .34f, -18f, "charge"),
    TYRES("Tyres", Amber, .27f, 10f, "tyres"),
    SETUP("Settings", Color(0xFF9FB6D4), .14f),
    DESIGNER("Dashboards", Color(0xFF9FB6D4), .10f),
}
val TABS = listOf(Page.HOME, Page.TRIPS, Page.HEALTH, Page.CARE)

/** The light a page is shown in; panels pick up a little of it. */
val LocalTint = compositionLocalOf { Page.HOME.tint }
val LocalStage = compositionLocalOf<Stage?> { null }

private const val W = 680f; private const val H = 697f
private val LENGTH = mapOf("charge" to 30, "battery" to 32, "tyres" to 36, "service" to 30, "drive" to 32)
private val LOOP = mapOf("charge" to ("cl" to 24), "battery" to ("bl" to 16)) // what runs once the camera has arrived

/**
 * The car behind every screen. Pictures rendered beforehand from a 3D model, played by a spring that can turn back
 * half way, so going between screens is one camera move. Nothing is drawn or decoded while it stands still.
 */
class Stage(private val still: Boolean) {
    var page by mutableStateOf(Page.HOME)
    /** Really charging now: only then is the cable drawn. */
    var plugged by mutableStateOf(false)
    var dc by mutableStateOf(false)
    var kmh by mutableStateOf<Double?>(null)
    /** Something covers the page (a trip, a service visit): no car. */
    var covered by mutableStateOf(false)
    /** How far the page has scrolled, dp. The car goes with it, slower, and fades. */
    var scroll by mutableFloatStateOf(0f)

    var frame by mutableStateOf("turn00"); private set
    var y by mutableFloatStateOf(Page.HOME.top); private set
    var gone by mutableFloatStateOf(0f); private set // 0 on stage, 1 left

    private var seq = "charge"; private var pos = 0f; private var v = 0f; private var vy = 0f; private var loop = 0f
    private var turn = 0f; private var vTurn = 0f; private var held = false
    private var kick by mutableIntStateOf(0)

    private fun want() = if (covered) null else if (page == Page.CHARGE && !plugged) "battery" else page.seq
    private fun away() = covered || page == Page.TRIPS || page == Page.SETUP || page == Page.DESIGNER
    private val outOfSight get() = scroll > 260
    fun inputs() = listOf(page, plugged, dc, covered, outOfSight, kick)

    fun hold() { held = true; vTurn = 0f; kick++ }
    fun drag(frames: Float) { turn += frames; kick++ }
    fun letGo(framesPerSecond: Float) { held = false; vTurn = framesPerSecond.coerceIn(-90f, 90f); kick++ }

    /** Moves everything on by [dt] seconds; false once it has all come to rest. */
    fun step(dt: Float): Boolean {
        val want = want()
        if (want != null && seq != want && pos < .5f) { seq = want; pos = 0f; v = 0f }
        val end = LENGTH.getValue(seq).toFloat()
        val goal = if (want == seq) end else 0f
        val straight = Math.round(turn / 60) * 60f
        val top = page.top
        if (still) { pos = goal; turn = straight; y = top; gone = if (away()) 1f else 0f }
        // turn back to face front before the camera leaves; at home it coasts from your finger and stays where you left it
        if (!held) {
            if (want != null || away()) { vTurn += ((straight - turn) * 260 - vTurn * 30) * dt; turn += vTurn * dt }
            else { turn += vTurn * dt; vTurn *= exp(-dt * 2.6f); if (abs(vTurn) < .4f) vTurn = 0f }
        }
        val front = abs(turn - straight) < .7f
        if (front || goal == 0f) {
            val k = if (want == seq || want == null) 34f else 120f
            v += ((goal - pos) * k - v * 2 * sqrt(k) * .94f) * dt; pos = (pos + v * dt).coerceIn(0f, end)
        }
        vy += ((top - y) * 60 - vy * 14.5f) * dt; y += vy * dt
        val g = if (away()) 1f else 0f
        gone += (g - gone) * minOf(1f, dt * 9)
        val running = LOOP[seq]?.takeIf { pos > end - .5f && want == seq && !still && !outOfSight }
        if (running != null) loop = (loop + dt * (if (seq == "battery") 15 else if (dc) 46 else 20)) % running.second
        val i = pos.roundToInt()
        frame = when {
            running != null -> running.first + two(loop.toInt())
            i > 0 -> seq + two(i)
            else -> (if (plugged) "plug" else "turn") + two(((-turn).roundToInt() % 60 + 60) % 60)
        }
        val rest = abs(goal - pos) < .05f && abs(v) < .05f && abs(top - y) < .1f && abs(vy) < .1f && abs(g - gone) < .004f &&
            (vTurn == 0f || (want != null || away()) && abs(straight - turn) < .01f)
        if (rest) { pos = goal; v = 0f; y = top; vy = 0f; gone = g; if (want != null || away()) { turn = straight; vTurn = 0f } }
        return !rest || running != null
    }

    suspend fun run() {
        while (true) {
            val seen = inputs()
            if (step(0f) || !still) {
                var last = withFrameNanos { it }
                while (withFrameNanos { now -> val dt = ((now - last) / 1e9f).coerceIn(0f, .033f); last = now; step(dt) }) Unit
            }
            snapshotFlow { inputs() }.first { it != seen }
        }
    }
}

private fun two(i: Int) = i.toString().padStart(2, '0')

fun animationsOff(c: Context) = Settings.Global.getFloat(c.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) == 0f

/** Decodes frames into three bitmaps in turn, so playing them allocates nothing. */
private class Frames(private val ctx: Context) {
    private val pool = arrayOfNulls<Bitmap>(3); private var next = 0
    fun load(name: String): ImageBitmap = ctx.assets.open("stage/$name.webp").use { s ->
        val bytes = s.readBytes()
        val o = BitmapFactory.Options().apply { inMutable = true; inBitmap = pool[next] }
        val b = runCatching { BitmapFactory.decodeByteArray(bytes, 0, bytes.size, o) }.getOrNull() ?: BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
        pool[next] = b.takeIf { it.isMutable }; next = (next + 1) % pool.size
        b.asImageBitmap()
    }
}

/** The studio light, the road while driving, and the car. Sits behind the page; [inset] is the status bar's height. */
@Composable
fun StageView(stage: Stage, still: Boolean, inset: Dp) {
    val ctx = LocalContext.current
    val p = stage.page
    val tint by animateColorAsState(when { p == Page.HOME && stage.plugged -> if (stage.dc) Blue else Green; p == Page.CHARGE && stage.plugged && stage.dc -> Blue; else -> p.tint }, tween(900), label = "light")
    val glow by animateFloatAsState(if (p == Page.HOME && stage.plugged) .28f else p.glow, tween(900), label = "glow")
    Box(Modifier.fillMaxSize().clipToBounds()) {
        Canvas(Modifier.fillMaxSize()) {
            val c = Offset(size.width / 2, size.height * .34f); val r = size.height * .62f
            scale(size.width * 1.2f / r, 1f, c) { drawCircle(Brush.radialGradient(0f to tint.copy(alpha = glow), .72f to Color.Transparent, center = c, radius = r), r, c) }
        }
        if (p == Page.DRIVE) Road(stage, still)
        val frames = remember { Frames(ctx) }
        var img by remember { mutableStateOf(frames.load("turn00")) }
        if (still) img = remember(stage.frame) { frames.load(stage.frame) }
        else LaunchedEffect(stage) {
            snapshotFlow { stage.frame }.conflate().collect { f -> img = withContext(Dispatchers.Default) { frames.load(f) } }
        }
        Canvas(Modifier.fillMaxWidth().aspectRatio(W / H).graphicsLayer {
            val s = stage.scroll
            translationY = (inset + (stage.y - s * .55f - stage.gone * 40).dp).toPx()
            val k = (1 - minOf(s, 300f) / 1500) * (1 - stage.gone * .5f); scaleX = k; scaleY = k
            alpha = (1 - s / 260).coerceIn(0f, 1f) * (1 - stage.gone * 1.6f).coerceIn(0f, 1f)
        }) {
            // frames of the charging run are rendered green; a fast charge is blue
            val blue = stage.dc && (stage.frame.startsWith("c") || stage.frame.startsWith("plug"))
            drawImage(img, dstSize = IntSize(size.width.toInt(), size.height.toInt()), colorFilter = if (blue) toBlue else null, filterQuality = FilterQuality.Medium)
        }
    }
}

/** Lane marks running towards you at the car's real speed. */
@Composable
private fun Road(stage: Stage, still: Boolean) {
    var at by remember { mutableFloatStateOf(.3f) }
    val moving = !still && (stage.kmh ?: 0.0) > 1 && stage.scroll < 260
    if (moving) LaunchedEffect(stage) {
        var last = withFrameNanos { it }
        while (true) withFrameNanos { now -> at = (at + ((now - last) / 1e9f).coerceAtMost(.033f) * ((stage.kmh ?: 0.0) / 3.6 / 9).toFloat()) % 1f; last = now }
    }
    val show by animateFloatAsState(1f, label = "road")
    Canvas(Modifier.fillMaxSize().graphicsLayer { alpha = show * (1 - stage.scroll / 260).coerceIn(0f, 1f) }) { road(at) }
}

private fun DrawScope.road(at: Float) {
    val vx = size.width / 2; val vy = 40.dp.toPx(); val u = 520.dp.toPx() // horizon, and how fast things grow coming closer
    fun strip(x: Float, z0: Float, z1: Float, w: Float, a: Float) {
        fun px(o: Float, z: Float) = vx + (x + o) * u / z
        fun py(z: Float) = vy + u / z
        drawPath(Path().apply { moveTo(px(-w, z0), py(z0)); lineTo(px(w, z0), py(z0)); lineTo(px(w, z1), py(z1)); lineTo(px(-w, z1), py(z1)); close() }, Color(0xFFA9C4F2).copy(alpha = a))
    }
    for (side in listOf(-1f, 1f)) {
        for (i in 0..7) { val z = .9f + (i + 1 - at) * 1.1f; strip(side * .42f, z, z + .5f, .022f, (.75f - z * .075f).coerceIn(0f, .75f)) }
        strip(side * 1.05f, 1f, 12f, .012f, .22f)
    }
}

/** Where your finger turns the car. */
fun Modifier.turnsCar(stage: Stage?) = if (stage == null) this else pointerInput(stage) {
    val per = 6.5.dp.toPx(); val vt = VelocityTracker()
    detectHorizontalDragGestures(onDragStart = { vt.resetTracking(); stage.hold() }, onDragCancel = { stage.letGo(0f) },
        onDragEnd = { stage.letGo(vt.calculateVelocity().x / per) }) { ch, dx -> ch.consume(); vt.addPosition(ch.uptimeMillis, ch.position); stage.drag(dx / per) }
}

/** Tells the car how far this page has scrolled. */
@Composable
fun ScrollsCar(s: ScrollState) {
    val stage = LocalStage.current ?: return; val d = LocalDensity.current.density
    LaunchedEffect(stage, s) { snapshotFlow { s.value / d }.collect { stage.scroll = it } }
}
@Composable
fun ScrollsCar(s: LazyListState) {
    val stage = LocalStage.current ?: return; val d = LocalDensity.current.density
    LaunchedEffect(stage, s) { snapshotFlow { if (s.firstVisibleItemIndex > 0) 999f else s.firstVisibleItemScrollOffset / d }.collect { stage.scroll = it } }
}

/** While shown, the car is off stage and the page's own back button is hidden: for a page inside a page. */
@Composable
fun CoversStage() {
    val stage = LocalStage.current ?: return
    androidx.compose.runtime.DisposableEffect(stage) { stage.covered = true; onDispose { stage.covered = false } }
}
