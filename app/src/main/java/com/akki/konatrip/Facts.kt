package com.akki.konatrip

import android.content.Context
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.platform.LocalContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import kotlin.math.roundToInt

// What the pages say, worked out from recorded drives and charges. Everything here is null or empty until there is enough to say it.

private const val DAY = 86_400_000L

/** How a drive compares with your usual. */
enum class Load(val word: String) { LIGHT("Light"), USUAL("Usual"), HEAVY("Heavy"); val color get() = when (this) { LIGHT -> Green; USUAL -> pal.usual; HEAVY -> Amber } }
fun loadOf(per100: Double, usual: Double) = if (per100.isNaN() || usual.isNaN()) Load.USUAL else if (per100 < usual * .93) Load.LIGHT else if (per100 > usual * 1.07) Load.HEAVY else Load.USUAL

/** Km you drive on an average day of the last 30, parked days counted; null until three drives over at least four days. */
fun dayKm(trips: List<TripSummary>, now: Long = System.currentTimeMillis()): Double? {
    val t = trips.filter { it.start > now - 30 * DAY }; if (t.size < 3) return null
    val days = ((now - t.minOf { it.start }) / DAY.toDouble()).coerceAtLeast(1.0); return if (days < 4) null else t.sumOf { it.km } / days
}

/** The battery shared out over the coming days. [days] = (name, km), then [spare] km kept back, all out of [full] km on a full battery. */
class Plan(val days: List<Pair<String, Double>>, val spare: Double, val full: Double, val title: String, val plugIn: String?)
/** The last tenth of the battery. Nobody plans to drive it. */
private const val KEEP = .10

fun plan(soc: Double, rangeKm: Double, usual: Double, today: Double, now: Long = System.currentTimeMillis()): Plan? {
    if (soc <= 0 || rangeKm <= 0 || usual < 1) return null
    val full = rangeKm / soc * 100; var left = rangeKm - full * KEEP; val days = ArrayList<Pair<String, Double>>()
    fun name(i: Int, p: String) = SimpleDateFormat(p, Locale.getDefault()).format(Date(now + i * DAY))
    var i = if (usual - today < 2) 1 else 0; val first = i
    while (days.size < 14) { val need = if (i == 0) usual - today else usual; if (left < need) break; days += name(i, "EEE").take(3) to need; left -= need; i++ }
    val last = i - 1
    val title = when { left < 0 && days.isEmpty() -> "Charge before you drive"; days.isEmpty() -> if (first == 0) "Charge today" else "Charge tonight"; last == 0 -> "Good for today"; last >= 7 -> "Good for ${last + 1} days"; last == 1 -> "Good until tomorrow night"; else -> "Good until ${name(last, "EEEE")} night" }
    return Plan(days, left.coerceAtLeast(0.0) + minOf(rangeKm, full * KEEP), full, title, if (days.isEmpty()) null else if (last == 0) "Plug in tonight" else "Plug in on ${name(last, "EEEE")} night")
}

/** What a full battery gains or loses in km under one condition, against all your drives. Needs 20 km of it and 20 km without. */
fun rangeChanges(all: List<Pair<TripSummary, TripStats>>, fullKwh: Double): List<Pair<String, Double>> {
    val t = all.filter { it.first.km >= 1 && it.first.kwh > 0 }; val km = t.sumOf { it.first.km }; if (km < 40) return emptyList()
    val usual = t.sumOf { it.first.kwh } / km * 100
    fun gain(k: Double, e: Double) = if (k < 20 || km - k < 20 || e <= 0) null else fullKwh / (e / k * 100) * 100 - fullKwh / usual * 100
    fun drives(f: (TripSummary, TripStats) -> Boolean) = t.filter { f(it.first, it.second) }.let { l -> gain(l.sumOf { it.first.km }, l.sumOf { it.first.kwh }) }
    fun speeds(r: IntRange) = gain(t.sumOf { (_, s) -> r.sumOf { s.km[it] } }, t.sumOf { (_, s) -> r.sumOf { s.kwh[it] } })
    val psi = t.map { it.second["psi"] }.filter { !it.isNaN() }.sorted().let { if (it.size < 6) null else it[it.size / 2] }
    return listOfNotNull(
        speeds(4..5)?.let { "Above ${Units.spd(80.0).roundToInt()} ${Units.sU}" to it }, speeds(0..0)?.let { "Crawling under ${Units.spd(20.0).roundToInt()} ${Units.sU}" to it },
        drives { x, _ -> x.outdoorC >= 33 }?.let { "Hot days, ${Units.deg(33.0)} and up" to it }, drives { x, _ -> x.outdoorC < 20 }?.let { "Cool days, under ${Units.deg(20.0)}" to it },
        drives { x, _ -> x.km < 5 }?.let { "Short hops, under ${Units.df(5.0, 0)}" to it }, drives { x, _ -> x.score >= 85 }?.let { "Smooth driving" to it }, drives { x, _ -> x.score < 65 }?.let { "Brisk driving" to it },
        drives { x, _ -> x.climbM - x.descentM > 8 * x.km }?.let { "Climbing" to it }, psi?.let { p -> drives { _, s -> s["psi"] < p - 1.5 }?.let { "Softer tyres" to it } },
    ).filter { kotlin.math.abs(it.second) >= 3 }.sortedByDescending { kotlin.math.abs(it.second) }.take(6).sortedBy { it.second }
}

/** One night or longer parked: when it ended and the % of charge lost each 24 hours. */
class Rest(val end: Long, val perDay: Double)

/** All the battery's facts from the drives of the last 90 days. */
class Facts(trips: List<TripSummary>, stats: List<TripStats>, val charges: List<ChargeSession>, val lows: List<Pair<Long, Int>>, now: Long = System.currentTimeMillis()) {
    private val by = stats.associateBy { it.id }
    private val recent = trips.filter { it.start > now - 90 * DAY }.mapNotNull { t -> by[t.id]?.let { t to it } }.sortedBy { it.first.start }
    val drives = recent.size
    private fun sum(n: String) = DoubleArray(10) { i -> recent.sumOf { it.second.tenths(n)[i].let { v -> if (v.isNaN()) 0.0 else v } } }
    private val drop = sum("dropAt"); private val km = sum("kmAt"); private val kwh = sum("kwhAt")

    /** Km out of every 10 % of charge, at each tenth of the battery; NaN where under 5 % was used. */
    val kmPer10 = DoubleArray(10) { if (drop[it] >= 5 && km[it] > 1) km[it] / drop[it] * 10 else Double.NaN }
    private fun per10(r: IntRange) = r.sumOf { drop[it] }.let { d -> if (d >= 10) r.sumOf { km[it] } / d * 10 else null }
    /** Km per 10 % above half full, and at the bottom: under [lowerUnder] %, where the tenths fall short one after another, or else under 40 %. */
    val upper = per10(5..9); private val short = if (upper == null) 0 else (0..4).takeWhile { kmPer10[it].isNaN() || kmPer10[it] < upper * .72 }.dropLastWhile { kmPer10[it].isNaN() }.size
    private val bottom = per10(0 until short); val lower = bottom ?: per10(0..3); val lowerUnder = if (bottom != null) short * 10 else 40
    /** The battery runs out faster at the bottom than at the top; null = not driven low enough to tell. */
    val fallsAway = if (upper == null || lower == null) null else lower < upper * .72

    /** Energy that came out for every % used, as a part of what a new battery holds. Needs 100 % of charge used. */
    val measured = drop.sum().let { d -> if (d >= 100) (kwh.sum() / d * 100 / CAPACITY_KWH * 100).takeIf { it in 20.0..130.0 } else null }
    /** Average gap between cells at each tenth, mV. */
    val gap = DoubleArray(10) { i -> recent.map { it.second.tenths("gapAt")[i] }.filter { !it.isNaN() }.average() }

    private fun mean(n: String) = recent.map { it.second[n] }.filter { !it.isNaN() }.takeIf { it.isNotEmpty() }?.average()
    val allowHigh = mean("allowHigh"); val allowLow = mean("allowLow")
    val hottest = recent.filter { it.first.start > now - 30 * DAY }.map { it.second["battTop"] }.filter { !it.isNaN() }.maxOrNull()

    /** Volts lost at 100 A in each of the last months with enough hard pulls. */
    val sag: List<Pair<String, Double>> = trips.filter { it.start > now - 183 * DAY }.groupBy { monthOf(it.start) }.toSortedMap().mapNotNull { (m, l) ->
        val s = l.mapNotNull { by[it.id] }; val aa = s.sumOf { it["sagAA"].n() }; if (aa < 20_000) null else MONTHS[m % 12] to s.sumOf { it["sagVA"].n() } / aa * 100 }.filter { it.second in .5..80.0 }

    val rests: List<Rest> = trips.sortedBy { it.start }.zipWithNext().mapNotNull { (a, b) ->
        val h = (b.start - a.end) / 3_600_000.0; val lost = a.socEnd - b.socStart
        if (h < 6 || lost.isNaN() || lost < -.3 || lost > 30 || charges.any { it.end > a.end && it.start < b.start }) null else Rest(b.start, lost.coerceAtLeast(0.0) / h * 24) }.takeLast(14)

    /** Volts at switch-on, oldest first. */
    val aux = recent.mapNotNull { (t, s) -> s.auxOn.takeIf { !it.isNaN() && it < AUX_CHARGING_V }?.let { t.start to it } }
    val auxWeak = auxAlert(aux.map { it.second }.reversed())
    /** The cell that was lowest most often in the last ten drives, how often, and of how many; null under five. */
    val repeat = lows.takeLast(10).let { l -> if (l.size < 5) null else l.groupingBy { it.second }.eachCount().maxBy { it.value }.let { Triple(it.key, it.value, l.size) } }
    val lastFull = charges.firstOrNull { it.socTo >= 98 }?.end
    private fun Double.n() = if (isNaN()) 0.0 else this
}

private fun monthOf(t: Long) = Calendar.getInstance().run { timeInMillis = t; get(Calendar.YEAR) * 12 + get(Calendar.MONTH) }
private val MONTHS get() = java.text.DateFormatSymbols.getInstance().shortMonths

fun facts(c: Context): Facts { val t = TripStore.list(c).filter { it.start > System.currentTimeMillis() - 183 * DAY }; return Facts(t, TripStats.all(c, t), ChargeLog.list(c), CarStore.lows(c)) }

/** Null while the drives are being read; the first time after an update that takes a moment. */
@Composable
fun rememberFacts(key: Any?): Facts? { val c = LocalContext.current; val v by produceState<Facts?>(null, key) { value = withContext(Dispatchers.IO) { facts(c) } }; return v }

// ---------- Known problems of these two cars, against this car's own readings ----------

enum class Mark { BAD, MID, OK, EAR }
/** [facts] = (whose, what) rows; [bars] draws the km out of each 10 %. [x],[y] = where it sits on the see-through car, 0..1. */
class Issue(val title: String, val tag: String, val mark: Mark, val facts: List<Pair<String, String>>, val todo: String, val bars: Boolean = false, val x: Float = .5f, val y: Float = .55f)

fun issues(f: Facts, car: CarData, now: Long = System.currentTimeMillis()): List<Issue> {
    fun km(v: Double) = Units.df(v, 0)
    val volts = f.aux.lastOrNull()?.second
    val gapNow = car.cellMaxV?.let { a -> car.cellMinV?.let { ((a - it) * 1000).roundToInt() } }
    val lowGap = f.gap.take(4).filter { !it.isNaN() }.maxOrNull()
    val aux = { known: String -> Issue("12 V battery going flat", if (f.auxWeak) "Needs you" else if (volts == null) "No reading yet" else "Fine", if (f.auxWeak) Mark.BAD else if (volts == null) Mark.EAR else Mark.OK,
        listOf("Your car" to (volts?.let { "${f(it)} V at the last switch-on" + if (f.auxWeak) ", and under 12.2 V three times running." else "." } ?: "No switch-on reading caught yet."), "Known for" to known),
        if (f.auxWeak) "Have the 12 V battery tested, and replace it if it is old. It is a cheap part." else "Nothing now. You get an alert when it stays under 12.2 V.", x = .16f, y = .5f) }
    val falls = Issue("Charge falls away when low", when (f.fallsAway) { null -> "Not enough yet"; true -> "Needs you"; else -> "Fine" }, when (f.fallsAway) { null -> Mark.EAR; true -> Mark.BAD; else -> Mark.OK },
        listOf("Your car" to when (f.fallsAway) { null -> "Needs drives both above half and under 40% to compare. ${f.drives} ${if (f.drives == 1) "drive" else "drives"} read so far."
            else -> "Under ${f.lowerUnder}%, 10% of charge takes you ${km(f.lower!!)}. Above half, ${km(f.upper!!)}." },
            "Known for" to "One Tiago owner at 35,000 km saw 38% drop to 25% in 3.5 km. A weak cell reaches empty first, so the % falls suddenly near the bottom."),
        if (f.fallsAway == true) "Stay above half for now. Do one slow charge to 100% and drive again. If it still drops, show Tata this page and ask for a battery health and cell check." else "Nothing now.", bars = f.fallsAway != null, y = .6f)
    val (cell, times, of) = f.repeat ?: Triple(0, 0, 0); val weak = of > 0 && times >= of * .7 && (lowGap ?: gapNow?.toDouble() ?: 0.0) > 40
    // the same cell last every time with a small gap is a sign to watch, not a fault
    val steady = f.gap.filter { !it.isNaN() }.maxOrNull(); val watch = !weak && of > 0 && times >= of * .7 && (steady ?: gapNow?.toDouble() ?: 0.0) >= 25
    val unknown = of == 0 && (!Cars.now.sendsAll || gapNow == null)
    val cells = Issue("One weak group of cells", if (weak) "Needs you" else if (watch) "Keep an eye" else if (unknown) "Not enough yet" else "Fine", if (weak) Mark.BAD else if (watch) Mark.MID else if (unknown) Mark.EAR else Mark.OK,
        listOf("Your car" to when { of > 0 -> "Cell $cell was the lowest on $times of the last $of drives" + (lowGap?.let { ", with the cells ${it.roundToInt()} mV apart when low." } ?: steady?.let { ", with the cells up to ${it.roundToInt()} mV apart." } ?: ".")
            unknown -> "The app started noting the lowest cell with this version. It needs five drives, and has ${f.lows.size}."; else -> "$gapNow mV between the highest and the lowest cell when last read, and no single cell is always last." },
            "Why it matters" to "The weakest cell decides when the whole battery stops."),
        if (weak) "Ask for a cell check, and which module cell $cell is in. Show them this page." else if (watch) "A sign, not a fault yet. See if the gap below grows as the charge goes down, and share the battery report at the next service." else "Nothing now.", x = .62f, y = .6f)
    if (Cars.now.sendsAll) return listOf(
        Issue("\"Refill inverter coolant\" warning", "Look yourself", Mark.MID, listOf("The app" to "Can't read this level or the warning. " + (car.inletC?.let { "The battery's own coolant was ${Units.deg(it.toDouble())} when last read." } ?: "It reads only the battery's own coolant."),
            "Known for" to "Coming on even with a full tank, when debris in the older blue coolant slows the pump."), "If it has come on, check the level with the car cold, then ask Hyundai to inspect the coolant and the pump. Mention US bulletin 23-01-049H.", x = .15f, y = .5f),
        cells, falls.let { Issue(it.title, it.tag, it.mark, it.facts.take(1) + ("Why it matters" to "A battery with a weak part empties faster near the bottom."), if (f.fallsAway == true) "Do one slow charge to 100% and drive again. If it still drops, ask Hyundai for a battery check." else "Nothing now.", it.bars, it.x, it.y) },
        aux("Going flat while the car is parked, which leaves it dead."),
        Issue("Battery recall, 2019 to 2020 cars", "Confirm once", Mark.MID, listOf("Known for" to "456 Konas in India, built April 2019 to October 2020, were called in for a battery check.", "The app" to "Can't see if yours was done. It watches for cells drifting apart and charge lost while parked."),
            "Ask any Hyundai EV dealer to look up your chassis number."),
        Issue("Rumble from the motor", "By ear", Mark.EAR, listOf("Known for" to "2019 to 2021 cars can rumble when slowing from 80 to 40 km/h.", "The app" to "Can't hear it."), "If you hear it, ask for the motor and the reduction gear to be checked.", x = .2f, y = .55f),
    ).sortedBy { it.mark.ordinal }
    val age = f.lastFull?.let { ((now - it) / DAY).toInt() }
    return listOf(falls, cells,
        Issue("\"HV Critical\" shutdown", "Watching", Mark.MID, listOf("Known for" to "Tiagos stopping for 15 to 30 minutes. Some needed a motor controller and wiring, others a new battery.", "The app" to "Can't read the alert itself. It watches the lowest cell and the power the battery allows."),
            "If it appears, stop somewhere safe, note the charge % and the time, and call Tata.", y = .6f),
        Issue("Battery % out of step", if (age == null) "No full charge seen" else if (age > 30) "Easy fix" else "Fine", if (age != null && age <= 30) Mark.OK else Mark.MID, listOf("Your car" to (age?.let { if (it == 0) "Charged to full today." else "Last full charge $it ${if (it == 1) "day" else "days"} ago." } ?: "No charge to 100% in the log yet."),
            "Known for" to "This kind of battery needs a full charge now and then to know its own level."), if (age != null && age <= 30) "Nothing now." else "Charge slowly to 100% and leave it plugged in for a while."),
        aux("Setting off false high voltage warnings."),
    ).sortedBy { it.mark.ordinal }
}

/** Everything Health says, as plain text to send to a service centre. */
fun batteryReport(f: Facts, car: CarData, savedAt: Long): String = buildString {
    appendLine("${Cars.now.make} ${Cars.now.title}, ${f(Cars.now.kwh)} kWh. Battery report, ${SimpleDateFormat("d MMM yyyy, HH:mm", Locale.getDefault()).format(Date())}")
    appendLine("From ${f.drives} drives in the last 90 days. Car last read ${if (savedAt == 0L) "never" else dateFmt(savedAt)}."); appendLine()
    car.odoKm?.let { appendLine("Odometer: ${"%,d".format(it)} km") }
    car.soh?.let { appendLine("Battery health the car reports: ${f(it)}%") }
    f.measured?.let { appendLine("Energy out for the charge used: ${f(it, 0)}% of the ${f(CAPACITY_KWH)} kWh when new") }
    f.kmPer10.indices.reversed().filter { !f.kmPer10[it].isNaN() }.takeIf { it.isNotEmpty() }?.let { l -> appendLine("Km from 10% of charge: " + l.joinToString { "${it * 10}-${it * 10 + 10}%: ${f(f.kmPer10[it], 0)}" }) }
    f.gap.indices.reversed().filter { !f.gap[it].isNaN() }.takeIf { it.isNotEmpty() }?.let { l -> appendLine("Gap between cells, mV: " + l.joinToString { "${it * 10}-${it * 10 + 10}%: ${f(f.gap[it], 0)}" }) }
    car.cellMinV?.let { a -> car.cellMaxV?.let { b -> appendLine("Cells now: lowest ${"%.3f".format(a)} V${car.lowest?.let { " (number $it)" } ?: ""}, highest ${"%.3f".format(b)} V") } }
    f.repeat?.let { (n, k, of) -> appendLine("Lowest cell: number $n on $k of the last $of drives") }
    f.allowHigh?.let { appendLine("Power allowed above 60%: ${f(it, 0)} kW") }; f.allowLow?.let { appendLine("Power allowed at 15 to 35%: ${f(it, 0)} kW") }
    if (f.sag.isNotEmpty()) appendLine("Volts lost at 100 A: " + f.sag.joinToString { "${it.first} ${f(it.second)}" })
    f.hottest?.let { appendLine("Hottest battery in 30 days: ${f(it, 0)} °C") }
    if (f.rests.isNotEmpty()) appendLine("Charge lost parked, % a day: " + f.rests.joinToString { f(it.perDay) })
    f.aux.lastOrNull()?.let { appendLine("12 V battery at switch-on: ${f(it.second)} V") }
    f.lastFull?.let { appendLine("Last charge to full: ${dayFmt(it)}") }
    appendLine(); append("Read over the car's OBD port by Kona Trips.")
}
