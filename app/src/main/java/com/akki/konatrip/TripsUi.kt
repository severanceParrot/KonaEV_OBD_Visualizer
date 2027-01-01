package com.akki.konatrip

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.material3.TextButton
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.roundToInt

/** Plain-language driving style instead of a bare score. */
fun styleLabel(score: Int) = when { score >= 85 -> "Smooth"; score >= 65 -> "Moderate"; else -> "Brisk" }

/** "12% better than usual" style comparison against the average of all trips. */
fun vsUsual(per100: Double, usual: Double): Pair<String, Color>? {
    if (per100.isNaN() || usual.isNaN() || usual <= 0) return null
    val d = (per100 / usual - 1) * 100
    return when {
        abs(d) < 4 -> "About your usual" to Dim
        d < 0 -> "${(-d).roundToInt()}% better than usual" to Ink
        else -> "${d.roundToInt()}% more than usual" to Dim
    }
}

fun dayLabel(t: Long): String {
    val c = Calendar.getInstance(); val today = c.get(Calendar.DAY_OF_YEAR) to c.get(Calendar.YEAR)
    c.timeInMillis = t
    val d = c.get(Calendar.DAY_OF_YEAR) to c.get(Calendar.YEAR)
    c.timeInMillis = System.currentTimeMillis() - 86_400_000L
    return when (d) {
        today -> "Today"
        c.get(Calendar.DAY_OF_YEAR) to c.get(Calendar.YEAR) -> "Yesterday"
        else -> SimpleDateFormat("EEEE d MMMM", Locale.getDefault()).format(Date(t))
    }
}

fun hm(t: Long): String = SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date(t))

/** This week against the last, what moves your range, the speeds your car likes, and every drive. */
@Composable
fun TripsScreen(live: LiveState, car: CarData = CarStore.load(LocalContext.current), startView: Int = 0, startKind: Int = 1, open: (TripSummary) -> Unit) {
    val ctx = LocalContext.current
    val trips = remember(live.recording) { TripStore.list(ctx) }
    val usual = remember(trips) { allPer100(trips) }
    val tariff = remember { Prefs.tariff(ctx) }
    val soh = remember { CarStore.load(ctx).soh }
    var view by rememberSaveable { mutableIntStateOf(startView) } // 0 = the page, 1 totals, 2 what moves your range, 3 every drive
    var kind by rememberSaveable { mutableIntStateOf(startKind) } // of the totals: 1 week, 2 month, 3 year
    var back by rememberSaveable { mutableIntStateOf(0) } // how many weeks, months or years ago
    var sort by rememberSaveable { mutableIntStateOf(0) }
    @Composable fun chips(names: List<String>, at: Int, set: (Int) -> Unit) = Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        names.forEachIndexed { i, n -> Chip(n, if (at == i) Blue else Soft, Modifier.selectable(at == i, role = Role.RadioButton) { set(i) }, big = true) }
    }
    if (view != 0) {
        CoversStage(); androidx.activity.compose.BackHandler { view = 0 }
        LazyColumn(Modifier.fillMaxSize().background(Bg), contentPadding = pagePadding(8), verticalArrangement = Arrangement.spacedBy(16.dp)) {
            item { TextButton({ view = 0 }) { Text("‹ Trips", color = Ink, fontSize = 16.sp) }; Header(listOf("", "What it adds up to", "What moves your range", "Your drives")[view]) }
            when (view) {
                1 -> { val p = period(kind, back); val inside = trips.filter { it.start in p.start until p.end }
                    item(key = "kinds") { chips(listOf("Week", "Month", "Year"), kind - 1) { kind = it + 1; back = 0 } }
                    item(key = "p$kind$back") { PeriodCard(p, inside, tariff, usual, older = trips.any { it.start < p.start }, newer = back > 0) { back += it } }
                    if (trips.isNotEmpty()) item(key = "all") { AllTime(trips) } }
                2 -> item(key = "range") { RangeAnalysis(trips, soh, open) }
                else -> {
                    item(key = "sort") { chips(listOf("Latest", "Longest", "Used most", "Smoothest"), sort) { sort = it } }; val most = trips.maxOfOrNull { it.km } ?: 1.0
                    if (sort == 0) trips.groupBy { dayLabel(it.start) }.forEach { (day, list) ->
                        item(key = "h$day") { Section(day, "${Units.df(list.sumOf { it.km })}, ${f(list.sumOf { it.kwh })} kWh, ₹${rupees(list.sumOf { it.kwh } * tariff * 1.1)}") }
                        items(list, key = { it.id }) { t -> DriveRow(t, usual, most, false) { open(t) } }
                    } else items(when (sort) {
                        1 -> trips.sortedByDescending { it.km }
                        2 -> trips.filter { !it.per100.isNaN() }.sortedByDescending { it.per100 }
                        else -> trips.filter { it.km >= 1 }.sortedByDescending { it.score }
                    }, key = { it.id }) { t -> DriveRow(t, usual, most, true) { open(t) } }
                }
            }
        }
        return
    }
    val w = remember(trips) { weekOf(trips) }; val km = w.sumOf { it.now.sumOf { t -> t.km } }; val before = w.sumOf { it.before }; val d = Units.d(km - before).roundToInt()
    HeroPage(Page.TRIPS, "Trips", "The last 7 days", when { trips.isEmpty() -> "No drives yet"; km < .05 -> "Parked all week"; before < 1 -> "${Units.df(km, 0)} this week"; abs(d) < 2 -> "${Units.df(km, 0)}, the same as the week before"; else -> "${Units.df(km, 0)}, ${abs(d)} ${Units.dU} ${if (d > 0) "more" else "less"} than the week before" },
        if (trips.isEmpty()) "With the adapter plugged in and chosen in Settings, your next drive appears here with its route, speed, temperatures and battery data." else null, hero = {
            if (trips.isNotEmpty()) Grow(Modifier.padding(start = 20.dp, end = 20.dp, top = 18.dp, bottom = 24.dp)) { Column {
                Cols(w.map { x -> Col(x.name, x.now.sortedBy { it.start }.map { it.km to loadOf(it.per100, usual).color }, ghost = x.before.takeIf { it > 0 }, onClick = x.now.maxByOrNull { it.km }?.let { { open(it) } }) }, 150.dp, "Kilometres each day")
                Key("Light" to Green, "Usual" to pal.usual, "Heavy" to Amber); Text("Each block is a drive. Dashed is the same day a week earlier.", color = Soft, fontSize = 14.sp, modifier = Modifier.padding(top = 8.dp)) } }
        }) {
        Destination(Snap(car, live, trips, null, goal = Goals.now(ctx)), if (Goals.now(ctx) == null) null else rememberFacts(live.recording))
        if (trips.isEmpty()) return@HeroPage
        val stats = rememberStats(trips)?.filter { it.first.km >= 1 && !it.first.per100.isNaN() }
        if (stats == null) Sec { Note("Reading your drives…") } else {
            val full = kwhLeft(100.0, soh); val ch = remember(stats) { rangeChanges(stats, full) }
            if (ch.isNotEmpty()) Sec("What changes your range", "On a full battery, against your usual ${Units.df(full / usual * 100, 0)}. From your own drives.") { Diverge(ch.map { (n, v) -> Triple(n, v, "${if (v < 0) "−" else "+"}${Units.d(abs(v)).roundToInt()} ${Units.dU}") }); Spacer(Modifier.height(8.dp)); Go("See it drive by drive", false) { view = 2 } }
            else Sec("What changes your range", "Appears after about 40 km in different weather, speeds and traffic.") { Go("See it drive by drive", false) { view = 2 } }
            val n = SPEED_BANDS.size; val k = DoubleArray(n) { i -> stats.sumOf { it.second.km[i] } }; val e = DoubleArray(n) { i -> stats.sumOf { it.second.kwh[i] } }
            val far = List(n) { i -> if (k[i] >= 10 && e[i] > 0) Units.d(full / (e[i] / k[i])) else Double.NaN }; val best = far.indices.filter { !far[it].isNaN() }.maxByOrNull { far[it] }
            if (far.count { !it.isNaN() } >= 2) Sec(best?.let { "Your car likes ${speedName(it)} ${Units.sU}" } ?: "How far at each speed", "${if (Units.mi) "Miles" else "Kilometres"} on a full battery, by your average speed between stops in ${Units.sU}. Short waits are included.") {
                Cols(far.indices.filter { !far[it].isNaN() }.map { i -> Col(speedName(i).replace(" to ", "–"), listOf(far[i] to if (i == best) Green else pal.off), f(far[i], 0), if (i == best) Green.text else Ink) }, 150.dp, "Range at each speed") }
        }
        Sec("Your drives", "${trips.size} ${if (trips.size == 1) "drive" else "drives"}, ${Units.df(trips.sumOf { it.km }, 0)} in total.") { val most = trips.take(12).maxOf { it.km }
            trips.take(12).forEach { t -> DriveRow(t, usual, most, true) { open(t) } }
            Column(Modifier.padding(top = 20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) { if (trips.size > 3) Go("All ${trips.size} drives, sorted your way") { view = 3 }; Go("Totals by week, month and year", false) { view = 1 } } }
    }
}

private fun speedName(i: Int): String {
    fun s(v: Int) = Units.spd(v.toDouble()).roundToInt()
    return if (i == 0) "under ${s(SPEED_BANDS[1])}" else if (i == SPEED_BANDS.lastIndex) "over ${s(SPEED_BANDS[i])}" else "${s(SPEED_BANDS[i])} to ${s(SPEED_BANDS[i + 1])}"
}

/** One of the last seven days: its drives, and the km of the same day a week earlier. */
class WeekDay(val name: String, val now: List<TripSummary>, val before: Double)
fun weekOf(trips: List<TripSummary>, now: Long = System.currentTimeMillis()): List<WeekDay> {
    fun day(back: Int) = Calendar.getInstance().run { timeInMillis = now; listOf(Calendar.HOUR_OF_DAY, Calendar.MINUTE, Calendar.SECOND, Calendar.MILLISECOND).forEach { set(it, 0) }; add(Calendar.DAY_OF_YEAR, -back); timeInMillis }
    fun on(back: Int) = (day(back) until day(back - 1)).let { r -> trips.filter { it.start in r } }
    return (6 downTo 0).map { WeekDay(SimpleDateFormat("EEE", Locale.getDefault()).format(Date(day(it))).take(3), on(it), on(it + 7).sumOf { t -> t.km }) }
}

/** A calendar week (from Monday), month or year, cut into the [parts] its bars show: label, start, end. */
class Period(val title: String, val start: Long, val end: Long, val parts: List<Triple<String, Long, Long>>)

/** [kind] 1 week, 2 month, 3 year; [back] 0 = the current one, 1 = the one before. */
fun period(kind: Int, back: Int, now: Long = System.currentTimeMillis()): Period {
    fun fmt(p: String, t: Long) = SimpleDateFormat(p, Locale.getDefault()).format(Date(t))
    val c = Calendar.getInstance().apply {
        timeInMillis = now; listOf(Calendar.HOUR_OF_DAY, Calendar.MINUTE, Calendar.SECOND, Calendar.MILLISECOND).forEach { set(it, 0) }
        when (kind) {
            1 -> { add(Calendar.DAY_OF_YEAR, -((get(Calendar.DAY_OF_WEEK) + 5) % 7) - 7 * back) }
            2 -> { set(Calendar.DAY_OF_MONTH, 1); add(Calendar.MONTH, -back) }
            else -> { set(Calendar.DAY_OF_YEAR, 1); add(Calendar.YEAR, -back) }
        }
    }
    val start = c.timeInMillis
    fun plus(field: Int, n: Int) = (c.clone() as Calendar).apply { add(field, n) }.timeInMillis
    return when (kind) {
        1 -> plus(Calendar.DAY_OF_YEAR, 7).let { end -> Period("${fmt("d MMM", start)} to ${fmt("d MMM", end - 1)}", start, end,
            (0..6).map { val a = plus(Calendar.DAY_OF_YEAR, it); Triple(fmt("EEE", a).take(3), a, plus(Calendar.DAY_OF_YEAR, it + 1)) }) }
        2 -> plus(Calendar.MONTH, 1).let { end -> Period(fmt("MMMM yyyy", start), start, end,
            (0..4).map { val a = plus(Calendar.DAY_OF_YEAR, it * 7); Triple(a, minOf(end, plus(Calendar.DAY_OF_YEAR, it * 7 + 7)), 0) }
                .filter { it.first < end }.map { (a, b) -> Triple(fmt("d", a) + "–" + fmt("d", b - 1), a, b) }) }
        else -> plus(Calendar.YEAR, 1).let { end -> Period(fmt("yyyy", start), start, end,
            (0..11).map { val a = plus(Calendar.MONTH, it); Triple(fmt("MMM", a).take(1), a, plus(Calendar.MONTH, it + 1)) }) }
    }
}

@Composable
private fun PeriodCard(p: Period, trips: List<TripSummary>, tariff: Double, usual: Double, older: Boolean, newer: Boolean, step: (Int) -> Unit) = Panel {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(p.title, color = Ink, fontSize = 17.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
        TextButton({ step(1) }, enabled = older) { Text("Earlier", color = if (older) Blue else Edge) }
        TextButton({ step(-1) }, enabled = newer) { Text("Later", color = if (newer) Blue else Edge) }
    }
    if (trips.isEmpty()) { Note("No drives in this period."); return@Panel }
    val km = p.parts.map { (_, a, b) -> trips.filter { it.start in a until b }.sumOf { it.km } }
    var pick by remember(p.start, p.end) { mutableIntStateOf(-1) }
    Row(verticalAlignment = Alignment.Bottom) {
        Text(f(Units.d(if (pick < 0) km.sum() else km[pick]), 0), color = Ink, fontSize = 56.sp, letterSpacing = (-2).sp)
        Text(" ${Units.dU}", color = Dim, fontSize = 20.sp, modifier = Modifier.padding(bottom = 8.dp))
        Spacer(Modifier.weight(1f))
        if (pick >= 0) Text(p.parts[pick].first, color = Soft, fontSize = 15.sp, modifier = Modifier.padding(bottom = 12.dp))
    }
    val grow = remember(p.start, p.end) { Animatable(0f) }
    LaunchedEffect(p.start, p.end) { grow.animateTo(1f, tween(700)) }
    val top = max(1.0, km.max())
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        km.forEachIndexed { i, v ->
            Column(Modifier.weight(1f).selectable(pick == i) { pick = if (pick == i) -1 else i }.semantics { contentDescription = "${p.parts[i].first}: ${Units.df(v)}" },
                horizontalAlignment = Alignment.CenterHorizontally) {
                Canvas(Modifier.fillMaxWidth().height(110.dp)) {
                    val h = max(3.dp.toPx(), (size.height * v / top).toFloat() * grow.value)
                    drawRoundRect(if (v <= 0) Edge else if (pick < 0 || pick == i) Blue else Blue.copy(alpha = .35f),
                        Offset(0f, size.height - h), Size(size.width, h), CornerRadius(6.dp.toPx().coerceAtMost(h / 2)))
                }
                Text(p.parts[i].first, color = if (pick == i) Ink else Dim, fontSize = 12.sp, maxLines = 1, softWrap = false, modifier = Modifier.padding(top = 8.dp))
            }
        }
    }
    val kwh = trips.sumOf { it.kwh }
    Row {
        Stat("Average", Units.ef(allPer100(trips)), Units.eShort, Modifier.weight(1.3f))
        Stat("Energy", f(kwh), "kWh", Modifier.weight(1f))
        Stat("Cost at home rate", "₹${rupees(kwh * tariff * 1.1)}", "", Modifier.weight(1f))
    }
    vsUsual(allPer100(trips), usual)?.let { (txt, _) -> Note(txt + ".") }
}

/** kWh/100km across all logged trips. */
fun allPer100(trips: List<TripSummary>): Double {
    val km = trips.sumOf { it.km }
    return if (km >= 1) trips.sumOf { it.kwh } / km * 100 else Double.NaN
}

/** Everything Voltbook has logged, with regen turned into km at your average. */
@Composable
private fun AllTime(trips: List<TripSummary>) = Panel("All time") {
    val km = trips.sumOf { it.km }; val avg = allPer100(trips); val regen = trips.sumOf { it.regenKwh }
    Row {
        Stat("Distance", f(Units.d(km), 0), Units.dU, Modifier.weight(1f))
        Stat("Energy", f(trips.sumOf { it.kwh }), "kWh", Modifier.weight(1f))
        Stat("Average", Units.ef(avg), Units.eShort, Modifier.weight(1f))
    }
    Row {
        Stat("Regen", f(regen), "kWh", Modifier.weight(1f))
        Stat("Regen as range", if (avg.isNaN()) "–" else f(Units.d(regen / avg * 100), 0), Units.dU, Modifier.weight(1f))
        Stat("Avg score", "${trips.map { it.score }.average().roundToInt()}", "", Modifier.weight(1f))
    }
    Note("Since ${dateFmt(trips.last().start)}. Regen as range is how far the recovered energy takes you at your average.")
}

/** "Morning drive" etc., for trips whose places aren't known yet. */
fun partOfDay(t: Long) = when (Calendar.getInstance().apply { timeInMillis = t }.get(Calendar.HOUR_OF_DAY)) {
    in 5..11 -> "Morning drive"; in 12..16 -> "Afternoon drive"; in 17..20 -> "Evening drive"; else -> "Night drive"
}

/** A drive in the list: where, when, and a bar as long as the drive in the colour of what it used. */
@Composable
private fun DriveRow(t: TripSummary, usual: Double, most: Double, withDate: Boolean, onClick: () -> Unit) {
    val ctx = LocalContext.current; val load = loadOf(t.per100, usual); val g = LocalGrow.current
    val places by produceState<Pair<String, String>?>(null, t.id) { value = withContext(Dispatchers.IO) { TripStore.places(ctx, t.id) } }
    Column(Modifier.fillMaxWidth().press("Open", onClick = onClick)) {
        androidx.compose.foundation.layout.Box(Modifier.fillMaxWidth().height(1.dp).background(Edge)); Spacer(Modifier.height(14.dp))
        Row { Text(tripName(t, places), color = Ink, fontSize = 17.sp, lineHeight = 22.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f)); Text(Units.df(t.km), color = Ink, fontSize = 16.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(start = 12.dp)) }
        Row(Modifier.padding(top = 2.dp)) { Text((if (withDate) dayLabel(t.start) + ", " else "") + hm(t.start) + (if (t.outdoorC.isNaN()) "" else ", ${Units.deg(t.outdoorC)} out"), color = Dim, fontSize = 14.sp, modifier = Modifier.weight(1f)); Text(if (t.per100.isNaN()) "" else "${load.word}, ${Units.ef(t.per100)}", color = Dim, fontSize = 14.sp) }
        Canvas(Modifier.fillMaxWidth().padding(top = 9.dp, bottom = 16.dp).height(9.dp)) { drawRoundRect(load.color, size = Size((size.width * (t.km / most).coerceIn(.03, 1.0)).toFloat() * g.value, size.height), cornerRadius = CornerRadius(size.height / 2)) }
    }
}

@Composable
fun RouteThumb(r: List<Pair<Double, Double>>, color: Color, modifier: Modifier) = Canvas(modifier) {
    if (r.size < 2) return@Canvas
    val la0 = r.minOf { it.first }; val la1 = r.maxOf { it.first }
    val lo0 = r.minOf { it.second }; val lo1 = r.maxOf { it.second }
    val cosLat = kotlin.math.cos(Math.toRadians((la0 + la1) / 2))
    val span = max((la1 - la0), (lo1 - lo0) * cosLat).takeIf { it > 1e-6 } ?: 1e-3
    val pad = size.width * .18f; val s = (size.width - 2 * pad) / span
    fun x(p: Pair<Double, Double>) = (size.width / 2 + ((p.second - (lo0 + lo1) / 2) * cosLat * s)).toFloat()
    fun y(p: Pair<Double, Double>) = (size.height / 2 - ((p.first - (la0 + la1) / 2) * s)).toFloat()
    val path = Path().apply { r.forEachIndexed { i, p -> if (i == 0) moveTo(x(p), y(p)) else lineTo(x(p), y(p)) } }
    drawPath(path, color.copy(alpha = .25f), style = Stroke(9f, cap = StrokeCap.Round, join = StrokeJoin.Round))
    drawPath(path, color, style = Stroke(3.5f, cap = StrokeCap.Round, join = StrokeJoin.Round))
    drawCircle(Dim, 5f, Offset(x(r.first()), y(r.first())))
    drawCircle(Ink, 5f, Offset(x(r.last()), y(r.last())))
}
