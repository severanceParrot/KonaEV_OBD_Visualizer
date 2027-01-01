package com.akki.konatrip

import android.app.Activity
import android.view.View
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Matrix
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.util.lerp
import java.time.Duration
import java.time.Instant
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos

val LocalOpening = compositionLocalOf<Opening?> { null }

/** The mark is fully lit after this long; then it comes apart into Home. Both in ms. */
private const val LIT = 900f
private const val PART = 1050f

/**
 * The app opening. Android shows its own opening screen first, with the mark lighting up (drawable/mark_opening.xml). Once
 * Home is laid out behind it this carries on from the same moment: the road rushes past, the three cells tip over into
 * Home's battery, and the car drives in. A tap skips it. Not played when Android shows no mark, as from a notification.
 */
class Opening {
    var playing by mutableStateOf(false); private set
    /** Time since the mark began to light, ms. */
    var t by mutableFloatStateOf(0f)
    /** The charged part of Home's battery, in the window. Null when there is none to land in. */
    var battery: Rect? = null
    var centre = Offset.Zero; private set
    /** Width of the 108-unit icon canvas, px. */
    var canvas = 0f; private set

    /** Share of the span from [a] to [b] ms into the second part, 0 to 1. */
    fun part(a: Float, b: Float) = ((t - LIT - a) / (b - a)).coerceIn(0f, 1f)
    val parting get() = t >= LIT
    val landed get() = !playing || t >= LIT + 800

    fun start(centre: Offset, canvas: Float, since: Float) { this.centre = centre; this.canvas = canvas; t = since.coerceIn(0f, LIT); playing = true }
    fun end() { playing = false }

    suspend fun run() {
        val from = t; val first = withFrameNanos { it }
        while (playing && t < LIT + PART) withFrameNanos { t = from + (it - first) / 1e6f }
        end()
    }

    companion object {
        /** Takes over from Android's opening screen once the app has drawn its first frame. */
        fun of(a: Activity) = Opening().also { o ->
            a.splashScreen.setOnExitAnimationListener { s ->
                val icon = s.iconView
                if (icon == null || icon.width == 0) return@setOnExitAnimationListener s.remove()
                val at = IntArray(2).also(icon::getLocationInWindow)
                // the icon canvas is 288 dp; the view is that, or only the 192 dp that show of it
                val full = 288 * a.resources.displayMetrics.density
                val canvas = listOf(icon.width.toFloat(), icon.width * 1.5f).minBy { abs(it - full) }
                val since = s.iconAnimationStart?.let { Duration.between(it, Instant.now()).toMillis().toFloat() } ?: LIT
                o.start(Offset(at[0] + icon.width / 2f, at[1] + icon.height / 2f), canvas, since)
                (s as View).postOnAnimation { s.postOnAnimation { s.remove() } } // ours is drawn underneath by then
            }
        }
    }
}

private fun inOut(x: Float) = if (x < .5f) 4 * x * x * x else 1 - (2 - 2 * x).let { it * it * it } / 2
private fun out(x: Float) = 1 - (1 - x).let { it * it * it }

// The mark's battery on the icon canvas: three cells, 14.2 tall, leaning .36 sideways for each unit down
private const val CX = 44.6f; private const val CY = 54f; private const val LONG = 14.2f; private const val WIDE = 12.6f; private const val STEP = 15.4f; private const val LEAN = .36f

@Composable
fun OpeningView(o: Opening) {
    if (!o.playing) return
    LaunchedEffect(o) { o.run() }
    val ctx = LocalContext.current; val road = stringResource(R.string.mark_road)
    val lanes = listOf(R.string.mark_lane_1, R.string.mark_lane_2, R.string.mark_lane_3).map { stringResource(it) }
    val paths = remember { (listOf(road) + lanes).map { PathParser().parsePathString(it).toPath() } }
    val cells = remember(pal) { listOf(R.color.mark_cell_1, R.color.mark_cell_2, R.color.mark_cell_3).map { Color(ctx.getColor(it)) } }
    val off = Color(ctx.getColor(R.color.mark_off)); val green = Green; val ink = Ink; val hero = pal.hero
    Canvas(Modifier.fillMaxSize().pointerInput(o) { detectTapGestures { o.end() } }) {
        val s = o.canvas / 108; val px = density
        drawRect(hero, alpha = 1 - o.part(150f, 450f))
        cells(o, s, cells, off, green)
        // the road, lit from the near end; then it rushes past on the right
        val go = inOut(o.part(0f, 600f)); val lit = (1 - cos(PI.toFloat() * ((o.t - 60) / 750).coerceIn(0f, 1f))) / 2; val seen = 1 - o.part(80f, 480f)
        if (seen > 0) withTransform({
            translate(o.centre.x + 60 * px * go, o.centre.y + 150 * px * go); scale(s * (1 + 2.6f * go), s * (1 + 2.6f * go), Offset.Zero); translate(-54f, -54f)
        }) {
            if (go == 0f) drawPath(paths[0], hero, style = Stroke(2.6f)) // the gap to the lowest cell
            if (lit < 1) drawPath(paths[0], off)
            clipRect(0f, lerp(76.5f, 31.5f, lit), 108f, 108f) {
                drawPath(paths[0], ink, seen)
                for (i in 1..3) drawPath(paths[i], hero, seen, Stroke(2.5f - .4f * i, cap = StrokeCap.Round))
            }
        }
    }
}

/** The three cells, from the mark into thirds of Home's charged battery, where they fade into the real one. */
private fun DrawScope.cells(o: Opening, s: Float, colours: List<Color>, off: Color, green: Color) {
    val to = o.battery; val go = inOut(o.part(0f, 800f))
    val seen = if (to == null) 1 - o.part(80f, 480f) else 1 - o.part(800f, PART)
    val from = Offset(o.centre.x + (CX - 54) * s, o.centre.y + (CY - 54) * s); val end = to?.center ?: Offset(from.x - 60 * density, from.y + 150 * density)
    val gap = 2.dp(density)
    withTransform({
        translate(lerp(from.x, end.x, go), lerp(from.y, end.y, go)); rotate(90 * go, Offset.Zero)
        transform(Matrix().apply { values[Matrix.SkewX] = LEAN * (1 - go) })
    }) {
        for (i in 0..2) { // the lowest first: lying down, it is the one on the left
            val pitch = lerp(STEP * s, to?.let { it.width / 3 } ?: (STEP * s), go); val long = lerp(LONG * s, to?.let { it.width / 3 - gap } ?: (LONG * s), go); val wide = lerp(WIDE * s, to?.height ?: (WIDE * s), go)
            val y = pitch * (1 - i) + long / 2; val r = CornerRadius(minOf(lerp(3 * s, 8.dp(density), go), long / 2))
            val full = out(((o.t - i * 190) / 320).coerceIn(0f, 1f)); val at = Offset(-wide / 2, y - long)
            if (full < 1) drawRoundRect(off, at, Size(wide, long), r)
            clipRect(-wide, y - long * full, wide, y + 1) { drawRoundRect(lerp(colours[i], green, go), at, Size(wide, long), r, alpha = seen) }
        }
    }
}

private fun Int.dp(density: Float) = this * density
