package com.akki.konatrip

import android.graphics.Paint
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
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

// What a trip's energy went on and what the weather, the tyres and the speed did to it: for one trip, and across all of them.

/** Same colour for a use of energy in every chart. */
fun useColor(name: String) = when (name) { ROLLING -> Soft; AIR -> Blue; CLIMATE -> Violet; HILLS -> Green; else -> Amber }

/** Every trip with its cached conditions; null while they are being read. */
@Composable
fun rememberStats(key: Any?): List<Pair<TripSummary, TripStats>>? {
    val ctx = LocalContext.current
    val v by produceState<List<Pair<TripSummary, TripStats>>?>(null, key) {
        value = withContext(Dispatchers.IO) { val l = TripStore.list(ctx); val by = TripStats.all(ctx, l).associateBy { it.id }; l.mapNotNull { t -> by[t.id]?.let { t to it } } }
    }
    return v
}

/** One finding: what it is, the figure, how it was got, and a line about it. */
@Composable
private fun Finding(name: String, value: String, measured: Boolean, text: String, color: Color = Ink) = Column {
    Row(verticalAlignment = Alignment.CenterVertically) { Text(name, color = Soft, fontSize = 15.sp, lineHeight = 20.sp, modifier = Modifier.weight(1f)); Tag(measured) }
    Text(value, color = color, fontSize = 22.sp, lineHeight = 28.sp, fontWeight = FontWeight.Medium, modifier = Modifier.padding(top = 4.dp))
    Text(text, color = Dim, fontSize = 14.sp, lineHeight = 20.sp, modifier = Modifier.padding(top = 4.dp))
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Legend(names: List<Pair<String, Color>>) = FlowRow(horizontalArrangement = Arrangement.spacedBy(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
    names.forEach { (n, c) -> Row(verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(12.dp).clip(RoundedCornerShape(4.dp)).background(c)); Text(n, color = Soft, fontSize = 13.sp, modifier = Modifier.padding(start = 8.dp)) } }
}

/** The energy as one bar cut by use. */
@Composable
private fun UseBar(uses: List<EnergyUse>) = Row(Modifier.fillMaxWidth().height(24.dp).clip(RoundedCornerShape(8.dp)), horizontalArrangement = Arrangement.spacedBy(2.dp)) {
    val up = uses.filter { it.kwh > 0 }; val sum = up.sumOf { it.kwh }.coerceAtLeast(1e-6)
    up.forEach { Box(Modifier.weight((it.kwh / sum).toFloat().coerceAtLeast(.01f)).height(24.dp).background(useColor(it.name))) }
}

private fun signed(v: Double, d: Int = 1) = (if (v < 0) "−" else "+") + f(abs(v), d)

// ---------- One trip ----------

/** Everything about why this trip used what it did. [c] and [scrub] are the cursor all its graphs share. */
@Composable
internal fun TripAnalysis(s: List<Sample>, ts: TripSeries, t: TripSummary, c: Float?, scrub: (Float) -> Unit) {
    val ctx = LocalContext.current
    val uses = remember(s) { energyUses(s, t) }
    val mine = remember(s) { TripStats.of(t.id, s) }
    val others = rememberStats(t.id)?.filter { it.first.id != t.id && it.first.km >= 1 }
    val draw = remember(s) { standingDraw(s).let { (e, h) -> if (h >= 1.0 / 60) e / h else null } } // kW while stopped
    fun kmOf(kwh: Double) = Units.df(abs(kwh) / t.per100 * 100)

    Panel("Where the energy went") {
        Row(verticalAlignment = Alignment.Bottom) {
            Text(f(t.kwh, 2), color = Ink, fontSize = 40.sp, lineHeight = 44.sp, letterSpacing = (-1).sp); Text(" kWh", color = Soft, fontSize = 16.sp, modifier = Modifier.padding(bottom = 4.dp))
            Spacer(Modifier.weight(1f)); Tag(true)
        }
        if (uses == null) Note("Splitting it needs GPS speed and at least 1 km.")
        else {
            UseBar(uses)
            Row(verticalAlignment = Alignment.CenterVertically) { Text("Split by use, and the range each one cost", color = Soft, fontSize = 14.sp, modifier = Modifier.weight(1f)); Tag(false) }
            uses.sortedByDescending { it.kwh }.forEach { u ->
                // against your other trips, per 100 km so long and short drives compare
                val km = others?.filter { !it.second.runCatching { get(u.name) }.getOrDefault(Double.NaN).isNaN() }.orEmpty()
                val diff = if (km.size < 3) null else u.kwh / t.km * 100 - km.sumOf { it.second[u.name] } / km.sumOf { it.first.km } * 100
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.size(12.dp).clip(RoundedCornerShape(4.dp)).background(useColor(u.name)))
                    Column(Modifier.weight(1f).padding(start = 12.dp)) {
                        Text(if (u.kwh < 0) "Hills gave back" else u.name, color = Ink, fontSize = 15.sp, lineHeight = 20.sp)
                        Text("${f(abs(u.kwh), 2)} kWh" + if (u.kwh > 0) ", ${(u.kwh / t.kwh * 100).roundToInt()}%" else "", color = Dim, fontSize = 13.sp, lineHeight = 16.sp)
                    }
                    Column(horizontalAlignment = Alignment.End) {
                        Text(kmOf(u.kwh), color = Ink, fontSize = 17.sp, lineHeight = 20.sp, fontWeight = FontWeight.Medium)
                        if (diff != null) Text(if (abs(diff) < .2) "as usual" else "${signed(diff)} to usual", color = if (diff > .2) Amber else if (diff < -.2) Green else Dim, fontSize = 13.sp, lineHeight = 16.sp)
                    }
                }
            }
            Note("The car sends only the total. The split is worked out from your speed, the height you climbed and what it drew while stopped." +
                if (others != null && others.size >= 3) " “To usual” is kWh/100 km against your other trips." else "")
        }
    }

    val parts = remember(ts, draw) { ts.stretches(draw) }
    if (parts.isNotEmpty()) Panel("Energy along the road") {
        Row(verticalAlignment = Alignment.CenterVertically) { Text("kWh/100 km, stretch by stretch", color = Soft, fontSize = 14.sp, modifier = Modifier.weight(1f)); Tag(false) }
        EnergyBars(ts.efficiencyBars(), Double.NaN, Units.d(ts.totalKm), c, scrub, parts)
        Legend(USES.filter { it != CLIMATE || draw != null }.map { it to useColor(it) } + ("Measured total" to Ink))
        Note("Below zero is energy coming back, from slowing down or rolling downhill. The white marks are measured.")
    }

    // ---- Temperature ----
    Section("Temperature", "Inside, outside and the battery, from start to finish")
    val temps = remember(s) { listOf(Triple("Outside", Amber) { x: Sample -> x.outC }, Triple("Inside", Blue) { x: Sample -> x.inC }, Triple("Battery", Green) { x: Sample -> (x.battC + x.battMinC) / 2 }, Triple("Coolant", Violet) { x: Sample -> x.inletC }) }
    Panel {
        // in twos, so four lines and their values stay readable on a phone
        temps.chunked(2).forEach { pair ->
            val series = remember(ts) { pair.map { (n, col, get) -> Series(ts.binned { Units.t(get(it)) }, col, n) } }.filter { x -> x.v.count { !it.isNaN() } > 1 }
            if (series.isNotEmpty()) TripChart(series, Units.tU, ts.xMax, ts.xUnit, c, scrub, height = 152.dp)
        }
        Row { listOf("", "Start", "Low", "Average", "High", "End").forEachIndexed { i, h -> Text(h, color = Dim, fontSize = 12.sp, modifier = Modifier.weight(if (i == 0) 1.4f else 1f)) } }
        temps.forEach { (n, col, get) ->
            val v = remember(s) { s.map(get).filter { !it.isNaN() } }; if (v.isEmpty()) return@forEach
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(n, color = col, fontSize = 14.sp, modifier = Modifier.weight(1.4f))
                listOf(v.first(), v.min(), v.average(), v.max(), v.last()).forEach { Text(Units.deg(it), color = Ink, fontSize = 16.sp, modifier = Modifier.weight(1f)) }
            }
        }
    }
    val climate = uses?.firstOrNull { it.name == CLIMATE }?.kwh
    val air = uses?.firstOrNull { it.name == AIR }?.kwh
    val near = others?.filter { abs(it.first.outdoorC - t.outdoorC) <= 4 }.orEmpty()
    val back = remember(s) { s.map { it.maxRegenKw }.filter { !it.isNaN() } }
    Panel("What it did to your range") {
        if (climate != null && draw != null) {
            Finding("Heating or cooling the cabin", "${kmOf(climate)} of range", false,
                "The car drew ${f(draw)} kW while stopped, measured. Kept up for the whole trip that is ${f(climate, 2)} kWh for the climate and electronics together.", Violet)
        } else Note("What the climate used shows on trips with a minute or more at a standstill, where nothing else draws power.")
        if (air != null && !t.outdoorC.isNaN()) {
            // warm air is thinner: the drag estimate is for 20 °C
            val e = air * (1 - 293 / (273 + t.outdoorC)); val less = e >= 0
            Finding("Air at ${Units.deg(t.outdoorC)}", "${if (less) "+" else "−"}${kmOf(e)}", false, "${if (less) "Warmer air is thinner, so it took less to push through" else "Colder air is denser, so it took more to push through"} than at ${Units.deg(20.0)}.", if (less) Green else Amber)
        }
        if (near.sumOf { it.first.km } >= 20 && others!!.size > near.size) {
            val a = allPer100(near.map { it.first }); val b = allPer100(others.map { it.first })
            Finding("Your other drives near ${Units.deg(t.outdoorC)}", "${Units.ef(a)} ${Units.eU}", true, "Against ${Units.ef(b)} over all your drives. This trip used ${Units.ef(t.per100)}.")
        }
        if (back.isNotEmpty()) Finding("What the battery could take back", if (back.max() - back.min() < 1) "${f(back.average(), 0)} kW" else "${f(back.min(), 0)} to ${f(back.max(), 0)} kW", true, "Braking harder than this uses the brake pads. A cold or full battery takes less.")
    }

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
        Panel("What they did to your range") {
            Finding("Pressure, start to finish", "${f(Units.p(mine["psi"]), 1)} to ${f(Units.p(mine["psiEnd"]), 1)} ${Units.pU}", true, "Average of the four. Pressure climbs as the tyres warm up.")
            val before = others?.filter { !it.second["psi"].isNaN() }.orEmpty()
            val roll = uses?.firstOrNull { it.name == ROLLING }?.kwh
            if (roll != null && before.size >= 3) {
                val usual = before.sumOf { it.second["psi"] } / before.size; val e = pressureKwh(roll, mine["psi"], usual)
                if (!e.isNaN()) Finding("Against your usual ${f(Units.p(usual), 1)} ${Units.pU}", if (abs(e) / t.per100 * 100 < .05) "No difference" else "${if (e > 0) "−" else "+"}${kmOf(e)}", false,
                    "Softer tyres roll harder. Worked out from the general rule for car tyres, not measured on yours.", if (e > 0.005) Amber else Ink)
            } else Note("The effect on range shows once three other trips have tyre readings to compare with.")
        }
    }

    // ---- Speed ----
    Section("Speed", "What this trip used at each speed")
    Panel { Tag(true)
        val per = List(SPEED_BANDS.size) { if (mine.km[it] >= .2) mine.kwh[it] / mine.km[it] * 100 else Double.NaN }
        if (per.all { it.isNaN() }) Note("Needs GPS speed.") else {
            SpeedBars(per, mine.km, kwhLeft(100.0, s.firstOrNull { !it.soh.isNaN() }?.soh), faintUnder = .5)
            Note("Speed in km/h. Under each: range on a full battery at that rate in km, then km driven at that speed. Faded bars have under half a km behind them.")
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
        Row(verticalAlignment = Alignment.CenterVertically) { Text("${dots.size} drives, bigger dots are longer ones", color = Dim, fontSize = 14.sp, modifier = Modifier.weight(1f)); Tag(true) }
        Note(if (g == null) "The comparison appears after six drives in clearly different conditions." else "The white line joins the averages of three equal groups of drives. Other things differ between them too, so read it as a pattern, not proof.")
    }
    if (all == null) return@Column

    val split = all.filter { !it.second[CLIMATE].isNaN() } // only drives with a stop long enough to tell the climate apart
    if (split.isNotEmpty()) Panel("Where your energy goes") {
        val km = split.sumOf { it.first.km }
        val uses = USES.map { u -> EnergyUse(u, split.sumOf { it.second[u] }) }
        Row(verticalAlignment = Alignment.CenterVertically) { Text("kWh/100 km, from ${split.size} ${if (split.size == 1) "drive" else "drives"} with a minute or more stopped", color = Soft, fontSize = 14.sp, modifier = Modifier.weight(1f)); Tag(false) }
        UseBar(uses)
        uses.sortedByDescending { it.kwh }.forEach { u -> Row(verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(12.dp).clip(RoundedCornerShape(4.dp)).background(useColor(u.name)))
            Text(u.name, color = Ink, fontSize = 15.sp, modifier = Modifier.weight(1f).padding(start = 12.dp)); Text(f(u.kwh / km * 100), color = Ink, fontSize = 17.sp, fontWeight = FontWeight.Medium) } }
    }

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
