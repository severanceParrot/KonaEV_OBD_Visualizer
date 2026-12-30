package com.akki.konatrip

import android.content.Context
import android.content.Intent
import androidx.core.content.FileProvider
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/**
 * Trips exported with everything that was logged, for analysis later (by an AI, a spreadsheet or a script).
 * Always metric (km, °C, psi, kWh) whatever the display units, and every column is described in the file.
 */
object TripExport {
    /** What each sample column holds. NaN / empty = not read at that moment (slow values are read every ~8 s). */
    val COLUMNS = linkedMapOf(
        "t" to "Time, Unix milliseconds (UTC)",
        "lat" to "Latitude, degrees (phone GPS)", "lon" to "Longitude, degrees (phone GPS)",
        "alt" to "Height above sea level, m (phone GPS)", "kmh" to "Speed, km/h (phone GPS)",
        "soc" to "Battery charge as the car's dashboard shows it, %", "socBms" to "Battery charge as the battery computer reports it, %",
        "kw" to "Battery power, kW (positive = drawing, negative = regen or charging)",
        "volt" to "Battery pack voltage, V", "amp" to "Battery current, A (positive = discharging)",
        "battC" to "Warmest battery module, °C", "battMinC" to "Coolest battery module, °C", "inletC" to "Battery coolant inlet, °C",
        "outC" to "Outside air, °C", "inC" to "Cabin, °C",
        "cellMin" to "Lowest cell voltage, V", "cellMax" to "Highest cell voltage, V", "auxV" to "12 V battery, V",
        "ced" to "Lifetime energy discharged counter, kWh (runs ~2x high per trip; don't use for trip energy)",
        "cec" to "Lifetime energy charged counter, kWh", "maxRegenKw" to "Regen limit reported, kW (reads 0 on this car)",
        "maxPowerKw" to "Power limit reported, kW (reads 0 on this car)", "odo" to "Odometer, km (whole km)",
        "tpFL" to "Tyre pressure front left, psi", "tpFR" to "Tyre pressure front right, psi",
        "tpRL" to "Tyre pressure rear left, psi", "tpRR" to "Tyre pressure rear right, psi",
        "ttFL" to "Tyre temperature front left, °C", "ttFR" to "Tyre temperature front right, °C",
        "ttRL" to "Tyre temperature rear left, °C", "ttRR" to "Tyre temperature rear right, °C",
        "soh" to "Battery health (state of health), %",
    )

    private val ABOUT get() = "Kona Trips export. Car: ${Cars.now.make} ${Cars.now.title}, $CAPACITY_KWH kWh battery. " +
        "Samples are logged about 3 times a second while the car answers the OBD dongle; fast values (power, voltage, current, " +
        "battery temperatures, cell min/max, 12 V) every sample, slower ones (outside/cabin temperature, tyres, odometer, health) " +
        "about every 8 seconds, so carry the last value forward. Trip energy = power integrated over time."

    private fun iso(t: Long) = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ssXXX", Locale.US).format(Date(t))
    private fun num(v: Double): Any = if (v.isNaN() || v.isInfinite()) JSONObject.NULL else v

    /** Min, max, average, first and last of one column over the trip, ignoring gaps. */
    private fun stats(s: List<Sample>, f: (Sample) -> Double) = s.map(f).filter { !it.isNaN() }.let { v ->
        if (v.isEmpty()) JSONObject.NULL
        else JSONObject().put("start", v.first()).put("end", v.last()).put("min", v.min()).put("max", v.max()).put("avg", v.average())
    }

    fun json(c: Context, t: TripSummary): JSONObject {
        val raw = TripStore.rawSamples(c, t.id)
        val s = trimIdleTail(raw)
        val sum = JSONObject()
            .put("id", t.id).put("start", iso(t.start)).put("end", iso(t.end)).put("minutes", t.minutes)
            .put("km", t.km).put("kwh", t.kwh).put("kwhPer100km", num(t.per100)).put("regenKwh", t.regenKwh)
            .put("socStart", num(t.socStart)).put("socEnd", num(t.socEnd)).put("avgKmh", t.avgKmh).put("maxKmh", t.maxKmh)
            .put("climbM", t.climbM).put("descentM", t.descentM).put("hardAccelerations", t.hardAccel).put("hardBrakes", t.hardBrake)
            .put("shareAbove110kmh", t.fastShare).put("drivingScore", t.score)
            .put("temperaturesC", JSONObject().put("outside", stats(s) { it.outC }).put("cabin", stats(s) { it.inC })
                .put("batteryWarmest", stats(s) { it.battC }).put("batteryCoolest", stats(s) { it.battMinC }).put("coolant", stats(s) { it.inletC }))
            .put("tyrePressurePsi", JSONObject().apply { listOf("FL", "FR", "RL", "RR").forEachIndexed { i, w -> put(w, stats(s) { it.tp[i] }) } })
            .put("tyreTempC", JSONObject().apply { listOf("FL", "FR", "RL", "RR").forEachIndexed { i, w -> put(w, stats(s) { it.tt[i] }) } })
            .put("auxV", stats(s) { it.auxV }).put("cellSpreadMv", stats(s) { (it.cellMax - it.cellMin) * 1000 })
        energySplit(s, t.kwh)?.let { (drive, aux) -> sum.put("energySplitKwh", JSONObject().put("driving", drive).put("climateAndElectronicsEstimate", aux)) }
        val cols = listOf("t") + Sample.COLS
        val rows = JSONArray()
        raw.forEach { x -> rows.put(JSONArray().apply { put(x.t); x.csv().split(',').drop(1).forEach { v -> put(num(v.toDoubleOrNull() ?: Double.NaN)) } }) }
        return JSONObject()
            .put("format", "kona-trips-trip-v1").put("exported", iso(System.currentTimeMillis())).put("timezone", TimeZone.getDefault().id)
            .put("about", ABOUT)
            .put("summary", sum)
            .put("columns", JSONObject().apply { cols.forEach { put(it, COLUMNS[it] ?: "") } })
            .put("samples", JSONObject().put("columns", JSONArray(cols)).put("rows", rows)
                .put("note", "Every logged sample, including the minutes parked after the drive that the summary leaves out."))
    }

    /** Spreadsheet headings: name and unit, in the order of [Sample.COLS]. */
    private val HEADINGS = listOf("Latitude", "Longitude", "Height (m)", "Speed (km/h)", "Battery (%)", "Battery power (kW)", "Battery warmest (C)",
        "Energy out counter (kWh)", "Energy in counter (kWh)", "Outside (C)", "Pack voltage (V)", "Pack current (A)", "Battery coolest (C)",
        "Lowest cell (V)", "Highest cell (V)", "Battery coolant (C)", "12 V battery (V)", "Battery computer charge (%)", "Regen limit (kW)", "Power limit (kW)",
        "Cabin (C)", "Odometer (km)", "Tyre FL (psi)", "Tyre FR (psi)", "Tyre RL (psi)", "Tyre RR (psi)",
        "Tyre FL (C)", "Tyre FR (C)", "Tyre RL (C)", "Tyre RR (C)", "Battery health (%)")

    /**
     * One trip as a plain table any spreadsheet opens: a row a second, local time, headings with units, distance and
     * energy added up along the way, and each slow reading repeated until the next one so there are no holes.
     */
    fun csv(c: Context, t: TripSummary): String = buildString {
        append("Time,Seconds,Distance (km),Energy used (kWh),").append(HEADINGS.joinToString(",")).append("\n")
        val time = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US)
        val s = TripStore.samples(c, t.id)
        val last = MutableList(HEADINGS.size) { "" }
        var km = 0.0; var kwh = 0.0; var fix: Sample? = null; var prev: Sample? = null; var row = Long.MIN_VALUE
        s.forEach { x ->
            if (!x.lat.isNaN()) { fix?.let { if (x.t - it.t < 60_000) km += distKm(it, x) }; fix = x }
            prev?.let { val dt = (x.t - it.t) / 1000.0; if (dt > 0 && dt <= 10 && !x.kw.isNaN()) kwh += x.kw * dt / 3600 }
            prev = x
            x.csv().split(',').drop(1).forEachIndexed { i, v -> if (v != "NaN") last[i] = if (i < 2) v else "%.3f".format(Locale.US, v.toDouble()).trimEnd('0').trimEnd('.') }
            val sec = (x.t - s.first().t) / 1000
            if (sec == row) return@forEach
            row = sec
            append(time.format(Date(x.t))).append(",$sec,").append("%.3f,%.4f,".format(Locale.US, km, kwh)).append(last.joinToString(",")).append("\n")
        }
    }

    private fun dir(c: Context) = File(c.filesDir, "export").apply { deleteRecursively(); mkdirs() }
    private fun stamp(t: Long) = SimpleDateFormat("yyyy-MM-dd-HHmm", Locale.US).format(Date(t))

    fun tripFile(c: Context, t: TripSummary) = File(dir(c), "${Cars.now.short.lowercase()}-trip-${stamp(t.start)}.json").apply { writeText(json(c, t).toString(1)) }

    fun tripCsv(c: Context, t: TripSummary) = File(dir(c), "${Cars.now.short.lowercase()}-trip-${stamp(t.start)}.csv").apply { writeText(csv(c, t)) }

    /** One zip: README, a summary row per trip, each trip's raw samples, charges, charge curves and the logbook. */
    fun allFile(c: Context): File {
        val f = File(dir(c), "${Cars.now.short.lowercase()}-trips-export-${stamp(System.currentTimeMillis())}.zip")
        val trips = TripStore.list(c).sortedBy { it.start }
        ZipOutputStream(f.outputStream()).use { z ->
            fun put(name: String, text: String) { z.putNextEntry(ZipEntry(name)); z.write(text.toByteArray()); z.closeEntry() }
            fun put(name: String, file: File) { z.putNextEntry(ZipEntry(name)); file.inputStream().use { it.copyTo(z) }; z.closeEntry() }
            put("README.md", readme(trips.size))
            put("trips.csv", "id,start,end,minutes,km,kwh,kwhPer100km,regenKwh,socStart,socEnd,avgKmh,maxKmh,climbM,descentM,hardAccel,hardBrake,shareAbove110kmh,score,outsideAvgC,cabinAvgC,batteryMinC,batteryMaxC,file\n" +
                trips.joinToString("") { t ->
                    val s = TripStore.samples(c, t.id)
                    fun avg(g: (Sample) -> Double) = s.map(g).filter { !it.isNaN() }.average().let { if (it.isNaN()) "" else "%.1f".format(Locale.US, it) }
                    listOf(t.id, iso(t.start), iso(t.end), "%.1f".format(Locale.US, t.minutes), "%.2f".format(Locale.US, t.km), "%.3f".format(Locale.US, t.kwh),
                        if (t.per100.isNaN()) "" else "%.2f".format(Locale.US, t.per100), "%.3f".format(Locale.US, t.regenKwh), t.socStart, t.socEnd,
                        "%.1f".format(Locale.US, t.avgKmh), "%.1f".format(Locale.US, t.maxKmh), t.climbM.toInt(), t.descentM.toInt(), t.hardAccel, t.hardBrake,
                        "%.3f".format(Locale.US, t.fastShare), t.score, avg { it.outC }, avg { it.inC },
                        s.map { it.battMinC }.filter { !it.isNaN() }.minOrNull() ?: "", s.map { it.battC }.filter { !it.isNaN() }.maxOrNull() ?: "",
                        "trips/${t.id}.csv").joinToString(",") + "\n"
                })
            trips.forEach { t -> TripStore.csvFile(c, t.id).takeIf { it.exists() }?.let { put("trips/${t.id}.csv", it) }
                TripStore.rawFile(c, t.id).takeIf { it.exists() }?.let { put("undecoded/${t.id}.txt", it) }
                put("spreadsheets/${stamp(t.start)}.csv", csv(c, t)) }
            File(Cars.dir(c), "charges.csv").takeIf { it.exists() }?.let { put("charges.csv", "start,end,socFrom,socTo,kwh,peakKw,live,price,place\n" + it.readText()) }
            ChargeLog.readingsDir(c).listFiles().orEmpty().filter { it.isFile }.forEach { put("charge-readings/${it.name}", it) }
            Logbook.file(c).takeIf { it.exists() }?.let { put("logbook.json", it) }
        }
        return f
    }

    private fun readme(n: Int) = buildString {
        append("# Kona Trips export\n\n$ABOUT\n\n")
        append("$n trips. Times in trips.csv are ISO 8601 with the phone's time zone; times inside files are Unix milliseconds (UTC).\n\n")
        append("## Files\n- `trips.csv`: one row per trip (summary, as the app shows it; the minutes parked after a drive are left out).\n")
        append("- `spreadsheets/<date>.csv`: the easiest one to open. One trip as a table, a row a second, local time, units in the headings, no holes.\n")
        append("- `undecoded/<id>.txt`: the car's raw replies every 30 s, for working out readings the app can't decode yet.\n")
        append("- `trips/<id>.csv`: every logged sample of that trip. Header row names the columns below; empty or NaN = not read at that moment. Older trips lack the newer columns.\n")
        append("- `charges.csv`: charging sessions (time, % from and to, kWh, peak kW, 1 = watched live, price typed in, place).\n")
        append("- `charge-readings/<start>.csv`: a reading every 10 s during live-watched charges (t, soc %, kW, battery min/max °C).\n")
        append("- `logbook.json`: services and jobs typed in by the owner.\n\n")
        append("## Sample columns\n")
        (listOf("t") + Sample.COLS).forEach { append("- `$it`: ${COLUMNS[it] ?: ""}\n") }
    }

    private fun share(c: Context, f: File, type: String, title: String) {
        val uri = FileProvider.getUriForFile(c, "${c.packageName}.files", f)
        c.startActivity(Intent.createChooser(
            Intent(Intent.ACTION_SEND).setType(type).putExtra(Intent.EXTRA_STREAM, uri).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION), title,
        ))
    }
    fun shareTrip(c: Context, t: TripSummary) = share(c, tripFile(c, t), "application/json", "Export trip")
    fun shareTripCsv(c: Context, t: TripSummary) = share(c, tripCsv(c, t), "text/csv", "Export trip")
    fun shareAll(c: Context) = share(c, allFile(c), "application/zip", "Export all trips")
}
