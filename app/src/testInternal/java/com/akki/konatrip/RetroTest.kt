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
    private fun trip(id: Long, per: Double) = TripSummary(id, now - 40 * 60_000, now, 18.4, 18.4 * per / 100, .4, 80.0, 74.0, 34.0, 82.0, 60.0, 55.0, 27.0, 30.0, 31.0, 1, 1, 0.0, 84)
    private val car = CarData(socBms = 71.0, socDisplay = 74.0, soh = 96.4, voltage = 341.0, current = 150.0, battMinC = 27, battMaxC = 28, indoorC = 24.0, outdoorC = 31.0,
        tyres = listOf(37.0 to 34, 36.2 to 35, 34.8 to 33, 29.0 to 33))
    private val trips = listOf(trip(9, 12.4)) + (1L..8L).map { trip(it, 13.6) }
    private val log = (0..1500).map { i -> Sample(i * 1000L, kmh = 40 + 20 * sin(i / 60.0), kw = 6 + 9 * sin(i / 37.0)) }
    private val drive = RetroData.of(Snap(car, LiveState(running = true, recording = true, car = car, trip = trips[0], kmh = 52.0), trips, null), .9, RetroData.bars(log, 10.0), false)
    private fun charging(dc: Boolean) = car.copy(current = if (dc) -130.0 else -20.8).let { c -> RetroData.of(Snap(c, LiveState(running = true, car = c, charge = ChargeSession(now - 70 * 60_000, now, 52.0, 74.0, 8.6, if (dc) 46.0 else 7.1, true)), trips, null), .9, emptyList(), false) }

    private fun shot(name: String, page: Int, d: RetroData, w: Int = 1280, at: Float = 4f, art: RetroArt = RetroArt(ctx.assets)) {
        val b = Bitmap.createBitmap(w, 620, Bitmap.Config.ARGB_8888); val c = Canvas(b)
        if (page == RetroArt.CHARGE) { art.draw(c, Rect(0, 0, w, 620), 0f, page, page, 9f, 1, 4, d); art.draw(c, Rect(0, 0, w, 620), 1f, page, page, 9f, 1, 4, d); Thread.sleep(3000) }
        var t = 0f; while (t < at) { art.draw(c, Rect(0, 0, w, 620), t, page, page, 9f, 1, 4, d); t += .1f }
        File("build/outputs/retro").mkdirs(); File("build/outputs/retro/$name.png").outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 100, it) }
        // something lit in the middle, whatever has been read
        assertTrue(name, (0 until w step 4).any { x -> (100..500 step 4).any { y -> android.graphics.Color.luminance(b.getPixel(x, y)) > .3f } })
    }

    @Test fun pages() {
        shot("start", RetroArt.DRIVE, drive, at = 1f); shot("drive", RetroArt.DRIVE, drive); shot("energy", RetroArt.ENERGY, drive); shot("car", RetroArt.CAR, drive); shot("split", RetroArt.DRIVE, drive, 775)
    }
    @Test fun charging() { shot("charge", RetroArt.CHARGE, charging(false)); shot("charge-dc", RetroArt.CHARGE, charging(true)); shot("split-charge", RetroArt.CHARGE, charging(true), 775) }
    @Test fun nothingRead() { val none = RetroData.of(Snap(CarData(), LiveState(), emptyList(), null), null, emptyList(), false); (0..3).forEach { shot("none$it", it, none) } }

    @Test fun consumptionBars() {
        val b = RetroData.bars((0..3600).map { Sample(it * 1000L, kmh = 36.0, kw = if (it > 3500) 7.2 else 3.6) }, 10.0) // 36 km/h: 1 km every 100 s
        assertEquals(20.0, b.last()!!, .1); assertEquals(10.0, b[0]!!, .1); assertEquals(32, b.size)
        val short = RetroData.bars((0..100).map { Sample(it * 1000L, kmh = 36.0, kw = 3.6) }, 10.0) // 1 km so far
        assertNull(short[0]); assertEquals(10.0, short.last()!!, .1)
        assertTrue(RetroData.bars(emptyList(), 10.0).all { it == null })
    }

    @Test fun rangeUses() {
        assertEquals(1.0, RetroData.uses(80.0, 20.0, .7).sumOf { it.second }, 1e-9)
        assertEquals(1.0, RetroData.uses(0.0, 1.0, .7)[2].second, 1e-9) // standing still: only climate and electronics
        assertEquals(0.0, RetroData.uses(60.0, -30.0, .7)[3].second, 1e-9) // braking isn't speeding up
    }
}
