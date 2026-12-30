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

/** Every drive by day or sorted, what a week, month or year adds up to, and what moves your range. */
@Composable
fun TripsScreen(live: LiveState, startView: Int = 0, startKind: Int = 1, open: (TripSummary) -> Unit) {
    val ctx = LocalContext.current
    val trips = remember(live.recording) { TripStore.list(ctx) }
    val usual = remember(trips) { allPer100(trips) }
    val tariff = remember { Prefs.tariff(ctx) }
    val soh = remember { CarStore.load(ctx).soh }
    var view by rememberSaveable { mutableIntStateOf(startView) } // 0 = the log, 1 totals, 2 what moves your range
    var kind by rememberSaveable { mutableIntStateOf(startKind) } // of the totals: 1 week, 2 month, 3 year
    var back by rememberSaveable { mutableIntStateOf(0) } // how many weeks, months or years ago
    var sort by rememberSaveable { mutableIntStateOf(0) }
    val list = rememberLazyListState()
    ScrollsCar(list)
    @Composable fun chips(names: List<String>, at: Int, set: (Int) -> Unit) = Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        names.forEachIndexed { i, n -> Chip(n, if (at == i) Blue else Soft, Modifier.selectable(at == i, role = Role.RadioButton) { set(i) }, big = true) }
    }
    LazyColumn(Modifier.fillMaxSize(), list, contentPadding = pagePadding(8), verticalArrangement = Arrangement.spacedBy(16.dp)) {
        item { Header("Trips", if (trips.isEmpty()) "Every drive is recorded here automatically" else "${trips.size} ${if (trips.size == 1) "drive" else "drives"}, ${Units.df(trips.sumOf { it.km }, 0)} in total") }
        if (trips.isEmpty()) {
            item { Panel { Note("No trips yet. With the adapter plugged in and chosen in Settings, your next drive appears here with its route, speed, temperatures and battery data.") } }
            return@LazyColumn
        }
        item { Segments(listOf("Log", "Totals", "Analysis"), view) { view = it } }
        if (view == 2) { item(key = "range") { RangeAnalysis(trips, soh, open) }; return@LazyColumn }
        if (view == 1) {
            val p = period(kind, back)
            val inside = trips.filter { it.start in p.start until p.end }
            item(key = "kinds") { chips(listOf("Week", "Month", "Year"), kind - 1) { kind = it + 1; back = 0 } }
            item(key = "p$kind$back") { PeriodCard(p, inside, tariff, usual, older = trips.any { it.start < p.start }, newer = back > 0) { back += it } }
            item(key = "all") { AllTime(trips) }
            return@LazyColumn
        }
        item(key = "lately") { EfficiencyCard(trips) }
        item(key = "sort") { chips(listOf("Latest", "Longest", "Used most", "Smoothest"), sort) { sort = it } }
        if (sort == 0) trips.groupBy { dayLabel(it.start) }.forEach { (day, list) ->
            item(key = "h$day") { Section(day, "${Units.df(list.sumOf { it.km })}, ${f(list.sumOf { it.kwh })} kWh, ₹${rupees(list.sumOf { it.kwh } * tariff * 1.1)}") }
            items(list, key = { it.id }) { t -> TripCard(t, tariff, false) { open(t) } }
        } else items(when (sort) {
            1 -> trips.sortedByDescending { it.km }
            2 -> trips.filter { !it.per100.isNaN() }.sortedByDescending { it.per100 }
            else -> trips.filter { it.km >= 1 }.sortedByDescending { it.score }
        }, key = { it.id }) { t -> TripCard(t, tariff, true) { open(t) } }
    }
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

/** Everything Kona Trips has logged, with regen turned into km at your average. */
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

@Composable
private fun TripCard(t: TripSummary, tariff: Double, withDate: Boolean, onClick: () -> Unit) {
    val ctx = LocalContext.current
    val route by produceState<List<Pair<Double, Double>>>(emptyList(), t.id) { value = withContext(Dispatchers.IO) { runCatching { TripStore.route(ctx, t.id) }.getOrDefault(emptyList()) } }
    val places by produceState<Pair<String, String>?>(null, t.id) { value = withContext(Dispatchers.IO) { TripStore.places(ctx, t.id) } }
    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(24.dp)).background(lit()).clickable(onClick = onClick).padding(16.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            RouteThumb(route, consColor(t.per100), Modifier.size(64.dp).clip(RoundedCornerShape(16.dp)).background(Color(0xFF15202F)))
            Column(Modifier.weight(1f).padding(start = 16.dp)) {
                Text(places?.let { (a, b) -> if (a == b) "Around $a" else "$a to $b" } ?: partOfDay(t.start),
                    color = Ink, fontWeight = FontWeight.SemiBold, fontSize = 17.sp, lineHeight = 24.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text((if (withDate) SimpleDateFormat("d MMM, ", Locale.getDefault()).format(Date(t.start)) else "") + "${hm(t.start)} to ${hm(t.end)}, ${durFmt(t.minutes)}", color = Soft, fontSize = 14.sp, lineHeight = 20.sp)
            }
            Ico(Icons24.GO, Soft.copy(alpha = .7f), 16.dp)
        }
        // the same columns on every card, so trips compare down the list
        Row {
            @Composable fun cell(n: String, v: String, u: String, c: Color, w: Float) = Column(Modifier.weight(w)) {
                Row(verticalAlignment = Alignment.Bottom) { Text(v, color = c, fontSize = 18.sp, lineHeight = 24.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, softWrap = false); if (u.isNotEmpty()) Text(" $u", color = Dim, fontSize = 12.sp, lineHeight = 20.sp, maxLines = 1, softWrap = false) }
                Text(n, color = Dim, fontSize = 12.sp, lineHeight = 16.sp)
            }
            cell("Distance", f(Units.d(t.km)), Units.dU, Ink, 1f)
            cell(Units.eShort, Units.ef(t.per100), "", consColor(t.per100), 1f)
            cell("Battery, %", if (t.socStart.isNaN() || t.socEnd.isNaN()) "–" else "${t.socStart.roundToInt()} to ${t.socEnd.roundToInt()}", "", Ink, 1.25f)
            cell("Outside", Units.deg(t.outdoorC.takeIf { !it.isNaN() }), "", if (t.outdoorC.isNaN()) Dim else tempColor(t.outdoorC), .8f)
            cell("Cost", "₹${rupees(t.kwh * tariff * 1.1)}", "", Soft, .7f)
        }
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
