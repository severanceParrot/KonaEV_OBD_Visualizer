package com.akki.konatrip

import android.graphics.Paint
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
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
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt

// What the weather, the tyres and the speed did to a trip, and across all of them. Measured figures only.

/** Every trip with its cached conditions; null while they are being read. */
@Composable
fun rememberStats(key: Any?): List<Pair<TripSummary, TripStats>>? {
    val ctx = LocalContext.current
    val v by produceState<List<Pair<TripSummary, TripStats>>?>(null, key) {
        value = withContext(Dispatchers.IO) { val l = TripStore.list(ctx); val by = TripStats.all(ctx, l).associateBy { it.id }; l.mapNotNull { t -> by[t.id]?.let { t to it } } }
    }
    return v
}

/** One finding: what it is, the figure, and a line about it. */
@Composable
private fun Finding(name: String, value: String, text: String, color: Color = Ink) = Column {
    Text(name, color = Soft, fontSize = 15.sp, lineHeight = 20.sp)
    Text(value, color = color, fontSize = 22.sp, lineHeight = 28.sp, fontWeight = FontWeight.Medium, modifier = Modifier.padding(top = 4.dp))
    Text(text, color = Dim, fontSize = 14.sp, lineHeight = 20.sp, modifier = Modifier.padding(top = 4.dp))
}

/** One temperature through the trip: where it ended large, where it began, its range, and its shape, in the colour of how warm it was. */
@Composable
private fun TempCard(name: String, v: List<Double>, line: List<Double>, modifier: Modifier) {
    val col = tempColor(v.average()); fun n(x: Double) = Units.deg(x)
    Column(modifier.clip(RoundedCornerShape(24.dp)).background(lit(col, .3f))) {
        Column(Modifier.padding(start = 16.dp, end = 16.dp, top = 16.dp)) {
            Text(name, color = Soft, fontSize = 14.sp, lineHeight = 20.sp)
            Row(verticalAlignment = Alignment.Bottom) {
                Text(n(v.last()), color = Ink, fontSize = 38.sp, lineHeight = 44.sp, letterSpacing = (-1).sp, fontWeight = FontWeight.Medium)
                if (n(v.first()) != n(v.last())) Text("from ${n(v.first())}", color = Soft, fontSize = 14.sp, modifier = Modifier.padding(start = 8.dp, bottom = 8.dp))
            }
            Text(if (n(v.min()) == n(v.max())) "Steady all trip" else "Low ${n(v.min())}, high ${n(v.max())}", color = Dim, fontSize = 13.sp, lineHeight = 18.sp)
        }
        Spark(line, col, Modifier.fillMaxWidth().padding(top = 8.dp).height(48.dp))
    }
}

/** Energy per distance as bars to compare, this trip's in colour. */
@Composable
private fun Compare(rows: List<Pair<String, Double>>) {
    val most = rows.maxOf { it.second }
    rows.forEachIndexed { i, (n, v) -> Column {
        Row { Text(n, color = if (i == 0) Ink else Soft, fontSize = 15.sp, modifier = Modifier.weight(1f)); Text("${Units.ef(v)} ${Units.eU}", color = Ink, fontSize = 15.sp, fontWeight = FontWeight.Medium) }
        Box(Modifier.padding(top = 8.dp).fillMaxWidth((v / most).toFloat().coerceIn(.02f, 1f)).height(12.dp).clip(RoundedCornerShape(6.dp)).background(if (i == 0) consColor(v) else Ink.copy(alpha = .22f)))
    } }
}

private fun signed(v: Double, d: Int = 1) = (if (v < 0) "−" else "+") + f(abs(v), d)

// ---------- One trip ----------

/** Everything about why this trip used what it did. [c] and [scrub] are the cursor all its graphs share. */
@Composable
internal fun TripAnalysis(s: List<Sample>, ts: TripSeries, t: TripSummary, c: Float?, scrub: (Float) -> Unit) {
    val ctx = LocalContext.current
    val mine = remember(s) { TripStats.of(t.id, s) }
    val others = rememberStats(t.id)?.filter { it.first.id != t.id && it.first.km >= 1 }
    val draw = remember(s) { standingDraw(s).let { (e, h) -> if (h >= 1.0 / 60) e / h else null } } // kW while stopped

    Panel("Energy") {
        Row(verticalAlignment = Alignment.Bottom) { Text(f(t.kwh, 2), color = Ink, fontSize = 44.sp, lineHeight = 48.sp, letterSpacing = (-1).sp, fontWeight = FontWeight.Medium); Text(" kWh used", color = Soft, fontSize = 16.sp, modifier = Modifier.padding(bottom = 6.dp)) }
        Row {
            Stat("Given back by braking", f(t.regenKwh, 2), "kWh", Modifier.weight(1f), Green)
            Stat("Drawn while stopped", f(draw), if (draw == null) "" else "kW", Modifier.weight(1f))
        }
        Note(if (draw == null) "What the car draws while stopped shows on trips with a minute or more at a standstill." else "With the wheels still, that draw is the climate, lights and electronics.")
    }

    // ---- Temperature ----
    Section("Temperature", "From start to finish")
    val temps = remember(ts) { listOf(Triple("Outside", Amber) { x: Sample -> x.outC }, Triple("Cabin", Blue) { x: Sample -> x.inC }, Triple("Battery", Green) { x: Sample -> (x.battC + x.battMinC) / 2 }, Triple("Coolant", Violet) { x: Sample -> x.inletC })
        .map { (n, col, get) -> Triple(n, s.map(get).filter { !it.isNaN() }, Series(ts.binned { Units.t(get(it)) }, col, n)) }.filter { it.second.isNotEmpty() } }
    if (temps.isEmpty()) Panel { Note("The car didn't send temperatures on this trip.") }
    temps.chunked(2).forEach { r -> Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) { r.forEach { (n, v, x) -> TempCard(n, v, x.v, Modifier.weight(1f)) }; if (r.size == 1) Spacer(Modifier.weight(1f)) } }
    val lines = temps.map { it.third }.filter { x -> x.name != "Coolant" && x.v.count { !it.isNaN() } > 1 } // coolant follows the battery
    if (lines.isNotEmpty()) Panel("Side by side") {
        TripChart(lines, Units.tU, ts.xMax, ts.xUnit, c, scrub, height = 200.dp)
        val apart = remember(s) { s.map { it.outC - it.inC }.filter { !it.isNaN() } }
        if (apart.isNotEmpty()) apart.average().let { a -> Note(if (abs(a) < 1) "The cabin stayed as warm as outside." else "The cabin was ${Units.dt(abs(a)).roundToInt()}° ${if (a > 0) "cooler" else "warmer"} than outside on average.") }
    }
    val near = others?.filter { abs(it.first.outdoorC - t.outdoorC) <= 4 }.orEmpty()
    val back = remember(s) { s.map { it.maxRegenKw }.filter { !it.isNaN() } }
    val compare = near.sumOf { it.first.km } >= 20 && others!!.size > near.size && !t.per100.isNaN()
    if (compare) Panel("Against drives in the same weather") {
        Compare(listOf("This trip" to t.per100, "Your drives near ${Units.deg(t.outdoorC)}" to allPer100(near.map { it.first }), "All your drives" to allPer100(others!!.map { it.first })))
    }
    if (back.isNotEmpty()) Panel { Finding("What the battery could take back", if (back.max() - back.min() < 1) "${f(back.average(), 0)} kW" else "${f(back.min(), 0)} to ${f(back.max(), 0)} kW", "Braking harder than this uses the brake pads. A cold or full battery takes less.") }

    // ---- Tyres ----
    Section("Tyres", "Pressure and temperature of each wheel")
    val names = listOf("FL" to Blue, "FR" to Green, "RL" to Amber, "RR" to Violet)
    val psi = remember(ts) { names.mapIndexed { i, (n, col) -> Series(ts.binned { Units.p(it.tp[i]) }, col, n) } }
    if (psi.all { x -> x.v.count { !it.isNaN() } < 2 }) Panel { Note("The car didn't send tyre readings on this trip.") }
    else {
        Panel("Pressure") { TripChart(psi, Units.pU, ts.xMax, ts.xUnit, c, scrub, digits = 1, height = 152.dp); Note("FL is front left, RR rear right.") }
        Panel("Tyre temperature") {
            TripChart(remember(ts) { names.mapIndexed { i, (n, col) -> Series(ts.binned { Units.t(it.tt[i]) }, col, n) } }, Units.tU, ts.xMax, ts.xUnit, c, scrub, height = 152.dp)
            Row { names.forEachIndexed { i, (n, _) -> val v = remember(s) { s.map { it.tt[i] }.filter { !it.isNaN() } }
                Stat(n, if (v.isEmpty()) "–" else signed(Units.dt(v.last() - v.first()), 0), "°", Modifier.weight(1f)) } }
            Note("How much each tyre warmed up. One running much hotter than the rest is worth a look.")
        }
        val before = others?.map { it.second["psi"] }?.filter { !it.isNaN() }.orEmpty()
        Panel { Finding("Average pressure, start to finish", "${f(Units.p(mine["psi"]), 1)} to ${f(Units.p(mine["psiEnd"]), 1)} ${Units.pU}", "Pressure climbs as the tyres warm up." + if (before.size >= 3) " Your other trips averaged ${f(Units.p(before.average()), 1)}." else "") }
    }

    // ---- Speed ----
    Section("Speed", "What this trip used at each speed")
    Panel {
        val per = List(SPEED_BANDS.size) { if (mine.km[it] >= .2) mine.kwh[it] / mine.km[it] * 100 else Double.NaN }
        if (per.all { it.isNaN() }) Note("Needs GPS speed.") else {
            SpeedBars(per, mine.km, kwhLeft(100.0, s.firstOrNull { !it.soh.isNaN() }?.soh), faintUnder = .5)
            Note("By average speed between stops, in km/h. Under each: range on a full battery at that rate once there are 3 km of it, then km driven. Faded bars have under half a km behind them.")
        }
    }
}

// ---------- All trips ----------

private class Factor(val name: String, val unit: () -> String, val low: String, val high: String, val minSpread: Double, val show: (Double) -> Double, val f: (TripSummary, TripStats) -> Double)
private val FACTORS = listOf(
    Factor("Outside temperature", { Units.tU }, "coolest", "hottest", 3.0, Units::t) { t, _ -> t.outdoorC },
    Factor("Tyre pressure", { Units.pU }, "softest", "firmest", 1.0, Units::p) { _, s -> s["psi"] },
    Factor("Average speed", { Units.sU }, "slowest", "fastest", 5.0, Units::spd) { t, _ -> t.avgKmh },
    Factor("Cabin temperature", { Units.tU }, "coolest cabin", "warmest cabin", 2.0, Units::t) { _, s -> s["inC"] },
    Factor("Battery temperature", { Units.tU }, "coolest battery", "warmest battery", 3.0, Units::t) { _, s -> s["battC"] },
    Factor("Driving score", { "of 100" }, "hardest driven", "smoothest", 5.0, { it }) { t, _ -> t.score.toDouble() },
    Factor("Climbing", { "m per km" }, "flattest", "hilliest", 1.0, { it }) { t, _ -> if (t.km > 0) t.climbM / t.km else Double.NaN },
)

/** What moves your range, from every trip in the log. */
@Composable
fun RangeAnalysis(trips: List<TripSummary>, soh: Double?, open: (TripSummary) -> Unit) = Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
    val all = rememberStats(trips)?.filter { it.first.km >= 1 && !it.first.per100.isNaN() }
    var pick by rememberSaveable { mutableIntStateOf(0) }
    Panel("What moves your range") {
        if (all == null) { Note("Reading your trips…"); return@Panel }
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FACTORS.forEachIndexed { i, x -> Chip(x.name, if (i == pick) Blue else Soft, Modifier.selectable(i == pick, role = Role.RadioButton) { pick = i }, big = true) }
        }
        val x = FACTORS[pick]
        val dots = all.map { (t, s) -> Dot(x.f(t, s), t.per100, t.km) }.filter { !it.x.isNaN() }
        if (dots.size < 2) { Note("Not enough trips with this reading yet."); return@Panel }
        val g = thirds(dots, x.minSpread)
        if (g != null) {
            val d = (g[2].second / g[0].second - 1) * 100
            Text(if (abs(d) < 3) "Hardly any difference" else "${abs(d).roundToInt()}% ${if (d > 0) "more" else "less"} energy", color = if (abs(d) < 3) Ink else if (d > 0) Amber else Green, fontSize = 28.sp, lineHeight = 32.sp, letterSpacing = (-.6).sp, fontWeight = FontWeight.SemiBold)
            Text("on your ${x.high} drives (${f(x.show(g[2].first), 0)} ${x.unit()}) than on your ${x.low} (${f(x.show(g[0].first), 0)} ${x.unit()})", color = Soft, fontSize = 15.sp, lineHeight = 20.sp)
        }
        Scatter(dots.map { it.copy(x = x.show(it.x)) }, g?.map { x.show(it.first) to it.second }, "${x.name}, ${x.unit()}")
        Row(verticalAlignment = Alignment.CenterVertically) { Text("${dots.size} drives, bigger dots are longer ones", color = Dim, fontSize = 14.sp, modifier = Modifier.weight(1f)) }
        Note(if (g == null) "The comparison appears after six drives in clearly different conditions." else "The white line joins the averages of three equal groups of drives. Other things differ between them too, so read it as a pattern, not proof.")
    }
    if (all == null) return@Column

    SpeedEfficiency(trips, soh)

    val long = all.map { it.first }.filter { it.km >= 3 }
    if (long.size >= 3) Panel("Records") {
        listOfNotNull(
            long.maxByOrNull { it.km }?.let { Triple("Longest", Units.df(it.km), it) },
            long.minByOrNull { it.per100 }?.let { Triple("Least energy", "${Units.ef(it.per100)} ${Units.eU}", it) },
            long.maxByOrNull { it.per100 }?.let { Triple("Most energy", "${Units.ef(it.per100)} ${Units.eU}", it) },
            long.maxByOrNull { it.maxKmh }?.let { Triple("Fastest", "${f(Units.spd(it.maxKmh), 0)} ${Units.sU}", it) },
            long.filter { !it.outdoorC.isNaN() }.maxByOrNull { it.outdoorC }?.let { Triple("Hottest", Units.deg(it.outdoorC), it) },
            long.filter { !it.outdoorC.isNaN() }.minByOrNull { it.outdoorC }?.let { Triple("Coldest", Units.deg(it.outdoorC), it) },
            long.maxByOrNull { it.climbM }?.let { Triple("Most climbing", "${it.climbM.roundToInt()} m", it) },
            long.maxByOrNull { it.regenKwh }?.let { Triple("Most given back", "${f(it.regenKwh)} kWh", it) },
        ).forEach { (n, v, t) -> Row(Modifier.fillMaxWidth().clickable(onClickLabel = "Open the trip") { open(t) }, verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) { Text(n, color = Ink, fontSize = 15.sp, lineHeight = 20.sp); Text(SimpleDateFormat("d MMM yyyy", Locale.getDefault()).format(Date(t.start)) + ", ${Units.df(t.km, 0)}", color = Dim, fontSize = 13.sp, lineHeight = 16.sp) }
            Text(v, color = Ink, fontSize = 17.sp, fontWeight = FontWeight.Medium); Spacer(Modifier.width(8.dp)); Ico(Icons24.GO, Dim, 16.dp)
        } }
        Note("From drives of 3 km or more.")
    }
}

/** One dot a drive: the condition along the bottom, kWh/100 km up the side, coloured by how much it used. */
@Composable
private fun Scatter(dots: List<Dot>, line: List<Pair<Double, Double>>?, xName: String) {
    val paint = remember { Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Dim.toArgb() } }
    Canvas(Modifier.fillMaxWidth().height(240.dp)) {
        paint.textSize = 12.sp.toPx()
        fun range(v: List<Double>): List<Double> { val a = v.min(); val b = v.max(); val pad = maxOf((b - a) * .06, .1); return ticks(a - pad, b + pad) }
        val xt = range(dots.map { it.x }); val yt = range(dots.map { it.per100 })
        val left = 32.dp.toPx(); val top = 24.dp.toPx(); val foot = size.height - 40.dp.toPx()
        fun x(v: Double) = (left + (v - xt.first()) / (xt.last() - xt.first()) * (size.width - left - 8.dp.toPx())).toFloat()
        fun y(v: Double) = (foot - (v - yt.first()) / (yt.last() - yt.first()) * (foot - top)).toFloat()
        val c = drawContext.canvas.nativeCanvas
        fun num(v: Double, t: List<Double>) = if (t[1] - t[0] < 1) "%.1f".format(v) else v.roundToInt().toString()
        c.drawText("kWh/100 km", 0f, 12.dp.toPx(), paint)
        yt.forEach { drawLine(Edge, Offset(left, y(it)), Offset(size.width, y(it)), 1.5f); c.drawText(num(it, yt), 0f, y(it) + 4.dp.toPx(), paint) }
        xt.forEach { val s = num(it, xt); c.drawText(s, x(it) - paint.measureText(s) / 2, foot + 16.dp.toPx(), paint) }
        c.drawText(xName, left + (size.width - left - paint.measureText(xName)) / 2, size.height - 4.dp.toPx(), paint)
        val most = dots.maxOf { it.km }.coerceAtLeast(1.0)
        dots.forEach { d -> drawCircle(consColor(d.per100).copy(alpha = .75f), (3 + 6 * kotlin.math.sqrt(d.km / most)).toFloat().dp.toPx(), Offset(x(d.x), y(d.per100))) }
        line?.let { l ->
            val p = Path().apply { l.forEachIndexed { i, (a, b) -> if (i == 0) moveTo(x(a), y(b)) else lineTo(x(a), y(b)) } }
            drawPath(p, Ink, style = Stroke(2.5.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
            l.forEach { (a, b) -> drawCircle(Bg, 5.dp.toPx(), Offset(x(a), y(b))); drawCircle(Ink, 3.5.dp.toPx(), Offset(x(a), y(b))) }
        }
    }
}
