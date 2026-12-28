package com.akki.konatrip

import org.junit.Assert.assertEquals
import org.junit.Test

class RangeTest {
    private fun trip(km: Double, per100: Double) = TripSummary(0, 0, 0, km, km * per100 / 100, 0.0, 0.0, 0.0, 0.0, 0.0,
        0.0, 0.0, 0.0, 0.0, 0.0, 0, 0, 0.0, 0)

    @Test fun newest100kmCountTwice() {
        // 100 km at 12 (newest), then 400 km at 15: (2·12 + 4·15) / 6 = 14
        val trips = List(10) { trip(10.0, 12.0) } + List(40) { trip(10.0, 15.0) } + trip(50.0, 30.0) // past 500 km: ignored
        assertEquals(14.0, recentPer100(trips), 1e-9)
    }

    @Test fun guessUntil5km() = assertEquals(14.0, recentPer100(listOf(trip(3.0, 20.0))), 1e-9)

    @Test fun healthShrinksEnergyLeft() = assertEquals(0.5 * CAPACITY_KWH * 0.9, kwhLeft(50.0, 90.0), 1e-9)

    private fun t(id: Long, km: Double, per100: Double, outC: Double = Double.NaN, acc: Int = 0) =
        trip(km, per100).copy(id = id, outdoorC = outC, hardAccel = acc)

    @Test fun rangeFollowsTheTripYouAreDriving() {
        val log = (1L..10L).map { t(it, 20.0, 12.0) }
        assertEquals(12.0, predict(log, null, null).per100, 1e-9)
        assertEquals(12.0, predict(log, t(99, 1.0, 30.0), null).per100, 1e-9) // too short to mean anything
        val p = predict(log, t(99, 15.0, 18.0, acc = 12), null) // half way from 12 to 18
        assertEquals(15.0, p.per100, 1e-9)
        assertEquals("Hard accelerating and braking −50 km", p.why(30.0)) // 200 km instead of 250
    }

    @Test fun rangeUsesYourOwnTripsAtThisTemperature() {
        val log = (1L..5L).map { t(it, 20.0, 12.0, 25.0) } + (6L..10L).map { t(it, 20.0, 15.0, 38.0) }
        val hot = predict(log, null, 37.0)
        assertEquals(1, hot.reasons.size)
        assert(hot.per100 > hot.usual && predict(log, null, 25.0).per100 < hot.usual)
        assertEquals(hot.usual, predict(log, null, 5.0).per100, 1e-9) // never driven at 5°: no guess
    }

    @Test fun energyUsesAddUpToTheMeasuredTotal() {
        val s = (0..1200).map { Sample(it * 1000L, 12.9 + it * 0.0001, 77.6, 900.0, kmh = if (it % 300 < 60) 0.0 else 50.0, kw = if (it % 300 < 60) 0.8 else 8.0) }
        listOf(1.0, 0.5).forEach { k ->
            val sum = summarize(1, s.map { it.copy(kw = it.kw * k) })
            val uses = energyUses(s.map { it.copy(kw = it.kw * k) }, sum)!!
            assertEquals(sum.kwh, uses.sumOf { it.kwh }, 1e-6)
        }
    }

    @Test fun thirdsCompareOnlyClearlyDifferentConditions() {
        val hot = (0..8).map { Dot(20.0 + it, 12.0 + it / 3, 10.0) }
        val g = thirds(hot, 3.0)!!
        assertEquals(21.0, g[0].first, 1e-9); assertEquals(12.0, g[0].second, 1e-9); assertEquals(14.0, g[2].second, 1e-9)
        assertEquals(null, thirds(hot, 10.0)); assertEquals(null, thirds(hot.take(5), 1.0))
    }

    @Test fun softerTyresCostMore() {
        assertEquals(0.0, pressureKwh(1.0, 35.0, 35.0), 1e-9)
        assert(pressureKwh(1.0, 31.0, 35.0) in 0.01..0.1 && pressureKwh(1.0, 38.0, 35.0) < 0)
        assert(pressureKwh(1.0, Double.NaN, 35.0).isNaN())
    }

    @Test fun tripStatsSurviveTheirFile() {
        val s = (0..1200).map { Sample(it * 1000L, 12.9 + it * 0.0001, 77.6, 900.0, kmh = if (it % 300 < 60) 0.0 else 50.0, kw = if (it % 300 < 60) 0.8 else 8.0, inC = 25.0) }
        val a = TripStats.of(1, s); val b = TripStats.parse(a.line())!!
        assertEquals(25.0, b["inC"], 1e-9); assert(b["psi"].isNaN()); assertEquals(a[CLIMATE], b[CLIMATE], 1e-9); assert(b[CLIMATE] > 0)
        assertEquals(null, TripStats.parse("v1,1,2,3"))
    }

    @Test fun periodsCoverTheirDaysOnce() {
        val now = 1_798_446_897_000 // 28 Dec 2026
        listOf(1 to 7, 2 to 5, 3 to 12).forEach { (kind, n) ->
            val p = period(kind, 0, now)
            assertEquals(n, p.parts.size); assert(now in p.start until p.end)
            assertEquals(p.start, p.parts.first().second); assertEquals(p.end, p.parts.last().third)
            p.parts.zipWithNext { a, b -> assertEquals(a.third, b.second) }
            assertEquals(p.start, period(kind, 1, now).end)
        }
    }

    @Test fun timeToAlertSlowsOnFastChargersAbove80() {
        assertEquals(Insights.minutesToCharge(50.0, 7.0, false), Insights.minutesToCharge(50.0, 7.0, false, 100.0))
        val to80 = Insights.minutesToCharge(50.0, 40.0, true)!!; val full = Insights.minutesToCharge(50.0, 40.0, true, 100.0)!!
        assertEquals(20, to80); assertEquals(54, full) // 80 to 100 at 15 kW takes about 35 min
    }
}
