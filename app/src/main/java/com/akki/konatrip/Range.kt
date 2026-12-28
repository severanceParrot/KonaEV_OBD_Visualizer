package com.akki.konatrip

import kotlin.math.abs
import kotlin.math.roundToInt

/** One thing that moves the predicted range: [per100] is how much more (or less, below 0) you use because of it, in kWh/100 km. */
data class RangeReason(val name: String, val per100: Double)

/** Predicted use from here on, and why it differs from [usual] (your recent driving). */
class Prediction(val per100: Double, val usual: Double, val reasons: List<RangeReason>) {
    /** "Harder driving −9 km": the biggest reason worth at least 2 km on [kwh] left, or null. */
    fun why(kwh: Double): String? = reasons.maxByOrNull { abs(it.per100) }?.let { r ->
        val km = kwh / per100 * 100 - kwh / (per100 - r.per100) * 100
        if (abs(km) < 2) null else "${r.name} ${if (km < 0) "−" else "+"}${Units.d(abs(km)).roundToInt()} ${Units.dU}"
    }
}

/**
 * Consumption for the range estimate, from what this car has really done: your recent average, moved by how trips at
 * about today's outside temperature compared with your others, then by the trip you're driving now. A short trip counts
 * for little (2 km in: 12 %); after 15 km it counts for half, so hard driving, AC and traffic show up as they happen.
 */
fun predict(trips: List<TripSummary>, live: TripSummary?, outC: Double?): Prediction {
    val usual = recentPer100(trips)
    val known = trips.filter { it.km >= 1 && it.kwh > 0 && !it.outdoorC.isNaN() }
    val near = if (outC == null) emptyList() else known.filter { abs(it.outdoorC - outC) <= 4 }
    val nearKm = near.sumOf { it.km }
    // under 30 km at this temperature says nothing yet; more km, more trust
    val temp = if (nearKm < 30 || near.size == known.size) 0.0 else (allPer100(near) / allPer100(known) - 1) * usual * nearKm / (nearKm + 100)
    val base = usual + temp
    val drive = live?.takeIf { it.km >= 2 && it.kwh > 0 }?.let { (it.kwh / it.km * 100 - base) * it.km / (it.km + 15) } ?: 0.0
    val reasons = listOfNotNull(
        outC?.takeIf { temp != 0.0 }?.let { RangeReason("At ${Units.deg(it)} outside", temp) },
        live?.takeIf { drive != 0.0 }?.let { RangeReason(causeOf(it, trips.filter { t -> t.id != it.id && t.km >= 1 }, drive > 0)?.replaceFirstChar(Char::uppercase) ?: "This trip", drive) },
    )
    return Prediction((base + drive).coerceIn(6.0, 60.0), usual, reasons)
}

/** The likeliest reason [t] used more ([worse]) or less than your other trips; null when nothing stands out. */
fun causeOf(t: TripSummary, others: List<TripSummary>, worse: Boolean): String? {
    if (others.isEmpty() || t.km <= 0) return null
    val km = others.sumOf { it.km }
    fun avg(f: (TripSummary) -> Double) = others.sumOf { f(it) * it.km } / km
    // each cause as how far this trip is from your usual, in rough "share of the difference" terms
    return listOf(
        (if (worse) "faster driving" else "gentler speeds") to (t.fastShare - avg { it.fastShare }) * 2,
        (if (worse) "hard accelerating and braking" else "smooth driving") to ((t.hardAccel + t.hardBrake) / t.km - avg { (it.hardAccel + it.hardBrake) / it.km }) * 3,
        (if (worse) "climbing" else "downhill") to ((t.climbM - t.descentM) / t.km - avg { (it.climbM - it.descentM) / it.km }) / 10,
        (if (worse) "slow traffic" else "free-flowing traffic") to (avg { it.avgKmh } - t.avgKmh) / 30,
    ).map { (n, v) -> n to if (worse) v else -v }.maxByOrNull { it.second }?.takeIf { it.second > 0.1 }?.first
}

const val AIR = "Pushing through the air"
const val ROLLING = "Tyres rolling"
const val SPEEDING = "Speeding up and slowing down"
const val CLIMATE = "Climate and electronics"
const val HILLS = "Hills"
/** What a trip's energy is split into, in the order charts stack it. */
val USES = listOf(ROLLING, AIR, CLIMATE, HILLS, SPEEDING)

/** Where a trip's energy went: [kwh] for one use. Hills can be below 0 when the drive ended lower than it began. */
data class EnergyUse(val name: String, val kwh: Double)

/**
 * Splits a trip's measured energy into what used it. The total is measured (battery volts × amps); the split is an
 * estimate: climate from the draw while standing, air and tyres from speed, hills from height, and the rest is
 * speeding up and slowing down. Null without GPS speed or on trips under 1 km.
 */
fun energyUses(s: List<Sample>, t: TripSummary): List<EnergyUse>? {
    if (t.km < 1 || t.kwh <= 0) return null
    var air = 0.0; var moved = 0.0
    s.zipWithNext { a, b ->
        val h = (b.t - a.t) / 3_600_000.0; val v = (a.kmh + b.kmh) / 2
        if (h <= 0 || h > 10.0 / 3600 || v.isNaN()) return@zipWithNext
        moved += v * h; air += Insights.AERO * v * v * v * h / 100
    }
    if (moved < 0.5) return null
    air *= t.km / moved // GPS gaps
    val aux = energySplit(s, t.kwh)?.second
    val roll = Insights.ROLL * t.km / 100
    val hills = hillKwh(t.climbM - t.descentM)
    val rest = t.kwh - air - roll - hills - (aux ?: 0.0)
    val k = if (rest < 0) ((air + roll + rest) / (air + roll)).coerceAtLeast(0.0) else 1.0 // the estimates can't add up to more than was used
    return listOfNotNull(
        EnergyUse(AIR, air * k), EnergyUse(ROLLING, roll * k),
        EnergyUse(if (aux == null) "$SPEEDING, climate" else SPEEDING, rest.coerceAtLeast(0.0)),
        aux?.let { EnergyUse(CLIMATE, it) }, EnergyUse(HILLS, hills),
    )
}

/** Battery energy to raise the car (1,800 kg with two people) by [m] metres; below 0, what regen returns coming down. Estimate. */
fun hillKwh(m: Double) = (1_800 * 9.81 * m / 3.6e6).let { if (it > 0) it / 0.9 else it * 0.7 }

/**
 * The part of the tyres' rolling energy that comes from running at [psi] instead of [usual]; above 0 = costs more.
 * GUESS: rolling resistance goes with pressure to the power −0.4, the usual figure for car tyres; not measured on this car.
 */
fun pressureKwh(rollKwh: Double, psi: Double, usual: Double) = if (psi > 5 && usual > 5) rollKwh * (1 - Math.pow(psi / usual, 0.4)) else Double.NaN

/** A trip as a point: [x] = the condition looked at, [per100] = kWh/100 km, weighted by [km]. */
data class Dot(val x: Double, val per100: Double, val km: Double)

/**
 * Your drives sorted by a condition and cut into three groups of the same size: (average condition, kWh/100 km) of each.
 * Only measured averages, no curve fitting. Null under six drives, or when the condition hardly changed.
 */
fun thirds(dots: List<Dot>, minSpread: Double): List<Pair<Double, Double>>? {
    val d = dots.filter { !it.x.isNaN() && !it.per100.isNaN() && it.km > 0 }.sortedBy { it.x }
    if (d.size < 6) return null
    val n = d.size
    val g = (0..2).map { d.subList(n * it / 3, n * (it + 1) / 3) }
        .map { p -> p.sumOf { it.x * it.km } / p.sumOf { it.km } to p.sumOf { it.per100 * it.km } / p.sumOf { it.km } }
    return g.takeIf { it[2].first - it[0].first >= minSpread }
}
