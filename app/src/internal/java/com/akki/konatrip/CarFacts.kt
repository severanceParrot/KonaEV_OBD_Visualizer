package com.akki.konatrip

import kotlin.math.abs
import kotlin.math.asin
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * What the drawn car screen shows: not what the dash already does (speed, charge, range), but what it means for you.
 * Worked out from the car's readings and your own trips; null = can't be said yet. Distances km, use kWh/100 km.
 */
class CarFacts(
    val linked: Boolean = false, val kmh: Double? = null, val kw: Double? = null, val soc: Double? = null,
    val usual: Double? = null, val kwh: Double? = null, val aux: Double = Insights.AUX_GUESS,
    /** Predicted range against what your usual driving would give, and the main reason. */
    val vsKm: Double? = null, val why: String? = null,
    /** The last drive is over: [vsKm] is what it saved or cost against your usual. */
    val done: Boolean = false,
    /** Charge left if you headed home now, or (home not known yet) back to where this drive began. */
    val backSoc: Double? = null, val toHome: Boolean = false, val days: Double? = null,
    val bars: List<Double?> = emptyList(), val moves: List<Pair<String, Double?>> = emptyList(),
    val tyres: List<Tyre>? = null, val settling: Boolean = false,
    val softKm: Double? = null,
    val cells: List<Double> = emptyList(), val gapMv: Double? = cells.takeIf { it.isNotEmpty() }?.let { (it.max() - it.min()) * 1000 }, val fastKw: Double? = null, val log: Log = Log(),
    val homeCost: Double? = null, // ₹ a km
    val soh: Double? = null, val climateKm: Double? = null, // health as the car says; range an hour of climate and electronics takes
    val charge: Charge? = null,
    val trip: Trip? = null, val since: Since? = null,
    val arrival: Arrival? = null, val open: List<Int> = emptyList(), val regenLevel: Int? = null,
    val battC: Pair<Int, Int>? = null, val rpm: Int? = null, // the battery's coolest and warmest reading; motor turns a minute
) {
    /**
     * [week] = psi lost a week against the other three (so weather cancels out); null = not enough trips yet.
     * [waiting] = not sent since the car came on: [psi] is then what it read last time (NaN = never), and nothing is judged from it.
     */
    class Tyre(val psi: Double, val low: Boolean, val week: Double?, val waiting: Boolean = false) {
        val leaking get() = !waiting && week != null && week >= LEAK
        val days get() = if (leaking) ((psi - Insights.LOW_PSI) / week!! * 7).coerceAtLeast(0.0) else null
    }
    /** [stop] = where charging on stops being worth the wait, [mins] away (or full, past it); [vsKw] = power against your past charges at this level. */
    class Charge(val dc: Boolean, val days: Double?, val perHour: Double?, val cost: Double?, val stop: Int, val ready: String?, val rest: Int?, val vsKw: Double?, val limit: String, val mins: Int? = null)
    /** This drive, or the last one ([done]). [less] = % less energy a km than your other drives; [uses] = % of it each thing took, an estimate. */
    class Trip(val start: Long, val done: Boolean, val less: Double?, val why: String?, val uses: List<Pair<String, Double>>, val km: Double, val minutes: Double,
        val per100: Double?, val pct: Double?, val backKm: Double?, val cost: Double)
    /** Everything since the last charge of any size, which ended at [to] %. [parked] = % lost standing. */
    class Since(val at: Long, val to: Double, val used: Double, val km: Double, val drives: Int, val per100: Double?, val less: Double?, val parked: Double?, val cost: Double, val perDay: Double?, val list: List<Drive> = emptyList())
    /** One drive since the charge, newest first. */
    class Drive(val start: Long, val km: Double, val pct: Double, val cost: Double)
    /** What needs the trip and charge files: read off the main thread, now and then. */
    class Log(val backKm: Double? = null, val toHome: Boolean = false, val sagMv: Double? = null, val leaks: List<Double?> = emptyList(), val bestPsi: Double? = null,
        val capacity: Double? = null, val parkedPct: Double? = null, val fastRate: Double? = null, val curves: Map<Boolean, Map<Int, Double>> = emptyMap(),
        /** The last charge: when it ended and at what %; and where the energy of this drive went. */
        val charged: Pair<Long, Double>? = null, val uses: List<EnergyUse>? = null, val world: World? = null)

    /**
     * Where things are, in km east and north of [home] (or of where this drive began, while home isn't known): the car, the roads you have driven,
     * and this drive (or the last one) in short stretches with what each used. [sun] = degrees the sun stands above the horizon.
     */
    class World(val x: Float, val y: Float, val toHome: Boolean, val roads: List<FloatArray>, val route: List<Leg>, val sun: Float)
    class Leg(val x: Float, val y: Float, val use: Float)

    /** The % you get somewhere with: where you are going, or without a destination home or back. (name, %, warn, note) */
    val there: Ahead? get() = arrival?.let { Ahead("At ${it.goal.name}", it.soc.coerceAtLeast(0.0), it.low < 15, if (it.soc < 1) "Won't reach: charge on the way" else if (it.low < 1) "May not reach on a thirsty drive" else "${it.low.roundToInt()} % on a thirsty drive") }
    class Ahead(val name: String, val pct: Double, val low: Boolean, val note: String)

    /** Range left (km), the same figure as on the phone. */
    val range get() = if (kwh == null || usual == null) null else kwh / usual * 100 + if (done) 0.0 else vsKm ?: 0.0
    /** Range left (km) if you held [kmh]; an estimate from air, tyres and climate. */
    fun rangeAt(kmh: Double) = kwh?.let { it / Insights.steadyPer100(kmh, aux) * 100 }

    companion object {
        const val BARS = 32
        const val LEAK = .3 // psi a week; less than this is within what the sensors wander (0.2 psi steps)
        val DC_KW get() = Cars.now.dcKw // the most this battery takes from a fast charger
        /** How much road the consumption graph covers: 10 km, or 6 miles. */
        val window get() = if (Units.mi) 6 * Units.MI else 10.0

        fun of(s: Snap, aux: Double?, bars: List<Double?>, settling: Boolean, log: Log = Log()): CarFacts {
            val car = s.car; val now = s.live.trip?.takeIf { s.live.recording }; val soc = s.soc
            val p = s.prediction; val known = s.trips.any { it.km >= 1 }
            val kwh = soc?.let { kwhLeft(it, car.soh) }
            fun km(kwh: Double) = kwh / p.usual * 100
            // what one reason adds to the range, the way Prediction.why counts it
            fun reason(r: RangeReason?) = if (r == null || kwh == null) null else kwh / p.per100 * 100 - kwh / (p.per100 - r.per100) * 100
            val weather = p.reasons.firstOrNull { it.name.startsWith("At ") }; val drive = p.reasons.firstOrNull { it !== weather }
            val last = s.trips.firstOrNull().takeIf { now == null && it != null && it.km >= 1 }; val others = s.trips.filter { it.id != last?.id && it.km >= 1 }
            val vs = if (last != null) allPer100(others).takeIf { !it.isNaN() }?.let { (1 - last.per100 / it) * last.km } else kwh?.takeIf { known }?.let { it / p.per100 * 100 - km(it) }
            fun rate(perKwh: Double) = perKwh * p.usual / 100
            val day = perDay(s.trips, s.now); val tyres = tyresOf(car.tyres, s.live.car.tyres.takeIf { s.ready }, s.ready, log.leaks)
            val clock = java.text.SimpleDateFormat("HH:mm", java.util.Locale.US)
            return CarFacts(s.ready, s.live.kmh.takeIf { s.ready }, s.live.car.powerKw, soc, p.usual.takeIf { known }, kwh, aux ?: Insights.AUX_GUESS,
                vs, if (last != null) causeOf(last, others, (vs ?: 0.0) < 0) else p.reasons.maxByOrNull { abs(it.per100) }?.name?.takeIf { vs != null && abs(vs) >= 2 }, last != null,
                log.backKm?.takeIf { now != null && soc != null }?.let { (soc!! - it * p.per100 / kwhLeft(100.0, car.soh)).coerceAtLeast(0.0) }, log.toHome,
                if (kwh == null || day == null || soc == null) null else (kwhLeft(soc - 20, car.soh) / p.per100 * 100 / day).coerceAtLeast(0.0),
                bars, listOf(
                    "How you're driving" to reason(drive),
                    "Weather" to reason(weather),
                    "Hills so far" to now?.let { -km(hillKwh(it.climbM - it.descentM)) }?.takeIf { it.isFinite() },
                    "Braking gave back" to now?.let { km(it.regenKwh) },
                    "Climate, each hour" to aux?.let { -km(it) },
                ),
                tyres, settling, log.bestPsi?.takeIf { !settling && tyres != null && tyres.none { it.waiting } }?.let { best -> reason(RangeReason("", pressureKwh(Insights.ROLL, tyres!!.map { it.psi }.average(), best))) }?.takeIf { !it.isNaN() },
                car.cells.filterNotNull(), car.cellMaxV?.let { a -> car.cellMinV?.let { (a - it) * 1000 } }, car.maxRegenKw?.takeIf { it > 0 }?.coerceAtMost(DC_KW), log, rate(s.tariff * 1.1), car.soh, aux?.let(::km),
                s.live.charge?.let { c ->
                    val kw = -(s.live.car.powerKw ?: 0.0); val at = soc ?: c.socTo; val curve = log.curves[c.dc]
                    val stop = if (c.dc && curve != null) stopAt(curve) else 80
                    val first = Insights.minutesToCharge(at, kw, c.dc, stop.toDouble()); val full = Insights.minutesToCharge(at, kw, c.dc, 100.0)
                    val most = car.maxRegenKw?.takeIf { it > 0 }
                    Charge(c.dc, day?.let { km(c.kwh) / it }, km(kw).takeIf { kw > .5 }, if (c.dc) log.fastRate?.let { c.kwh * it } else c.kwh * s.tariff * 1.1,
                        stop, (first ?: full)?.let { clock.format(java.util.Date(s.now + it * 60_000L)) }, full?.minus(first ?: 0),
                        curve?.get((at / 5).toInt())?.let { kw - it }.takeIf { kw > .5 },
                        if (!c.dc) (if (kw > 6.3) "Car's own charger is flat out" else "The plug is the limit")
                        else if (most == null) "Fast charging" else if (most > maxOf(kw, 1.0) * 1.25 && kw < DC_KW - 2) "The charger is the limit" else "The battery is the limit", first ?: full)
                },
                s.trip?.let { tripOf(it, now == null, s.trips.filter { o -> o.id != it.id && o.km >= 1 }, log.uses, p.usual, s.tariff) },
                log.charged?.let { (at, to) -> soc?.let { sinceOf(at, to, it, s.trips, now, s.tariff, day) } },
                s.arrival, s.open, s.live.car.regenLevel.takeIf { s.ready }, car.battMinC?.let { a -> car.battMaxC?.let { a to it } }, s.live.car.rpm)
        }

        /** Wheel by wheel: [live] when it has come in, else waiting with the last known one; parked, the last known ones stand. A late reading changes all four. */
        fun tyresOf(known: List<Pair<Double, Int>>?, live: List<Pair<Double, Int>>?, ready: Boolean, leaks: List<Double?>): List<Tyre>? {
            val t = known?.takeIf { it.size >= 4 }?.take(4)?.map { it.first } ?: return if (ready) List(4) { Tyre(Double.NaN, false, null, true) } else null
            val wait = List(4) { i -> t[i].isNaN() || ready && live?.getOrNull(i)?.first?.isNaN() != false }
            return List(4) { i ->
                val rest = t.filterIndexed { j, _ -> j != i && !wait[j] }.average()
                Tyre(t[i], !wait[i] && (t[i] < Insights.LOW_PSI || rest - t[i] >= 3), leaks.getOrNull(i), wait[i])
            }
        }

        fun tripOf(t: TripSummary, done: Boolean, others: List<TripSummary>, uses: List<EnergyUse>?, usual: Double, tariff: Double): Trip {
            val less = allPer100(others).takeIf { !it.isNaN() && t.km >= 1 }?.let { (1 - t.per100 / it) * 100 }
            val parts = uses.orEmpty().filter { it.kwh > 0 }; val all = parts.sumOf { it.kwh }
            return Trip(t.start, done, less, less?.let { causeOf(t, others, it < 0) }, parts.map { SHORT.getOrDefault(it.name, it.name.replace(SPEEDING, "Speeding up")) to it.kwh / all * 100 }.sortedByDescending { it.second },
                t.km, t.minutes, t.per100.takeIf { !it.isNaN() }, (t.socStart - t.socEnd).takeIf { !it.isNaN() }?.coerceAtLeast(0.0), t.regenKwh / usual * 100, t.kwh * tariff * 1.1)
        }

        /** [live] = the drive under way, which isn't among [trips] yet. */
        fun sinceOf(at: Long, to: Double, soc: Double, trips: List<TripSummary>, live: TripSummary?, tariff: Double, perDay: Double?): Since {
            val (new, old) = (listOfNotNull(live) + trips.filter { it.id != live?.id }).partition { it.start >= at }
            val used = (to - soc).coerceAtLeast(0.0); val per = allPer100(new).takeIf { !it.isNaN() }; val driven = new.sumOf { it.socStart - it.socEnd }
            return Since(at, to, used, new.sumOf { it.km }, new.size, per, per?.let { allPer100(old).takeIf { !it.isNaN() }?.let { u -> (1 - per / u) * 100 } },
                (used - driven).takeIf { !it.isNaN() }?.coerceAtLeast(0.0), new.sumOf { it.kwh } * tariff * 1.1, perDay,
                new.sortedByDescending { it.start }.map { Drive(it.start, it.km, (it.socStart - it.socEnd).coerceAtLeast(0.0), it.kwh * tariff * 1.1) })
        }
        private val SHORT = mapOf(AIR to "Air", ROLLING to "Tyres", SPEEDING to "Speeding up", CLIMATE to "Climate", HILLS to "Hills")

        /** Usual charging power by battery level, in steps of 5 %: the middle value of what past charges showed. */
        fun curve(r: List<ChargeLog.Reading>): Map<Int, Double> = r.filter { it.kw > .5 && !it.soc.isNaN() }.groupBy { (it.soc / 5).toInt() }
            .filterValues { it.size >= 3 }.mapValues { (_, v) -> v.map { it.kw }.sorted()[v.size / 2] }

        /** The level where your fast charges have dropped to under half their best power; 80 % until one has been seen that far. */
        fun stopAt(curve: Map<Int, Double>): Int { val best = curve.values.maxOrNull() ?: return 80; return curve.keys.sorted().firstOrNull { it >= 8 && curve[it]!! < best / 2 }?.times(5)?.coerceIn(50, 90) ?: 80 }

        /**
         * What the battery really holds (kWh): energy that went in over the % it rose, for one charge of 30 % or more
         * watched without a break. Null when it wasn't. A little high, as some of it turns to heat.
         */
        fun capacity(r: List<ChargeLog.Reading>): Double? {
            if (r.size < 2 || r.last().soc - r.first().soc < 30 || r.zipWithNext().any { (a, b) -> b.t - a.t > 120_000 }) return null
            return r.zipWithNext().sumOf { (a, b) -> (a.kw + b.kw) / 2 * (b.t - a.t) / 3_600_000.0 } / (r.last().soc - r.first().soc) * 100
        }

        /** % a day lost standing, from the level one trip ended at and the next began, with no charge between; null under three days. */
        fun parkedPct(trips: List<TripSummary>, charges: List<ChargeSession>): Double? {
            var pct = 0.0; var days = 0.0
            trips.sortedBy { it.start }.zipWithNext { a, b ->
                val d = (b.start - a.end) / 86_400_000.0; val lost = a.socEnd - b.socStart
                if (d < .25 || lost.isNaN() || lost < -.5 || charges.any { it.end > a.end - 600_000 && it.start < b.start }) return@zipWithNext
                pct += lost; days += d
            }
            return if (days < 3) null else (pct / days).coerceAtLeast(0.0)
        }

        /** Where most drives begin or end: the place with the most of [ends] within 200 m; null when nothing stands out. */
        fun home(ends: List<Sample>): Sample? {
            val (at, n) = ends.map { a -> a to ends.count { distKm(a, it) < .2 } }.maxByOrNull { it.second } ?: return null
            return at.takeIf { n >= 4 && n >= ends.size * .3 }
        }

        /** Your km a day over the last four weeks; null until trips span three days. */
        fun perDay(trips: List<TripSummary>, now: Long): Double? {
            val t = trips.filter { now - it.start < 28 * 86_400_000L }
            val days = (now - (t.minOfOrNull { it.start } ?: return null)) / 86_400_000.0
            return if (days < 3) null else (t.sumOf { it.km } / days).takeIf { it > 1 }
        }

        /** By road to [home], or without one back to where the drive began: roads are ~1.4 × the straight line, and going back is never longer than the way you came. */
        fun backKm(s: List<Sample>, km: Double, home: Sample? = null): Double? {
            val a = s.firstOrNull { !it.lat.isNaN() } ?: return null; val b = s.last { !it.lat.isNaN() }
            return if (home != null) distKm(b, home) * 1.4 else minOf(km, distKm(a, b) * 1.4)
        }

        /** [s] as x, y, x, y… km from [o], a point every 60 m; NaN where the GPS was lost for a while. */
        fun line(s: List<Sample>, o: Sample): FloatArray {
            val out = ArrayList<Float>(); var at: Sample? = null
            for (q in s) { if (q.lat.isNaN() || q.lon.isNaN()) continue; val d = at?.let { distKm(it, q) } ?: 1.0; if (d < .06) continue
                if (at != null && d > .6) { out += Float.NaN; out += Float.NaN }; val (x, y) = xy(q, o); out += x; out += y; at = q }
            return out.toFloatArray()
        }
        fun xy(s: Sample, o: Sample) = ((s.lon - o.lon) * 111.32 * cos(Math.toRadians(o.lat))).toFloat() to ((s.lat - o.lat) * 111.32).toFloat()

        /** A drive as at most ~150 stretches with the consumption (kWh/100 km) of each. */
        fun legs(s: List<Sample>, o: Sample, km: Double): List<Leg> {
            val step = maxOf(.1, km / 150); val out = ArrayList<Leg>(); var d = 0.0; var e = 0.0
            for (i in 1 until s.size) { val a = s[i - 1]; val b = s[i]; val h = (b.t - a.t) / 3_600_000.0; if (h <= 0 || h > 10.0 / 3600 || b.kmh.isNaN() || b.kw.isNaN()) continue
                d += b.kmh * h; e += b.kw * h; if (d >= step && !b.lat.isNaN()) { val (x, y) = xy(b, o); out += Leg(x, y, (e / d * 100).toFloat()); d = 0.0; e = 0.0 } }
            return out
        }

        /** How far (straight, km) you can go at [angle] off the way home and still get there: [road] = km left to drive, [home] = km (straight) to it. Null = not even home. */
        fun reach(road: Double, home: Double, angle: Double): Double? { val s = road / 1.4; return if (s <= home) null else (s * s - home * home) / (2 * (s - home * cos(angle))) }

        /** The sun's height in degrees, good to about one. */
        fun sun(lat: Double, lon: Double, at: Long): Double {
            val n = at / 86_400_000.0 - 10957.5; val r = Math.PI / 180; val g = (357.528 + .9856003 * n) * r
            val l = (280.46 + .9856474 * n + 1.915 * sin(g) + .02 * sin(2 * g)) * r; val e = 23.439 * r
            val ra = atan2(cos(e) * sin(l), cos(l)); val dec = asin(sin(e) * sin(l))
            val hour = ((280.46061837 + 360.98564736629 * n + lon) % 360) * r - ra
            return asin(sin(lat * r) * sin(dec) + cos(lat * r) * cos(dec) * cos(hour)) / r
        }

        /** The middle one of the gaps between cells (mV) under 30 kW or more: a weak cell drops furthest when it works hardest, every time. */
        fun sagMv(s: List<Sample>) = s.filter { it.kw >= 30 && !it.cellMin.isNaN() && !it.cellMax.isNaN() }.takeIf { it.size >= 5 }?.map { (it.cellMax - it.cellMin) * 1000 }?.sorted()?.let { it[it.size / 2] }

        /** Per wheel, psi lost a week against the mean of the other three: straight line through (time, pressures) over a week or more. */
        fun leaks(p: List<Pair<Long, List<Double>>>): List<Double?> = List(4) { w ->
            val pts = p.filter { it.second.size == 4 && it.second.none { v -> v.isNaN() || v < 5 } }
                .map { (t, v) -> t / (7 * 86_400_000.0) to v[w] - (v.sum() - v[w]) / 3 }
            if (pts.size < 4 || pts.maxOf { it.first } - pts.minOf { it.first } < 1) return@List null
            val mx = pts.map { it.first }.average(); val my = pts.map { it.second }.average()
            -pts.sumOf { (it.first - mx) * (it.second - my) } / pts.sumOf { (it.first - mx).pow(2) }
        }

        /** Consumption over the last [km] of a drive in [n] equal stretches, newest last; null where it hadn't started yet. */
        fun bars(s: List<Sample>, km: Double, n: Int = BARS): List<Double?> {
            val d = DoubleArray(n); val e = DoubleArray(n); var back = 0.0
            for (i in s.size - 1 downTo 1) {
                val h = (s[i].t - s[i - 1].t) / 3_600_000.0
                if (h <= 0 || h > 10.0 / 3600 || s[i].kmh.isNaN() || s[i].kw.isNaN()) continue
                val b = n - 1 - (back / km * n).toInt()
                if (b < 0) break
                d[b] += s[i].kmh * h; e[b] += s[i].kw * h; back += s[i].kmh * h
            }
            return List(n) { if (d[it] > km / n * .2) e[it] / d[it] * 100 else null }
        }
    }
}

/**
 * Speed at the pace of the battery readings, from the motor. GPS comes once a second, so it only teaches how many km/h a
 * motor turn is worth, and only while it agrees with the Kona's gearing (about .0156): until then, GPS it is.
 */
class Speedo {
    private var each = 0.0
    fun of(gps: Double?, rpm: Int?): Double? {
        val turn = rpm?.let(::abs) ?: return gps
        if (gps != null && gps > 20 && turn > 0) (gps / turn).takeIf { it in .014..0.0172 }?.let { each = if (each == 0.0) it else each + (it - each) * .02 }
        return if (each > 0) turn * each else gps
    }
}
