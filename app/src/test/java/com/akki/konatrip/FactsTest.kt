package com.akki.konatrip

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class FactsTest {
    private val day = 86_400_000L
    private val now = 1_767_250_000_000L // Thu 1 Jan 2026, 12:16 in India

    @Test fun planSharesOutTheBattery() {
        val p = plan(soc = 50.0, rangeKm = 150.0, usual = 40.0, today = 0.0, now = now)!! // 300 km full, 30 kept back: three days of 40
        assertEquals(3, p.days.size); assertEquals(150.0, p.days.sumOf { it.second } + p.spare, 1e-6); assertEquals(300.0, p.full, 1e-6)
        assertEquals("Charge before you drive", plan(5.0, 15.0, 40.0, 0.0, now)!!.title)
        assertNull(plan(50.0, 150.0, 0.0, 0.0, now))
    }

    @Test fun loads() { assertEquals(Load.LIGHT, loadOf(10.0, 12.0)); assertEquals(Load.USUAL, loadOf(12.2, 12.0)); assertEquals(Load.HEAVY, loadOf(14.0, 12.0)); assertEquals(Load.USUAL, loadOf(Double.NaN, 12.0)) }

    @Test fun nothingIsMadeUpWithoutDrives() {
        val f = Facts(emptyList(), emptyList(), emptyList(), emptyList(), now)
        assertNull(f.fallsAway); assertNull(f.measured); assertNull(f.repeat); assertNull(f.allowHigh); assertEquals(0, f.drives)
        assertEquals(0, issues(f, CarData(), now).count { it.mark == Mark.BAD })
    }

    /** A battery that is fine down to 25 % and then drops fast, as the Tiago's does. */
    @Test fun dropBelowAQuarter() {
        val s = ArrayList<Sample>(); var soc = 80.0; var t = now - day; var km = 0.0
        while (soc > 5) { s += Sample(t, 13 + km / 111.2, 77.6, 900.0, 36.0, soc, 5.0, 29.0, Double.NaN, Double.NaN, 31.0); t += 1000; km += .01; soc -= if (soc > 25) .005 else .02 }
        val trip = summarize(1, s); val f = Facts(listOf(trip), listOf(TripStats.of(trip.id, s)), emptyList(), emptyList(), now)
        assertEquals(30, f.lowerUnder); assertEquals(true, f.fallsAway); assertEquals(Mark.BAD, issues(f, CarData(), now).first { it.title.startsWith("Charge falls") }.mark)
    }

    @Test fun oneCellAlwaysLast() {
        val f = Facts(emptyList(), emptyList(), emptyList(), List(8) { now - it * day to if (it == 3) 7 else 41 }, now)
        assertEquals(Triple(41, 7, 8), f.repeat)
        assertEquals(Mark.BAD, issues(f, CarData(cellMinV = 3.20, cellMaxV = 3.29), now).first { it.title.startsWith("One weak") }.mark)
        assertEquals(Mark.MID, issues(f, CarData(cellMinV = 3.26, cellMaxV = 3.29), now).first { it.title.startsWith("One weak") }.mark)
        assertEquals(Mark.OK, issues(f, CarData(cellMinV = 3.28, cellMaxV = 3.29), now).first { it.title.startsWith("One weak") }.mark) // always last, by nothing
    }
}
