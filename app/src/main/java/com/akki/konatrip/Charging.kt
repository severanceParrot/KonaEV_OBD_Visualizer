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
    val dc get() = (peakKw ?: 0.0) > 7.5 // the Kona's onboard AC charger tops out at 7.2 kW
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
    val month = sessions.filter { it.end > System.currentTimeMillis() - 30 * 86_400_000L }
    val now = sessions.firstOrNull().takeIf { charging }
    val list = rememberLazyListState()
    ScrollsCar(list)
    LazyColumn(Modifier.fillMaxSize(), list, contentPadding = pagePadding(8), verticalArrangement = Arrangement.spacedBy(16.dp)) {
        item(key = "title") { Header("Charging"); Spacer(Modifier.height(if (now != null) 276.dp else 244.dp)) }
        if (now != null) item(key = "live") { LiveCharge(now, kw, per100, battC) { open = now } }
        item {
            if (now == null) Lead(sessions.firstOrNull()?.let { "Last charged to ${it.socTo.roundToInt()}%, ${dayLabel(it.end).replaceFirstChar(Char::lowercase)}." } ?: "No charges yet.", if (month.isEmpty()) "Every charge is logged here" else
                "${month.size} ${if (month.size == 1) "charge" else "charges"} in 30 days, ${month.sumOf { it.kwh }.let { f(it, if (it < 10) 1 else 0) }} kWh" +
                    month.mapNotNull { it.price }.takeIf { it.isNotEmpty() }?.let { ", ₹${rupees(it.sum())}" }.orEmpty())
            else Text("Before this", color = Ink, fontSize = 20.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(top = 12.dp))
        }
        // running cost: only charges with a price entered count
        val paid = sessions.filter { it.price != null }
        if (paid.isNotEmpty()) item {
            Panel {
                Row {
                    Stat("Spent on charging", "₹${rupees(paid.sumOf { it.price!! })}", "", Modifier.weight(1f))
                    Stat("Average", "₹${f(paid.sumOf { it.price!! } / paid.sumOf { it.kwh }.coerceAtLeast(0.1), 1)}", "per kWh", Modifier.weight(1f))
                }
                Note("From ${paid.size} of ${sessions.size} ${if (sessions.size == 1) "charge" else "charges"} with a cost.")
            }
        }
        val done = if (now != null) sessions.drop(1) else sessions
        val last = done.firstOrNull()
        if (last == null) { if (now == null) item { Panel { Note("Nothing yet. Plug in with the app running, or just charge as usual: the next time the app connects it notices the battery went up and logs the charge.") } } }
        else item { Box(Modifier.clickable { open = last }) { LastCharge(last, per100) { editing = last } } }
        val months = byMonth(sessions)
        if (months.size > 1) item { Panel("Charged each month") {
            Bars(months.map { it.second }, months.map { it.first }, 96.dp) { ChargeGreen }
            Note("${f(months.last().second, 0)} kWh this month, ${f(months[months.size - 2].second, 0)} the month before.")
        } }
        if (done.size > 1) {
            item { Text("Earlier", color = Ink, fontSize = 17.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(top = 8.dp)) }
            items(done.drop(1), key = { it.end }) { Box(Modifier.clickable { open = it }) { ChargeRow(it) { editing = it } } }
        }
    }
}

/** kWh charged in each month since the first charge, the last six, oldest first; a month without a charge is 0. */
internal fun byMonth(s: List<ChargeSession>, now: Long = System.currentTimeMillis()): List<Pair<String, Double>> {
    fun key(t: Long) = java.util.Calendar.getInstance().run { timeInMillis = t; get(java.util.Calendar.YEAR) * 12 + get(java.util.Calendar.MONTH) }
    val first = s.minOfOrNull { key(it.end) } ?: return emptyList(); val sum = s.groupBy { key(it.end) }
    return (maxOf(first, key(now) - 5)..key(now)).map { k -> java.text.DateFormatSymbols.getInstance().shortMonths[k % 12] to (sum[k]?.sumOf { it.kwh } ?: 0.0) }
}

@Composable
private fun LastCharge(s: ChargeSession, per100: Double, cost: () -> Unit) = Panel {
    Note("Last charge · ${dayLabel(s.end)}")
    Row(verticalAlignment = Alignment.Bottom) {
        Text("+${(s.socTo - s.socFrom).roundToInt()}", color = s.tint, fontSize = 56.sp, fontWeight = FontWeight.Light)
        Text("%", color = Dim, fontSize = 22.sp, modifier = Modifier.padding(bottom = 12.dp))
        Spacer(Modifier.weight(1f))
        Text("${s.socFrom.roundToInt()} → ${s.socTo.roundToInt()}%", color = Ink, fontSize = 18.sp, modifier = Modifier.padding(bottom = 16.dp))
    }
    SocBar(s.socFrom, s.socTo, s.tint)
    Row(Modifier.padding(top = 8.dp)) {
        Stat("Energy", f(s.kwh, 1), "kWh", Modifier.weight(1f))
        Stat("Range added", s.rangeKm(per100).takeIf { !it.isNaN() }?.let { "${Units.d(it).roundToInt()}" } ?: "–", Units.dU, Modifier.weight(1f))
        Stat(if (s.dc) "Peak" else "Speed", s.peakKw?.let { f(it, 1) } ?: "–", "kW", Modifier.weight(1f))
    }
    CostChip(s, cost)
    val ctx = androidx.compose.ui.platform.LocalContext.current
    val rd = remember(s.start, s.end) { ChargeLog.readings(ctx, s) }
    if (rd.size >= 2) ChargeCurve(rd.map { it.soc }, rd.map { it.kw }, rd.map { it.tMin }, rd.map { it.tMax }, s.tint, 240.dp)
    Note(if (s.live) "${kindLabel(s)} · ${hm(s.start)} – ${hm(s.end)} (${durFmt((s.end - s.start) / 60000.0)})"
         else "${kindLabel(s)} · sometime between ${hm(s.start)} and ${hm(s.end)}. The phone wasn't connected, so this is worked out from the battery level.")
}

private fun kindLabel(s: ChargeSession) = s.place ?: when { s.peakKw == null -> "Charge"; s.dc -> "Fast charger (DC)"; else -> "Home / AC" }

/** The battery as a bar: what was already there in grey, what this charge added in white. */
@Composable
private fun SocBar(from: Double, to: Double, tint: Color = Ink) = Canvas(Modifier.fillMaxWidth().height(10.dp)) {
    val r = CornerRadius(size.height / 2)
    drawRoundRect(Edge, cornerRadius = r)
    drawRoundRect(tint, size = Size(size.width * (to / 100).toFloat(), size.height), cornerRadius = r)
    drawRoundRect(Dim, size = Size(size.width * (from / 100).toFloat(), size.height), cornerRadius = r)
}

@Composable
private fun ChargeRow(s: ChargeSession, cost: () -> Unit) = Row(
    Modifier.fillMaxWidth().clip(RoundedCornerShape(24.dp)).background(CardC).padding(16.dp),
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
    Modifier.heightIn(min = 48.dp).clip(RoundedCornerShape(16.dp)).background(if (s.price == null) s.tint.copy(alpha = .2f) else Color.White.copy(alpha = .08f))
        .clickable(onClickLabel = "Enter the cost", role = androidx.compose.ui.semantics.Role.Button, onClick = onClick).padding(horizontal = 14.dp, vertical = 6.dp), Arrangement.Center) {
    if (s.price == null) Text("Add cost", color = s.tint, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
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

/** Charging colours: green for AC, blue for DC fast charging. */
val ChargeGreen = Green
val ChargeBlue = Color(0xFF38BDFF)

/**
 * Charge history, newest last in filesDir/charges.csv: start,end,socFrom,socTo,kwh,peakKw,live.
 * Live sessions come from [TripService] while the phone watches the car charge. Missed ones are worked out
 * by [seen]: the battery % went up between two readings without a live session = a charge we didn't see.
 */
object ChargeLog {
    private fun file(c: Context) = File(c.filesDir, "charges.csv")

    /**
     * Readings taken while a charge is watched live, for its curve: one file per stretch the phone was connected,
     * named by that stretch's start, lines t,soc,kW,battMin°,battMax°. A charge merged from several stretches
     * reads all of them; time with the phone away simply has no readings.
     */
    fun readingsDir(c: Context) = File(c.filesDir, "charge-readings")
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
    private fun p(c: Context) = c.getSharedPreferences("charge", Context.MODE_PRIVATE)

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
        Text(value, color = color, fontSize = 30.sp, fontWeight = FontWeight.Light, maxLines = 1)
        if (unit.isNotEmpty()) Text(" $unit", color = Dim, fontSize = 13.sp, maxLines = 1, modifier = Modifier.padding(bottom = 4.dp))
    }
}
