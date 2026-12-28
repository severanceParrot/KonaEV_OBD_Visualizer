package com.akki.konatrip

import android.app.DatePickerDialog
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.graphics.Paint
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilterChip
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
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
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import kotlin.math.roundToInt

// ---------- Logbook: car jobs and service visits the owner types in ----------

data class LineItem(val name: String, val labour: Boolean, val cost: Double)

/** One logged job. [kind] is one of [Logbook.KINDS]. [everyKm]/[everyMonths] set the reminder that follows it. */
data class LogEntry(
    val id: Long, val kind: String, val date: Long, val odo: Int?, val cost: Double?, val title: String = "",
    val note: String = "", val place: String = "", val items: List<LineItem> = emptyList(),
    val everyKm: Int? = null, val everyMonths: Int? = null,
) {
    val label get() = title.ifBlank { Logbook.KINDS[kind] ?: "Entry" }
    /** What the job cost: the total paid, or the items when no total was typed. */
    val total get() = cost ?: items.sumOf { it.cost }.takeIf { items.isNotEmpty() }

    fun json() = JSONObject().put("id", id).put("kind", kind).put("date", date).put("odo", odo ?: JSONObject.NULL)
        .put("cost", cost ?: JSONObject.NULL).put("title", title).put("note", note).put("place", place)
        .put("everyKm", everyKm ?: JSONObject.NULL).put("everyMonths", everyMonths ?: JSONObject.NULL)
        .put("items", JSONArray(items.map { JSONObject().put("name", it.name).put("labour", it.labour).put("cost", it.cost) }))

    companion object {
        fun parse(o: JSONObject) = LogEntry(
            o.getLong("id"), o.getString("kind"), o.getLong("date"), o.optInt("odo").takeIf { !o.isNull("odo") },
            o.optDouble("cost").takeIf { !o.isNull("cost") }, o.optString("title"), o.optString("note"), o.optString("place"),
            o.optJSONArray("items")?.let { a -> (0 until a.length()).map { a.getJSONObject(it) }.map { LineItem(it.getString("name"), it.optBoolean("labour"), it.optDouble("cost", 0.0)) } }.orEmpty(),
            o.optInt("everyKm").takeIf { !o.isNull("everyKm") && it > 0 }, o.optInt("everyMonths").takeIf { !o.isNull("everyMonths") && it > 0 },
        )
    }
}

/** A reminder worked out from the newest entry that set one. */
data class Reminder(val key: String, val name: String, val last: LogEntry, val dueKm: Int?, val dueDate: Long?) {
    fun kmLeft(odo: Int?) = if (dueKm != null && odo != null) dueKm - odo else null
    fun daysLeft(now: Long) = dueDate?.let { ((it - now) / 86_400_000L).toInt() }
    /** 0..1 of the interval used up, by whichever runs out first. */
    fun used(odo: Int?, now: Long): Float {
        val a = if (dueKm != null && odo != null && last.odo != null && last.everyKm != null) (odo - last.odo).toFloat() / last.everyKm else 0f
        val b = if (dueDate != null) (now - last.date).toFloat() / (dueDate - last.date) else 0f
        return maxOf(a, b).coerceIn(0f, 1f)
    }
    fun soon(odo: Int?, now: Long) = (kmLeft(odo) ?: Int.MAX_VALUE) <= 500 || (daysLeft(now) ?: Int.MAX_VALUE) <= 14
}

object Logbook {
    val KINDS = linkedMapOf("rotation" to "Tyre rotation", "tyres" to "New tyres", "battery12v" to "12 V battery",
        "coolant" to "Coolant", "other" to "Other", "service" to "Service")
    /** Reminder defaults per kind: km, months. Service: every 10,000 km or a year; change it on any entry. */
    val DEFAULTS = mapOf("rotation" to (10_000 to null), "tyres" to (10_000 to null), "battery12v" to (null to 36),
        "service" to (10_000 to 12), "coolant" to (null to null), "other" to (null to null))

    fun file(c: Context) = File(c.filesDir, "logbook.json")

    fun list(c: Context): List<LogEntry> = runCatching {
        val a = JSONArray(file(c).readText()); (0 until a.length()).map { LogEntry.parse(a.getJSONObject(it)) }
    }.getOrDefault(emptyList()).sortedByDescending { it.date }

    private fun write(c: Context, l: List<LogEntry>) {
        val tmp = File(c.filesDir, "logbook.json.tmp"); tmp.writeText(JSONArray(l.map { it.json() }).toString()); tmp.renameTo(file(c))
    }
    fun save(c: Context, e: LogEntry) = write(c, list(c).filter { it.id != e.id } + e)
    fun delete(c: Context, id: Long) = write(c, list(c).filter { it.id != id })
    /** Adds entries from a backup that this phone doesn't have. */
    fun merge(c: Context, json: String) = runCatching {
        val a = JSONArray(json); val have = list(c); val ids = have.map { it.id }.toSet()
        write(c, have + (0 until a.length()).map { LogEntry.parse(a.getJSONObject(it)) }.filter { it.id !in ids })
    }

    fun reminders(l: List<LogEntry>): List<Reminder> = listOf(
        Triple("rotation", "Tyre rotation", setOf("rotation", "tyres")), Triple("battery12v", "12 V battery check", setOf("battery12v")),
        Triple("coolant", "Coolant", setOf("coolant")), Triple("service", "Service", setOf("service")),
    ).mapNotNull { (key, name, kinds) ->
        val e = l.filter { it.kind in kinds }.maxByOrNull { it.date } ?: return@mapNotNull null
        if (e.everyKm == null && e.everyMonths == null) return@mapNotNull null
        Reminder(key, name, e, e.everyKm?.let { k -> e.odo?.let { it + k } }, e.everyMonths?.let { addMonths(e.date, it) })
    }

    fun addMonths(t: Long, m: Int) = Calendar.getInstance().apply { timeInMillis = t; add(Calendar.MONTH, m) }.timeInMillis
}

// ---------- Per-trip numbers for the battery trends and efficiency by speed, cached as <id>.stat ----------

/** Speed bands for efficiency by speed, km/h. */
val SPEED_BANDS = listOf(0, 20, 40, 60, 80, 100)

class TripStats(val id: Long, val spreadMv: Double, val auxOn: Double, val km: DoubleArray, val kwh: DoubleArray) {
    fun line() = "v1,$id,$spreadMv,$auxOn," + km.joinToString(",") + "," + kwh.joinToString(",")

    companion object {
        fun parse(l: String): TripStats? {
            val v = l.trim().split(','); if (v.firstOrNull() != "v1" || v.size != 4 + 2 * SPEED_BANDS.size) return null
            val n = SPEED_BANDS.size
            return TripStats(v[1].toLong(), v[2].toDouble(), v[3].toDouble(),
                DoubleArray(n) { v[4 + it].toDouble() }, DoubleArray(n) { v[4 + n + it].toDouble() })
        }

        fun of(id: Long, s: List<Sample>): TripStats {
            val n = SPEED_BANDS.size; val km = DoubleArray(n); val kwh = DoubleArray(n)
            s.zipWithNext { a, b ->
                val dt = (b.t - a.t) / 3_600_000.0; val v = (a.kmh + b.kmh) / 2
                // standing still isn't driving at any speed, so it's left out (AC while parked would swamp 0–20)
                if (dt <= 0 || dt > 5.0 / 3600 || v.isNaN() || v < 3 || b.kw.isNaN()) return@zipWithNext
                val i = SPEED_BANDS.indexOfLast { v >= it }
                km[i] += v * dt; kwh[i] += b.kw * dt
            }
            val end = s.lastOrNull { !it.cellMin.isNaN() && !it.cellMax.isNaN() }
            return TripStats(id, end?.let { (it.cellMax - it.cellMin) * 1000 } ?: Double.NaN,
                s.firstOrNull { !it.auxV.isNaN() }?.auxV ?: Double.NaN, km, kwh)
        }

        /** Stats for every trip, worked out once per trip and kept beside it. Slow the first time: call off the main thread. */
        fun all(c: Context, trips: List<TripSummary>): List<TripStats> = trips.mapNotNull { t ->
            val f = File(TripStore.dir(c), "${t.id}.stat")
            (if (f.exists()) parse(f.readText()) else null) ?: runCatching { of(t.id, TripStore.samples(c, t.id)).also { f.writeText(it.line()) } }.getOrNull()
        }
    }
}

/** The 12 V battery's own voltage. Above this the car is already charging it, so the reading says nothing about its health. */
const val AUX_CHARGING_V = 13.0

/** Every trip in the last 7 days (at least 3) ended with the cells more than 40 mV apart. */
fun spreadAlert(trips: List<TripSummary>, stats: Map<Long, TripStats>, now: Long = System.currentTimeMillis()): Boolean {
    val week = trips.filter { it.start > now - 7 * 86_400_000L }.mapNotNull { stats[it.id]?.spreadMv?.takeIf { v -> !v.isNaN() } }
    return week.size >= 3 && week.all { it > 40.5 }
}

/** The last three switch-on readings were all under 12.2 V. */
fun auxAlert(onReadings: List<Double>) = onReadings.size >= 3 && onReadings.take(3).all { it < 12.2 }

object CareAlerts {
    /** After each trip: notify about drifting cells, a weak 12 V battery, or a job coming due. Each alert at most once a fortnight. */
    fun check(c: Context, odo: Int?) {
        val trips = TripStore.list(c)
        val stats = TripStats.all(c, trips.take(40)).associateBy { it.id }
        val on = trips.mapNotNull { stats[it.id]?.auxOn?.takeIf { v -> !v.isNaN() && v < AUX_CHARGING_V } }
        val now = System.currentTimeMillis()
        if (spreadAlert(trips, stats, now)) post(c, "spread", 1, "Battery cells are drifting apart",
            "The cells have ended every trip this week more than 40 mV apart. See Maintenance → Battery.")
        if (auxAlert(on)) post(c, "aux", 2, "12 V battery looks weak", "It read ${f(on.first())} V at switch-on. Have it tested.")
        Logbook.reminders(Logbook.list(c)).filter { it.soon(odo, now) }.forEachIndexed { i, r ->
            val left = r.kmLeft(odo)?.let { if (it <= 0) "due now" else "due in ${"%,d".format(it)} km" }
                ?: r.daysLeft(now)?.let { if (it <= 0) "due now" else "due in $it days" } ?: "due soon"
            post(c, "due-${r.key}-${r.last.id}", 3 + i, "${r.name} $left", "Last done ${dayFmt(r.last.date)}. See Maintenance.")
        }
    }

    private fun post(c: Context, key: String, id: Int, title: String, text: String) {
        val p = c.getSharedPreferences("care", Context.MODE_PRIVATE)
        if (System.currentTimeMillis() - p.getLong(key, 0) < 14 * 86_400_000L) return
        val nm = c.getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel("care", "Maintenance", NotificationManager.IMPORTANCE_DEFAULT))
        nm.notify(100 + id, Notification.Builder(c, "care").setContentTitle(title).setContentText(text)
            .setStyle(Notification.BigTextStyle().bigText(text)).setSmallIcon(R.drawable.ic_bolt).setAutoCancel(true)
            .setContentIntent(PendingIntent.getActivity(c, 0, Intent(c, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)).build())
        p.edit().putLong(key, System.currentTimeMillis()).apply()
    }
}

fun dayFmt(t: Long): String = SimpleDateFormat("d MMM yyyy", Locale.getDefault()).format(Date(t))
private fun km(v: Int) = "%,d".format(v)

// ---------- Screen ----------

@Composable
fun MaintenanceScreen(car: CarData, startPart: Int = 0, startOpen: Long? = null) {
    val ctx = LocalContext.current
    var part by rememberSaveable { mutableIntStateOf(startPart) }
    var edits by remember { mutableIntStateOf(0) }
    val log = remember(edits) { Logbook.list(ctx) }
    var editing by remember { mutableStateOf<LogEntry?>(null) }
    var openId by rememberSaveable { mutableStateOf(startOpen) }
    val odo = car.odoKm
    fun saved(e: LogEntry?) { editing = null; edits++ ; if (e == null) openId = null }

    androidx.activity.compose.BackHandler(openId != null) { openId = null }
    val open = log.firstOrNull { it.id == openId }
    Box(Modifier.fillMaxSize()) {
        if (open != null) ServiceVisit(open, { openId = null }) { editing = open }
        else Screen {
            Header("Maintenance", odo?.let { "Odometer ${km(it)} km" })
            Segments(listOf("Battery", "Car logs", "Service"), part) { part = it }
            when (part) {
                0 -> BatteryPart(car, log)
                1 -> CarLogs(log, odo) { editing = it }
                else -> ServiceList(log, odo) { openId = it.id }
            }
            if (part > 0) Spacer(Modifier.height(72.dp))
        }
        if (part > 0 && open == null) Text("+ Add", color = Bg, fontSize = 15.sp, fontWeight = FontWeight.Medium,
            modifier = Modifier.align(Alignment.BottomEnd).padding(16.dp).clip(RoundedCornerShape(16.dp)).background(Blue)
                .clickable { editing = newEntry(if (part == 1) "rotation" else "service", odo, log) }.padding(horizontal = 18.dp, vertical = 14.dp))
    }
    editing?.let { e ->
        if (e.kind == "service") EditService(e, log.any { it.id == e.id }, { editing = null }, { Logbook.save(ctx, it); saved(it) }) { Logbook.delete(ctx, e.id); saved(null) }
        else EditCarLog(e, log.any { it.id == e.id }, { editing = null }, { Logbook.save(ctx, it); saved(it) }) { Logbook.delete(ctx, e.id); saved(null) }
    }
}

private fun newEntry(kind: String, odo: Int?, log: List<LogEntry>): LogEntry {
    val (k, m) = Logbook.DEFAULTS[kind] ?: (null to null)
    // keep the interval the owner set last time
    val prev = log.filter { it.kind == kind }.maxByOrNull { it.date }
    val n = log.count { it.kind == "service" } + 1
    return LogEntry(System.currentTimeMillis(), kind, System.currentTimeMillis(), odo, null,
        title = if (kind == "service") "${n}${ordinal(n)} service" else "",
        everyKm = prev?.everyKm ?: k, everyMonths = prev?.everyMonths ?: m, place = prev?.place.orEmpty().takeIf { kind == "service" }.orEmpty())
}

private fun ordinal(n: Int) = if (n % 100 in 11..13) "th" else when (n % 10) { 1 -> "st"; 2 -> "nd"; 3 -> "rd"; else -> "th" }

@Composable
private fun Row2(title: String, sub: String, right: String, onClick: (() -> Unit)? = null) = Row(
    Modifier.fillMaxWidth().let { if (onClick != null) it.clickable(onClick = onClick) else it }.padding(vertical = 2.dp),
    verticalAlignment = Alignment.CenterVertically,
) {
    Column(Modifier.weight(1f)) { Text(title, color = Ink, fontSize = 15.sp); if (sub.isNotEmpty()) Note(sub) }
    Text(right, color = Ink, fontSize = 17.sp, fontWeight = FontWeight.Light, modifier = Modifier.padding(start = 12.dp))
}

@Composable
private fun Divider() = Box(Modifier.fillMaxWidth().height(1.dp).background(Color(0xFF222222)))

@Composable
private fun Caption(s: String) = Text(s.uppercase(), color = Dim, fontSize = 12.sp, letterSpacing = 1.2.sp, fontWeight = FontWeight.Medium, modifier = Modifier.padding(top = 6.dp, start = 4.dp))

@Composable
private fun UsedBar(frac: Float, warn: Boolean) = Canvas(Modifier.fillMaxWidth().height(6.dp)) {
    drawRoundRect(Edge, cornerRadius = androidx.compose.ui.geometry.CornerRadius(size.height / 2))
    drawRoundRect(if (warn) Amber else Ink, size = size.copy(width = size.width * frac), cornerRadius = androidx.compose.ui.geometry.CornerRadius(size.height / 2))
}

private fun rs(v: Double?) = v?.let { "₹" + rupees(it) } ?: "–"
private fun entrySub(e: LogEntry) = listOfNotNull(dayFmt(e.date), e.odo?.let { "${km(it)} km" }, e.note.takeIf { it.isNotBlank() }).joinToString(" · ")

// ---------- Car logs ----------

@Composable
private fun CarLogs(log: List<LogEntry>, odo: Int?, edit: (LogEntry) -> Unit) {
    val now = System.currentTimeMillis()
    val jobs = log.filter { it.kind != "service" }
    val due = Logbook.reminders(log).filter { it.key != "service" }
    if (jobs.isEmpty()) { Panel { Note("Log tyre rotations, new tyres, 12 V battery swaps, coolant and anything else done to the car. Each entry can remind you when the next one is due, by km or by time.") }; return }
    if (due.isNotEmpty()) Panel("Coming up") { due.forEach { r -> ReminderRow(r, odo, now) } }
    listOf("Tyres" to setOf("rotation", "tyres"), "12 V battery" to setOf("battery12v"), "Coolant" to setOf("coolant"), "Other" to setOf("other")).forEach { (cap, kinds) ->
        val l = jobs.filter { it.kind in kinds }; if (l.isEmpty()) return@forEach
        Caption(cap)
        Panel {
            l.forEachIndexed { i, e ->
                if (i > 0) Divider()
                val t = when (e.kind) { "rotation" -> "Rotation"; "battery12v" -> e.title.ifBlank { "Replaced" }; "coolant" -> e.title.ifBlank { "Coolant changed" }; else -> e.label }
                Row2(t, entrySub(e), rs(e.total)) { edit(e) }
            }
        }
    }
    Note("₹${rupees(jobs.sumOf { it.total ?: 0.0 })} logged in total. Tap an entry to change or delete it.")
}

@Composable
private fun ReminderRow(r: Reminder, odo: Int?, now: Long) = Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
    val kmLeft = r.kmLeft(odo); val days = r.daysLeft(now)
    val every = listOfNotNull(r.last.everyKm?.let { "Every ${km(it)} km" }, r.last.everyMonths?.let { if (it % 12 == 0) "every ${it / 12} ${if (it == 12) "year" else "years"}" else "every $it months" })
        .joinToString(" or ").replaceFirstChar { it.uppercase() }
    val last = r.last.odo?.takeIf { r.last.everyKm != null }?.let { "last at ${km(it)} km" } ?: "last ${dayFmt(r.last.date)}"
    val (v, u) = when {
        kmLeft != null && (days == null || kmLeft < days * 40) -> if (kmLeft <= 0) "Due" to "now" else km(kmLeft) to "km"
        days != null -> when { days <= 0 -> "Due" to "now"; days < 60 -> "$days" to "days"; else -> "${(days / 30.4).roundToInt()}" to "months" }
        else -> "–" to ""
    }
    Row(verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) { Text(r.name, color = Ink, fontSize = 15.sp); Note("$every · $last") }
        Text(v, color = if (r.soon(odo, now)) Amber else Ink, fontSize = 20.sp, fontWeight = FontWeight.Light)
        if (u.isNotEmpty()) Text(" $u", color = Dim, fontSize = 13.sp)
    }
    UsedBar(r.used(odo, now), r.soon(odo, now))
}

// ---------- Service ----------

@Composable
private fun ServiceList(log: List<LogEntry>, odo: Int?, open: (LogEntry) -> Unit) {
    val now = System.currentTimeMillis()
    val visits = log.filter { it.kind == "service" }
    if (visits.isEmpty()) { Panel { Note("Log each service visit with what it cost, and if you like, item by item. Kona Trips then tells you when the next one is due.") }; return }
    Logbook.reminders(log).firstOrNull { it.key == "service" }?.let { r ->
        Panel("Next service") {
            val kmLeft = r.kmLeft(odo)
            Row {
                if (r.dueKm != null) Stat("In", kmLeft?.let { if (it <= 0) "Due" else km(it) } ?: "–", if ((kmLeft ?: 1) > 0) "km" else "now", Modifier.weight(1f), big = true,
                    color = if (r.soon(odo, now)) Amber else Ink)
                r.dueDate?.let { Stat(if (r.dueKm != null) "Or by" else "By", SimpleDateFormat("MMM", Locale.getDefault()).format(Date(it)),
                    SimpleDateFormat("yyyy", Locale.getDefault()).format(Date(it)), Modifier.weight(1f), big = true) }
            }
            UsedBar(r.used(odo, now), r.soon(odo, now))
            Note(listOfNotNull(r.last.everyKm?.let { "Every ${km(it)} km" }, r.last.everyMonths?.let { "$it months" }).joinToString(" or ") +
                (if (r.dueKm != null && r.dueDate != null) ", whichever comes first." else ".") + " Change it in the latest service.")
        }
    }
    Panel {
        val spent = visits.sumOf { it.total ?: 0.0 }
        val kmSpan = visits.mapNotNull { it.odo }.let { if (odo != null) it + odo else it }.let { if (it.size >= 2) it.max() - it.min() else 0 }
        Row {
            Stat("Spent on service", "₹" + rupees(spent), "", Modifier.weight(1.3f))
            Stat("Per km", if (kmSpan > 500) "₹" + f(spent / kmSpan, 2) else "–", "", Modifier.weight(1f))
            Stat("Visits", "${visits.size}", "", Modifier.weight(.7f))
        }
    }
    visits.groupBy { Calendar.getInstance().apply { timeInMillis = it.date }.get(Calendar.YEAR) }.forEach { (y, l) ->
        Caption("$y")
        Panel {
            l.forEachIndexed { i, e ->
                if (i > 0) Divider()
                Row2(e.label, listOfNotNull(dayFmt(e.date), e.odo?.let { "${km(it)} km" }, e.place.takeIf { it.isNotBlank() },
                    e.items.size.takeIf { it > 0 }?.let { "$it ${if (it == 1) "item" else "items"}" }).joinToString(" · "), rs(e.total)) { open(e) }
            }
        }
    }
}

@Composable
private fun ServiceVisit(e: LogEntry, back: () -> Unit, edit: () -> Unit) = Screen {
    Text("‹ Service", color = Ink, fontSize = 15.sp, modifier = Modifier.clickable(onClick = back).padding(vertical = 6.dp))
    Header(e.label, listOfNotNull(SimpleDateFormat("EEE d MMM yyyy", Locale.getDefault()).format(Date(e.date)), e.place.takeIf { it.isNotBlank() }).joinToString(" · "))
    Panel { Row {
        Stat("Total", rs(e.total), "", Modifier.weight(1f), big = true)
        Stat("Odometer", e.odo?.let { km(it) } ?: "–", "km", Modifier.weight(1f), big = true)
    } }
    if (e.items.isNotEmpty()) Panel("Items") {
        val rest = (e.cost ?: 0.0) - e.items.sumOf { it.cost }
        val rows = e.items + listOfNotNull(LineItem("Other", false, rest).takeIf { e.cost != null && rest >= 1 })
        rows.forEachIndexed { i, it -> if (i > 0) Divider(); Row2(it.name, if (it.name == "Other" && it === rows.last() && rest >= 1) "Not itemised" else if (it.labour) "Labour" else "Parts", rs(it.cost)) }
        Row {
            Stat("Parts", rs(e.items.filter { !it.labour }.sumOf { it.cost }), "", Modifier.weight(1f))
            Stat("Labour", rs(e.items.filter { it.labour }.sumOf { it.cost }), "", Modifier.weight(1f))
        }
    }
    if (e.note.isNotBlank()) Panel("Note") { Text(e.note, color = Soft, fontSize = 14.sp) }
    androidx.compose.material3.OutlinedButton(edit, Modifier.fillMaxWidth()) { Text("Edit", color = Ink) }
}

// ---------- Editors ----------

@Composable
private fun DateField(t: Long, modifier: Modifier = Modifier, set: (Long) -> Unit) {
    val ctx = LocalContext.current
    Column(modifier.clip(RoundedCornerShape(4.dp)).background(Color(0xFF0B0B0B)).clickable {
        val c = Calendar.getInstance().apply { timeInMillis = t }
        DatePickerDialog(ctx, { _, y, m, d -> set(Calendar.getInstance().apply { set(y, m, d, 12, 0, 0) }.timeInMillis) },
            c.get(Calendar.YEAR), c.get(Calendar.MONTH), c.get(Calendar.DAY_OF_MONTH)).apply { datePicker.maxDate = System.currentTimeMillis() }.show()
    }.padding(horizontal = 14.dp, vertical = 10.dp)) {
        Text("Date", color = Dim, fontSize = 12.sp); Text(dayFmt(t), color = Ink, fontSize = 16.sp)
    }
}

@Composable
private fun NumField(label: String, v: String, modifier: Modifier = Modifier, prefix: String? = null, decimal: Boolean = false, set: (String) -> Unit) =
    OutlinedTextField(v, { s -> set(s.filter { it.isDigit() || (decimal && it == '.') }) }, modifier, label = { Text(label) }, singleLine = true,
        prefix = prefix?.let { { Text(it) } }, keyboardOptions = KeyboardOptions(keyboardType = if (decimal) KeyboardType.Decimal else KeyboardType.Number))

@Composable
private fun EditorDialog(title: String, exists: Boolean, dismiss: () -> Unit, save: () -> Unit, delete: () -> Unit, body: @Composable () -> Unit) {
    var sure by remember { mutableStateOf(false) }
    AlertDialog(
        onDismissRequest = dismiss, containerColor = CardC,
        title = { Text(title, color = Ink, fontSize = 18.sp) },
        text = { Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) { body() } },
        confirmButton = { TextButton(save) { Text("Save", color = Ink) } },
        dismissButton = {
            Row {
                if (exists) TextButton({ if (sure) delete() else sure = true }) { Text(if (sure) "Tap again to delete" else "Delete", color = if (sure) Red else Dim) }
                TextButton(dismiss) { Text("Cancel", color = Dim) }
            }
        },
    )
}

@Composable
private fun Reminds(km: String, months: String, setKm: (String) -> Unit, setMonths: (String) -> Unit) {
    Text("Remind me (leave empty for no reminder)", color = Dim, fontSize = 13.sp)
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        NumField("Every km", km, Modifier.weight(1f), set = setKm)
        NumField("Or months", months, Modifier.weight(1f), set = setMonths)
    }
}

@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
private fun EditCarLog(e: LogEntry, exists: Boolean, dismiss: () -> Unit, save: (LogEntry) -> Unit, delete: () -> Unit) {
    var kind by remember { mutableStateOf(e.kind) }
    var title by remember { mutableStateOf(e.title) }
    var date by remember { mutableStateOf(e.date) }
    var odo by remember { mutableStateOf(e.odo?.toString() ?: "") }
    var cost by remember { mutableStateOf(e.cost?.let { f(it, 0) } ?: "") }
    var note by remember { mutableStateOf(e.note) }
    var everyKm by remember { mutableStateOf(e.everyKm?.toString() ?: "") }
    var everyMonths by remember { mutableStateOf(e.everyMonths?.toString() ?: "") }
    EditorDialog(if (exists) "Edit entry" else "New entry", exists, dismiss, {
        save(e.copy(kind = kind, title = title.trim(), date = date, odo = odo.toIntOrNull(), cost = cost.toDoubleOrNull(), note = note.trim(),
            everyKm = everyKm.toIntOrNull()?.takeIf { it > 0 }, everyMonths = everyMonths.toIntOrNull()?.takeIf { it > 0 }))
    }, delete) {
        androidx.compose.foundation.layout.FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Logbook.KINDS.filterKeys { it != "service" }.forEach { (k, name) ->
                FilterChip(kind == k, {
                    if (kind != k) { kind = k; Logbook.DEFAULTS[k]?.let { (a, b) -> everyKm = a?.toString() ?: ""; everyMonths = b?.toString() ?: "" } }
                }, { Text(name) })
            }
        }
        if (kind in setOf("tyres", "other", "battery12v", "coolant")) OutlinedTextField(title, { title = it.take(40) }, label = {
            Text(when (kind) { "tyres" -> "What (e.g. 4 new tyres)"; "other" -> "What was done"; else -> "Title (optional)" })
        }, singleLine = true)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            DateField(date, Modifier.weight(1f)) { date = it }
            NumField("Odometer", odo, Modifier.weight(1f)) { odo = it }
        }
        NumField("Cost", cost, prefix = "₹ ", decimal = true) { cost = it }
        OutlinedTextField(note, { note = it.take(80) }, label = { Text("Note (brand, shop…)") }, singleLine = true)
        Reminds(everyKm, everyMonths, { everyKm = it }, { everyMonths = it })
    }
}

@Composable
private fun EditService(e: LogEntry, exists: Boolean, dismiss: () -> Unit, save: (LogEntry) -> Unit, delete: () -> Unit) {
    var title by remember { mutableStateOf(e.title) }
    var date by remember { mutableStateOf(e.date) }
    var odo by remember { mutableStateOf(e.odo?.toString() ?: "") }
    var place by remember { mutableStateOf(e.place) }
    var cost by remember { mutableStateOf(e.cost?.let { f(it, 0) } ?: "") }
    var note by remember { mutableStateOf(e.note) }
    val items = remember { mutableStateListOf<Triple<String, Boolean, String>>().apply { addAll(e.items.map { Triple(it.name, it.labour, f(it.cost, 0)) }) } }
    var everyKm by remember { mutableStateOf(e.everyKm?.toString() ?: "") }
    var everyMonths by remember { mutableStateOf(e.everyMonths?.toString() ?: "") }
    EditorDialog(if (exists) "Edit service" else "New service", exists, dismiss, {
        save(e.copy(title = title.trim(), date = date, odo = odo.toIntOrNull(), place = place.trim(), cost = cost.toDoubleOrNull(), note = note.trim(),
            items = items.filter { it.first.isNotBlank() }.map { LineItem(it.first.trim(), it.second, it.third.toDoubleOrNull() ?: 0.0) },
            everyKm = everyKm.toIntOrNull()?.takeIf { it > 0 }, everyMonths = everyMonths.toIntOrNull()?.takeIf { it > 0 }))
    }, delete) {
        OutlinedTextField(title, { title = it.take(40) }, label = { Text("Title") }, singleLine = true)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            DateField(date, Modifier.weight(1f)) { date = it }
            NumField("Odometer", odo, Modifier.weight(1f)) { odo = it }
        }
        OutlinedTextField(place, { place = it.take(40) }, label = { Text("Where") }, singleLine = true)
        NumField("Total paid", cost, prefix = "₹ ", decimal = true) { cost = it }
        Text("Items (optional)", color = Dim, fontSize = 13.sp)
        items.forEachIndexed { i, (name, labour, c) ->
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                OutlinedTextField(name, { items[i] = Triple(it.take(40), labour, c) }, Modifier.weight(1.6f), label = { Text("Item") }, singleLine = true)
                NumField("₹", c, Modifier.weight(1f), decimal = true) { items[i] = Triple(name, labour, it) }
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                FilterChip(!labour, { items[i] = Triple(name, false, c) }, { Text("Parts") }); Spacer(Modifier.width(6.dp))
                FilterChip(labour, { items[i] = Triple(name, true, c) }, { Text("Labour") }); Spacer(Modifier.weight(1f))
                TextButton({ items.removeAt(i) }) { Text("Remove", color = Dim) }
            }
        }
        TextButton({ items.add(Triple("", false, "")) }) { Text("+ Add item", color = Ink) }
        val sum = items.sumOf { it.third.toDoubleOrNull() ?: 0.0 }; val total = cost.toDoubleOrNull()
        if (items.isNotEmpty()) Note(when {
            total == null -> "No total typed, so the items (₹${rupees(sum)}) are the total."
            sum < total - 0.5 -> "Items add up to ₹${rupees(sum)} of ₹${rupees(total)}. The rest shows as “Other”."
            sum > total + 0.5 -> "Items add up to ₹${rupees(sum)}, more than the ₹${rupees(total)} paid."
            else -> "Items add up to the total."
        })
        OutlinedTextField(note, { note = it.take(200) }, label = { Text("Note") })
        Reminds(everyKm, everyMonths, { everyKm = it }, { everyMonths = it })
    }
}

// ---------- Battery: cell balance and the 12 V battery over time ----------

@Composable
private fun BatteryPart(car: CarData, log: List<LogEntry>) {
    val ctx = LocalContext.current
    val data by produceState<Pair<List<TripSummary>, List<TripStats>>?>(null) {
        value = withContext(Dispatchers.IO) { TripStore.list(ctx).let { it to TripStats.all(ctx, it) } }
    }
    val now = System.currentTimeMillis(); val from = now - 90 * 86_400_000L
    val trips = data?.first.orEmpty(); val stats = data?.second.orEmpty().associateBy { it.id }
    val recent = trips.filter { it.start >= from }.sortedBy { it.start }

    Panel("Cell balance") {
        val cells = car.cells.filterNotNull()
        val spread = if (cells.size > 10) (cells.max() - cells.min()) * 1000 else car.cellMaxV?.let { hi -> car.cellMinV?.let { (hi - it) * 1000 } }
        val alert = spreadAlert(trips, stats, now)
        Row(verticalAlignment = Alignment.Bottom) {
            Stat("Spread now", spread?.roundToInt()?.toString() ?: "–", "mV", Modifier.weight(1.1f), big = true, color = if (alert || (spread ?: 0.0) > 40.5) Amber else Ink)
            if (cells.size > 10) {
                val lo = car.cells.indexOfFirst { it == cells.min() } + 1; val hi = car.cells.indexOfFirst { it == cells.max() } + 1
                Stat("Lowest", "%.2f".format(cells.min()), "V · #$lo", Modifier.weight(1f))
                Stat("Highest", "%.2f".format(cells.max()), "V · #$hi", Modifier.weight(1f))
            }
        }
        if (alert) {
            val lo = cells.takeIf { it.size > 10 }?.let { c -> car.cells.indexOfFirst { it == c.min() } + 1 }
            Row(Modifier.fillMaxWidth()) {
                Box(Modifier.width(3.dp).height(64.dp).background(Amber))
                Text("The cells ended every trip this week more than 40 mV apart" + (lo?.let { ", with cell #$it lowest now" } ?: "") +
                    ". Charge to 100% and leave it plugged in for an hour so the car can balance them. If it stays above 40 mV, show this screen at the service centre.",
                    color = Ink, fontSize = 13.sp, lineHeight = 18.sp, modifier = Modifier.padding(start = 12.dp))
            }
        }
        if (cells.size > 10) CellMap(car.cells)
        val pts = recent.mapNotNull { t -> stats[t.id]?.spreadMv?.takeIf { !it.isNaN() }?.let { t.end to it } }
        Text("SPREAD OVER 90 DAYS, mV", color = Dim, fontSize = 11.sp, letterSpacing = 1.sp)
        if (data == null) Note("Reading your trips…")
        else if (pts.isEmpty()) Note("Appears after your first trip with the dongle connected.")
        else TrendChart(pts, from, now, limit = 40.0, limitLabel = "check above 40", yt = (0..maxOf(60, ((pts.maxOf { it.second } + 19) / 20).toInt() * 20) step 20).map { it.toDouble() }, steps = true)
        Note("Highest minus lowest cell at the end of each trip. The car reports cells in 20 mV steps, so the line moves in steps. Under 40 mV is healthy; you'll get a notification if it stays above 40 mV for a week.")
    }

    Panel("12 V battery") {
        val on = recent.mapNotNull { t -> stats[t.id]?.auxOn?.takeIf { !it.isNaN() && it < AUX_CHARGING_V }?.let { t.end to it } }
        val lastOn = on.lastOrNull()?.second
        val weak = auxAlert(on.map { it.second }.reversed())
        Row {
            Stat("At last switch-on", lastOn?.let { f(it) } ?: "–", "V", Modifier.weight(1f), big = true, color = if (weak) Amber else Ink)
            Stat("Now", car.auxV?.let { f(it) } ?: "–", "V", Modifier.weight(1f), big = true)
        }
        Note(when {
            weak -> "Weak. It has read under 12.2 V at the last three switch-ons. Have it tested; a weak 12 V battery can stop the car from starting."
            lastOn != null && lastOn >= 12.4 -> "Healthy. While the car is on it charges the 12 V battery, so “Now” reads high. The switch-on reading is the one that shows its health."
            lastOn != null -> "A little low. Short trips and long parking pull it down; watch whether it recovers."
            else -> "The car starts charging the 12 V battery within seconds of switching on, so the first reading is often already above 13 V. A switch-on reading shows here when the dongle catches one."
        })
        if (on.isNotEmpty()) {
            Text("SWITCH-ON VOLTAGE, LAST 90 DAYS, V", color = Dim, fontSize = 11.sp, letterSpacing = 1.sp)
            TrendChart(on, from, now, limit = 12.2, limitLabel = "weak below 12.2", yt = listOf(11.0, 11.5, 12.0, 12.5, 13.0).filter { it >= minOf(11.5, on.minOf { it.second } - .4) }, steps = false)
        }
        val replaced = log.filter { it.kind == "battery12v" }.maxByOrNull { it.date }
        Row {
            Stat("90-day average", if (on.isEmpty()) "–" else f(on.map { it.second }.average()), "V", Modifier.weight(1f))
            Stat("Lowest", on.minOfOrNull { it.second }?.let { f(it) } ?: "–", "V", Modifier.weight(1f))
            Stat("Age", replaced?.let { ageFmt(now - it.date) } ?: "–", "", Modifier.weight(1f))
        }
        Note((if (replaced == null) "Log your 12 V battery under Car logs to see its age. " else "Age is from your last 12 V replacement under Car logs. ") +
            "12.4 V or more at switch-on is healthy; if it stays below 12.2 V you'll get a warning. 12 V batteries usually last 3 to 5 years.")
    }
}

private fun ageFmt(ms: Long): String { val m = (ms / (30.44 * 86_400_000)).toInt(); return if (m < 12) "$m m" else "${m / 12} y ${m % 12} m" }

/** Dots (or a stepped line) over time with labelled y axis, months along x and a dashed amber limit line. */
@Composable
private fun TrendChart(pts: List<Pair<Long, Double>>, from: Long, to: Long, limit: Double, limitLabel: String, yt: List<Double>, steps: Boolean) {
    val paint = remember { Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Dim.toArgb() } }
    val amber = remember { Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Amber.toArgb() } }
    Canvas(Modifier.fillMaxWidth().height(150.dp)) {
        paint.textSize = 11.sp.toPx(); amber.textSize = 11.sp.toPx()
        val left = 34.dp.toPx(); val top = 8.dp.toPx(); val bottom = size.height - 20.dp.toPx()
        val lo = yt.first(); val hi = yt.last()
        fun y(v: Double) = (bottom - (v - lo) / (hi - lo) * (bottom - top)).toFloat()
        fun x(t: Long) = left + (size.width - left) * ((t - from).toFloat() / (to - from))
        val step = if (yt.size > 1) yt[1] - yt[0] else 1.0
        yt.forEach { v ->
            drawLine(if (v == lo) Color(0xFF555555) else Edge, Offset(left, y(v)), Offset(size.width, y(v)), 1.5f)
            val s = if (step >= 1) v.roundToInt().toString() else "%.1f".format(v)
            drawContext.canvas.nativeCanvas.drawText(s, left - 6.dp.toPx() - paint.measureText(s), y(v) + 4.dp.toPx(), paint)
        }
        drawLine(Amber.copy(alpha = .8f), Offset(left, y(limit)), Offset(size.width, y(limit)), 1.5f, pathEffect = PathEffect.dashPathEffect(floatArrayOf(10f, 10f)))
        // label on the healthy side's far side: above an upper limit, below a lower one
        drawContext.canvas.nativeCanvas.drawText(limitLabel, left + 6.dp.toPx(), if (steps) y(limit) - 5.dp.toPx() else y(limit) + 14.dp.toPx(), amber)
        // month labels at each 1st of the month
        val c = Calendar.getInstance().apply { timeInMillis = from; set(Calendar.DAY_OF_MONTH, 1); add(Calendar.MONTH, 1); set(Calendar.HOUR_OF_DAY, 0) }
        while (c.timeInMillis < to - 10 * 86_400_000L) {
            drawContext.canvas.nativeCanvas.drawText(SimpleDateFormat("MMM", Locale.getDefault()).format(c.time), x(c.timeInMillis), size.height - 4.dp.toPx(), paint)
            c.add(Calendar.MONTH, 1)
        }
        drawContext.canvas.nativeCanvas.drawText("Today", size.width - paint.measureText("Today"), size.height - 4.dp.toPx(), paint)
        if (steps) {
            val p = Path(); pts.forEachIndexed { i, (t, v) -> if (i == 0) p.moveTo(x(t), y(v)) else { p.lineTo(x(t), y(pts[i - 1].second)); p.lineTo(x(t), y(v)) } }
            p.lineTo(size.width, y(pts.last().second))
            drawPath(p, Ink, style = Stroke(2.dp.toPx()))
            if (pts.last().second > limit) drawCircle(Amber, 4.dp.toPx(), Offset(size.width - 4.dp.toPx(), y(pts.last().second)))
        } else pts.forEach { (t, v) -> drawCircle(if (v < limit) Amber else Ink, 3.dp.toPx(), Offset(x(t), y(v))) }
    }
}

// ---------- Efficiency by speed (Trips tab) ----------

/** kWh/100 km per speed band from every trip, with full-charge range and km driven in each band. */
@Composable
fun SpeedEfficiency(trips: List<TripSummary>, soh: Double?) {
    val ctx = LocalContext.current
    val stats by produceState<List<TripStats>?>(null, trips) { value = withContext(Dispatchers.IO) { TripStats.all(ctx, trips) } }
    var temp by rememberSaveable { mutableIntStateOf(0) } // 0 all, 1 below 25°, 2 25° and above
    Panel("Efficiency by speed") {
        val s = stats
        if (s == null) { Note("Reading your trips…"); return@Panel }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            listOf("All", "Below 25°", "25° and above").forEachIndexed { i, n -> Chip(n, if (temp == i) Ink else Dim, Modifier.clickable { temp = i }) }
        }
        val outC = trips.associate { it.id to it.outdoorC }
        val use = s.filter { st -> val c = outC[st.id] ?: Double.NaN; when (temp) { 1 -> c < 25; 2 -> c >= 25; else -> true } }
        val n = SPEED_BANDS.size
        val km = DoubleArray(n) { i -> use.sumOf { it.km[i] } }; val kwh = DoubleArray(n) { i -> use.sumOf { it.kwh[i] } }
        val per = List(n) { i -> if (km[i] >= 1) kwh[i] / km[i] * 100 else Double.NaN }
        if (per.all { it.isNaN() }) { Note(if (temp == 0) "Appears after your first trip with GPS speed." else "No trips at these temperatures yet."); return@Panel }
        SpeedBars(per, km, kwhLeft(100.0, soh))
        val best = per.indices.filter { km[it] >= 10 && !per[it].isNaN() }.minByOrNull { per[it] }
        Note("Speed in km/h. Under each band: full-charge range in km, then km driven at that speed. " +
            (best?.let { "Your most efficient speed is ${bandName(it)} km/h. " } ?: "") +
            "Faded bars have under 10 km behind them. Time standing still isn't counted.")
    }
}

private fun bandName(i: Int) = if (i == SPEED_BANDS.lastIndex) "${SPEED_BANDS[i]}+" else "${SPEED_BANDS[i]}–${SPEED_BANDS[i + 1]}"

@Composable
private fun SpeedBars(per: List<Double>, km: DoubleArray, fullKwh: Double) {
    val dim = remember { Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Dim.toArgb() } }
    val ink = remember { Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Ink.toArgb() } }
    val yt = remember(per) { ticks(0.0, (per.filter { !it.isNaN() }.maxOrNull() ?: 20.0) * 1.12, 4) }
    Canvas(Modifier.fillMaxWidth().height(290.dp)) {
        dim.textSize = 11.sp.toPx(); ink.textSize = 12.sp.toPx()
        val left = 30.dp.toPx(); val top = 18.dp.toPx(); val base = size.height - 64.dp.toPx()
        val hi = yt.last(); val col = (size.width - left) / per.size
        fun y(v: Double) = (base - v / hi * (base - top)).toFloat()
        drawContext.canvas.nativeCanvas.drawText("kWh/100 km", 0f, 10.dp.toPx(), dim)
        yt.drop(1).forEach { v ->
            drawLine(Edge, Offset(left, y(v)), Offset(size.width, y(v)), 1.5f)
            val s = v.roundToInt().toString(); drawContext.canvas.nativeCanvas.drawText(s, left - 6.dp.toPx() - dim.measureText(s), y(v) + 4.dp.toPx(), dim)
        }
        drawLine(Color(0xFF555555), Offset(left, base), Offset(size.width, base), 2f)
        fun center(s: String, cx: Float, yy: Float, p: Paint) = drawContext.canvas.nativeCanvas.drawText(s, cx - p.measureText(s) / 2, yy, p)
        per.forEachIndexed { i, v ->
            val cx = left + col * (i + .5f); val w = col * .72f
            val faint = km[i] < 10
            if (!v.isNaN()) {
                drawRoundRect(consColor(v).copy(alpha = if (faint) .35f else 1f), Offset(cx - w / 2, y(v)), androidx.compose.ui.geometry.Size(w, base - y(v)),
                    androidx.compose.ui.geometry.CornerRadius(6.dp.toPx()))
                center(f(v), cx, y(v) - 6.dp.toPx(), if (faint) dim else ink)
            }
            center(bandName(i), cx, base + 16.dp.toPx(), dim)
            center(if (v.isNaN() || v <= 0) "–" else "${(fullKwh / v * 100).roundToInt()}", cx, base + 38.dp.toPx(), if (faint) dim else ink)
            center(if (km[i] < 1) "–" else km[i].roundToInt().toString(), cx, base + 56.dp.toPx(), dim)
        }
    }
}
