package com.akki.konatrip

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@org.robolectric.annotation.Config(sdk = [34])
@RunWith(RobolectricTestRunner::class) // org.json is an Android stub on the plain JVM
class MaintenanceTest {
    @Test fun speedBandsCountWholeStretches() {
        // from a stop to 60 km/h on 40 kW, along on 5 kW, back to a stop giving 20 kW back, then a minute at the lights; the last stop is a long one
        fun at(i: Int) = when { i < 15 -> i * 4.0 to 40.0; i < 75 -> 60.0 to 5.0; i < 90 -> (90 - i) * 4.0 to -20.0; else -> 0.0 to 2.0 }
        val s = (0..1400).map { i -> val (v, kw) = if (i < 750) at(i % 150) else 0.0 to 2.0
            Sample(i * 1000L, kmh = v, kw = kw, cellMin = 3.76, cellMax = 3.80, auxV = if (i == 0) 12.6 else 14.1) }
        val st = TripStats.of(1, s); val kwh = s.filter { it.t in 1..690_000 }.sumOf { it.kw } / 3600
        assertEquals(6.25, st.km[2], 0.05); assertEquals(st.km.sum(), st.km[2], 1e-9) // all of it at 50 on average, none at the speeds passed through
        assertEquals(kwh, st.kwh[2], 0.02)        // pulling away and short waits are in, the ten minutes parked aren't
        assertEquals(40.0, st.spreadMv, 0.01)
        assertEquals(12.6, st.auxOn, 1e-9)
        assertEquals(st.line(), TripStats.parse(st.line())!!.line())
    }

    @Test fun remindersFollowTheNewestEntry() {
        val day = 86_400_000L
        val l = listOf(
            LogEntry(1, "tyres", 0, 12_100, 31_600.0, everyKm = 10_000),
            LogEntry(2, "rotation", 100 * day, 30_900, 400.0, everyKm = 10_000),
            LogEntry(3, "service", 50 * day, 32_020, 5_250.0, items = listOf(LineItem("Filter", false, 850.0)), everyKm = 10_000, everyMonths = 12),
        )
        val r = Logbook.reminders(l).associateBy { it.key }
        assertEquals(40_900, r["rotation"]!!.dueKm)
        assertEquals(1_240, r["rotation"]!!.kmLeft(39_660))
        assertFalse(r["rotation"]!!.soon(39_660, 101 * day))
        assertTrue(r["rotation"]!!.soon(40_500, 101 * day))
        assertEquals(42_020, r["service"]!!.dueKm)
        val back = LogEntry.parse(JSONObject(l[2].json().toString()))
        assertEquals(l[2], back)
    }

    @Test fun alerts() {
        assertTrue(auxAlert(listOf(12.1, 12.0, 12.1, 12.6)))
        assertFalse(auxAlert(listOf(12.1, 12.5, 12.0)))
    }
}
