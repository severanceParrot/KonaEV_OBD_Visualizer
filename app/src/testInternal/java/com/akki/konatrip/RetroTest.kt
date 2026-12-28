package com.akki.konatrip

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Rect
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import kotlin.math.sin

/** The internal build's drawn car screen, painted from sample readings to app/build/outputs/retro. */
@RunWith(AndroidJUnit4::class) @GraphicsMode(GraphicsMode.Mode.NATIVE) @Config(sdk = [34])
class RetroTest {
    private val ctx = ApplicationProvider.getApplicationContext<Context>()
    private val now = System.currentTimeMillis()
    private fun trip(id: Long, per: Double) = (now - (9 - id) * 86_400_000L).let { at -> TripSummary(id, at - 40 * 60_000, at, 18.4, 18.4 * per / 100, .4, 80.0, 74.0, 34.0, 82.0, 60.0, 55.0, 27.0, 30.0, 31.0, 1, 1, 0.0, 84) }
    private val car = CarData(socBms = 71.0, socDisplay = 74.0, soh = 96.4, voltage = 341.0, current = 150.0, maxRegenKw = 98.0, battMinC = 27, battMaxC = 28, indoorC = 24.0, outdoorC = 31.0,
        cells = List(96) { if (it >= 90) null else if (it == 52) 3.76 else 3.8 }, tyres = listOf(37.0 to 34, 36.2 to 35, 34.8 to 33, 29.0 to 33))
    private val trips = listOf(trip(9, 12.4)) + (1L..8L).map { trip(it, 13.6) }
    private val log = (0..1500).map { i -> Sample(i * 1000L, kmh = 40 + 20 * sin(i / 60.0), kw = 6 + 9 * sin(i / 37.0)) }
    private val logged = RetroData.Log(12.0, true, 40.0, listOf(.02, -.05, .7, .0), 37.0, 37.6, .4, 21.0, mapOf(true to (4..19).associateWith { if (it < 15) 41.0 else 18.0 }, false to (4..19).associateWith { 7.0 }))
    private fun launch(top: Double) = Move(now, true, (0..45).map { (it / 5.0).let { s -> Move.Point(s, top * (1 - kotlin.math.exp(-s / 5)) / (1 - kotlin.math.exp(-1.8)), if (s < 1) 95 * s else 95 - s * 4) } })
    private fun stop(regen: Double) = Move(now, false, (0..30).map { (it / 5.0).let { s -> Move.Point(s, 62 - s * 10, -regen * sin(s / 6 * 3.1)) } })
    private val moves = listOf(30.0, 46.0, 18.0, 40.0, 52.0, 35.0).map { stop(it) } + launch(104.0) + stop(44.0)
    private val drive = RetroData.of(Snap(car, LiveState(running = true, recording = true, car = car, trip = trips[0], kmh = 52.0), trips, null), .9, RetroData.bars(log, 10.0), false, logged, moves, 3.9 to 8.1)
    private fun charging(dc: Boolean) = car.copy(current = if (dc) -130.0 else -20.8).let { c -> RetroData.of(Snap(c, LiveState(running = true, car = c, charge = ChargeSession(now - 70 * 60_000, now, 52.0, 74.0, 8.6, if (dc) 46.0 else 7.1, true)), trips, null), .9, emptyList(), false, logged) }

    private fun shot(name: String, page: Int, d: RetroData, w: Int = 1280, at: Float = 4f, art: RetroArt = RetroArt(ctx.assets)) {
        val b = Bitmap.createBitmap(w, 620, Bitmap.Config.ARGB_8888); val c = Canvas(b)
        if (page == RetroArt.CHARGE) { art.draw(c, Rect(0, 0, w, 620), 0f, page, page, 9f, 1, 4, d); art.draw(c, Rect(0, 0, w, 620), 1f, page, page, 9f, 1, 4, d); Thread.sleep(3000) }
        var t = 0f; while (t < at) { art.draw(c, Rect(0, 0, w, 620), t, page, page, 9f, 1, 4, d); t += .1f }
        File("build/outputs/retro").mkdirs(); File("build/outputs/retro/$name.png").outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 100, it) }
        // something lit in the middle, whatever has been read
        assertTrue(name, (0 until w step 4).any { x -> (100..500 step 4).any { y -> android.graphics.Color.luminance(b.getPixel(x, y)) > .3f } })
    }

    @Test fun pages() {
        shot("start", RetroArt.DRIVE, drive, at = 1f); shot("drive", RetroArt.DRIVE, drive); shot("energy", RetroArt.ENERGY, drive); shot("car", RetroArt.CAR, drive); shot("battery", RetroArt.BATTERY, drive); shot("split", RetroArt.DRIVE, drive, 775)
    }
    @Test fun replay() {
        shot("replay-moving", RetroArt.REPLAY, drive)
        val still = RetroData.of(Snap(car.copy(current = 2.0), LiveState(running = true, recording = true, car = car.copy(current = 2.0), trip = trips[0], kmh = 0.0), trips, null), .9, emptyList(), false, logged, moves, 3.9 to 8.1)
        shot("replay-stop", RetroArt.REPLAY, still, at = 5f); shot("replay-launch", RetroArt.REPLAY, still, at = 16.5f)
    }
    @Test fun charging() { shot("charge", RetroArt.CHARGE, charging(false)); shot("charge-dc", RetroArt.CHARGE, charging(true)); shot("split-charge", RetroArt.CHARGE, charging(true), 775) }
    @Test fun nothingRead() { val none = RetroData.of(Snap(CarData(), LiveState(), emptyList(), null), null, emptyList(), false); (0..5).forEach { shot("none$it", it, none) } }

    @Test fun consumptionBars() {
        val b = RetroData.bars((0..3600).map { Sample(it * 1000L, kmh = 36.0, kw = if (it > 3500) 7.2 else 3.6) }, 10.0) // 36 km/h: 1 km every 100 s
        assertEquals(20.0, b.last()!!, .1); assertEquals(10.0, b[0]!!, .1); assertEquals(32, b.size)
        val short = RetroData.bars((0..100).map { Sample(it * 1000L, kmh = 36.0, kw = 3.6) }, 10.0) // 1 km so far
        assertNull(short[0]); assertEquals(10.0, short.last()!!, .1)
        assertTrue(RetroData.bars(emptyList(), 10.0).all { it == null })
    }

    @Test fun inferred() {
        assertTrue(drive.vsKm!! > 0) // this trip uses less than usual
        assertEquals(74 - 12 * drive.kwh!! / (drive.kwh!! / drive.usual!! * 100 + drive.vsKm!!) / (39.2 * .964) * 100, drive.backSoc!!, .1)
        assertTrue(drive.rangeAt(70.0)!! > drive.rangeAt(80.0)!!)
        assertEquals(9 * 18.4 / 8.03, RetroData.perDay(trips, now)!!, .1)
        assertNull(RetroData.perDay(trips.take(1), now))
    }

    @Test fun leaks() {
        val day = 86_400_000L // warmer days lift all four; only the rear left loses 0.7 psi a week
        val p = (0..14).map { it * day to List(4) { w -> 35 + it * .1 - if (w == 2) it * .1 else 0.0 } }
        RetroData.leaks(p).let { assertEquals(.7, it[2]!!, .01); assertTrue(it[0]!! < RetroData.LEAK) }
        assertNull(RetroData.leaks(p.take(5))[2]) // under a week says nothing yet
        assertEquals(RetroData.Tyre(33.0, false, .7).days!!, 30.0, .1)
    }

    @Test fun chargesSay() {
        fun r(min: Int, soc: Double, kw: Double) = ChargeLog.Reading(min * 60_000L, soc, kw, 25.0, 26.0)
        val c = (0..120).map { r(it, 40 + it * .3, 7.0) } // 7 kW for 2 h = 14 kWh for 36 %
        assertEquals(14 / .36, RetroData.capacity(c)!!, .01); assertNull(RetroData.capacity(c.take(60))); assertNull(RetroData.capacity(c.take(20) + c.drop(40)))
        assertEquals(75, RetroData.stopAt(logged.curves[true]!!)); assertEquals(80, RetroData.stopAt(emptyMap()))
        assertEquals(7.0, RetroData.curve(c)[10]!!, 1e-9)
        val day = 86_400_000L; fun t(d: Long, a: Double, b: Double) = trip(1, 13.0).copy(id = d, start = d * day, end = d * day + 3_600_000, socStart = a, socEnd = b)
        val l = listOf(t(1, 80.0, 70.0), t(4, 69.0, 60.0), t(6, 90.0, 80.0))
        assertNull(RetroData.parkedPct(l, emptyList())) // the jump to 90 % is a charge
        assertEquals(2 / (5 - 1 / 12.0), RetroData.parkedPct(listOf(t(1, 80.0, 70.0), t(4, 69.0, 60.0), t(6, 59.0, 50.0)), emptyList())!!, 1e-6)
    }

    @Test fun homeIsWhereDrivesBegin() {
        fun at(lat: Double) = Sample(0, lat = lat, lon = 77.0)
        assertEquals(13.0, RetroData.home(List(4) { at(13.0) } + listOf(at(13.1), at(13.2), at(13.3)))!!.lat, 1e-3)
        assertNull(RetroData.home((0..8).map { at(13 + it * .1) }))
    }

    @Test fun wayBackAndCells() {
        fun at(lat: Double) = Sample(0, lat = lat, lon = 77.0, kw = 40.0, cellMin = 3.70, cellMax = 3.74)
        assertEquals(1.4 * 1.112, RetroData.backKm(listOf(at(13.0), at(13.01)), 9.0)!!, .01) // 1.1 km as the crow flies
        assertEquals(1.0, RetroData.backKm(listOf(at(13.0), at(13.01)), 1.0)!!, 1e-9)
        assertEquals(40.0, RetroData.sagMv(List(5) { at(13.0) })!!, .01); assertNull(RetroData.sagMv(List(4) { at(13.0) }))
    }
}
