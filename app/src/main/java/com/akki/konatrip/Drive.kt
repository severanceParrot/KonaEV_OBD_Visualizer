package com.akki.konatrip

import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.runtime.produceState
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.Role

import android.graphics.Paint
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

const val PAST = 300_000L // how much the live graph shows, ms

/** Always on top while driving; what you pinned on Live follows. */
private val DRIVING = listOf("range", "soc", "cur.km", "cur.drive", "cur.eff", "cur.regen")

/** The drive happening now: what the battery is doing around the speed, this drive settling towards your usual, then the live graph and your own readings. */
@Composable
fun DriveScreen(s: LiveState, car: CarData, past: List<Pair<Long, LiveState>> = emptyList()) {
    val ctx = LocalContext.current
    val trips = remember { TripStore.list(ctx) }; val usual = remember { allPer100(trips) }
    val pins = remember { Dash.phone(ctx) }
    val snap = Snap(car, s, trips, null, tariff = Prefs.tariff(ctx), goal = Goals.now(ctx)); val kw = s.car.powerKw; val t = s.trip
    HeroPage(Page.DRIVE, Cars.now.short, if (kw == null) s.status.ifEmpty { "Driving" } else "Driving, connected", "", hero = {
        PowerDial(s.kmh, kw)
        Column(Modifier.fillMaxWidth().padding(start = 20.dp, end = 20.dp, bottom = 26.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            val m = Cars.now.motorKw
            Text(when { kw == null -> "Waiting for the car"; kw <= -1 -> "Braking puts back ${(-kw).roundToInt()} kW"; kw < 1 -> "Coasting"; kw < m * .2 -> "Cruising gently on ${kw.roundToInt()} kW"; kw < m * .5 -> "Pulling on ${kw.roundToInt()} kW"; else -> "Pulling hard, ${kw.roundToInt()} kW" },
                color = if (kw != null && kw <= -1) Green.text else Ink, fontSize = 23.sp, lineHeight = 28.sp, fontWeight = FontWeight.Bold, maxLines = 1)
            s.car.regenLevel?.let { Text("Regen level $it", color = Green.text, fontSize = 17.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(top = 4.dp)) }
            car.maxRegenKw?.takeIf { it > 1 }?.let { Text("Braking can give back up to ${it.roundToInt()} kW", color = Ink, fontSize = 15.sp, modifier = Modifier.padding(top = 4.dp)) }
        }
    }) {
        OpenDoors(snap)
        if (snap.goal != null) Destination(snap, null) // a new one is entered on Trips
        if (t != null && !usual.isNaN()) { // the log is read again every 200 m
            val line by produceState<List<Pair<Double, Double>>>(emptyList(), (t.km * 5).toInt()) { value = withContext(Dispatchers.IO) { settling(TripStore.samples(ctx, t.id)) } }
            line.lastOrNull()?.let { (_, now) -> Sec(when (loadOf(now, usual)) { Load.LIGHT -> "Lighter than your usual"; Load.USUAL -> "Right at your usual"; else -> if (t.km < 5) "Settling to your usual" else "Heavier than your usual" }, "${Units.eU} so far" + if (t.km < 5) ". The first kilometres usually cost more." else ".") {
                val hi = maxOf(usual * 1.6, line.maxOf { it.second }.coerceAtMost(usual * 2.5)); Trend(line, usual * .5, hi, Blue, usual * .5 to usual, "Under your usual, ${Units.ef(usual)}", "${Units.ef(now)} now", "Start", Units.df(t.km)) } } }
        val soc = snap.soc; if (soc != null) Sec("Battery for this drive", "${soc.roundToInt()}% now" + (snap.rangeKm?.let { ", ${Units.df(it, 0)} left." } ?: ".")) {
            val from = t?.socStart?.takeIf { !it.isNaN() && it > soc } ?: soc; val g = LocalGrow.current; val m = pen()
            Canvas(Modifier.fillMaxWidth().height(58.dp)) { val r = CornerRadius(8.dp.toPx()); val h = 34.dp.toPx(); val w = size.width * (soc / 100).toFloat() * g.value
                drawRoundRect(CardC, size = Size(size.width, h), cornerRadius = r); val x = size.width * (from / 100).toFloat() * g.value
                if (x > w + 2) drawRoundRect(Blue, Offset(w + 2.dp.toPx(), 0f), Size((x - w - 2.dp.toPx()).coerceAtLeast(2f), h), r)
                drawRoundRect(levelColor(soc), size = Size(w, h), cornerRadius = r); if (w > 90.dp.toPx()) say(m, "${soc.roundToInt()}% left", 12.dp.toPx(), 7.dp.toPx(), OnFill, 15, FontWeight.Bold)
                if (from - soc >= .5) say(m, "Blue: this drive, ${f(from - soc, 0)}%", x, h + 6.dp.toPx(), Blue.text, at = .5f, weight = FontWeight.SemiBold) }
        }
        val temps = listOfNotNull(car.indoorC?.let { Triple("Cabin", it, Green) }, car.outdoorC?.let { Triple("Outside", it, Amber) }, car.battMaxC?.let { Triple("Battery", it.toDouble(), Violet) })
        if (temps.isNotEmpty()) Sec(car.indoorC?.let { i -> car.outdoorC?.let { o -> (o - i).let { d -> if (abs(d) < 1) "Cabin is as warm as outside" else "Cabin is ${Units.dt(abs(d)).roundToInt()}° ${if (d > 0) "cooler" else "warmer"} than outside" } } } ?: "Battery at ${Units.deg(temps[0].second)}") { if (car.indoorC == null) Temps(temps, 15.0..38.0) else Temps(temps, 20.0..26.0) }
        Sec { LiveGraph(past) }
        Sec("Your readings") { MyReadings((DRIVING + pins).distinctBy(Dash::id), snap) }
        Sec("Everything else") { Column(verticalArrangement = Arrangement.spacedBy(12.dp)) { AllReadings(car, pins.map(Dash::id).toSet()) } }
    }
}

/** Energy per distance from the start to each point of the drive, as (0..1 of the way, kWh/100 km). Starts after 300 m. */
internal fun settling(s: List<Sample>): List<Pair<Double, Double>> {
    if (s.size < 2) return emptyList(); val ts = TripSeries(s); val end = ts.totalKm; if (end < .5) return emptyList()
    return (1..40).mapNotNull { k -> val at = end * k / 40; val i = ts.km.indexOfFirst { it >= at }; if (i < 0 || ts.km[i] < .3) null else k / 40.0 to ts.kwh[i] / ts.km[i] * 100 }
}

private val OUT_KW get() = Cars.now.motorKw // a fixed scale: the car's own limits move with speed and temperature, so a bar scaled to them says nothing
private val IN_KW get() = OUT_KW * .6

/** Power as an arc round the speed: left of the mark braking fills the battery, right of it driving empties it. */
@Composable
private fun PowerDial(kmh: Double?, kw: Double?) {
    val still = LocalStill.current; val q by animateFloatAsState((kw ?: 0.0).toFloat(), if (still) tween(0) else spring(.9f, 90f), label = "power"); val m = pen()
    Canvas(Modifier.fillMaxWidth().height(246.dp).semantics { contentDescription = "${kmh?.roundToInt() ?: 0} ${Units.sU}, ${kw?.roundToInt() ?: 0} kilowatts" }) {
        val sw = 34.dp.toPx(); val r = minOf(size.width / 2 - 40.dp.toPx(), 168.dp.toPx()); val c = Offset(size.width / 2, r + sw / 2 + 12.dp.toPx()); val tl = c - Offset(r, r); val box = Size(2 * r, 2 * r)
        val zero = (IN_KW / (IN_KW + OUT_KW) * 180).toFloat(); val a = (q / (IN_KW + OUT_KW) * 180).toFloat().coerceIn(-zero, 180 - zero)
        drawArc(Edge, 180f, 180f, false, tl, box, style = Stroke(sw))
        drawArc(if (a < 0) Green else if (q > OUT_KW * .5) Amber else Yellow, 180 + zero, a, false, tl, box, style = Stroke(sw))
        val th = Math.toRadians(180.0 + zero); fun p(k: Float) = Offset(c.x + k * kotlin.math.cos(th).toFloat(), c.y + k * kotlin.math.sin(th).toFloat())
        drawLine(Ink, p(r - sw / 2 - 4.dp.toPx()), p(r + sw / 2 + 4.dp.toPx()), 3.5.dp.toPx(), androidx.compose.ui.graphics.StrokeCap.Round)
        say(m, kmh?.let { f(Units.spd(it), 0) } ?: "–", c.x, c.y - 122.dp.toPx(), size = 92, weight = FontWeight.Bold, at = .5f); say(m, Units.sU, c.x, c.y - 14.dp.toPx(), size = 16, at = .5f)
        say(m, "Filling", c.x - r - sw / 2, c.y + 10.dp.toPx(), Green.text, 15, FontWeight.SemiBold); say(m, "Using", c.x + r + sw / 2, c.y + 10.dp.toPx(), Yellow.text, 15, FontWeight.SemiBold, 1f)
    }
}

private class Live(val name: String, val unit: String, val f: (LiveState) -> Double?)
private val LIVE = listOf(Live("Power", "kW") { it.car.powerKw }, Live("Speed", "") { it.kmh?.let(Units::spd) }, Live("Current", "A") { it.car.current }, Live("Voltage", "V") { it.car.voltage },
    Live("Cells apart", "mV") { s -> s.car.cellMaxV?.let { a -> s.car.cellMinV?.let { (a - it) * 1000 } } }, Live("Level", "%") { it.car.socDisplay }, Live("Battery temperature", "") { it.car.battMaxC?.let { c -> Units.t(c.toDouble()) } })

/** The last five minutes of one reading, picked from the chips. */
@Composable
fun LiveGraph(past: List<Pair<Long, LiveState>>) = Panel("Last 5 minutes") {
    var pick by rememberSaveable { mutableIntStateOf(0) }
    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        LIVE.forEachIndexed { i, m -> Chip(m.name, if (i == pick) Blue else Soft, Modifier.selectable(i == pick, role = Role.RadioButton) { pick = i }, big = true) }
    }
    val m = LIVE[pick]; val p = past.mapNotNull { (t, s) -> m.f(s)?.let { t to it } }
    if (p.size < 2) Note(if (pick == 1) "Appears once the phone has a GPS speed." else "Drawing starts with the next readings.")
    else PastGraph(p, m.unit.ifEmpty { if (pick == 1) Units.sU else Units.tU })
}

@Composable
private fun PastGraph(p: List<Pair<Long, Double>>, unit: String) {
    val text = remember { Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Dim.toArgb() } }
    Row(verticalAlignment = Alignment.Bottom) { Text(f(p.last().second), color = Ink, fontSize = 32.sp, lineHeight = 40.sp); Text(" $unit", color = Soft, fontSize = 15.sp, modifier = Modifier.padding(bottom = 4.dp)) }
    Canvas(Modifier.fillMaxWidth().height(144.dp)) {
        text.textSize = 12.sp.toPx()
        val yt = ticks(p.minOf { it.second }, p.maxOf { it.second } + 1e-3); val lo = yt.first(); val hi = yt.last(); val digits = if (yt[1] - yt[0] < 1) 1 else 0
        val left = 40.dp.toPx(); val foot = size.height - 20.dp.toPx(); val end = p.last().first
        fun y(v: Double) = (4.dp.toPx() + (hi - v) / (hi - lo) * (foot - 4.dp.toPx())).toFloat()
        fun x(t: Long) = left + (size.width - left) * (1 - (end - t).toFloat() / PAST)
        yt.forEach { v ->
            drawLine(if (v == 0.0) Dim else Edge, Offset(left, y(v)), Offset(size.width, y(v)), 1.5f)
            drawContext.canvas.nativeCanvas.drawText(f(v, digits), 0f, y(v) + 4.dp.toPx(), text)
        }
        // a break in the readings stays a break
        p.zipWithNext { a, b -> if (b.first - a.first < 10_000) drawLine(if (b.second < 0) Green else Blue, Offset(x(a.first), y(a.second)), Offset(x(b.first), y(b.second)), 2.5.dp.toPx(), androidx.compose.ui.graphics.StrokeCap.Round) }
        drawContext.canvas.nativeCanvas.drawText("5 min ago", left, size.height, text)
        drawContext.canvas.nativeCanvas.drawText("now", size.width - text.measureText("now"), size.height, text)
    }
}
