package com.akki.konatrip

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.PathMeasure
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin

// The pictures every page is made of, and how they arrive: bars grow, lines draw and dots land when they scroll into view.

/** Animations are switched off on this phone (or this is a screenshot): everything is drawn in its final state. */
val LocalStill = staticCompositionLocalOf { false }
/** How far the section a picture sits in has arrived, 0..1. Read it while drawing, so nothing recomposes. */
val LocalGrow = staticCompositionLocalOf<State<Float>> { mutableFloatStateOf(1f) }
private val EASE = CubicBezierEasing(.2f, .8f, .2f, 1f)

/** Plays [content]'s entrance the first time it comes into view. */
@Composable
fun Grow(modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    val still = LocalStill.current
    val a = remember { Animatable(if (still) 1f else 0f) }; var seen by remember { mutableStateOf(still) }
    LaunchedEffect(seen) { if (seen) a.animateTo(1f, tween(900, 60, EASE)) }
    Box(modifier.onGloballyPositioned { if (!seen && it.boundsInWindow().height > 0) seen = true }
        .graphicsLayer { alpha = (a.value * 2.5f).coerceAtMost(1f); translationY = (1 - a.value) * 22.dp.toPx() }) {
        CompositionLocalProvider(LocalGrow provides a.asState(), content = content)
    }
}

/** Gives a little under the finger. */
fun Modifier.press(label: String? = null, role: Role? = Role.Button, onClick: () -> Unit) = composed {
    val src = remember { MutableInteractionSource() }; val down by src.collectIsPressedAsState()
    val s by animateFloatAsState(if (down) .97f else 1f, spring(.9f, 900f), label = "press")
    graphicsLayer { scaleX = s; scaleY = s }.clickable(src, null, onClickLabel = label, role = role, onClick = onClick)
}

/** A page with a picture on top: where you are, the one thing it has to say, [hero] over the stage, then sections that cover the car as you scroll. */
@Composable
fun HeroPage(page: Page, name: String, sub: String, title: String, say: String? = null, back: (() -> Unit)? = null, onName: (() -> Unit)? = null, top: @Composable () -> Unit = {}, hero: @Composable ColumnScope.() -> Unit, body: @Composable ColumnScope.() -> Unit) {
    val scroll = rememberScrollState(); val bars = WindowInsets.systemBars.asPaddingValues()
    if (back == null) ScrollsCar(scroll)
    BoxWithConstraints(Modifier.fillMaxSize().imePadding()) {
        Column(Modifier.fillMaxSize().verticalScroll(scroll).heightIn(min = maxHeight)) {
            Column((if (back != null) Modifier.background(pal.hero) else Modifier).fillMaxWidth().padding(top = bars.calculateTopPadding() + 8.dp)) {
                Row(Modifier.fillMaxWidth().height(56.dp).padding(start = if (back == null) 20.dp else 4.dp, end = if (back == null) 76.dp else 4.dp), verticalAlignment = Alignment.CenterVertically) {
                    if (back != null) Box(Modifier.size(48.dp).press("Back", onClick = back), Alignment.Center) { Ico(Icons24.BACK, label = "Back") }
                    Column(Modifier.weight(1f).then(if (onName != null) Modifier.press("Change car", onClick = onName) else Modifier)) {
                        Row(verticalAlignment = Alignment.CenterVertically) { Text(name, color = Ink, fontSize = 16.sp, lineHeight = 20.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis); if (onName != null) { Spacer(Modifier.width(4.dp)); Ico(Icons24.DOWN, Dim, 14.dp) } }
                        if (sub.isNotEmpty()) Text(sub, color = Soft, fontSize = 14.sp, lineHeight = 18.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                    top()
                }
                if (title.isNotEmpty()) Column(Modifier.padding(start = 20.dp, end = 20.dp, top = 12.dp)) {
                    Text(title, color = Ink, fontSize = 34.sp, lineHeight = 37.sp, letterSpacing = (-.8).sp, fontWeight = FontWeight.Bold)
                    if (say != null) Text(say, color = Ink, fontSize = 16.sp, lineHeight = 22.sp, modifier = Modifier.padding(top = 8.dp))
                }
                hero()
            }
            body()
            Spacer(Modifier.fillMaxWidth().weight(1f).background(Bg))
            Spacer(Modifier.fillMaxWidth().background(Bg).height(bars.calculateBottomPadding() + BAR + 32.dp))
        }
    }
}

/** One thing said and drawn. The [title] is the finding, [sub] what the picture shows. */
@Composable
fun Sec(title: String? = null, sub: String? = null, content: @Composable ColumnScope.() -> Unit) = Box(Modifier.fillMaxWidth().background(Bg).padding(start = 20.dp, end = 20.dp, top = 32.dp)) {
    Grow { Column(Modifier.fillMaxWidth()) {
        if (title != null) Text(title, color = Ink, fontSize = 21.sp, lineHeight = 26.sp, letterSpacing = (-.3).sp, fontWeight = FontWeight.Bold)
        if (sub != null) Text(sub, color = Dim, fontSize = 15.sp, lineHeight = 20.sp, modifier = Modifier.padding(top = 5.dp))
        if (title != null || sub != null) Spacer(Modifier.height(16.dp))
        content()
    } }
}

/** The page's own way on: filled for the main one, an outline for the rest. */
@Composable
fun Go(text: String, solid: Boolean = true, modifier: Modifier = Modifier, onClick: () -> Unit) = Box(
    modifier.fillMaxWidth().heightIn(min = 52.dp).press(onClick = onClick).clip(RoundedCornerShape(14.dp)).then(if (solid) Modifier.background(Ink) else Modifier.border(1.5.dp, pal.off, RoundedCornerShape(14.dp))).padding(horizontal = 16.dp, vertical = 14.dp), Alignment.Center) {
    Text(text, color = if (solid) Bg else Ink, fontSize = 16.sp, fontWeight = FontWeight.SemiBold, textAlign = TextAlign.Center)
}

// ---------- Drawing helpers ----------

@Composable fun pen(): TextMeasurer = rememberTextMeasurer(64)

/** [at] 0 = starts at [x], .5 centred, 1 ends there; [y] is the top of the line. Kept inside the picture. */
fun DrawScope.say(m: TextMeasurer, s: String, x: Float, y: Float, color: Color = Ink, size: Int = 13, weight: FontWeight = FontWeight.Medium, at: Float = 0f) {
    val l = m.measure(s, TextStyle(color = color, fontSize = size.sp, fontWeight = weight, fontFamily = Hanken), maxLines = 1, softWrap = false)
    drawText(l, topLeft = Offset((x - l.size.width * at).coerceIn(0f, maxOf(0f, this.size.width - l.size.width)), y))
}
private fun DrawScope.bar(c: Color, x: Float, y: Float, w: Float, h: Float, r: Dp = 6.dp) { if (w > 0 && h > 0) drawRoundRect(c, Offset(x, y), Size(w, h), CornerRadius(r.toPx().coerceAtMost(minOf(w, h) / 2))) }
private fun DrawScope.knob(c: Color, x: Float, y: Float, k: Float, r: Dp = 8.dp) { drawCircle(Bg, r.toPx() * k, Offset(x, y)); drawCircle(c, (r.toPx() - 3.dp.toPx()) * k + (if (k > 0) 1.5f else 0f), Offset(x, y)) }
/** [v] lands after the rest of the section has come in. */
private fun late(g: Float, from: Float = .55f) = ((g - from) / (1 - from)).coerceIn(0f, 1f)
private fun Modifier.says(s: String) = semantics { contentDescription = s }

// ---------- Pictures ----------

/** A name, its value, and how much of [frac] the bar fills. [mark] = a dashed line across, for a limit. */
@Composable
fun HBar(name: String, value: String, frac: Double, color: Color, mark: Double? = null, track: Boolean = true) {
    val g = LocalGrow.current
    Column(Modifier.fillMaxWidth().padding(bottom = 14.dp)) {
        Row { Text(name, color = Ink, fontSize = 15.sp, lineHeight = 20.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f)); Text(value, color = Ink, fontSize = 16.sp, lineHeight = 20.sp, fontWeight = FontWeight.Bold) }
        Canvas(Modifier.fillMaxWidth().padding(top = 7.dp).height(18.dp)) {
            if (track) bar(CardC, 0f, 0f, size.width, size.height, 9.dp)
            bar(color, 0f, 0f, size.width * frac.coerceIn(.02, 1.0).toFloat() * g.value, size.height, 9.dp)
            if (mark != null) (size.width * mark.toFloat()).let { x -> drawLine(Ink, Offset(x, -6.dp.toPx()), Offset(x, size.height + 6.dp.toPx()), 2.dp.toPx(), pathEffect = PathEffect.dashPathEffect(floatArrayOf(3.dp.toPx(), 4.dp.toPx()))) }
        }
    }
}

/** One column: its parts from the bottom up, what it says on top, and [ghost] = a dashed outline to compare with. */
class Col(val name: String, val parts: List<Pair<Double, Color>>, val top: String? = null, val topColor: Color? = null, val ghost: Double? = null, val onClick: (() -> Unit)? = null)

@Composable
fun Cols(cols: List<Col>, height: Dp = 120.dp, label: String = "", scale: Double? = null) {
    val g = LocalGrow.current; val m = pen()
    val most = scale ?: cols.maxOfOrNull { maxOf(it.parts.sumOf { p -> p.first }, it.ghost ?: 0.0) }?.takeIf { it > 0 } ?: 1.0
    Row(Modifier.fillMaxWidth().says(label), Arrangement.spacedBy(if (cols.size > 8) 5.dp else 8.dp)) {
        cols.forEachIndexed { i, c -> Column(Modifier.weight(1f).then(c.onClick?.let { Modifier.press(c.name, onClick = it) } ?: Modifier), horizontalAlignment = Alignment.CenterHorizontally) {
            Canvas(Modifier.fillMaxWidth().height(height)) {
                val head = 20.dp.toPx(); val full = size.height - head
                // one after the other, left to right
                val k = ((g.value * 1.35f) - i * .35f / cols.size).coerceIn(0f, 1f)
                var y = size.height; val sum = c.parts.sumOf { it.first }
                c.ghost?.takeIf { it > 0 }?.let { q -> val h = (full * q / most).toFloat(); drawRoundRect(Dim, Offset(0f, size.height - h), Size(size.width, h), CornerRadius(6.dp.toPx()), style = Stroke(1.3.dp.toPx(), pathEffect = PathEffect.dashPathEffect(floatArrayOf(4.dp.toPx(), 4.dp.toPx())))) }
                if (sum <= 0) bar(pal.off, size.width / 2 - 2.dp.toPx(), y - 4.dp.toPx(), 4.dp.toPx(), 4.dp.toPx())
                c.parts.filter { it.first > 0 }.forEachIndexed { j, (v, col) ->
                    val h = maxOf((full * v / most).toFloat() * k, 3.dp.toPx()); val gap = if (j > 0) 2.dp.toPx() else 0f
                    y -= h; bar(col, 0f, y, size.width, (h - gap).coerceAtLeast(2f))
                }
                c.top?.let { say(m, it, size.width / 2, (y - 19.dp.toPx()).coerceAtLeast(0f), (c.topColor ?: Ink).copy(alpha = late(k, .4f)), if (cols.size > 8) 12 else 14, FontWeight.SemiBold, .5f) }
            }
            Text(c.name, color = Dim, fontSize = if (cols.size > 8) 12.sp else 13.sp, maxLines = 1, softWrap = false, modifier = Modifier.padding(top = 6.dp))
        } }
    }
}

/** Where a reading sits between too little and too much, with the good part marked. */
@Composable
fun Zone(name: String, value: String, frac: Double, good: ClosedFloatingPointRange<Double>, ends: Triple<String, String, String>, ok: Boolean) {
    val g = LocalGrow.current; val m = pen()
    Column(Modifier.fillMaxWidth().padding(bottom = 16.dp)) {
        Row { Text(name, color = Ink, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f)); Text(value, color = (if (ok) Green else Amber).text, fontSize = 15.sp, fontWeight = FontWeight.Bold) }
        Canvas(Modifier.fillMaxWidth().padding(top = 8.dp).height(40.dp)) {
            val w = size.width; val y = 8.dp.toPx(); val h = 12.dp.toPx()
            bar(CardC, 0f, y - h / 2, w, h); bar(pal.good, w * good.start.toFloat(), y - h / 2, w * (good.endInclusive - good.start).toFloat(), h)
            knob(if (ok) Green else Amber, w * (frac.coerceIn(.02, .98).toFloat() * g.value), y, 1f)
            val t = 22.dp.toPx()
            say(m, ends.first, 0f, t, Dim); say(m, ends.second, w * ((good.start + good.endInclusive) / 2).toFloat(), t, Dim, at = .5f); say(m, ends.third, w, t, Dim, at = 1f)
        }
    }
}

/** Several temperatures on one scale from −10 to 60 °C. */
@Composable
fun Temps(points: List<Triple<String, Double, Color>>, good: ClosedFloatingPointRange<Double>) {
    val g = LocalGrow.current; val m = pen(); val p = points.sortedBy { it.second }
    Canvas(Modifier.fillMaxWidth().height(80.dp).says(p.joinToString { "${it.first} ${Units.deg(it.second)}" })) {
        fun x(c: Double) = (size.width * ((c + 10) / 70).coerceIn(.03, .97)).toFloat()
        val y = 38.dp.toPx(); val h = 14.dp.toPx()
        bar(CardC, 0f, y - h / 2, size.width, h); bar(pal.good, x(good.start), y - h / 2, x(good.endInclusive) - x(good.start), h)
        // names take turns above and below, each set nudged apart so they never print over one another
        for (row in 0..1) { var end = -99f
            p.forEachIndexed { i, (n, c, col) -> if (i % 2 == row) {
                val s = "$n ${Units.deg(c)}"; val w = m.measure(s, TextStyle(fontSize = 14.sp, fontWeight = FontWeight.SemiBold, fontFamily = Hanken)).size.width
                val a = (x(c) - w / 2).coerceIn(0f, size.width - w).coerceAtLeast(end + 12.dp.toPx()); end = a + w
                say(m, s, a, if (row == 0) 6.dp.toPx() else 54.dp.toPx(), col.text, 14, FontWeight.SemiBold)
            } } }
        p.forEach { (_, c, col) -> knob(col, x(c), y, late(g.value, .3f), 9.dp) }
    }
}

/** A half dial: light on the left, heavy on the right, a needle at [frac], the figure inside. [usual] gets a tick. */
@Composable
fun Dial(frac: Double, big: String, unit: String, left: String, right: String, bands: List<Triple<Double, Double, Color>>, usual: Double? = null) {
    val g = LocalGrow.current; val m = pen()
    Canvas(Modifier.fillMaxWidth().height(204.dp).says("$big $unit")) {
        val sw = 30.dp.toPx(); val r = 118.dp.toPx(); val c = Offset(size.width / 2, 158.dp.toPx()); val q = frac.coerceIn(.02, .98).toFloat() * g.value
        bands.forEach { (a, b, col) -> drawArc(col, (180 + a * 180 + .7).toFloat(), ((b - a) * 180 - 1.4).toFloat(), false, c - Offset(r, r), Size(2 * r, 2 * r), style = Stroke(sw)) }
        fun p(f: Float, rr: Float) = (Math.PI * (1 + f)).let { Offset(c.x + rr * cos(it).toFloat(), c.y + rr * sin(it).toFloat()) }
        drawLine(Bg, p(q, r - sw / 2 - 8.dp.toPx()), p(q, r + sw / 2 + 8.dp.toPx()), 10.dp.toPx(), StrokeCap.Round); drawLine(Ink, p(q, r - sw / 2 - 8.dp.toPx()), p(q, r + sw / 2 + 8.dp.toPx()), 5.dp.toPx(), StrokeCap.Round)
        usual?.let { u -> val a = p(u.toFloat(), r + sw / 2 + 4.dp.toPx()); drawLine(Dim, a, p(u.toFloat(), r + sw / 2 + 10.dp.toPx()), 2.dp.toPx()); say(m, "your usual", a.x, (a.y - 32.dp.toPx()).coerceAtLeast(0f), Dim, at = .5f) }
        say(m, big, c.x, c.y - 62.dp.toPx(), size = 42, weight = FontWeight.Bold, at = .5f); say(m, unit, c.x, c.y - 10.dp.toPx(), Dim, 14, at = .5f)
        say(m, left, c.x - r, c.y + 14.dp.toPx(), Green.text, 14, FontWeight.SemiBold, .5f); say(m, right, c.x + r, c.y + 14.dp.toPx(), Amber.text, 14, FontWeight.SemiBold, .5f)
    }
}

/** What adds range to the right of the line, what takes it to the left. */
@Composable
fun Diverge(rows: List<Triple<String, Double, String>>) {
    val g = LocalGrow.current; val m = pen(); val neg = -(rows.minOf { it.second }.coerceAtMost(0.0)); val pos = rows.maxOf { it.second }.coerceAtLeast(0.0); val span = (neg + pos).coerceAtLeast(1.0)
    Canvas(Modifier.fillMaxWidth().height((rows.size * 54).dp).says(rows.joinToString { "${it.first} ${it.third}" })) {
        val lab = 74.dp.toPx(); val w = size.width - 2 * lab; val zero = lab + (w * neg / span).toFloat()
        rows.forEachIndexed { i, (n, v, t) ->
            val y = i * 54.dp.toPx(); say(m, n, 0f, y, size = 15, weight = FontWeight.SemiBold)
            val len = (w * kotlin.math.abs(v) / span).toFloat() * g.value; val by = y + 25.dp.toPx(); val h = 18.dp.toPx(); val col = if (v < 0) Amber else Green
            if (v < 0) { bar(col, zero - len, by, len, h); say(m, t, zero - len - 8.dp.toPx(), by, col.text, 15, FontWeight.Bold, 1f) } else { bar(col, zero, by, len, h); say(m, t, zero + len + 8.dp.toPx(), by, col.text, 15, FontWeight.Bold) }
        }
        rows.indices.forEach { i -> val y = i * 54.dp.toPx() + 22.dp.toPx(); drawLine(Dim, Offset(zero, y), Offset(zero, y + 24.dp.toPx()), 1.5.dp.toPx()) }
    }
}

/** A line over [x] 0..1 that draws itself. [good] shades the healthy part; the last point is a knob with [last] beside it. */
@Composable
fun Trend(pts: List<Pair<Double, Double>>, lo: Double, hi: Double, color: Color, good: Pair<Double, Double>? = null, goodText: String? = null, last: String? = null, from: String, to: String, height: Dp = 130.dp, dots: Boolean = false, area: Color? = null) {
    val g = LocalGrow.current; val m = pen()
    Canvas(Modifier.fillMaxWidth().height(height + 26.dp).says(listOfNotNull(last, goodText).joinToString())) {
        val h = height.toPx(); val pad = 10.dp.toPx()
        fun y(v: Double) = (h - (v.coerceIn(lo, hi) - lo) / (hi - lo) * h).toFloat()
        fun x(f: Double) = pad + ((size.width - 2 * pad) * f).toFloat()
        good?.let { (a, b) -> bar(pal.good, 0f, y(b), size.width, y(a) - y(b), 8.dp)
            goodText?.let { say(m, it, 10.dp.toPx(), (if (y(a) - y(b) > 26.dp.toPx()) y(a) - 21.dp.toPx() else y(b) - 20.dp.toPx()).coerceAtLeast(0f), Green.text, weight = FontWeight.SemiBold) } }
        if (pts.isEmpty()) return@Canvas
        val path = Path(); pts.forEachIndexed { i, (a, b) -> if (i == 0) path.moveTo(x(a), y(b)) else path.lineTo(x(a), y(b)) }
        val out = Path(); val pm = PathMeasure().apply { setPath(path, false) }; pm.getSegment(0f, pm.length * g.value, out, true)
        if (area != null) drawPath(Path().apply { addPath(path); lineTo(x(pts.last().first), h); lineTo(x(pts.first().first), h); close() }, area.copy(alpha = area.alpha * g.value))
        drawPath(out, color, style = Stroke(3.5.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
        if (dots) pts.dropLast(1).forEachIndexed { i, (a, b) -> if (g.value > i.toFloat() / pts.size) drawCircle(color, 3.5.dp.toPx(), Offset(x(a), y(b))) }
        pts.last().let { (a, b) -> knob(color, x(a), y(b), late(g.value, .7f), 9.dp)
            last?.let { say(m, it, x(a) - 4.dp.toPx(), if (y(b) > 30.dp.toPx()) y(b) - 30.dp.toPx() else y(b) + 12.dp.toPx(), Ink.copy(alpha = late(g.value, .7f)), 15, FontWeight.Bold, 1f) } }
        say(m, from, 0f, h + 8.dp.toPx(), Dim); say(m, to, size.width, h + 8.dp.toPx(), Dim, at = 1f)
    }
}

/** One small block for each of the last things, oldest first, ten to a row. */
@Composable
fun Blocks(c: List<Color>, label: String) {
    val g = LocalGrow.current
    Canvas(Modifier.fillMaxWidth().height((((c.size + 9) / 10) * 26).dp).says(label)) {
        val w = size.width / 10
        c.forEachIndexed { i, col -> val k = (g.value * 1.6f - i * .6f / c.size).coerceIn(0f, 1f); val cx = i % 10 * w + w / 2; val cy = i / 10 * 26.dp.toPx() + 10.dp.toPx()
            val bw = (w - 5.dp.toPx()) * k; bar(col, cx - bw / 2, cy - 10.dp.toPx() * k, bw, 20.dp.toPx() * k) }
    }
}

/** Each tyre from where it began (open) to where it ended (full). */
@Composable
fun Spans(rows: List<Triple<String, Double, Double>>, value: (Double) -> String) {
    val g = LocalGrow.current; val m = pen(); val lo = rows.minOf { minOf(it.second, it.third) } - 2; val hi = rows.maxOf { maxOf(it.second, it.third) } + 2
    Canvas(Modifier.fillMaxWidth().height((rows.size * 36).dp).says(rows.joinToString { "${it.first} ${value(it.second)} to ${value(it.third)}" })) {
        val l = 104.dp.toPx(); val w = size.width - l - 64.dp.toPx(); fun x(v: Double) = l + (w * (v - lo) / (hi - lo)).toFloat()
        rows.forEachIndexed { i, (n, a, b) -> val y = i * 36.dp.toPx() + 14.dp.toPx(); val e = x(a) + (x(b) - x(a)) * g.value
            say(m, n, 0f, y - 10.dp.toPx(), size = 15, weight = FontWeight.SemiBold)
            drawLine(Green, Offset(x(a), y), Offset(e, y), 5.dp.toPx(), StrokeCap.Round); drawCircle(Bg, 6.dp.toPx(), Offset(x(a), y)); drawCircle(Green, 6.dp.toPx(), Offset(x(a), y), style = Stroke(2.5.dp.toPx())); drawCircle(Green, 6.5.dp.toPx(), Offset(e, y))
            say(m, value(b), maxOf(e, x(a)) + 14.dp.toPx(), y - 10.dp.toPx(), size = 15, weight = FontWeight.SemiBold) }
    }
}

/** Coloured squares with their names. */
@Composable
fun Key(vararg items: Pair<String, Color>) = Row(Modifier.padding(top = 12.dp), Arrangement.spacedBy(16.dp)) {
    items.forEach { (n, c) -> Row(verticalAlignment = Alignment.CenterVertically) { Box(Modifier.size(11.dp).clip(RoundedCornerShape(3.dp)).background(c)); Text(n, color = Ink, fontSize = 14.sp, modifier = Modifier.padding(start = 6.dp)) } }
}

/** Figures in two columns. */
@Composable
fun Pairs(items: List<Pair<String, String>>) = Column(verticalArrangement = Arrangement.spacedBy(18.dp)) {
    items.chunked(2).forEach { r -> Row { r.forEach { (v, n) -> Column(Modifier.weight(1f)) { Text(v, color = Ink, fontSize = 24.sp, lineHeight = 28.sp, fontWeight = FontWeight.Bold); Text(n, color = Dim, fontSize = 14.sp, modifier = Modifier.padding(top = 3.dp)) } }
        if (r.size == 1) Spacer(Modifier.weight(1f)) } }
}

/** One picture per tyre pressure: the needle in the green is right. */
@Composable
fun TyreDial(name: String, psi: Double, modifier: Modifier) {
    val g = LocalGrow.current; val m = pen(); val ok = psi.isNaN() || psi >= LOW_PSI
    Canvas(modifier.height(96.dp).says("$name ${Units.pf(psi.takeIf { !it.isNaN() })}")) {
        val r = 42.dp.toPx(); val c = Offset(size.width / 2, 54.dp.toPx()); val sw = 11.dp.toPx(); val box = Size(2 * r, 2 * r); val tl = c - Offset(r, r)
        drawArc(CardC, 180f, 180f, false, tl, box, style = Stroke(sw)); drawArc(Green, 180f + 180 * .32f, 180 * .36f, false, tl, box, style = Stroke(sw)) // 31 to 39 of 24 to 46 psi
        if (!psi.isNaN()) { val a = Math.PI * (1 + ((psi - 24) / 22).coerceIn(.02, .98) * g.value); fun p(q: Float) = Offset(c.x + q * cos(a).toFloat(), c.y + q * sin(a).toFloat())
            drawLine(if (ok) Ink else Amber, p(r - 10.dp.toPx()), p(r + 10.dp.toPx()), 5.dp.toPx(), StrokeCap.Round) }
        say(m, if (psi.isNaN()) "–" else Units.pf(psi), c.x, c.y - 24.dp.toPx(), (if (ok) Ink else Amber.text), 25, FontWeight.Bold, .5f); say(m, name, c.x, c.y + 12.dp.toPx(), Dim, at = .5f)
    }
}

/** Opens and closes with its content sliding out from under it. */
@Composable
fun Fold(open: Boolean, content: @Composable () -> Unit) = AnimatedVisibility(open, enter = androidx.compose.animation.expandVertically(spring(.9f, 380f)) + androidx.compose.animation.fadeIn(tween(260, 60)),
    exit = androidx.compose.animation.shrinkVertically(spring(1f, 480f)) + androidx.compose.animation.fadeOut(tween(120))) { content() }
