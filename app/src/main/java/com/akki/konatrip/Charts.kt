package com.akki.konatrip

import android.graphics.Paint
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.log10
import kotlin.math.pow
import kotlin.math.roundToInt

/** One series on a [TripChart]. Values are evenly spaced along the x axis; NaN = gap. */
class Series(val v: List<Double>, val color: Color, val name: String = "", val dashed: Boolean = false)

/** Round tick values covering lo..hi, about [n] steps (1-2-5 steps). */
fun ticks(lo: Double, hi: Double, n: Int = 4): List<Double> {
    val span = (hi - lo).takeIf { it > 1e-9 } ?: 1.0
    val raw = span / n; val mag = 10.0.pow(floor(log10(raw)))
    val step = listOf(1.0, 2.0, 2.5, 5.0, 10.0).first { it * mag >= raw } * mag
    val a = floor(lo / step) * step; val b = ceil(hi / step) * step
    return generateSequence(a) { it + step }.takeWhile { it <= b + step / 2 }.toList()
}

private fun lbl(v: Double, step: Double) = if (step >= 1 || abs(v) >= 100) v.roundToInt().toString() else if (step >= 0.1) "%.1f".format(v) else "%.2f".format(v)

/**
 * Trip graph: y axis with units and gridlines, x axis in km (or min), optional min–max [band],
 * dashed [ref] line (e.g. average), and a scrub cursor. Touch or drag sets the replay position via [onScrub] (0..1 of x).
 */
@Composable
fun TripChart(
    series: List<Series>, unit: String, xMax: Double, xUnit: String, cursor: Float?, onScrub: (Float) -> Unit,
    digits: Int = 0, band: Pair<List<Double>, List<Double>>? = null, ref: Pair<Double, String>? = null,
    yFloor: Double? = null, height: Dp = 170.dp,
) {
    val all = (series.flatMap { it.v } + (band?.first.orEmpty()) + (band?.second.orEmpty())).filter { !it.isNaN() }
    if (all.size < 2) { Note("No data recorded for this"); return }
    val yt = remember(series, band) {
        var lo = all.min(); var hi = all.max()
        if (hi - lo < 1e-6) { lo -= 1; hi += 1 }
        val pad = (hi - lo) * .08; ticks(yFloor?.let { maxOf(it, lo - pad) } ?: (lo - pad), hi + pad)
    }
    val xt = remember(xMax) { ticks(0.0, xMax, 4).filter { it <= xMax + 1e-9 } }
    val lo = yt.first(); val hi = yt.last(); val step = yt[1] - yt[0]

    // Value readout: at the cursor while scrubbing, otherwise the legend
    Row(verticalAlignment = Alignment.CenterVertically) {
        series.forEachIndexed { k, s ->
            val at = cursor?.let { s.v.getOrNull(((s.v.size - 1) * it).roundToInt()) }
            if (k > 0) Spacer(Modifier.width(14.dp))
            Text("● ", color = s.color, fontSize = 11.sp)
            if (at != null) Text("${f(at, digits)} $unit", color = Ink, fontSize = 15.sp, fontWeight = FontWeight.Medium)
            if (s.name.isNotEmpty()) Text(if (at != null) "  ${s.name}" else s.name, color = Dim, fontSize = 13.sp)
        }
        if (band != null && cursor == null) { Spacer(Modifier.width(14.dp)); Text("▮ ", color = Soft.copy(alpha = .4f), fontSize = 11.sp); Text("min–max", color = Dim, fontSize = 13.sp) }
        Spacer(Modifier.weight(1f))
        Text(unit, color = Dim, fontSize = 12.sp)
    }

    val labelPaint = remember { Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Dim.toArgb() } }
    Canvas(
        Modifier.fillMaxWidth().height(height)
            .pointerInput(xMax) { detectTapGestures { onScrub(((it.x - 44.dp.toPx()) / (size.width - 44.dp.toPx())).coerceIn(0f, 1f)) } }
            .pointerInput(xMax) { detectHorizontalDragGestures { ch, _ -> onScrub(((ch.position.x - 44.dp.toPx()) / (size.width - 44.dp.toPx())).coerceIn(0f, 1f)) } },
    ) {
        labelPaint.textSize = 11.sp.toPx()
        val left = 44.dp.toPx(); val bottom = size.height - 22.dp.toPx(); val w = size.width - left
        fun y(v: Double) = (bottom - (v - lo) / (hi - lo) * bottom).toFloat()
        fun x(frac: Float) = left + w * frac
        val dash = PathEffect.dashPathEffect(floatArrayOf(6f, 8f))
        // y grid + labels
        yt.forEach { v ->
            drawLine(Edge, Offset(left, y(v)), Offset(size.width, y(v)), 1.5f, pathEffect = dash)
            drawContext.canvas.nativeCanvas.drawText(lbl(v, step), 0f, y(v) + 4.dp.toPx(), labelPaint)
        }
        // x axis + labels
        drawLine(Edge, Offset(left, bottom), Offset(size.width, bottom), 2f)
        xt.forEach { v ->
            val px = x((v / xMax).toFloat())
            drawLine(Edge, Offset(px, bottom), Offset(px, bottom + 4.dp.toPx()), 2f)
            val s = lbl(v, if (xt.size > 1) xt[1] - xt[0] else 1.0) + if (v == xt.last()) " $xUnit" else ""
            val tw = labelPaint.measureText(s)
            drawContext.canvas.nativeCanvas.drawText(s, (px - tw / 2).coerceIn(left, size.width - tw), size.height - 4.dp.toPx(), labelPaint)
        }
        if (lo < 0 && hi > 0) drawLine(Dim, Offset(left, y(0.0)), Offset(size.width, y(0.0)), 1.5f)
        // min–max band
        band?.let { (a, b) ->
            val n = minOf(a.size, b.size); if (n < 2) return@let
            // one shape per unbroken stretch, so a gap in the readings stays a gap
            val ok = (0 until n).filter { !a[it].isNaN() && !b[it].isNaN() }
            val runs = mutableListOf<MutableList<Int>>()
            ok.forEach { i -> if (runs.isEmpty() || runs.last().last() != i - 1) runs += mutableListOf(i) else runs.last() += i }
            runs.forEach { run ->
                val p = Path()
                run.forEachIndexed { k, i -> val px = x(i.toFloat() / (n - 1)); if (k == 0) p.moveTo(px, y(b[i])) else p.lineTo(px, y(b[i])) }
                run.reversed().forEach { i -> p.lineTo(x(i.toFloat() / (n - 1)), y(a[i])) }
                p.close(); drawPath(p, Soft.copy(alpha = .22f))
            }
        }
        // series
        series.forEachIndexed { k, s ->
            val p = Path(); var pen = false
            s.v.forEachIndexed { i, v ->
                if (v.isNaN()) { pen = false; return@forEachIndexed }
                val px = x(i.toFloat() / (s.v.size - 1)); if (pen) p.lineTo(px, y(v)) else p.moveTo(px, y(v)); pen = true
            }
            if (k == 0 && series.size == 1 && band == null && s.v.none { it.isNaN() }) { // a fill can't follow a gap
                val fill = Path().apply { addPath(p); lineTo(size.width, bottom); lineTo(left, bottom); close() }
                drawPath(fill, Brush.verticalGradient(listOf(s.color.copy(alpha = .18f), Color.Transparent), 0f, bottom))
            }
            drawPath(p, s.color, style = Stroke(2.dp.toPx(), join = StrokeJoin.Round, pathEffect = if (s.dashed) dash else null))
        }
        // reference line (e.g. average)
        ref?.let { (v, name) ->
            if (v.isNaN()) return@let
            drawLine(Ink.copy(alpha = .6f), Offset(left, y(v)), Offset(size.width, y(v)), 1.5f, pathEffect = PathEffect.dashPathEffect(floatArrayOf(12f, 8f)))
            val tw = labelPaint.measureText(name)
            drawContext.canvas.nativeCanvas.drawText(name, size.width - tw, y(v) - 4.dp.toPx(), labelPaint)
        }
        // cursor
        if (cursor != null) {
            drawLine(Ink.copy(alpha = .7f), Offset(x(cursor), 0f), Offset(x(cursor), bottom), 2f)
            series.forEach { s -> s.v.getOrNull(((s.v.size - 1) * cursor).roundToInt())?.takeIf { !it.isNaN() }?.let { drawCircle(s.color, 5.dp.toPx(), Offset(x(cursor), y(it))) } }
        }
    }
}

/** The shape of a reading over a trip, without axes: gaps stay gaps, and a reading that never moved is a flat line. */
@Composable
fun Spark(v: List<Double>, color: Color, modifier: Modifier) = Canvas(modifier) {
    val ok = v.filter { !it.isNaN() }; if (ok.size < 2) return@Canvas
    val lo = ok.min(); val d = ok.max() - lo; val pad = 2.dp.toPx(); val h = size.height - 2 * pad
    val p = Path(); var pen = false
    v.forEachIndexed { i, a ->
        if (a.isNaN()) { pen = false; return@forEachIndexed }
        val x = size.width * i / (v.size - 1); val y = pad + if (d < 1e-6) h / 2 else (h * (1 - (a - lo) / d)).toFloat()
        if (pen) p.lineTo(x, y) else p.moveTo(x, y); pen = true
    }
    if (ok.size == v.size) drawPath(Path().apply { addPath(p); lineTo(size.width, size.height); lineTo(0f, size.height); close() }, Brush.verticalGradient(listOf(color.copy(alpha = .28f), Color.Transparent)))
    drawPath(p, color, style = Stroke(2.dp.toPx(), join = StrokeJoin.Round, cap = StrokeCap.Round))
}

/** A row of small labelled numbers under a chart, e.g. Min / Avg / Max. */
@Composable
fun StatLine(vararg items: Pair<String, String>) = Row(Modifier.fillMaxWidth()) {
    items.forEach { (k, v) -> Column(Modifier.weight(1f)) { Text(k, color = Dim, fontSize = 11.sp); Text(v, color = Ink, fontSize = 15.sp) } }
}

/** Energy bars with axes: kWh/100km per stretch, regen below zero, dashed trip average. */
@Composable
fun EnergyBars(bars: List<Double>, avg: Double, xMax: Double, cursor: Float?, onScrub: (Float) -> Unit) {
    val ok = bars.filter { !it.isNaN() }
    if (ok.isEmpty()) { Note("No data recorded for this"); return }
    val yt = remember(bars) { ticks(minOf(0.0, ok.min()), maxOf(ok.max(), avg.takeIf { !it.isNaN() } ?: 0.0) * 1.05) }
    val xt = remember(xMax) { ticks(0.0, xMax, 4).filter { it <= xMax + 1e-9 } }
    val lo = yt.first(); val hi = yt.last()
    val labelPaint = remember { Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Dim.toArgb() } }
    Canvas(
        Modifier.fillMaxWidth().height(170.dp)
            .pointerInput(xMax) { detectTapGestures { onScrub(((it.x - 44.dp.toPx()) / (size.width - 44.dp.toPx())).coerceIn(0f, 1f)) } }
            .pointerInput(xMax) { detectHorizontalDragGestures { ch, _ -> onScrub(((ch.position.x - 44.dp.toPx()) / (size.width - 44.dp.toPx())).coerceIn(0f, 1f)) } },
    ) {
        labelPaint.textSize = 11.sp.toPx()
        val left = 44.dp.toPx(); val bottom = size.height - 22.dp.toPx(); val w = size.width - left
        fun y(v: Double) = (bottom - (v - lo) / (hi - lo) * bottom).toFloat()
        yt.forEach { v ->
            drawLine(Edge, Offset(left, y(v)), Offset(size.width, y(v)), 1.5f, pathEffect = PathEffect.dashPathEffect(floatArrayOf(6f, 8f)))
            drawContext.canvas.nativeCanvas.drawText(lbl(v, yt[1] - yt[0]), 0f, y(v) + 4.dp.toPx(), labelPaint)
        }
        val bw = w / bars.size
        bars.forEachIndexed { k, v ->
            if (v.isNaN()) return@forEachIndexed
            val y0 = y(0.0); val y1 = y(v)
            drawRoundRect(if (v < 0) Green else consColor(v), Offset(left + k * bw + bw * .14f, minOf(y0, y1)), Size(bw * .72f, abs(y1 - y0).coerceAtLeast(2f)), CornerRadius(3f))
        }
        drawLine(Dim, Offset(left, y(0.0)), Offset(size.width, y(0.0)), 1.5f)
        if (!avg.isNaN()) {
            drawLine(Ink.copy(alpha = .6f), Offset(left, y(avg)), Offset(size.width, y(avg)), 1.5f, pathEffect = PathEffect.dashPathEffect(floatArrayOf(12f, 8f)))
            val s = "trip avg ${f(avg)}"; drawContext.canvas.nativeCanvas.drawText(s, size.width - labelPaint.measureText(s), y(avg) - 4.dp.toPx(), labelPaint)
        }
        xt.forEach { v ->
            val px = left + w * (v / xMax).toFloat()
            val s = lbl(v, if (xt.size > 1) xt[1] - xt[0] else 1.0) + if (v == xt.last()) " ${Units.dU}" else ""
            val tw = labelPaint.measureText(s)
            drawContext.canvas.nativeCanvas.drawText(s, (px - tw / 2).coerceIn(left, size.width - tw), size.height - 4.dp.toPx(), labelPaint)
        }
        if (cursor != null) drawLine(Ink.copy(alpha = .7f), Offset(left + w * cursor, 0f), Offset(left + w * cursor, bottom), 2f)
    }
}


/**
 * Charge curve: charging power (kW, left axis) against battery % (x), with battery temperature overlaid on its own
 * right axis (°C, min–max band and the warmest module dashed). Where the power steps up or down, the point is labelled
 * with its kW and %. % with no readings (phone away) is left as a break.
 */
@Composable
fun ChargeCurve(soc: List<Double>, kw: List<Double>, tMin: List<Double>, tMax: List<Double>, tint: Color, height: Dp = 360.dp) {
    // average into ½ % slots
    val pts = soc.indices.filter { !soc[it].isNaN() && !kw[it].isNaN() }
    if (pts.size < 2) { Note("Not enough readings to draw the curve yet"); return }
    val x0 = floor(pts.minOf { soc[it] } / 5) * 5; val x1 = ceil(pts.maxOf { soc[it] } / 5) * 5
    val n = ((x1 - x0) * 2).toInt().coerceAtLeast(2)
    fun slots(v: List<Double>): List<Double> {
        val sum = DoubleArray(n + 1); val cnt = IntArray(n + 1)
        soc.indices.forEach { i -> val x = soc[i]; val y = v[i]; if (x.isNaN() || y.isNaN()) return@forEach
            val k = ((x - x0) * 2).roundToInt().coerceIn(0, n); sum[k] += y; cnt[k]++ }
        return List(n + 1) { if (cnt[it] > 0) sum[it] / cnt[it] else Double.NaN }
    }
    val p = remember(soc, kw) { slots(kw) }; val lo = remember(soc, tMin) { slots(tMin) }; val hi = remember(soc, tMax) { slots(tMax) }
    val hasT = hi.any { !it.isNaN() }
    val kt = ticks(0.0, (p.filter { !it.isNaN() }.maxOrNull() ?: 1.0) * 1.15, 4)
    val tv = (lo + hi).filter { !it.isNaN() }
    val tt = if (tv.isEmpty()) emptyList() else ticks(floor(tv.min() / 5) * 5 - 5, ceil(tv.max() / 5) * 5 + 5, 4)
    val xt = ticks(x0, x1, 6).filter { it in x0..x1 }

    // steps worth labelling: the first point, then each new level that differs by > 10 % (and 2 kW) and holds 2 slots
    val labels = remember(p) {
        val out = mutableListOf<Int>(); var level = Double.NaN
        for (k in p.indices) {
            val v = p[k]; if (v.isNaN()) continue
            if (level.isNaN()) { out += k; level = v; continue }
            val next = p.getOrNull(k + 1) ?: v
            if (abs(v - level) > maxOf(2.0, level * 0.1) && abs(next - v) < maxOf(2.0, v * 0.1)) {
                if (out.isEmpty() || k - out.last() >= 10) out += k // at least 5 % apart
                level = v
            }
        }
        p.indices.lastOrNull { !p[it].isNaN() }?.let { if (it - (out.lastOrNull() ?: -99) >= 16) out += it }
        out
    }

    Row(verticalAlignment = Alignment.CenterVertically) {
        Text("● ", color = tint, fontSize = 11.sp); Text("Power", color = Dim, fontSize = 13.sp)
        if (hasT) { Spacer(Modifier.width(14.dp)); Text("╍ ", color = Soft, fontSize = 11.sp); Text("Battery temp", color = Dim, fontSize = 13.sp) }
        Spacer(Modifier.weight(1f))
        Text("kW" + if (hasT) "  ·  °C" else "", color = Dim, fontSize = 12.sp)
    }
    val paint = remember { Paint(Paint.ANTI_ALIAS_FLAG) }
    Canvas(Modifier.fillMaxWidth().height(height)) {
        paint.textSize = 11.sp.toPx()
        val left = 40.dp.toPx(); val right = size.width - if (hasT) 40.dp.toPx() else 8.dp.toPx()
        val top = 30.dp.toPx(); val bottom = size.height - 44.dp.toPx()
        fun x(s: Double) = (left + (s - x0) / (x1 - x0) * (right - left)).toFloat()
        fun yk(v: Double) = (bottom - v / kt.last() * (bottom - top)).toFloat()
        fun yt(v: Double) = (bottom - (v - tt.first()) / (tt.last() - tt.first()) * (bottom - top)).toFloat()
        fun sx(k: Int) = x(x0 + k / 2.0)
        val dash = PathEffect.dashPathEffect(floatArrayOf(6f, 8f))
        paint.color = Dim.toArgb()
        kt.forEach { v ->
            drawLine(Edge, Offset(left, yk(v)), Offset(right, yk(v)), 1.5f, pathEffect = dash)
            paint.textAlign = Paint.Align.RIGHT; drawContext.canvas.nativeCanvas.drawText(v.roundToInt().toString(), left - 6.dp.toPx(), yk(v) + 4.dp.toPx(), paint)
        }
        if (hasT) tt.forEach { v ->
            paint.textAlign = Paint.Align.LEFT; drawContext.canvas.nativeCanvas.drawText("${v.roundToInt()}°", right + 6.dp.toPx(), yt(v) + 4.dp.toPx(), paint)
        }
        drawLine(Edge, Offset(left, bottom), Offset(right, bottom), 2f)
        paint.textAlign = Paint.Align.CENTER
        xt.forEach { v ->
            drawLine(Edge, Offset(x(v), bottom), Offset(x(v), bottom + 4.dp.toPx()), 2f)
            drawContext.canvas.nativeCanvas.drawText("${v.roundToInt()}", x(v), bottom + 20.dp.toPx(), paint)
        }
        drawContext.canvas.nativeCanvas.drawText("Battery %", (left + right) / 2, size.height - 4.dp.toPx(), paint)

        fun runs(v: List<Double>) = v.indices.filter { !v[it].isNaN() }.fold(mutableListOf<MutableList<Int>>()) { acc, i ->
            if (acc.isEmpty() || acc.last().last() != i - 1) acc += mutableListOf(i) else acc.last() += i; acc }
        // temperature first, underneath: min–max band, warmest dashed
        if (hasT && tt.size > 1) {
            runs(hi).forEach { r ->
                val band = Path(); r.forEachIndexed { j, k -> if (j == 0) band.moveTo(sx(k), yt(hi[k])) else band.lineTo(sx(k), yt(hi[k])) }
                r.reversed().forEach { k -> band.lineTo(sx(k), yt(if (lo[k].isNaN()) hi[k] else lo[k])) }; band.close()
                drawPath(band, Soft.copy(alpha = .10f))
                val line = Path(); r.forEachIndexed { j, k -> if (j == 0) line.moveTo(sx(k), yt(hi[k])) else line.lineTo(sx(k), yt(hi[k])) }
                drawPath(line, Soft, style = Stroke(1.5.dp.toPx(), pathEffect = PathEffect.dashPathEffect(floatArrayOf(10f, 8f))))
            }
        }
        // power: steps, as chargers change level in steps
        runs(p).forEach { r ->
            val line = Path()
            r.forEachIndexed { j, k -> if (j == 0) line.moveTo(sx(k), yk(p[k])) else { line.lineTo(sx(k), yk(p[k - 1])); line.lineTo(sx(k), yk(p[k])) } }
            drawPath(line, tint, style = Stroke(2.5.dp.toPx(), join = StrokeJoin.Round))
        }
        // labels at the steps: kW above, % below
        labels.forEach { k ->
            val px = sx(k); val py = yk(p[k])
            drawCircle(tint, 3.5.dp.toPx(), Offset(px, py))
            paint.textAlign = Paint.Align.CENTER
            paint.color = Ink.toArgb(); paint.isFakeBoldText = true
            drawContext.canvas.nativeCanvas.drawText("${p[k].roundToInt()}", px.coerceIn(left + 10.dp.toPx(), right - 10.dp.toPx()), py - 8.dp.toPx(), paint)
            paint.isFakeBoldText = false
            val pct = "${(x0 + k / 2.0).roundToInt()}%"; val lx = px.coerceIn(left + 14.dp.toPx(), right - 14.dp.toPx())
            val tw = paint.measureText(pct) / 2 + 4.dp.toPx()
            drawRoundRect(CardC, Offset(lx - tw, py + 6.dp.toPx()), Size(tw * 2, 15.dp.toPx()), CornerRadius(4.dp.toPx()))
            paint.color = Dim.toArgb()
            drawContext.canvas.nativeCanvas.drawText(pct, lx, py + 17.5f.dp.toPx(), paint)
        }
    }
}
