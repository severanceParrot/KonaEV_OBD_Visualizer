package com.akki.konatrip

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MovesTest {
    private val got = mutableListOf<Move>()
    private val catcher = MoveCatcher { got += it }
    private var t = 1_000_000L

    /** Drives [s] seconds at 5 readings a second, GPS once a second; the motor turns at 1 / 0.0157 rpm per km/h. */
    private fun drive(s: Double, gps: Boolean = true, rpm: Double = 1 / .0157, kw: Double, v: (Double) -> Double) {
        for (i in 0 until (s * 5).toInt()) { val k = v(i / 5.0); catcher.add(t, kw, (k * rpm).toInt(), k.takeIf { gps && i % 5 == 0 }, k.takeIf { gps }); t += 200 }
    }
    private fun warmUp() { drive(12.0, kw = 5.0) { 50.0 }; drive(3.0, kw = 0.0) { 0.0 }; got.clear() }

    @Test fun launchIsTimedFromStanding() {
        warmUp()
        drive(10.0, gps = false, kw = 90.0) { it * 10 } // 10 km/h a second, 0 to 98
        drive(4.0, gps = false, kw = 8.0) { 98.0 }
        val m = got.single(); assertTrue(m.launch)
        assertEquals(5.0, m.to(50.0)!!, .25) // within a reading: under 2 km/h counts as standing
        assertNull(m.to(100.0)); assertEquals(50.0, m.at(m.to(50.0)!!).kmh, .01)
    }

    @Test fun stopScoresWhatCameBack() {
        warmUp(); drive(6.0, kw = 5.0) { 54.0 }; got.clear()
        drive(6.0, kw = -20.0) { 54 - it * 9 }; drive(1.0, kw = .5) { 0.0 }
        val m = got.single(); assertTrue(!m.launch)
        assertEquals(.5 * 1800 * 225 / 3.6e6, m.motion, 1e-3) // 54 km/h = 15 m/s
        assertEquals(20 * 6 / 3600.0, m.back, .002); assertEquals(59.0, m.score, 4.0)
    }

    @Test fun gapsCreepingAndCoastingDontCount() {
        warmUp()
        drive(3.0, kw = 8.0) { it * 4 }; drive(3.0, kw = 1.0) { 0.0 } // creeping in traffic
        drive(6.0, kw = 5.0) { 60.0 }; drive(1.0, kw = -5.0) { 60 - it * 3 }; drive(3.0, kw = 10.0) { 57.0 } // a lift, not a stop
        assertTrue(got.none { !it.launch })
        got.clear(); drive(3.0, kw = 0.0) { 0.0 }; drive(3.0, kw = 80.0) { it * 10 }; t += 5_000; drive(5.0, kw = 80.0) { 30 + it * 10 }
        assertTrue(got.isEmpty()) // readings were missing in the middle
    }

    @Test fun motorSpeedNeedsGpsToAgree() {
        drive(12.0, rpm = 100.0, kw = 5.0) { 50.0 } // not the motor after all
        assertNull(catcher.motorKmh(5000))
        warmUp(); assertEquals(78.5, catcher.motorKmh(5000)!!, .2)
    }
}
