package com.akki.konatrip

import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class CarsTest {
    private val ctx = ApplicationProvider.getApplicationContext<android.content.Context>()
    @After fun back() = Cars.choose(ctx, CarModel.KONA39)

    private fun read(vararg replies: String) = replies.fold(CarData()) { d, r -> val b = Elm.parse("$r\r\r>")!!; Tata.apply(d, "22" + r.substring(2, 6), b) }

    /** Replies captured from a parked Nexon, Tigor and Punch (evMonitor's notes). */
    @Test fun tataReplies() {
        val nexon = read("6234010D7F".replace("3401", "3400"), "6234017D2E")
        assertEquals(345.5, nexon.voltage!!, 1e-6); assertEquals(4.6, nexon.current!!, 1e-6)
        val tigor = read("6234000DEA", "6234017D4A"); assertEquals(356.2, tigor.voltage!!, 1e-6); assertEquals(7.4, tigor.current!!, 1e-6)
        val punch = read("6234007F30", "6234010CA0"); assertEquals(325.6, punch.voltage!!, 1e-6); assertEquals(3.2, punch.current!!, 1e-6)
        val rest = read("6234020309", "62340942", "62340B40", "6234150D05", "6234170CF8", "623492352A", "62A00100D431")
        assertEquals(77.7, rest.socDisplay!!, 1e-6); assertEquals(26, rest.battMaxC); assertEquals(24, rest.battMinC)
        assertEquals(3.333, rest.cellMaxV!!, 1e-6); assertEquals(3.320, rest.cellMinV!!, 1e-6); assertEquals(13.61, rest.auxV!!, 1e-6); assertEquals(54321, rest.odoKm)
    }
    @Test fun nonsenseIsLeftOut() {
        assertNull(read("6234013E80").current); assertNull(read("6234020000").socBms); assertNull(read("6234000000").voltage); assertNull(read("6234190096").cellMaxNo)
    }

    /** The two ends of the cells count only when nothing moved in between, and never from trips before they were read together. */
    @Test fun tataCellPairs() {
        fun reply(q: Req, v: Int) = byteArrayOf(0x62, 0x34, q.pid.takeLast(2).toInt(16).toByte(), (v shr 8).toByte(), v.toByte())
        Tata.cells { q -> reply(q, if (q.pid == "2234D5") 6 else 3308) }!!.let { assertEquals(3.308, it.first, 1e-6); assertEquals(3.314, it.second, 1e-6) } // the car's own gap
        Tata.cells { null } // refused, as a Tigor does: from now on both ends
        fun ask(vararg mv: Int): Pair<Double, Double>? { var i = 0; return Tata.cells { q -> val v = mv[i++]; byteArrayOf(0x62, 0x34, q.pid.takeLast(2).toInt(16).toByte(), (v shr 8).toByte(), v.toByte()) } }
        assertEquals(3.281, ask(3280, 3292, 3282)!!.first, 1e-6); assertEquals(3.292, ask(3280, 3292, 3282)!!.second, 1e-6)
        assertNull(ask(3050, 3292, 3270)); assertNull(Tata.cells { null })
        Cars.choose(ctx, CarModel.TIAGO24); val s = (0..60).map { Sample(1_000_000L + it * 1000, 12.9 + it * .0001, 77.5, 900.0, 40.0, 80.0, 35.0, 29.0, Double.NaN, Double.NaN, 31.0, cellMin = 3.05, cellMax = 3.28) }
        TripWriter(ctx, 1_000_000L).apply { s.forEach { add(it) }; finish() }
        assertTrue(TripStore.rawSamples(ctx, 1_000_000L).let { it.isNotEmpty() && it.all { x -> x.cellMin.isNaN() } })
        Cars.prefs(ctx, "car").edit().putLong("paired", 1).commit(); assertEquals(3.05, TripStore.rawSamples(ctx, 1_000_000L).first().cellMin, 1e-6)
    }

    @Test fun carsKeepApart() {
        CarStore.save(ctx, CarData(socDisplay = 50.0)); Prefs.setDongle(ctx, "KONA")
        ChargeLog.add(ctx, ChargeSession(0, 3_600_000, 40.0, 60.0, 8.0, 7.0, true))
        Cars.choose(ctx, CarModel.TIAGO19)
        assertNull(CarStore.load(ctx).socDisplay); assertNull(Prefs.dongle(ctx)); assertTrue(ChargeLog.list(ctx).isEmpty())
        assertEquals(9.6, kwhLeft(50.0, null), 1e-9)
        CarStore.save(ctx, CarData(socDisplay = 80.0))
        Cars.choose(ctx, CarModel.TIAGO24) // the same car with the other battery
        assertEquals(80.0, CarStore.load(ctx).socDisplay!!, 1e-6)
        Cars.load(ctx); assertEquals(CarModel.TIAGO24, Cars.now)
        Cars.choose(ctx, CarModel.KONA39)
        assertEquals(50.0, CarStore.load(ctx).socDisplay!!, 1e-6); assertEquals("KONA", Prefs.dongle(ctx)); assertEquals(1, ChargeLog.list(ctx).size)
    }

    /** Each car is offered what it sends and keeps its own dashboard. */
    @Test fun widgetsFollowTheCar() {
        val kona = Widgets.offered.map { it.id }; assertEquals(Widgets.all.size, kona.size); Dash.setPhone(ctx, listOf("tyres:w", "cabin"))
        Cars.choose(ctx, CarModel.TIAGO24)
        try {
            val gone = kona - Widgets.offered.map { it.id }.toSet(); assertEquals(setOf("cellmap", "cycles", "outside", "cabin", "tyres", "tyretemps", "tyre0", "tyre1", "tyre2", "tyre3"), gone.toSet())
            assertTrue(Dash.phone(ctx).all { t -> Widgets.offered.any { it.id == Dash.id(t) } }); Dash.setPhone(ctx, listOf("cells"))
            // with everything a Tiago sends, nothing it is offered about the car itself stays empty
            val t = CarData(socBms = 74.5, socDisplay = 74.5, soh = 97.0, voltage = 329.0, current = 24.0, battMinC = 29, battMaxC = 31, inletC = 28, cellMinV = 3.281, cellMaxV = 3.292, odoKm = 18234, auxV = 13.6)
            val s = Snap(t, LiveState(running = true, car = t), emptyList(), null)
            Widgets.offered.filter { it.group in listOf("Car", "Battery", "Temperatures") }.forEach { w -> assertTrue(w.id, w.read(s).value.trim('–', ' ').isNotEmpty()) }
        } finally { Cars.choose(ctx, CarModel.KONA39) }
        assertEquals(listOf("tyres:w", "cabin"), Dash.phone(ctx))
    }
}
