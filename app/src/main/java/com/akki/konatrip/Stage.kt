package com.akki.konatrip

import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.systemBars
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalConfiguration
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.provider.Settings
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.ScrollState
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
 * The app's screens: four [TABS], and the pages opened from them. [seq] is the camera move from Home's side view,
 * null = the car leaves. [stage] = the page opens with a picture on the lighter stage.
 */
enum class Page(val title: String, val seq: String? = null, val stage: Boolean = false) {
    HOME("Home", stage = true),
    /** What Home shows while you drive. */
    DRIVE("Driving", stage = true),
    TRIPS("Trips", stage = true),
    CHARGE("Charging", "charge", true),
    HEALTH("Health", "battery", true),
    CARE("Upkeep", stage = true),
    TYRES("Tyres", "tyres"),
    CARS("Your car"),
    SETUP("Settings"),
    DESIGNER("Dashboards");
    /** The colour panels pick up a little of. */
    val tint get() = when (this) { TRIPS, DRIVE -> Blue; HEALTH, CHARGE -> Green; TYRES, CARE -> Amber; else -> Soft }
}
val TABS = listOf(Page.HOME, Page.TRIPS, Page.CHARGE, Page.HEALTH)

/** The colour of the page; panels pick up a little of it. */
val LocalTint = compositionLocalOf { Soft }
val LocalStage = compositionLocalOf<Stage?> { null }

private const val W = 680f; private const val H = 697f
private val LENGTH = mapOf("charge" to 30, "battery" to 32, "tyres" to 36)
/** The turntable frame that shows the car from the side, out of 60 all the way round. */
private const val SIDE = 8f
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
    /** Something covers the page (a trip, a service visit): no car. */
    var covered by mutableStateOf(false)
    /** The app is opening: the car stands outside on the right, half turned, and drives in once this is off. */
    var waiting by mutableStateOf(false)
    private var right by mutableStateOf(false) // it comes from the right this time
    val side get() = if (right) 1f else -1f
    /** How far the page has scrolled, dp. The car goes with it, under the sections. */
    var scroll by mutableFloatStateOf(0f)

    var frame by mutableStateOf("turn00"); private set
    var y by mutableFloatStateOf(10f); private set // top of the picture, dp under the status bar
    var gone by mutableFloatStateOf(0f); private set // 0 on stage, 1 left
    /** The camera has finished its move to this page. */
    var arrived by mutableStateOf(false); private set
    /** Where each page keeps its place for the car, dp under the status bar: see [CarSlot]. */
    val slots = mutableStateMapOf<Page, Float>()

    private var turn = 0f; private var vt = 0f; private var held by mutableStateOf(false) // the turntable, in frames
    fun hold() { held = true; vt = 0f }
    fun drag(frames: Float) { turn += frames }
    /** Let go: it keeps the finger's speed, [v] frames a second, and comes back to its side view. */
    fun release(v: Float) { vt = v.coerceIn(-160f, 160f); held = false }

    private var seq = "charge"; private var pos = 0f; private var v = 0f; private var vy = 0f; private var loop = 0f

    private fun want() = if (covered) null else if (page == Page.CHARGE && !plugged) "battery" else page.seq
    private fun away() = covered || page == Page.DRIVE || page == Page.TRIPS || page == Page.CARE || page == Page.SETUP || page == Page.CARS || page == Page.DESIGNER
    private val outOfSight get() = scroll > 480
    fun inputs() = listOf(page, plugged, dc, covered, outOfSight, held, slots[page], waiting)

    /** Moves everything on by [dt] seconds; false once it has all come to rest. */
    fun step(dt: Float): Boolean {
        if (waiting) { right = true; gone = 1f; turn = -9f; vt = 0f; return false }
        val want = want()
        if (want != null && seq != want && pos < .5f) { seq = want; pos = 0f; v = 0f }
        val end = LENGTH.getValue(seq).toFloat()
        val rest0 = (if (page == Page.HOME && Cars.now.turns) SIDE else 0f).let { it + 60 * ((turn - it) / 60).roundToInt() } // the nearest way round
        if (still) turn = rest0
        if (!held) { val kt = if (want == null) 26f else 70f; vt += ((rest0 - turn) * kt - vt * 2 * sqrt(kt) * .95f) * dt; turn += vt * dt }
        val front = abs(turn - 60 * (turn / 60).roundToInt()) < 1.5f // the camera moves start from the front corner
        val goal = if (want == seq && front) end else 0f
        val top = slots[page] ?: 10f
        if (still) { pos = goal; y = top; gone = if (away()) 1f else 0f }
        val k = if (want == seq || want == null) 34f else 120f
        v += ((goal - pos) * k - v * 2 * sqrt(k) * .94f) * dt; pos = (pos + v * dt).coerceIn(0f, end)
        vy += ((top - y) * 60 - vy * 14.5f) * dt; y += vy * dt
        val g = if (away()) 1f else 0f
        gone += (g - gone) * minOf(1f, dt * 9)
        val running = LOOP[seq]?.takeIf { pos > end - .5f && want == seq && !still && !outOfSight }
        if (running != null) loop = (loop + dt * (if (seq == "battery") 15 else if (dc) 46 else 20)) % running.second
        val i = pos.roundToInt()
        frame = when {
            running != null -> running.first + two(loop.toInt())
            i > 0 -> seq + two(i)
            else -> (if (plugged) "plug" else "turn") + two(if (Cars.now.turns) Math.floorMod(turn.roundToInt(), 60) else 0)
        }
        arrived = want == seq && pos > end - 1
        val rest = abs(goal - pos) < .05f && abs(v) < .05f && abs(top - y) < .1f && abs(vy) < .1f && abs(g - gone) < .004f && abs(rest0 - turn) < .05f && abs(vt) < .1f
        if (rest) { pos = goal; v = 0f; y = top; vy = 0f; gone = g; turn = rest0; vt = 0f; right = false }
        return held || !rest || running != null
    }

    /** With animations off nothing runs, so a page that has just been laid out puts the car in place itself. */
    fun settle() { if (still) step(0f) }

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
    fun load(name: String): ImageBitmap = try { read(name) } catch (_: java.io.FileNotFoundException) { ImageBitmap(1, 1) } // no pictures of this car yet: an empty stage
    private fun read(name: String): ImageBitmap = ctx.assets.open("${Cars.now.stage}/$name.webp").use { s ->
        val bytes = s.readBytes()
        val o = BitmapFactory.Options().apply { inMutable = true; inBitmap = pool[next] }
        val b = runCatching { BitmapFactory.decodeByteArray(bytes, 0, bytes.size, o) }.getOrNull() ?: BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
        val car = Coat.on(ctx.assets, Cars.now.stage, name, b); pool[next] = car.takeIf { it.isMutable }; next = (next + 1) % pool.size
        car.asImageBitmap()
    }
}

/** The stage and the car on it. Sits behind the page; [inset] is the status bar's height. */
@Composable
fun StageView(stage: Stage, still: Boolean, inset: Dp) {
    val ctx = LocalContext.current
    val floor by animateColorAsState(if (stage.page.stage && !stage.covered) pal.hero else Bg, tween(420), label = "stage")
    Box(Modifier.fillMaxSize().clipToBounds().drawBehind { drawRect(floor) }) {
        val frames = remember { Frames(ctx) }; val coat = Coat.of()
        var img by remember { mutableStateOf(frames.load(stage.frame)) }
        if (still) img = remember(stage.frame, coat) { frames.load(stage.frame) }
        else LaunchedEffect(stage, coat) {
            snapshotFlow { stage.frame }.conflate().collect { f -> img = withContext(Dispatchers.Default) { frames.load(f) } }
        }
        Canvas(Modifier.fillMaxWidth().aspectRatio(W / H).graphicsLayer {
            translationY = (inset + (stage.y - stage.scroll).dp).toPx(); translationX = stage.side * stage.gone * size.width * 1.06f
            alpha = (1.25f - stage.gone).coerceIn(0f, 1f)
        }) {
            // frames of the charging run are rendered green; a fast charge is blue
            val tyres = stage.frame.startsWith("tyres")
            val blue = stage.dc && (stage.frame.startsWith("c") || stage.frame.startsWith("plug"))
            drawImage(img, dstSize = IntSize(size.width.toInt(), size.height.toInt()), colorFilter = if (blue) toBlue else if (tyres) plain else null, filterQuality = FilterQuality.Medium)
            // from above it is rendered with its light filling the picture: let that fade into the page
            if (tyres) drawRect(androidx.compose.ui.graphics.Brush.verticalGradient(.84f to Color.Transparent, 1f to floor))
        }
    }
}

/** Takes the warm studio light off the car seen from above. */
private val plain = androidx.compose.ui.graphics.ColorFilter.colorMatrix(androidx.compose.ui.graphics.ColorMatrix().apply { setToSaturation(.15f) })

/** Room for the car in a page's hero: the camera brings it here, whatever stands above. [over] draws on top of it once it has arrived. */
@Composable
fun CarSlot(page: Page, height: Dp, over: @Composable BoxScope.() -> Unit = {}) {
    val stage = LocalStage.current; val d = LocalDensity.current; val top = WindowInsets.systemBars.asPaddingValues().calculateTopPadding()
    val wide = LocalConfiguration.current.screenWidthDp; val perFrame = with(d) { 5.dp.toPx() } // one turntable frame for every 5 dp of finger
    Box(Modifier.fillMaxWidth().height(height)
        .onGloballyPositioned { c -> if (stage != null && stage.page == page) { val y = c.positionInRoot().y / d.density + stage.scroll - top.value - wide * (H / W) * .25f
            if (abs((stage.slots[page] ?: -999f) - y) > .5f) { stage.slots[page] = y; stage.settle() } } }
        .then(if (stage != null && page == Page.HOME && Cars.now.turns) Modifier.pointerInput(stage) {
            val speed = VelocityTracker()
            detectHorizontalDragGestures({ stage.hold(); speed.resetTracking() }, { stage.release(speed.calculateVelocity().x / perFrame) }, { stage.release(0f) }) { ch, dx ->
                speed.addPosition(ch.uptimeMillis, ch.position); stage.drag(dx / perFrame); ch.consume() }
        } else Modifier)) { if (stage?.arrived == true) over() }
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
