package com.akki.konatrip

import android.content.Context
import java.io.File
import kotlin.math.abs
import kotlin.math.asin
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

/** One logged point (about one per second). Missing values are NaN. */
data class Sample(
    val t: Long, val lat: Double = Double.NaN, val lon: Double = Double.NaN, val alt: Double = Double.NaN, val kmh: Double = Double.NaN,
    val soc: Double = Double.NaN, val kw: Double = Double.NaN, val battC: Double = Double.NaN, val ced: Double = Double.NaN,
    val cec: Double = Double.NaN, val outC: Double = Double.NaN,
    val volt: Double = Double.NaN, val amp: Double = Double.NaN, val battMinC: Double = Double.NaN,
    val cellMin: Double = Double.NaN, val cellMax: Double = Double.NaN, val inletC: Double = Double.NaN,
    val auxV: Double = Double.NaN, val socBms: Double = Double.NaN, val maxRegenKw: Double = Double.NaN,
    val maxPowerKw: Double = Double.NaN, val inC: Double = Double.NaN, val odo: Double = Double.NaN,
    // since 0.31: tyre pressures (psi) and temperatures (°C) in the order FL, FR, RL, RR, and battery health (%)
    val tp: List<Double> = NAN4, val tt: List<Double> = NAN4, val soh: Double = Double.NaN,
) {
    private fun values() = listOf(lat, lon, alt, kmh, soc, kw, battC, ced, cec, outC, volt, amp, battMinC,
        cellMin, cellMax, inletC, auxV, socBms, maxRegenKw, maxPowerKw, inC, odo) + tp + tt + soh

    fun csv() = "$t," + values().joinToString(",")

    companion object {
        val COLS = listOf("lat", "lon", "alt", "kmh", "soc", "kw", "battC", "ced", "cec", "outC", "volt", "amp", "battMinC",
            "cellMin", "cellMax", "inletC", "auxV", "socBms", "maxRegenKw", "maxPowerKw", "inC", "odo",
            "tpFL", "tpFR", "tpRL", "tpRR", "ttFL", "ttFR", "ttRL", "ttRR", "soh")
        val NAN4 = List(4) { Double.NaN }
        val HEADER = "t," + COLS.joinToString(",")

        /** Reads by column name, so logs written by older versions still load. */
        fun parse(l: String, header: List<String>): Sample {
            val v = l.split(',')
            fun d(name: String) = header.indexOf(name).takeIf { it in 1 until v.size }?.let { v[it].toDoubleOrNull() } ?: Double.NaN
            return Sample(v[0].toLong(), d("lat"), d("lon"), d("alt"), d("kmh"), d("soc"), d("kw"), d("battC"), d("ced"), d("cec"),
                d("outC"), d("volt"), d("amp"), d("battMinC"), d("cellMin"), d("cellMax"), d("inletC"), d("auxV"), d("socBms"),
                d("maxRegenKw"), d("maxPowerKw"), d("inC"), d("odo"),
                listOf("tpFL", "tpFR", "tpRL", "tpRR").map { psiOf(d(it)) }, listOf("ttFL", "ttFR", "ttRL", "ttRR").map(::d), d("soh"))
        }
    }
}

data class TripSummary(
    val id: Long, val start: Long, val end: Long, val km: Double, val kwh: Double, val regenKwh: Double,
    val socStart: Double, val socEnd: Double, val avgKmh: Double, val maxKmh: Double,
    val climbM: Double, val descentM: Double, val battMin: Double, val battMax: Double, val outdoorC: Double,
    val hardAccel: Int, val hardBrake: Int, val fastShare: Double, val score: Int,
) {
    val per100 get() = if (km >= 0.5) kwh / km * 100 else Double.NaN
    val minutes get() = (end - start) / 60000.0

    fun line() = listOf<Any>(
        id, start, end, km, kwh, regenKwh, socStart, socEnd, avgKmh, maxKmh,
        climbM, descentM, battMin, battMax, outdoorC, hardAccel, hardBrake, fastShare, score,
    ).joinToString(",")

    companion object {
        fun parse(l: String): TripSummary {
            val v = l.trim().split(',')
            fun d(i: Int) = v[i].toDouble()
            return TripSummary(
                v[0].toLong(), v[1].toLong(), v[2].toLong(), d(3), d(4), d(5), d(6), d(7), d(8), d(9),
                d(10), d(11), d(12), d(13), d(14), v[15].toInt(), v[16].toInt(), d(17), v[18].toInt(),
            )
        }
    }
}

fun distKm(a: Sample, b: Sample): Double {
    val r = Math.PI / 180
    val h = sin((b.lat - a.lat) * r / 2).let { it * it } +
        cos(a.lat * r) * cos(b.lat * r) * sin((b.lon - a.lon) * r / 2).let { it * it }
    return 2 * 6371.0 * asin(sqrt(h))
}

fun summarize(id: Long, s: List<Sample>): TripSummary {
    var km = 0.0; var integ = 0.0; var regen = 0.0; var climb = 0.0; var descent = 0.0
    var acc = 0; var brk = 0; var inAcc = false; var inBrk = false
    var fastT = 0.0; var movT = 0.0; var livelyT = 0.0; var j = 0; var maxKmh = 0.0; var altRef = Double.NaN
    val k = Cars.now.motorKw / 100 // the power limits below were set on a 100 kW Kona
    var fix: Sample? = s.firstOrNull()?.takeIf { !it.lat.isNaN() } // last GPS fix: a sample without one must not drop the distance driven across it
    for (i in 1 until s.size) {
        val a = s[i - 1]; val b = s[i]
        if (!b.lat.isNaN()) { fix?.let { if (b.t - it.t < 60_000) km += distKm(it, b) }; fix = b }
        val dt = (b.t - a.t) / 1000.0
        if (dt <= 0 || dt > 10) continue
        if (!b.kw.isNaN()) { val e = b.kw * dt / 3600; integ += e; if (e < 0) regen -= e }
        // Hard driving: GPS acceleration over ~3 s (samples come ~3 per second, so look back by time, not
        // by index) or battery power, which the car reports directly. Hysteresis so one push counts once.
        while (s[j + 1].t <= b.t - 3000) j++
        val dt3 = (b.t - s[j].t) / 1000.0
        val g = if (dt3 in 2.0..6.0) (b.kmh - s[j].kmh) / 3.6 / dt3 else Double.NaN // m/s², NaN without GPS speed
        if ((g > 2.0 || b.kw > 60 * k) && !inAcc) acc++
        inAcc = g > 1.2 || b.kw > 35 * k
        if ((g < -2.2 || b.kw < -45 * k) && !inBrk) brk++
        inBrk = g < -1.2 || b.kw < -25 * k
        if (!a.kmh.isNaN() && !b.kmh.isNaN()) {
            if (b.kmh > 5) { movT += dt; if (b.kmh > 110) fastT += dt; if (inAcc || inBrk) livelyT += dt }
            maxKmh = max(maxKmh, b.kmh)
        }
        // GPS altitude is noisy: only count changes beyond 4 m
        if (!b.alt.isNaN()) when {
            altRef.isNaN() -> altRef = b.alt
            abs(b.alt - altRef) > 4 -> { if (b.alt > altRef) climb += b.alt - altRef else descent += altRef - b.alt; altRef = b.alt }
        }
    }
    fun first(f: (Sample) -> Double) = s.firstOrNull { !f(it).isNaN() }?.let(f) ?: Double.NaN
    fun last(f: (Sample) -> Double) = s.lastOrNull { !f(it).isNaN() }?.let(f) ?: Double.NaN
    // The odometer counts whole km, so it is only a floor: GPS that lost signal for a while reads short
    val dOdo = last { it.odo } - first { it.odo }
    if (dOdo - 1 > km) km = dOdo - 1
    // Integrated battery power, not the car's CED/CEC counters: on Akki's first drives the counters ran
    // ~2x the power log (26.8 vs 13.4 kWh/100) while the power log matched the car's own 13.5 kWh/100.
    val kwh = integ
    val fastShare = if (movT > 0) fastT / movT else 0.0
    val per10 = 10 / max(km, 1.0)
    val score = (100 - min(30.0, acc * per10 * 4) - min(30.0, brk * per10 * 4) - min(20.0, fastShare * 40)
        - min(25.0, if (movT > 0) livelyT / movT * 100 else 0.0)) // 1 point per % of driving spent pushing hard
        .roundToInt().coerceIn(0, 100)
    val temps = s.map { it.battC }.filter { !it.isNaN() }
    return TripSummary(
        id, s.firstOrNull()?.t ?: id, s.lastOrNull()?.t ?: id, km, kwh, regen,
        first { it.soc }, last { it.soc }, if (movT > 0) km / (movT / 3600) else 0.0, maxKmh,
        climb, descent, temps.minOrNull() ?: Double.NaN, temps.maxOrNull() ?: Double.NaN,
        s.map { it.outC }.filter { !it.isNaN() }.average(), acc, brk, fastShare, score,
    )
}

fun tips(t: TripSummary): List<String> = buildList {
    val per10 = 10 / max(t.km, 1.0)
    if (t.hardAccel * per10 > 1) add("${t.hardAccel} hard accelerations. Pulling away more gently is the easiest efficiency win in an EV.")
    if (t.hardBrake * per10 > 1) add("${t.hardBrake} hard stops. Lift off earlier and let regen slow you down; the friction brakes turn that energy into heat.")
    if (t.fastShare > 0.2) add("${(t.fastShare * 100).roundToInt()}% of driving time was above 110 km/h. Drag grows with the square of speed, so 100 instead of 120 km/h cuts air resistance per km by about 30%.")
    if (!t.battMin.isNaN() && t.battMin < 10) add("The battery was cold (${t.battMin.roundToInt()} °C), which raises consumption. Warm the cabin while still plugged in so that energy comes from the grid.")
    if (t.km < 8 && t.per100 > 20) add("Short trips cost more per km: heating or cooling the cabin at the start is a big share of the energy.")
    if (t.km > 2 && t.kwh > 0 && t.regenKwh / (t.kwh + t.regenKwh) < 0.08 && t.hardBrake > 0)
        add("Little energy came back through regen. Try a higher regen level.")
}

/** kWh/100km over the most recent ~100 km of driving (newest trips first). */
/**
 * Your kWh per 100 km for range estimates, newest trips first. Like the car's own range estimate: up to the last
 * 500 km, with the newest 100 km counted twice, so it follows how you drive now without jumping on one odd trip.
 */
fun recentPer100(trips: List<TripSummary>): Double {
    var km = 0.0; var w = 0.0; var e = 0.0
    for (t in trips) {
        if (t.km < 1 || t.kwh <= 0) continue
        val k = if (km < 100) 2.0 else 1.0
        w += t.km * k; e += t.kwh * k; km += t.km
        if (km >= 500) break
    }
    return if (km >= 5) e / w * 100 else Cars.now.usual // GUESS: a typical figure for the car until 5 km are logged
}

object TripStore {
    fun dir(c: Context) = File(Cars.dir(c), "trips").apply { mkdirs() }

    private var cache: Pair<Long, List<TripSummary>>? = null
    fun forget() { cache = null }
    /** [list], re-read at most every 30 s, for the car screen's 30 fps loop. */
    fun listCached(c: Context): List<TripSummary> = cache?.takeIf { System.currentTimeMillis() - it.first < 30_000 }?.second
        ?: list(c).also { cache = System.currentTimeMillis() to it }

    fun list(c: Context): List<TripSummary> =
        dir(c).listFiles { f -> f.name.endsWith(".sum") }.orEmpty()
            .mapNotNull { runCatching { TripSummary.parse(it.readText()) }.getOrNull() }
            .sortedByDescending { it.start }

    /** Recomputes saved summaries once after the calculation changed (0.15: distance across GPS gaps). */
    fun upgrade(c: Context) {
        val p = Cars.prefs(c, "app")
        if (p.getInt("sumVer", 0) >= 5) return
        dir(c).listFiles { f -> f.name.endsWith(".sum") }.orEmpty().forEach { f ->
            runCatching { val id = f.name.removeSuffix(".sum").toLong()
                File(dir(c), "$id.route").delete() // 0.18: idle tail now trimmed, so the route changes
                f.writeText(summarize(id, samples(c, id)).line()) }
        }
        p.edit().putInt("sumVer", 5).apply()
    }

    fun csvFile(c: Context, id: Long) = File(dir(c), "$id.csv")

    /** The car's undecoded replies during a trip, every 30 s, so readings we can't decode yet can be worked out from old drives. */
    fun rawFile(c: Context, id: Long) = File(dir(c), "$id.raw")
    fun logRaw(c: Context, id: Long, raws: Map<String, String>) = rawFile(c, id).appendText(
        "${System.currentTimeMillis()}\n" + raws.entries.joinToString("") { "${it.key} -> ${it.value.replace("\r", " | ").replace("\n", " ")}\n" })

    fun samples(c: Context, id: Long): List<Sample> = trimIdleTail(rawSamples(c, id))

    /** Every logged sample, idle tail included. */
    fun rawSamples(c: Context, id: Long): List<Sample> {
        val lines = csvFile(c, id).takeIf { it.exists() }?.readLines() ?: return emptyList()
        val header = lines.firstOrNull()?.split(',') ?: return emptyList()
        val since = Cars.pairedSince(c)
        return lines.drop(1).mapNotNull { runCatching { Sample.parse(it, header).let { s -> if (s.t < since) s.copy(cellMin = Double.NaN, cellMax = Double.NaN) else s } }.getOrNull() }
    }

    /** Writes the summary, or drops trips under 300 m (e.g. sitting in the car, charging). */
    fun save(c: Context, id: Long, all: List<Sample>) {
        val s = trimIdleTail(all)
        val sum = summarize(id, s)
        if (sum.km < 0.3) { File(dir(c), "$id.csv").delete(); rawFile(c, id).delete() }
        else File(dir(c), "$id.sum").writeText(sum.line())
    }

    /** ~80 GPS points of the route for list thumbnails, cached next to the trip. */
    fun route(c: Context, id: Long): List<Pair<Double, Double>> {
        val f = File(dir(c), "$id.route")
        if (!f.exists()) {
            val pts = samples(c, id).filter { !it.lat.isNaN() }
            val step = maxOf(1, pts.size / 80)
            f.writeText((pts.filterIndexed { i, _ -> i % step == 0 } + listOfNotNull(pts.lastOrNull())).joinToString("\n") { "${it.lat},${it.lon}" })
        }
        return f.readLines().mapNotNull { l -> l.split(',').takeIf { it.size == 2 }?.let { it[0].toDouble() to it[1].toDouble() } }
    }

    /** "From → To" area names via Android's geocoder, cached. Null if offline or unknown. */
    @Suppress("DEPRECATION")
    fun places(c: Context, id: Long): Pair<String, String>? {
        val f = File(dir(c), "$id.place")
        if (f.exists()) return f.readText().split('|').takeIf { it.size == 2 }?.let { it[0] to it[1] }
        val r = route(c, id).takeIf { it.size >= 2 } ?: return null
        fun name(p: Pair<Double, Double>) = runCatching {
            android.location.Geocoder(c).getFromLocation(p.first, p.second, 1)?.firstOrNull()
                ?.let { it.subLocality ?: it.thoroughfare ?: it.locality }
        }.getOrNull()
        val a = name(r.first()) ?: return null
        val b = name(r.last()) ?: return null
        f.writeText("$a|$b")
        return a to b
    }

    fun delete(c: Context, id: Long) {
        rawFile(c, id).delete(); File(dir(c), "$id.route").delete(); File(dir(c), "$id.place").delete(); File(dir(c), "$id.stat").delete(); File(dir(c), "$id.csv").delete(); File(dir(c), "$id.sum").delete() }

    /** Finishes trips left half-written if the app was killed mid-drive. */
    fun recover(c: Context) {
        dir(c).listFiles { f -> f.name.endsWith(".csv") }.orEmpty().forEach { f ->
            val id = f.nameWithoutExtension.toLongOrNull() ?: return@forEach
            if (!File(dir(c), "$id.sum").exists()) save(c, id, samples(c, id))
        }
    }

    fun dumpRaw(c: Context, raws: Map<String, String>) {
        File(c.filesDir, "raw_latest.txt").writeText(
            "Kona Trips debug ${java.util.Date()} ${Cars.now}\n" + raws.entries.joinToString("\n") { "${it.key} -> ${it.value.replace("\r", " | ")}" }
        )
    }
}

class TripWriter(private val c: Context, val id: Long) {
    private val samples = ArrayList<Sample>()
    private val out = File(TripStore.dir(c), "$id.csv").bufferedWriter().apply { write(Sample.HEADER + "\n") }

    fun add(s: Sample) { samples += s; out.write(s.csv() + "\n"); out.flush() }
    fun summary() = summarize(id, samples) // ponytail: full rescan each second; fine for trips of several hours
    fun finish() {
        out.close(); TripStore.save(c, id, samples)
        runCatching { CareAlerts.check(c, samples.lastOrNull { !it.odo.isNaN() }?.odo?.toInt()) }
    }
}

/** True when the car is moving: GPS speed, or the odometer ticked over since [prev]. */
fun moving(s: Sample, prev: Sample?) = s.kmh > 5 || (prev != null && s.odo > prev.odo)

/**
 * Drops samples after the car last moved (plus 30 s), so a parked car whose battery computer keeps
 * answering doesn't stretch the trip. The raw CSV is left as it is.
 */
fun trimIdleTail(s: List<Sample>): List<Sample> {
    val last = s.indices.lastOrNull { moving(s[it], s.getOrNull(it - 1)) } ?: return s
    val until = s[last].t + 30_000
    return s.filterIndexed { i, x -> i <= last || x.t <= until }
}

/** Battery capacity of the car being used, when new. */
val CAPACITY_KWH get() = Cars.now.kwh

/**
 * Climate + electronics, measured as what the car draws while standing still (GPS under 3 km/h): (kWh, hours).
 * The car's own Driving/Climate/Electronics split isn't readable over OBD, so this is the estimate behind it.
 */
fun standingDraw(s: List<Sample>): Pair<Double, Double> {
    var kwh = 0.0; var h = 0.0
    s.zipWithNext { a, b ->
        val dt = (b.t - a.t) / 3_600_000.0
        if (dt in 0.0..0.003 && b.kmh < 3 && b.kw > 0) { kwh += b.kw * dt; h += dt }
    }
    return kwh to h
}

/** Trip energy split into (driving, climate + electronics) kWh, or null with under a minute stopped to measure from. */
fun energySplit(s: List<Sample>, tripKwh: Double): Pair<Double, Double>? {
    val (kwh, h) = standingDraw(s)
    if (h < 1.0 / 60 || tripKwh <= 0 || s.size < 2) return null
    val aux = (kwh / h * (s.last().t - s.first().t) / 3_600_000.0).coerceAtMost(tripKwh)
    return (tripKwh - aux) to aux
}

/** Energy left at [soc] %, allowing for battery health. Range = this / your recent kWh per 100 km. */
fun kwhLeft(soc: Double, soh: Double?) = soc / 100 * CAPACITY_KWH * (soh ?: 100.0) / 100

object Prefs {
    private fun p(c: Context) = c.getSharedPreferences("kona", Context.MODE_PRIVATE)
    fun dongle(c: Context) = Cars.prefs(c, "kona").getString("dongle", null)
    fun setDongle(c: Context, a: String) = Cars.prefs(c, "kona").edit().putString("dongle", a).apply()
    /** ₹ per kWh from the wall. GUESS 8 until Akki gives the real tariff. */
    fun tariff(c: Context) = p(c).getFloat("tariff", 8f).toDouble()
    fun setTariff(c: Context, v: Double) = p(c).edit().putFloat("tariff", v.toFloat()).apply()
    /** Battery % at which a watched charge sends an alert. */
    fun chargeAlert(c: Context) = p(c).getInt("chargeAlert", 80)
    fun setChargeAlert(c: Context, v: Int) = p(c).edit().putInt("chargeAlert", v).apply()
    /** Which Android Auto page was showing last (0-3). */
    fun aaPage(c: Context) = p(c).getInt("aaPage", 0)
    fun setAaPage(c: Context, v: Int) = p(c).edit().putInt("aaPage", v).apply()
    /** The looks of the drawn car screen's Power and speed page (internal build only), and which one is on; the first is what you get until you pick. Pictures: assets kona/look0.webp… */
    val LOOKS = listOf("Standard", "Cockpit", "Classic", "Arcade", "Lounge", "Core", "Track", "Chrono", "Roadster", "Five dials", "Hexagon", "Twin arcs")
    fun look(c: Context) = p(c).getInt("theme", 0)
    fun setLook(c: Context, v: Int) = p(c).edit().putInt("theme", v).apply()
    /** The drawn car screen's pages by number (6 is Charging, which comes up by itself), and the ones shown, in order; never none. Pictures: assets kona/screen0.webp… */
    val SCREENS = mapOf(0 to "Drive, living scene", 7 to "Drive, classic", 1 to "Power and speed", 2 to "This trip", 3 to "Since last charge", 4 to "Battery health", 5 to "Tyres")
    /** The ones the car being used has readings for. */
    val choices get() = if (Cars.now.sendsAll) SCREENS else SCREENS - 5
    fun screens(c: Context) = p(c).getString("screens", null).orEmpty().split(',').mapNotNull { it.toIntOrNull() }.filter { it in choices }.distinct().ifEmpty { (0..5).filter { it in choices } }
    fun setScreens(c: Context, v: List<Int>) = p(c).edit().putString("screens", v.joinToString(",")).apply()
    fun plainCharge(c: Context) = p(c).getBoolean("plainCharge", false)
    fun setPlainCharge(c: Context, v: Boolean) = p(c).edit().putBoolean("plainCharge", v).apply()
}
