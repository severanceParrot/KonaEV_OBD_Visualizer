package com.akki.konatrip

import android.content.Context
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.TextButton
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.io.File
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.roundToInt

/**
 * One charge. Live ones were watched while plugged in (exact start, peak power); the others were worked out on the
 * next connect from the battery % going up, so only a time window is known.
 */
data class ChargeSession(
    val start: Long, val end: Long, val socFrom: Double, val socTo: Double, val kwh: Double,
    val peakKw: Double?, val live: Boolean,
    val price: Double? = null, val place: String? = null, // typed in by the driver, e.g. at a public fast charger
) {
    val dc get() = (peakKw ?: 0.0) > 7.5 // the Kona's and the Tiago's onboard AC chargers top out at 7.2 kW
    /** Range this charge added, at the driver's usual kWh/100 km. */
    fun rangeKm(per100: Double) = if (per100 > 0) kwh / per100 * 100 else Double.NaN
    val tint get() = if (dc) ChargeBlue else ChargeGreen
}

@Composable
fun ChargingScreen(sessions: List<ChargeSession>, per100: Double, charging: Boolean = false,
                   kw: Double = Double.NaN, battC: Int? = null, onDelete: (ChargeSession) -> Unit = {}, onEdit: (ChargeSession) -> Unit = {}) {
    var editing by remember { mutableStateOf<ChargeSession?>(null) }
    var open by remember { mutableStateOf<ChargeSession?>(null) }
    editing?.let { e -> EditCharge(e, { editing = null }) { onEdit(it); open = it; editing = null } }
    androidx.activity.compose.BackHandler(open != null) { open = null }
    open?.let { o ->
        // follow the live session as it grows; a merged or edited one is found by its start
        val cur = sessions.firstOrNull { it.start == o.start } ?: sessions.firstOrNull { o.start in it.start..it.end } ?: o
        val liveNow = charging && cur == sessions.firstOrNull()
        ChargeDetail(cur, per100, liveNow, back = { open = null }, edit = { editing = cur }, delete = { onDelete(cur); open = null })
        return
    }
    val ctx = androidx.compose.ui.platform.LocalContext.current
    val now = sessions.firstOrNull().takeIf { charging }; val done = if (now != null) sessions.drop(1) else sessions; val last = now ?: done.firstOrNull()
    var all by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf(false) }
    val t = System.currentTimeMillis()
    fun by(goal: Int) = now?.takeIf { kw > 0 && it.socTo < goal }?.let { Insights.minutesToCharge(it.socTo, kw, it.dc, goal.toDouble()) }
    val cost = { c: ChargeSession, rate: Double -> c.price ?: if (c.dc) null else c.kwh * rate * 1.1 }
    HeroPage(Page.CHARGE, "Charging", when { now != null -> if (now.dc) "Fast charger, ${hm(t)}" else "Slow charger, ${hm(t)}"; last != null -> "Unplugged"; else -> "" },
        when { now != null -> (if (now.socTo < 80) by(80) else by(100))?.let { "${if (now.socTo < 80) "80%" else "Full"} by ${hm(t + it * 60_000L)}" } ?: if (now.socTo >= 99.5) "Full" else "Charging"; last != null -> "Charged to ${last.socTo.roundToInt()}% ${dayLabel(last.end).let { if (it == "Today" || it == "Yesterday") it.lowercase() else "on " + java.text.SimpleDateFormat("d MMMM", java.util.Locale.getDefault()).format(java.util.Date(last.end)) }}"; else -> "No charges yet" },
        when { now != null -> "${f(now.kwh)} kWh in" + (cost(now, Prefs.tariff(ctx))?.let { ", ₹${rupees(it)} so far" } ?: "") + "."; last != null -> "${f(last.kwh)} kWh" + (last.price?.let { " for ₹${rupees(it)}" } ?: "") + (last.rangeKm(per100).takeIf { !it.isNaN() }?.let { ", good for ${Units.df(it, 0)}" } ?: "") + "."; else -> "Plug in with the app running, or just charge as usual: the next time the app connects it notices the battery went up and logs the charge." },
        hero = {
            CarSlot(Page.CHARGE, if (now != null) 262.dp else 210.dp)
            if (last != null) BatteryFill(last, now != null, per100, by(80), by(100), if (now == null) null else Prefs.chargeAlert(ctx))
        }) {
        if (now != null) Sec { AlertLevel(now, kw); Spacer(Modifier.height(14.dp)); Go("This charge in detail", false) { open = now } }
        if (last != null && now == null) Sec { Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) { Go("That charge in detail", false, Modifier.weight(1f)) { open = last }; CostChip(last) { editing = last } } }
        val top = sessions.mapNotNull { it.peakKw }.maxOrNull()
        if (now != null && kw > 0 && top != null) { val scale = maxOf(top, kw, 7.2) * 1.06
            Sec(if (now.dc) (if (kw >= top * .9) "As fast as you have ever charged" else "${(kw / top * 100).roundToInt()}% of your fastest") else if (kw > 6.3) "As fast as a slow charger can go" else "Slower than the car could take", if (per100 > 0) "${Units.d(kw / per100 * 100).roundToInt()} ${Units.dU} of range every hour." else null) {
                HBar("Now", "${f(kw)} kW", kw / scale, now.tint); HBar("The car's limit on a slow charger", "7.2 kW", 7.2 / scale, pal.off); if (top > 7.5) HBar("Your fastest", "${f(top, 0)} kW", top / scale, pal.off)
                battC?.let { Note("The battery is at ${Units.deg(it.toDouble())}.") } } }
        val rate = Prefs.tariff(ctx) * 1.1; val fast = sessions.filter { it.dc && it.price != null && it.kwh > 0 }.takeIf { it.isNotEmpty() }?.let { l -> l.sumOf { it.price!! } / l.sumOf { it.kwh } }
        if (fast != null && per100 > 0) { val h = rate * per100; val q = fast * per100; val most = maxOf(h, q)
            Sec(when { h < q * .55 -> "Home costs less than half"; h < q * .95 -> "Home costs ${((1 - h / q) * 100).roundToInt()}% less"; else -> "Fast charging costs you no more" }, "Money for ${if (Units.mi) "62 mi" else "100 km"} of driving, from your own charges.") {
                HBar("At home, ₹${f(rate)} a unit", "₹${rupees(h)}", h / most, Green); HBar("Fast charger, ₹${f(fast)} a unit", "₹${rupees(q)}", q / most, Blue); Note("Home is your rate in Settings with a tenth added for charging losses.") } }
        val m = months(sessions); if (m.size > 1) m.last().let { (name, slow, quick) -> Sec(if (slow + quick < .5) "Nothing charged yet in $name" else if (quick == 0.0) "All slow charging in $name" else if (slow >= quick) "Mostly slow charging in $name" else "Mostly fast charging in $name", "Units of electricity each month.") {
            Cols(m.map { (n, a, b) -> Col(n, listOf(a to Green, b to Blue), f(a + b, 0).takeIf { a + b > 0 }) }, 130.dp, "Charged each month"); Key("Home or slow" to Green, "Fast" to Blue) } }
        if (done.size >= 5) Stops(done)
        if (done.isNotEmpty()) Sec("Your charges", "${sessions.size} logged." + sessions.mapNotNull { it.price }.takeIf { it.isNotEmpty() }?.let { " ₹${rupees(it.sum())} on the ${it.size} with a cost." }.orEmpty()) {
            (if (all) done else done.take(8)).forEach { c -> Box(Modifier.press("Open") { open = c }) { ChargeRow(c) { editing = c } } }
            if (done.size > 8 && !all) Go("All ${done.size} charges", false, Modifier.padding(top = 12.dp)) { all = true } }
    }
}

/** The last twenty charges by where they stopped. A Kona likes 80 %, the Tiago's kind of battery a full one now and then. */
@Composable
internal fun Stops(s: List<ChargeSession>) {
    val l = s.take(20).reversed(); val full = l.count { it.socTo >= 98 }; val low = l.count { it.socTo <= 82 }
    if (Cars.now.sendsAll) Sec("$low of ${l.size} charges stopped by 80%", "Blue ones went higher. Stopping at 80% is kinder to the battery day to day.") { Blocks(l.map { if (it.socTo <= 82) Green else Blue }, "Last ${l.size} charges") }
    else Sec(if (full == 0) "No full charge in the last ${l.size}" else "$full full ${if (full == 1) "charge" else "charges"} in the last ${l.size}", "Green is full, blue is fast, grey is a part charge. This kind of battery likes a full one now and then.") { Blocks(l.map { if (it.socTo >= 98) Green else if (it.dc) Blue else pal.off }, "Last ${l.size} charges") }
}

/** The battery standing up, what was there at the start and what this charge added, with the times on its side. */
@Composable
private fun BatteryFill(s: ChargeSession, live: Boolean, per100: Double, to80: Int?, toFull: Int?, alert: Int?) {
    val still = LocalStill.current; val a = remember { androidx.compose.animation.core.Animatable(if (still) 1f else 0f) }; val m = pen(); val t = System.currentTimeMillis()
    androidx.compose.runtime.LaunchedEffect(Unit) { a.animateTo(1f, androidx.compose.animation.core.tween(1200, 300, androidx.compose.animation.core.FastOutSlowInEasing)) }
    Canvas(Modifier.fillMaxWidth().padding(start = 20.dp, end = 20.dp, top = 8.dp, bottom = 26.dp).height(276.dp)) {
        val x0 = 12.dp.toPx(); val w = 132.dp.toPx(); val y0 = 12.dp.toPx(); val h = size.height - y0; val p = 8.dp.toPx(); val inner = h - 2 * p; fun y(pct: Double) = (y0 + p + inner * (1 - pct / 100)).toFloat()
        val shell = if (pal === Night) Color(0xFF0B0E11) else Color(0xFFD3DADF)
        drawRoundRect(shell, Offset(x0 + w * .3f, 0f), Size(w * .4f, 16.dp.toPx()), CornerRadius(5.dp.toPx())); drawRoundRect(shell, Offset(x0, y0), Size(w, h), CornerRadius(20.dp.toPx()))
        val end = s.socFrom + (s.socTo - s.socFrom) * a.value; val add = androidx.compose.ui.graphics.lerp(s.tint, if (pal === Night) Color.White else Color(0xFF1A1F25), .35f); val r = CornerRadius(12.dp.toPx())
        if (s.socFrom > 2) drawRoundRect(s.tint, Offset(x0 + p, y(s.socFrom)), Size(w - 2 * p, y(0.0) - y(s.socFrom)), r)
        if (end - s.socFrom > .5) drawRoundRect(add, Offset(x0 + p, y(end)), Size(w - 2 * p, y(s.socFrom) - y(end) - 2.dp.toPx()), CornerRadius(8.dp.toPx()))
        val mid = x0 + w / 2; if (y(0.0) - y(s.socFrom) > 34.dp.toPx()) say(m, "${s.socFrom.roundToInt()}% at start", mid, (y(0.0) + y(s.socFrom)) / 2 - 10.dp.toPx(), OnFill, 14, FontWeight.SemiBold, .5f)
        if (y(s.socFrom) - y(s.socTo) > 30.dp.toPx()) say(m, "+${(s.socTo - s.socFrom).roundToInt()}%", mid, (y(s.socTo) + y(s.socFrom)) / 2 - 14.dp.toPx(), OnFill.copy(alpha = a.value), 21, FontWeight.Bold, .5f)
        class L(val pct: Double, val big: String, val small: String?, val c: Color)
        val l = listOfNotNull(
            toFull?.let { L(100.0, "Full at ${hm(t + it * 60_000L)}", "${durFmt(it.toDouble())} more", Ink) }, to80?.let { L(80.0, "80% at ${hm(t + it * 60_000L)}", "${durFmt(it.toDouble())} more", Yellow) },
            L(s.socTo, "${s.socTo.roundToInt()}%" + if (live) " now" else "", if (per100 > 0) Units.df(kwhLeft(s.socTo, null) / per100 * 100, 0) + " of range" else null, s.tint), L(s.socFrom, (if (s.live) "Began " else "Some time after ") + hm(s.start), if (s.live && !live) "${durFmt((s.end - s.start) / 60_000.0)} in all" else null, Dim)).sortedByDescending { it.pct }
        // each label beside its level, pushed down only as far as the one above needs
        var free = 0f; val need = l.map { if (it.small != null) 46.dp.toPx() else 26.dp.toPx() }; val ys = l.mapIndexed { i, q -> (y(q.pct) - 11.dp.toPx()).coerceAtLeast(free).also { free = it + need[i] } }.toMutableList()
        var bottom = size.height; for (i in l.indices.reversed()) { ys[i] = ys[i].coerceAtMost(bottom - need[i]).coerceAtLeast(0f); bottom = ys[i] }
        l.forEachIndexed { i, q -> val lx = x0 + w + 34.dp.toPx(); drawLine(q.c, Offset(x0 + w + 4.dp.toPx(), y(q.pct)), Offset(lx - 8.dp.toPx(), ys[i] + 11.dp.toPx()), 2.dp.toPx())
            if (q.pct == 80.0 && to80 != null) drawLine(q.c, Offset(x0, y(80.0)), Offset(x0 + w + 4.dp.toPx(), y(80.0)), 2.dp.toPx())
            say(m, q.big, lx, ys[i], (if (q.c == Dim) Soft else if (q.c == Ink) Ink else q.c.text), 17, FontWeight.Bold); q.small?.let { say(m, it, lx, ys[i] + 22.dp.toPx(), Soft, 14) } }
    }
}

/** Slow and fast kWh in each of the last six months since the first charge, oldest first. */
internal fun months(s: List<ChargeSession>, now: Long = System.currentTimeMillis()): List<Triple<String, Double, Double>> = byMonth(s, now).let { all ->
    fun key(t: Long) = java.util.Calendar.getInstance().run { timeInMillis = t; get(java.util.Calendar.YEAR) * 12 + get(java.util.Calendar.MONTH) }
    val q = s.filter { it.dc }.groupBy { key(it.end) }; all.mapIndexed { i, (n, sum) -> val f = q[key(now) - all.lastIndex + i]?.sumOf { it.kwh } ?: 0.0; Triple(n, sum - f, f) } }

/** kWh charged in each month since the first charge, the last six, oldest first; a month without a charge is 0. */
internal fun byMonth(s: List<ChargeSession>, now: Long = System.currentTimeMillis()): List<Pair<String, Double>> {
    fun key(t: Long) = java.util.Calendar.getInstance().run { timeInMillis = t; get(java.util.Calendar.YEAR) * 12 + get(java.util.Calendar.MONTH) }
    val first = s.minOfOrNull { key(it.end) } ?: return emptyList(); val sum = s.groupBy { key(it.end) }
    return (maxOf(first, key(now) - 5)..key(now)).map { k -> java.text.DateFormatSymbols.getInstance().shortMonths[k % 12] to (sum[k]?.sumOf { it.kwh } ?: 0.0) }
}

private fun kindLabel(s: ChargeSession) = s.place ?: when { s.peakKw == null -> "Charge"; s.dc -> "Fast charger (DC)"; else -> "Home / AC" }

/** The battery as a bar: what was already there in grey, what this charge added in colour. */
@Composable
private fun SocBar(from: Double, to: Double, tint: Color = Ink) = Canvas(Modifier.fillMaxWidth().height(10.dp)) {
    val r = CornerRadius(size.height / 2)
    drawRoundRect(Edge, cornerRadius = r)
    drawRoundRect(tint, size = Size(size.width * (to / 100).toFloat(), size.height), cornerRadius = r)
    drawRoundRect(Dim, size = Size(size.width * (from / 100).toFloat(), size.height), cornerRadius = r)
}

@Composable
private fun ChargeRow(s: ChargeSession, cost: () -> Unit) = Row(
    Modifier.fillMaxWidth().padding(vertical = 14.dp),
    verticalAlignment = Alignment.CenterVertically,
) {
    PlugGlyph(s.dc, s.tint, Modifier.size(28.dp))
    Spacer(Modifier.width(16.dp))
    Column(Modifier.weight(1f)) {
        Text("${shortDay(s.end)} · ${kindLabel(s)}", color = Ink, fontSize = 15.sp, fontWeight = FontWeight.Medium, maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
        Text("${s.socFrom.roundToInt()} → ${s.socTo.roundToInt()}% · ${f(s.kwh, 1)} kWh" + if (s.live) "" else " · estimated", color = Dim, fontSize = 13.sp)
        Spacer(Modifier.height(8.dp)); SocBar(s.socFrom, s.socTo, s.tint)
    }
    Spacer(Modifier.width(16.dp))
    CostChip(s, cost)
}

/** What a charge cost, or the button to say so; either way a tap opens the entry. */
@Composable
internal fun CostChip(s: ChargeSession, onClick: () -> Unit) = Column(
    Modifier.heightIn(min = 48.dp).clip(RoundedCornerShape(16.dp)).background(if (s.price == null) s.tint.copy(alpha = .2f) else Ink.copy(alpha = .08f))
        .clickable(onClickLabel = "Enter the cost", role = androidx.compose.ui.semantics.Role.Button, onClick = onClick).padding(horizontal = 14.dp, vertical = 6.dp), Arrangement.Center) {
    if (s.price == null) Text("Add cost", color = s.tint.text, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
    else {
        Text("₹${rupees(s.price)}", color = Ink, fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
        if (s.kwh > 0) Text("₹${f(s.price / s.kwh)} a unit", color = Soft, fontSize = 12.sp)
    }
}

/** Plug outline for AC, a bolt for DC. */
@Composable
private fun PlugGlyph(dc: Boolean, tint: Color, modifier: Modifier) = Canvas(modifier) {
    val w = size.width; val h = size.height; val st = Stroke(1.6.dp.toPx())
    if (dc) drawPath(Path().apply { moveTo(w * .58f, 0f); lineTo(w * .2f, h * .56f); lineTo(w * .48f, h * .56f); lineTo(w * .4f, h); lineTo(w * .8f, h * .42f); lineTo(w * .52f, h * .42f); close() }, tint, style = st)
    else {
        drawRoundRect(tint, Offset(w * .22f, h * .3f), Size(w * .56f, h * .42f), CornerRadius(6f), style = st)
        drawLine(tint, Offset(w * .38f, h * .08f), Offset(w * .38f, h * .3f), 1.6.dp.toPx())
        drawLine(tint, Offset(w * .62f, h * .08f), Offset(w * .62f, h * .3f), 1.6.dp.toPx())
        drawLine(tint, Offset(w * .5f, h * .72f), Offset(w * .5f, h * .95f), 1.6.dp.toPx())
    }
}

private fun shortDay(t: Long) = java.text.SimpleDateFormat("EEE d MMM", java.util.Locale.getDefault()).format(java.util.Date(t))

/** Green for AC, blue for DC fast charging. */
val ChargeGreen get() = Green
val ChargeBlue get() = Blue

/**
 * Charge history, newest last in filesDir/charges.csv: start,end,socFrom,socTo,kwh,peakKw,live.
 * Live sessions come from [TripService] while the phone watches the car charge. Missed ones are worked out
 * by [seen]: the battery % went up between two readings without a live session = a charge we didn't see.
 */
object ChargeLog {
    private fun file(c: Context) = File(Cars.dir(c), "charges.csv")

    /**
     * Readings taken while a charge is watched live, for its curve: one file per stretch the phone was connected,
     * named by that stretch's start, lines t,soc,kW,battMin°,battMax°. A charge merged from several stretches
     * reads all of them; time with the phone away simply has no readings.
     */
    fun readingsDir(c: Context) = File(Cars.dir(c), "charge-readings")
    class Reading(val t: Long, val soc: Double, val kw: Double, val tMin: Double, val tMax: Double)
    private var recordedAt = 0L
    fun record(c: Context, pieceStart: Long, t: Long, soc: Double, kw: Double, tMin: Int?, tMax: Int?) {
        if (t - recordedAt < 10_000) return
        recordedAt = t
        runCatching {
            File(readingsDir(c).apply { mkdirs() }, "$pieceStart.csv")
                .appendText("$t,$soc,${"%.2f".format(java.util.Locale.US, kw)},${tMin ?: ""},${tMax ?: ""}\n")
        }
    }
    fun readings(c: Context, s: ChargeSession): List<Reading> = runCatching {
        readingsDir(c).listFiles().orEmpty().filter { f -> f.nameWithoutExtension.toLongOrNull()?.let { it in s.start - 60_000..s.end } == true }
            .flatMap { it.readLines() }.mapNotNull { l ->
                val p = l.split(","); if (p.size < 5) return@mapNotNull null
                Reading(p[0].toLongOrNull() ?: return@mapNotNull null, p[1].toDoubleOrNull() ?: Double.NaN, p[2].toDoubleOrNull() ?: Double.NaN,
                    p[3].toDoubleOrNull() ?: Double.NaN, p[4].toDoubleOrNull() ?: Double.NaN)
            }.filter { it.t in s.start..s.end }.sortedBy { it.t }
    }.getOrDefault(emptyList())
    private fun p(c: Context) = Cars.prefs(c, "charge")

    @Synchronized fun list(c: Context): List<ChargeSession> = runCatching {
        file(c).readLines().mapNotNull { l ->
            val v = l.split(","); if (v.size < 7) return@mapNotNull null
            runCatching { ChargeSession(v[0].toLong(), v[1].toLong(), v[2].toDouble(), v[3].toDouble(), v[4].toDouble(), v[5].toDoubleOrNull(), v[6] == "1",
                v.getOrNull(7)?.toDoubleOrNull(), v.getOrNull(8)?.takeIf { it.isNotBlank() }) }.getOrNull()
        }.filter { it.live || plausible(it.socFrom, it.socTo, it.start, it.end) } // phantoms logged before 0.33 from a bogus 0 % reading
            .sortedBy { it.end }
            // 0.21 saved one plug-in as several pieces when the phone came and went
            .fold(mutableListOf<ChargeSession>()) { acc, x -> acc.apply { if (isNotEmpty() && sameCharge(last(), x)) add(merge(removeAt(lastIndex), x)) else add(x) } }
            .reversed()
    }.getOrDefault(emptyList())

    fun last(c: Context) = list(c).firstOrNull()

    /** [saved] (newest first) with the charge being watched now on top, joined to the last one if it's the same plug-in. */
    fun withLive(saved: List<ChargeSession>, live: ChargeSession?): List<ChargeSession> {
        live ?: return saved
        val prev = saved.firstOrNull()
        return if (prev != null && sameCharge(prev, live)) listOf(merge(prev, live)) + saved.drop(1) else listOf(live) + saved
    }

    private fun line(s: ChargeSession) = "${s.start},${s.end},${s.socFrom},${s.socTo},${"%.2f".format(java.util.Locale.US, s.kwh)},${s.peakKw ?: ""},${if (s.live) 1 else 0},${s.price ?: ""},${s.place?.replace(Regex("[,\\n\\r]"), " ") ?: ""}"

    /** Saves [s], merged into the last charge when it's the same plug-in seen in pieces (phone came and went). */
    @Synchronized fun add(c: Context, s: ChargeSession) {
        val all = list(c).reversed().toMutableList() // oldest first
        val prev = all.lastOrNull()
        val m = if (prev != null && sameCharge(prev, s)) merge(prev, s).also { all.removeAt(all.lastIndex) } else s
        if (m.socTo - m.socFrom < 1 && m.kwh < 0.1 && m.end - m.start < 120_000) return // a blip, not a charge
        all += m
        file(c).writeText(all.joinToString("") { line(it) + "\n" })
    }

    /** Same plug-in: picks up within 10 min, or within 12 h with the battery not having gone down in between (not driven). */
    fun sameCharge(a: ChargeSession, b: ChargeSession): Boolean {
        val gap = b.start - a.end
        return gap <= 600_000 || (gap <= 12 * 3_600_000L && b.socFrom >= a.socTo - 0.5)
    }

    fun merge(a: ChargeSession, b: ChargeSession) = ChargeSession(
        minOf(a.start, b.start), maxOf(a.end, b.end), a.socFrom, b.socTo, a.kwh + b.kwh,
        listOfNotNull(a.peakKw, b.peakKw).maxOrNull(), a.live || b.live,
        listOfNotNull(a.price, b.price).takeIf { it.isNotEmpty() }?.sum(), a.place ?: b.place,
    )

    /** Saves the driver's edits (price, place) to the charge that started at [s].start. */
    @Synchronized fun update(c: Context, s: ChargeSession) {
        val all = list(c).map { if (it.start == s.start) s else it }.reversed()
        file(c).writeText(all.joinToString("") { line(it) + "\n" })
    }

    /** Removes a charge that wasn't one, with every saved piece it was merged from. */
    @Synchronized fun delete(c: Context, s: ChargeSession) {
        val keep = runCatching { file(c).readLines() }.getOrDefault(emptyList()).filter { l ->
            l.split(",").let { v -> v.size < 2 || v[0].toLongOrNull()?.let { it in s.start..s.end } != true }
        }
        file(c).writeText(keep.joinToString("") { it + "\n" })
    }

    /** Live session: start it, or add this reading to it. [kw] is power into the battery. */
    fun track(s: ChargeSession?, soc: Double, kw: Double, now: Long): ChargeSession {
        if (s == null) return ChargeSession(now, now, soc, soc, 0.0, kw, true)
        val dt = (now - s.end).coerceIn(0, 10_000) / 3_600_000.0 // a gap in readings isn't counted as charging
        return s.copy(end = now, socTo = soc, kwh = s.kwh + kw.coerceAtLeast(0.0) * dt, peakKw = maxOf(s.peakKw ?: 0.0, kw))
    }

    /**
     * Every few seconds with the battery % the car shows. Keeps a base: the % after the last drop. When the %
     * climbs more than 2 above it with no live session, that's a charge we didn't see as one (phone away, or
     * the car didn't say it was charging). Consecutive pieces merge in [add].
     */
    fun seen(c: Context, soc: Double, now: Long, liveCharging: Boolean) {
        val p = p(c); val base = p.getFloat("soc", -1f).toDouble(); val baseT = p.getLong("t", 0)
        val e = p.edit()
        when {
            liveCharging || base < 0 || soc < base -> e.putFloat("soc", soc.toFloat()).putLong("t", now)
            missed(base, soc, false) && plausible(base, soc, baseT, now) -> {
                add(c, ChargeSession(baseT, now, base, soc, (soc - base) / 100 * CAPACITY_KWH, null, false))
                e.putFloat("soc", soc.toFloat()).putLong("t", now)
            }
            // too fast to be charging: one of the two readings was bogus (the car answers 0 % while waking). Start over.
            missed(base, soc, false) -> e.putFloat("soc", soc.toFloat()).putLong("t", now)
            // else: same or slowly rising, keep the base
        }
        e.apply()
    }

    fun missed(prev: Double, soc: Double, liveCharging: Boolean) = !liveCharging && prev >= 0 && soc > prev + 2

    /** A rise the car could really have charged: a 77 kW DC charger adds about 3 % a minute to the 39 kWh pack. */
    fun plausible(prev: Double, soc: Double, prevT: Long, now: Long) = prev >= 1 && soc - prev <= 4 * (now - prevT) / 60_000.0

}

/** What a charge cost, by the charger's price per unit (kWh) or the total on the bill, and where. */
@Composable
internal fun EditCharge(s: ChargeSession, dismiss: () -> Unit, save: (ChargeSession) -> Unit) {
    val ctx = androidx.compose.ui.platform.LocalContext.current
    var perKwh by remember { mutableStateOf(s.kwh > 0) } // the charger's rate, else the total
    var price by remember { mutableStateOf(s.price?.let { if (perKwh) f(it / s.kwh, 2) else f(it, 0) } ?: "") }
    var place by remember { mutableStateOf(s.place ?: "") }
    val total = price.toDoubleOrNull()?.let { if (perKwh) it * s.kwh else it }
    AlertDialog(
        onDismissRequest = dismiss, containerColor = CardC,
        title = { Text("${shortDay(s.end)} · ${s.socFrom.roundToInt()} → ${s.socTo.roundToInt()}% · ${f(s.kwh, 1)} kWh", color = Ink, fontSize = 17.sp) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf(true to "Per unit", false to "Total paid").forEach { (k, label) ->
                        androidx.compose.material3.FilterChip(perKwh == k, { if (perKwh != k) { price = total?.let { f(if (k) it / s.kwh.coerceAtLeast(.1) else it, if (k) 2 else 0) } ?: ""; perKwh = k } }, { Text(label) })
                    }
                }
                OutlinedTextField(price, { price = it.filter { ch -> ch.isDigit() || ch == '.' } }, label = { Text(if (perKwh) "Price per unit (kWh)" else "Total paid") },
                    prefix = { Text("₹ ") }, singleLine = true, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal))
                if (perKwh && total != null) Text("₹${rupees(total)} for the ${f(s.kwh, 1)} units that reached the battery. The charger bills a little more, so type the total if you have the bill.", color = Soft, fontSize = 13.sp, lineHeight = 18.sp)
                if (!s.dc) TextButton({ perKwh = true; price = f(Prefs.tariff(ctx), 1) }) { Text("Use home rate, ₹${f(Prefs.tariff(ctx), 1)} a unit", color = Ink) }
                OutlinedTextField(place, { place = it.take(40) }, label = { Text("Where (optional)") }, singleLine = true)
            }
        },
        confirmButton = { TextButton(enabled = price.isBlank() || total != null, onClick = { save(s.copy(price = total, place = place.trim().ifEmpty { null })) }) { Text("Save", color = Ink) } },
        dismissButton = { TextButton(dismiss) { Text("Cancel", color = Dim) } },
    )
}

/**
 * One charge in full: how fast it went, how long, battery temperature, and the curves when the phone watched it.
 * Charges the phone missed (worked out from the battery level) and stretches where it was disconnected have no
 * readings; they get the totals and a note, and the curves break where readings are missing.
 */
@Composable
internal fun ChargeDetail(s: ChargeSession, per100: Double, liveNow: Boolean, back: () -> Unit, edit: () -> Unit, delete: () -> Unit = {}) {
    var sure by remember(s.start) { mutableStateOf(false) }
    val ctx = androidx.compose.ui.platform.LocalContext.current
    val rd = remember(s.start, s.end) { ChargeLog.readings(ctx, s) }
    val min = (s.end - s.start) / 60_000.0
    val hours = min / 60
    val avgKw = if (hours > 0.02) s.kwh / hours else Double.NaN
    val tMin = rd.mapNotNull { it.tMin.takeIf { v -> !v.isNaN() } }.minOrNull()
    val tMax = rd.mapNotNull { it.tMax.takeIf { v -> !v.isNaN() } }.maxOrNull()
    // gaps: more than 3 min without a reading, including before the first and after the last one
    val gaps = remember(rd, s.start, s.end) {
        val pts = listOf(s.start) + rd.map { it.t } + listOf(s.end)
        if (rd.isEmpty()) emptyList() else pts.zipWithNext().filter { (a, b) -> b - a > 180_000 }
    }
    CoversStage()
    Screen(cover = true) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            TextButton(onClick = back) { Text("‹ Charging", color = Ink, fontSize = 16.sp) }
            Spacer(Modifier.weight(1f))
            if (!liveNow) {
                TextButton(onClick = { if (sure) delete() else sure = true }) { Text(if (sure) "Tap again to delete" else "Delete", color = if (sure) Red else Dim, fontSize = 16.sp) }
                if (!sure) TextButton(onClick = edit) { Text(if (s.price == null) "Add cost" else "Edit cost", color = Ink, fontSize = 16.sp) }
            }
        }
        Header("${dayLabel(s.end)} · ${kindLabel(s)}",
            if (s.live) "${hm(s.start)} – ${hm(s.end)} · ${durFmt(min)}" + if (liveNow) " · charging now" else ""
            else "Sometime between ${hm(s.start)} and ${hm(s.end)}")
        // tiles, as charge-curve cards show them: charger, time for the 20–80 % stretch (or what this charge covered), peak, added
        val from = maxOf(20.0, ceil(s.socFrom)); val to = minOf(80.0, floor(s.socTo))
        val (wLo, wHi) = if (to - from >= 10) from to to else s.socFrom to s.socTo
        val windowMin = if (rd.size >= 2) {
            val a = rd.firstOrNull { it.soc >= wLo }?.t; val b = rd.firstOrNull { it.soc >= wHi }?.t ?: rd.last().t.takeIf { wHi == s.socTo }
            if (a != null && b != null && b > a) (b - a) / 60_000.0 else Double.NaN
        } else if (s.live) min else Double.NaN
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Tile("Charger", if (s.dc) "DC" else "AC", if (s.dc) "fast" else "", Modifier.weight(1f))
            Tile("${wLo.roundToInt()}–${wHi.roundToInt()}%", if (windowMin.isNaN()) "–" else windowMin.roundToInt().toString(), "min", Modifier.weight(1f))
        }
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Tile("Peak", s.peakKw?.let { f(it, if (it < 10) 1 else 0) } ?: "–", "kW", Modifier.weight(1f))
            Tile("Added", "+${(s.socTo - s.socFrom).roundToInt()}", "%  ·  ${f(s.kwh, 1)} kWh", Modifier.weight(1f), s.tint)
        }
        when {
            rd.size < 2 && !s.live -> Panel { Note("The phone wasn't connected during this charge, so there's no curve. " +
                "It was worked out from the battery level before and after (${s.socFrom.roundToInt()} → ${s.socTo.roundToInt()}%); the energy is an estimate, about 0.39 kWh per %.") }
            rd.size < 2 -> Panel { Note(if (liveNow) "The curve fills in as readings come in, one every 10 seconds."
                else "No readings were saved for this charge. Curves are recorded for charges from version 0.25 on.") }
            else -> Panel("Charge curve") {
                ChargeCurve(rd.map { it.soc }, rd.map { it.kw }, rd.map { it.tMin }, rd.map { it.tMax }, s.tint)
                if (gaps.isNotEmpty()) Note(gaps.joinToString("\n") { (a, b) ->
                    "Phone disconnected ${hm(a)} – ${hm(b)} (${durFmt((b - a) / 60_000.0)}): no readings, so the curve breaks there." })
            }
        }
        Panel {
            Row {
                Stat("Range added", s.rangeKm(per100).takeIf { !it.isNaN() }?.let { "${Units.d(it).roundToInt()}" } ?: "–", Units.dU, Modifier.weight(1f))
                Stat("Average", if (s.live) f(avgKw, 1) else "–", "kW", Modifier.weight(1f))
                Stat("Battery temp", when { tMin == null || tMax == null -> "–"; tMin == tMax -> "${Units.t(tMax).roundToInt()}"; else -> "${Units.t(tMin).roundToInt()}–${Units.t(tMax).roundToInt()}" }, Units.tU, Modifier.weight(1f))
            }
            s.price?.let { p -> Row(Modifier.padding(top = 8.dp)) {
                Stat("Cost", "₹${rupees(p)}", "", Modifier.weight(1f))
                Stat("Rate", if (s.kwh > 0) "₹${f(p / s.kwh, 1)}" else "–", "per kWh", Modifier.weight(1f))
                Spacer(Modifier.weight(1f))
            } }
        }
    }
}

/** ₹ with Indian digit grouping (1,24,500). */
fun rupees(v: Double): String = java.text.NumberFormat.getIntegerInstance(java.util.Locale("en", "IN")).format(v.roundToInt())

@Composable
private fun Tile(label: String, value: String, unit: String, modifier: Modifier, color: Color = Ink) = Column(
    modifier.clip(RoundedCornerShape(16.dp)).background(CardC).padding(horizontal = 16.dp, vertical = 16.dp),
) {
    Text(label, color = Dim, fontSize = 13.sp)
    Row(verticalAlignment = Alignment.Bottom) {
        Text(value, color = color, fontSize = 30.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
        if (unit.isNotEmpty()) Text(" $unit", color = Dim, fontSize = 13.sp, maxLines = 1, modifier = Modifier.padding(bottom = 4.dp))
    }
}
