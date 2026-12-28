package com.akki.konatrip

import kotlin.math.abs
import kotlin.math.pow

/** One launch (from standing) or one braking, reading by reading: [p] = seconds from its start, km/h, kW. */
class Move(val at: Long, val launch: Boolean, val p: List<Point>) {
    class Point(val s: Double, val kmh: Double, val kw: Double)
    val seconds get() = p.last().s
    /** Speed and power [s] seconds in. */
    fun at(s: Double): Point {
        val i = p.indexOfFirst { it.s >= s }; if (i < 0) return p.last(); if (i == 0) return p.first()
        val a = p[i - 1]; val b = p[i]; val k = (s - a.s) / (b.s - a.s)
        return Point(s, a.kmh + (b.kmh - a.kmh) * k, a.kw + (b.kw - a.kw) * k)
    }
    /** Seconds from standing to [kmh], or null if this launch didn't get there. */
    fun to(kmh: Double): Double? {
        val i = p.indexOfFirst { it.kmh >= kmh }; if (i < 1) return null
        val a = p[i - 1]; val b = p[i]; return a.s + (kmh - a.kmh) / (b.kmh - a.kmh) * (b.s - a.s)
    }
    /** kWh that came back into the battery. */
    val back get() = p.zipWithNext().sumOf { (a, b) -> ((-a.kw).coerceAtLeast(0.0) + (-b.kw).coerceAtLeast(0.0)) / 2 * (b.s - a.s) / 3600 }
    /** kWh of motion the car lost, for 1,800 kg (two people, as [hillKwh]). */
    val motion get() = .5 * 1_800 * ((p.first().kmh / 3.6).pow(2) - (p.last().kmh / 3.6).pow(2)) / 3.6e6
    /** Regen score: % of the car's motion that braking put back; the rest went to air, tyres and brake pads. Hills aren't counted: estimate. */
    val score get() = (back / motion * 100).coerceIn(0.0, 100.0)
}

/**
 * Picks launches and stops out of the readings as they come. Speed is the motor's, which arrives with the power several
 * times a second; GPS (once a second, a little late) checks it first and stands in until then.
 */
class MoveCatcher(private val found: (Move) -> Unit) {
    private class Raw(val t: Long, val kmh: Double, val kw: Double)
    private val ratios = ArrayDeque<Double>()
    private var gpsWas = Double.NaN
    private var up: MutableList<Raw>? = null; private var upMax = 0.0; private var upAt = 0L
    private var down: MutableList<Raw>? = null; private var pushAt = 0L
    private var lastT = 0L

    /** km/h from the motor, once enough steady GPS readings agree with it; else null. */
    fun motorKmh(rpm: Int?) = rpm?.takeIf { ratios.size >= 5 }?.let { abs(it) * ratios.sorted()[ratios.size / 2] }

    /** [gps] = km/h of a fix not seen before, else null; [gpsNow] = the latest known. */
    fun add(t: Long, kw: Double, rpm: Int?, gps: Double?, gpsNow: Double?) {
        if (gps != null) {
            // 7.98:1 gearing on 2.09 m tyres gives 0.0157 km/h per rpm; anything far off means the reading isn't the motor
            if (rpm != null && gps > 25 && abs(gps - gpsWas) < 1) (gps / abs(rpm)).takeIf { it in 0.0140..0.0175 }?.let { ratios += it; if (ratios.size > 25) ratios.removeFirst() }
            gpsWas = gps
        }
        val v = motorKmh(rpm) ?: gpsNow
        if (v == null || kw.isNaN() || t - lastT > 2_000) { up = null; down = null } // a gap in the readings: can't be replayed
        lastT = t; if (v == null || kw.isNaN()) return
        val r = Raw(t, v, kw)

        if (v < 2) { up = mutableListOf(r); upMax = 0.0; upAt = t }
        else up?.let { u ->
            u += r
            if (v > upMax + 1) { upMax = v; upAt = t }
            if (v < upMax - 3 || t - upAt > 2_500) { up = null; end(u.filter { it.t <= upAt }, true) }
        }

        val d = down
        if (d == null) { if (v >= 20 && kw < -2) { down = mutableListOf(r); pushAt = t } }
        else {
            d += r; if (kw < 2) pushAt = t
            if (v < 2 || t - pushAt > 800) { down = null; end(d.filter { it.t <= pushAt }, false) }
        }
    }

    private fun end(r: List<Raw>, launch: Boolean) {
        if (r.size < 4) return
        if (if (launch) r.last().kmh < 30 || r.maxOf { it.kw } < 20 else r.first().kmh - r.last().kmh < 15) return
        found(Move(r.first().t, launch, r.map { Move.Point((it.t - r.first().t) / 1000.0, it.kmh, it.kw) }))
    }
}
