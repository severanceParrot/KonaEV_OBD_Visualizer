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

/** The internal build's drawn car screen, painted from sample readings to app/build/outputs/drawn. */
@RunWith(AndroidJUnit4::class) @GraphicsMode(GraphicsMode.Mode.NATIVE) @Config(sdk = [34])
class DrawnTest {
    private val ctx = ApplicationProvider.getApplicationContext<Context>()
    private val now = System.currentTimeMillis()
    private fun trip(id: Long, per: Double) = (now - (9 - id) * 86_400_000L).let { at -> TripSummary(id, at - 40 * 60_000, at, 18.4, 18.4 * per / 100, .4, 80.0, 74.0, 34.0, 82.0, 60.0, 55.0, 27.0, 30.0, 31.0, 1, 1, 0.0, 84) }
    private val car = CarData(socBms = 71.0, socDisplay = 74.0, soh = 96.4, voltage = 341.0, current = 150.0, maxRegenKw = 98.0, battMinC = 27, battMaxC = 28, indoorC = 24.0, outdoorC = 31.0,
        cells = List(96) { if (it >= 90) null else if (it == 52) 3.76 else 3.8 }, tyres = listOf(37.0 to 34, 36.2 to 35, 34.8 to 33, 29.0 to 33))
    private val trips = listOf(trip(9, 12.4)) + (1L..8L).map { trip(it, 13.6) }
    private val log = (0..1500).map { i -> Sample(i * 1000L, kmh = 40 + 20 * sin(i / 60.0), kw = 6 + 9 * sin(i / 37.0)) }
    private val logged = CarFacts.Log(12.0, true, 40.0, listOf(.02, -.05, .7, .0), 37.0, 37.6, .4, 21.0, mapOf(true to (4..19).associateWith { if (it < 15) 41.0 else 18.0 }, false to (4..19).associateWith { 7.0 }),
        now - 3 * 86_400_000L to 90.0, listOf(EnergyUse(AIR, .4), EnergyUse(ROLLING, 1.1), EnergyUse(SPEEDING, .35), EnergyUse(CLIMATE, .43), EnergyUse(HILLS, -.1)))
    private val drive = CarFacts.of(Snap(car, LiveState(running = true, recording = true, car = car, trip = trips[0], kmh = 52.0), trips, null), .9, CarFacts.bars(log, 10.0), false, logged)
    private val world = List(60) { i -> CarFacts.Leg(i * .16f + sin(i / 6.0).toFloat() * .5f, i * .07f + sin(i / 9.0).toFloat() * 1.2f, 13 + 9 * sin(i / 5.0).toFloat()) }.let { r ->
        CarFacts.World(r.last().x, r.last().y, true, List(7) { n -> FloatArray(160) { i -> (if (i % 2 == 0) sin(n * 1.3) * i * .09 * (1 + n % 3) else sin(n * 1.3 + 1.57) * i * .07 * (1 + n % 3) + sin(i / 9.0) * .4).toFloat() } }, r, 5f) }
    private fun scene(rpm: Int = 3310) = drive.let { CarFacts(true, 52.0, 51.0, it.soc, it.usual, it.kwh, it.aux, it.vsKm, it.why, backSoc = 70.0, toHome = true, tyres = it.tyres, cells = it.cells, log = CarFacts.Log(world = world), trip = it.trip, battC = 27 to 28, rpm = rpm) }
    /** The scene's views, tapped through, and its start. */
    @Test fun living() { for (dark in listOf(false, true)) for ((name, taps, back) in listOf(Triple("road", 0, false), Triple("road-back", 0, true), Triple("xray", 1, false), Triple("map", 2, false), Triple("route", 3, false), Triple("start", -1, false), Triple("swing", -2, false), Triple("parked", -3, false))) {
        val b = Bitmap.createBitmap(1055, 631, Bitmap.Config.ARGB_8888); val c = Canvas(b); val art = CarArt(ctx.assets, wait = true); var t = 0f; var n = 0; val end = when (taps) { -1 -> 2f; -2 -> 4.4f; -3 -> 4f; else -> 12f }
        while (t < end) { val moving = taps >= 0; if (n < taps && t > 6 + n * .1f) { art.tap(); n++ }
            art.draw(c, Rect(0, 0, 1055, 505), t, CarArt.DRIVE, CarArt.DRIVE, 9f, 1, 6, if (taps == -3) CarFacts(soc = 74.0) else scene(), dark, now = if (!moving) 0.0 to 0.0 else if (back) -31.0 to 41.0 else 51.0 to 52.0); t += .05f }
        File("build/outputs/drawn").mkdirs(); File("build/outputs/drawn/living-$name${if (dark) "-night" else ""}.png").outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 100, it) }
        assertTrue(name, (0 until 1055 step 4).any { x -> b.getPixel(x, 250) != b.getPixel(2, 620) }) } }

    /** KONA_FILM=out.mp4 films the scene from start to charging, 30 pictures a second, on sample readings. */
    @Test fun film() { val out = System.getenv("KONA_FILM") ?: return; val b = Bitmap.createBitmap(1054, 630, Bitmap.Config.ARGB_8888); val c = Canvas(b)
        val ff = ProcessBuilder("ffmpeg", "-v", "error", "-y", "-f", "rawvideo", "-pix_fmt", "bgra", "-s", "1054x630", "-r", "30", "-i", "-", "-c:v", "libx264", "-crf", "15", "-pix_fmt", "yuv420p", out).redirectErrorStream(true).redirectOutput(File("$out.log")).start()
        val buf = java.nio.ByteBuffer.allocate(b.byteCount)
        fun run(secs: Float, dark: Boolean, page: Int, d: (Int) -> CarFacts, taps: List<Float> = emptyList(), v0: Double = 0.0, look: String = Prefs.LOOKS[0], kw: (Float) -> Double) { val art = CarArt(ctx.assets, wait = true); var v = v0; var n = 0; var km = 18.4
            for (i in 0 until (secs * 30).toInt()) { val t = i / 30f; val p = kw(t); v = (v + (p - .0011 * v * v - 1.2 * (if (v > 1) 1 else 0)) / 30 / maxOf(4.0, v / 3.6 * 1.75) * 3.6 * .95).coerceIn(0.0, 130.0); km += v / 108000; if (n < taps.size && t > taps[n]) { art.tap(); n++ }
                art.draw(c, Rect(0, 0, 1054, 505), t + 1, page, page, 9f, 1, 6, d((v * 62.5).toInt()), dark, now = d(0).let { if (page == CarArt.CHARGE) it.kw to 0.0 else p to v }, look = look); b.copyPixelsToBuffer(buf.apply { rewind() }); ff.outputStream.write(buf.array()) } }
        fun pedal(t: Float) = when { t < 7 -> 0.4; t < 12 -> 72 * sin((t - 7) / 5 * 3.1416) + 6; t < 14 -> 11.0; t < 17 -> -48 * sin((t - 14) / 3 * 3.1416); else -> 26 + 34 * sin((t - 17) * 1.1) }
        System.getenv("KONA_LOOKS")?.let { names -> for (l in names.split(",")) for (dark in listOf(false, true)) run(if (dark) 7f else 13f, dark, CarArt.COCKPIT, { drive }, v0 = if (dark) 70.0 else 0.0, look = l) { t -> if (dark) 20 + 38 * sin(t * 1.2) else pedal(t + 4.5f) }; ff.outputStream.close(); assertEquals(0, ff.waitFor()); return }
        run(24f, true, CarArt.DRIVE, ::scene, listOf(18f)) { pedal(it) }
        run(16f, false, CarArt.DRIVE, ::scene, listOf(5f, 7.6f, 11f), 60.0) { 20 + 38 * sin(it * 1.2) }
        val ac = charging(false); val dc = charging(true); run(6f, false, CarArt.CHARGE, { ac }) { 0.0 }; run(6f, true, CarArt.CHARGE, { dc }) { 0.0 }
        ff.outputStream.close(); assertEquals(0, ff.waitFor()) }

    @Test fun reachAndSun() {
        assertEquals(50.0, CarFacts.reach(140.0, 0.0, 1.0)!!, 1e-9); assertNull(CarFacts.reach(14.0, 11.0, 0.0)) // at home: half out, half back; too far: not at all
        val on = CarFacts.reach(140.0, 30.0, 0.0)!!; val off = CarFacts.reach(140.0, 30.0, Math.PI)!!; assertEquals(65.0, on, 1e-9); assertEquals(35.0, off, 1e-9) // past home, and away from it: both ways add up to 100 km
        fun at(h: Int, m: Int) = java.time.ZonedDateTime.of(2026, 12, 30, h, m, 0, 0, java.time.ZoneId.of("Asia/Kolkata")).toInstant().toEpochMilli()
        assertEquals(54.0, CarFacts.sun(12.97, 77.59, at(12, 23)), 1.0); assertEquals(0.0, CarFacts.sun(12.97, 77.59, at(18, 3)), 1.5); assertTrue(CarFacts.sun(12.97, 77.59, at(23, 0)) < -50)
        val s = List(400) { i -> Sample(i * 1000L, lat = 13 + i * .0001, lon = 77.6, kmh = 40.0, kw = 6.0) }; val legs = CarFacts.legs(s, s[0], 4.4); assertTrue(legs.size in 30..50); assertEquals(15.0f, legs[3].use, .1f); assertEquals(0f, legs[3].x, 1e-3f)
    }

    private fun charging(dc: Boolean) = car.copy(current = if (dc) -130.0 else -20.8).let { c -> CarFacts.of(Snap(c, LiveState(running = true, car = c, charge = ChargeSession(now - 70 * 60_000, now, 52.0, 74.0, 8.6, if (dc) 46.0 else 7.1, true)), trips, null), .9, emptyList(), false, logged) }

    private fun shot(name: String, page: Int, d: CarFacts, w: Int = 800, h: Int = 720, at: Float = 5f, dark: Boolean = false, look: String = Prefs.LOOKS[0], bar: Int = 0, plain: Boolean = false) {
        val b = Bitmap.createBitmap(w, h + bar, Bitmap.Config.ARGB_8888); val c = Canvas(b); val art = CarArt(ctx.assets, wait = true)
        var t = 0f; while (t < at) { art.draw(c, Rect(0, 0, w, h), t, page, page, 9f, 1, 6, d, dark, look = look, plain = plain); t += .1f }
        File("build/outputs/drawn/$name.png").apply { parentFile!!.mkdirs() }.outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 100, it) }
        val bg = b.getPixel(2, h - 3) // something drawn in the middle, whatever has been read
        assertTrue(name, (0 until w step 4).any { x -> (h / 5..h * 4 / 5 step 4).any { y -> b.getPixel(x, y) != bg } })
    }

    @Test fun pages() { (0..5).forEach { shot("page$it", it, drive) } }
    /** The choice made in the phone's Settings: kept, in order, never empty, and nothing unknown. */
    @Test fun choosing() {
        assertEquals((0..5).toList(), Prefs.screens(ctx)); Prefs.setScreens(ctx, listOf(7, 1, 5)); assertEquals(listOf(7, 1, 5), Prefs.screens(ctx)); assertTrue(CarArt.CHARGE !in Prefs.SCREENS && CarArt.CLASSIC in Prefs.SCREENS)
        Prefs.setScreens(ctx, listOf(6, 99, 2, 2)); assertEquals(listOf(2), Prefs.screens(ctx)); Prefs.setScreens(ctx, emptyList()); assertEquals((0..5).toList(), Prefs.screens(ctx))
        Prefs.SCREENS.keys.forEach { shot("screen$it", it, if (it == 0) scene() else drive, 1055, 505) }; shot("charge0", CarArt.CHARGE, charging(false), 1055, 505); shot("charge1", CarArt.CHARGE, charging(false), 1055, 505, plain = true)
        shot("classic", CarArt.CLASSIC, brake, 1055, 505, dark = true, bar = 126); shot("classic-split", CarArt.CLASSIC, drive, 520, 620); shot("classic-charge", CarArt.CHARGE, charging(true), 1055, 505, dark = true, bar = 126, plain = true); shot("classic-none", CarArt.CLASSIC, CarFacts())
    }
    /** The Tiago, with what it sends: every page, and the pictures Settings shows. */
    @Test fun tiago() { Cars.choose(ctx, CarModel.TIAGO24); try {
        val c = CarData(socBms = 74.0, socDisplay = 74.0, soh = 97.0, voltage = 329.0, current = 60.0, battMinC = 29, battMaxC = 31, cellMinV = 3.281, cellMaxV = 3.292); val l = CarFacts.Log(12.0, true, 22.0, emptyList(), null, 23.2, .4, 21.0)
        val d = CarFacts.of(Snap(c, LiveState(running = true, recording = true, car = c, trip = trips[0], kmh = 52.0), trips, null), .6, CarFacts.bars(log, 10.0), false, l); assertEquals(11.0, d.gapMv!!, 1e-6)
        assertEquals((0..4).toList(), Prefs.screens(ctx)); for (p in Prefs.choices.keys) { shot("tiago/screen$p", p, d, 1055, 505); shot("tiago/night$p", p, d, 1055, 505, dark = true, bar = 126) }
        val on = c.copy(current = -20.8).let { x -> CarFacts.of(Snap(x, LiveState(running = true, car = x, charge = ChargeSession(now - 70 * 60_000, now, 52.0, 74.0, 5.3, 6.8, true)), trips, null), .6, emptyList(), false, l) }
        shot("tiago/charge0", CarArt.CHARGE, on, 1055, 505); shot("tiago/charge1", CarArt.CHARGE, on, 1055, 505, plain = true); Prefs.LOOKS.forEachIndexed { i, n -> shot("tiago/look$i", CarArt.COCKPIT, d, 1055, 505, look = n) }
        val b = Bitmap.createBitmap(1055, 505, Bitmap.Config.ARGB_8888); val art = CarArt(ctx.assets, wait = true); var t = 0f; while (t < 9f) { if (t in 6f..6.05f) art.tap(); art.draw(Canvas(b), Rect(0, 0, 1055, 505), t, CarArt.DRIVE, CarArt.DRIVE, 9f, 1, 6, d, true, now = 51.0 to 52.0); t += .1f }
        File("build/outputs/drawn/tiago/xray.png").outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 100, it) }
    } finally { Cars.choose(ctx, CarModel.KONA39); androidx.compose.runtime.snapshots.Snapshot.sendApplyNotifications() } } // no screen here passes the change on; the next screen test would wait for it for ever
    /** A destination, a door open, the regen level and a colour of your own, on both cars. */
    @Test fun going() { try { for (m in listOf(CarModel.KONA39, CarModel.TIAGO24)) { Cars.choose(ctx, m); Coat.set(ctx, if (m == CarModel.KONA39) 0x1F4FA8 else 0xB3202A); val n = m.short.lowercase()
        val c = car.copy(socDisplay = 41.0, regenLevel = 2, doors = List(6) { it == 1 }); val goal = Goal("Airport", 34.0, 60.0, List(100) { 13.0 + it * .003 to 77.6 }, emptyList())
        fun d(open: Boolean, kw: Double) = CarFacts.of(Snap(c, LiveState(running = true, recording = true, car = c.copy(current = kw / .341, doors = if (open) c.doors else null), trip = trips[0], kmh = 52.0, at = 13.03 to 77.6), trips, null, goal = goal), .9, CarFacts.bars(log, 10.0), false, logged)
        shot("going/$n-power", CarArt.COCKPIT, d(false, -30.0), 1055, 505, dark = true, bar = 126); shot("going/$n-tyres", CarArt.TYRES, d(true, 9.0), 1055, 505, bar = 126); shot("going/$n-classic", CarArt.CLASSIC, d(false, 9.0), 1055, 505)
        val b = Bitmap.createBitmap(1055, 631, Bitmap.Config.ARGB_8888); val art = CarArt(ctx.assets, wait = true); var t = 0f; while (t < 9f) { art.draw(Canvas(b), Rect(0, 0, 1055, 505), t, CarArt.DRIVE, CarArt.DRIVE, 9f, 1, 6, d(false, 20.0), false, now = 20.0 to 52.0); t += .1f }
        File("build/outputs/drawn/going/$n-drive.png").outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 100, it) }; Coat.set(ctx, null) }
    } finally { Coat.set(ctx, null); Cars.choose(ctx, CarModel.KONA39); androidx.compose.runtime.snapshots.Snapshot.sendApplyNotifications(); org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idle() } }
    @Test fun night() { (0..5).forEach { shot("night$it", it, drive, dark = true) } }
    /** The Kona's own shape, as photographed on 2026-12-29: nothing may be drawn under Android Auto's page buttons, but for the scenery of Drive and Charging. */
    @Test fun kona() { (0..5).forEach { shot("kona$it", it, drive, 1055, 505, dark = true) }; shot("kona6", CarArt.CHARGE, charging(true), 1055, 505, dark = true); shot("kona7", CarArt.DRIVE, brake, 1055, 505); shot("kona8", CarArt.COCKPIT, brake, 1055, 505)
        for (n in listOf(1, 2, 3, 4, 5, 8).map { "kona$it" }) { val b = android.graphics.BitmapFactory.decodeFile("build/outputs/drawn/$n.png"); val z = b.height / 720f; val bg = b.getPixel(b.width - 3, 3)
            assertTrue("$n: page buttons", ((b.width - 285 * z).toInt() until b.width step 2).all { x -> (0 until (160 * z).toInt() step 2).all { y -> b.getPixel(x, y) == bg } }) } }
    private val brake = car.copy(current = -90.0).let { c -> CarFacts.of(Snap(c, LiveState(running = true, recording = true, car = c, trip = trips[0], kmh = 41.0), trips, null), .9, CarFacts.bars(log, 10.0), false, logged) }
    @Test fun wide() { (0..5).forEach { shot("wide$it", it, drive, 1280, 620) }; shot("small", CarArt.DRIVE, drive, 800, 480); shot("split", CarArt.DRIVE, drive, 520, 620); shot("small-cockpit", CarArt.COCKPIT, drive, 800, 480); shot("split-cockpit", CarArt.COCKPIT, brake, 520, 620, look = "Cockpit"); shot("small-cockpit2", CarArt.COCKPIT, drive, 800, 480, look = "Cockpit"); shot("wide6", CarArt.CHARGE, charging(false), 1280, 620) }
    @Test fun charging() { shot("charge", CarArt.CHARGE, charging(false)); shot("charge-dc", CarArt.CHARGE, charging(true), dark = true) }
    @Test fun nothingRead() { val none = CarFacts.of(Snap(CarData(), LiveState(), emptyList(), null), null, emptyList(), false); (0..6).forEach { shot("none$it", it, none) } }

    @Test fun looks() { Prefs.LOOKS.forEachIndexed { i, n -> shot("look$i", CarArt.COCKPIT, drive, 1055, 505, look = n); shot("look$i-night", CarArt.COCKPIT, drive, 1055, 505, dark = true, look = n); shot("look$i-back", CarArt.COCKPIT, brake, 1055, 505, look = n)
        shot("look$i-start", CarArt.COCKPIT, drive, 1055, 505, at = 1.6f, look = n); shot("look$i-none", CarArt.COCKPIT, CarFacts(), 1055, 505, look = n); shot("look$i-split", CarArt.COCKPIT, drive, 520, 620, look = n) } }

    /** Under Android Auto's floating bar (the bottom fifth of the Kona's screen) the background carries on: no edge where our area ends. */
    @Test fun underTheBar() { for (dark in listOf(false, true)) { val n = if (dark) "-night" else ""
        Prefs.LOOKS.forEachIndexed { i, l -> shot("bar$i$n", CarArt.COCKPIT, drive, 1055, 505, dark = dark, look = l, bar = 126); shot("bar$i-back$n", CarArt.COCKPIT, brake, 1055, 505, dark = dark, look = l, bar = 126) }
        shot("barpage6$n", CarArt.CHARGE, charging(dark), 1055, 505, dark = dark, bar = 126); listOf(0, 2, 3, 4, 5).forEach { shot("barpage$it$n", it, drive, 1055, 505, dark = dark, bar = 126) }
        for (f in Prefs.LOOKS.indices.flatMap { listOf("bar$it$n", "bar$it-back$n") } + listOf(0, 2, 3, 4, 5, 6).map { "barpage$it$n" }) { val b = android.graphics.BitmapFactory.decodeFile("build/outputs/drawn/$f.png")
            fun far(x: Int) = (0..16 step 8).maxOf { s -> kotlin.math.abs((b.getPixel(x, 500) shr s and 255) - (b.getPixel(x, 509) shr s and 255)) }
            assertTrue(f, (4 until 1055 step 10).count { far(it) < 24 } > 80) } } }

    /** The drums rest on a figure and carry each other round. */
    @Test fun drums() {
        assertEquals(listOf(0f, 1f, 2f, 7f, 4f), Themes.drumsAt(1274.2, 5).toList()); assertEquals(listOf(0f, 1f, 2f, 7f, 5f), Themes.drumsAt(1274.9, 5).toList())
        assertEquals(listOf(.5f, 9.5f, 9.5f), Themes.drumsAt(99.5, 3).toList()); assertEquals(listOf(1f, 0f, 0f), Themes.drumsAt(100.0, 3).toList())
    }

    @Test fun motorSpeed() {
        val s = Speedo(); assertEquals(30.0, s.of(30.0, null)!!, 0.0); assertEquals(30.0, s.of(30.0, 9000)!!, 0.0) // no motor reading, or one that can't be right
        repeat(50) { s.of(50.0, 3200) }; assertEquals(62.5, s.of(50.0, 4000)!!, .5); assertEquals(0.0, s.of(null, 0)!!, 0.0) // ahead of GPS, and without it
    }

    @Test fun sinceAnyCharge() {
        val s = CarFacts.sinceOf(now - 3 * 86_400_000L, 86.0, 70.0, trips, trip(10, 13.0), 8.0, 25.0)
        assertEquals(4, s.drives); assertEquals(4 * 18.4, s.km, .01); assertEquals(16.0, s.used, 1e-9) // three finished drives and the one under way
        assertEquals(0.0, s.parked!!, 1e-9); assertEquals(4.0, CarFacts.sinceOf(now - 3 * 86_400_000L, 98.0, 70.0, trips, trip(10, 13.0), 8.0, 25.0).parked!!, 1e-9) // 28 % gone, 24 of it driving
        assertEquals(12.4, trips[0].per100, 1e-6); assertEquals((1 - 12.4 / 13.6) * 100, drive.trip!!.less!!, 1e-6)
    }

    @Test fun consumptionBars() {
        val b = CarFacts.bars((0..3600).map { Sample(it * 1000L, kmh = 36.0, kw = if (it > 3500) 7.2 else 3.6) }, 10.0) // 36 km/h: 1 km every 100 s
        assertEquals(20.0, b.last()!!, .1); assertEquals(10.0, b[0]!!, .1); assertEquals(32, b.size)
        val short = CarFacts.bars((0..100).map { Sample(it * 1000L, kmh = 36.0, kw = 3.6) }, 10.0) // 1 km so far
        assertNull(short[0]); assertEquals(10.0, short.last()!!, .1)
        assertTrue(CarFacts.bars(emptyList(), 10.0).all { it == null })
    }

    @Test fun inferred() {
        assertTrue(drive.vsKm!! > 0) // this trip uses less than usual
        assertEquals(74 - 12 * drive.kwh!! / (drive.kwh!! / drive.usual!! * 100 + drive.vsKm!!) / (39.2 * .964) * 100, drive.backSoc!!, .1)
        assertTrue(drive.rangeAt(70.0)!! > drive.rangeAt(80.0)!!)
        assertEquals(9 * 18.4 / 8.03, CarFacts.perDay(trips, now)!!, .1)
        assertNull(CarFacts.perDay(trips.take(1), now))
    }

    /** A wheel that hasn't reported waits, nothing is worked out from the four until it has, and then all of it is. */
    @Test fun lateTyre() {
        val late = car.copy(tyres = listOf(37.0 to 34, 36.2 to 35, 34.8 to 33, Double.NaN to -50))
        fun of(c: CarData, saved: CarData) = CarFacts.of(Snap(c.or(saved), LiveState(running = true, recording = true, car = c, trip = trips[0], kmh = 52.0), trips, null), .9, emptyList(), false, logged)
        val before = of(late, car); assertTrue(before.tyres!![3].waiting); assertEquals(29.0, before.tyres!![3].psi, 0.0); assertTrue(!before.tyres!![3].low); assertNull(before.softKm)
        val after = of(car, car); assertTrue(after.tyres!!.none { it.waiting }); assertTrue(after.tyres!![3].low); assertTrue(after.softKm!! < 0)
        assertTrue(of(CarData(socBms = 70.0), CarData()).tyres!!.all { it.waiting })
        shot("kona-late", CarArt.TYRES, before, 1055, 505, dark = true); shot("page-late", CarArt.TYRES, before)
        fun at(s: Int, d: Double) = Sample(s * 1000L, tp = listOf(35.0, 35.0, 35.0, d))
        assertEquals(34.0, startPsi(listOf(at(0, Double.NaN), at(60, 20.0), at(130, 34.0), at(900, 37.0)))!![3], 0.0)
    }

    @Test fun leaks() {
        val day = 86_400_000L // warmer days lift all four; only the rear left loses 0.7 psi a week
        val p = (0..14).map { it * day to List(4) { w -> 35 + it * .1 - if (w == 2) it * .1 else 0.0 } }
        CarFacts.leaks(p).let { assertEquals(.7, it[2]!!, .01); assertTrue(it[0]!! < CarFacts.LEAK) }
        assertNull(CarFacts.leaks(p.take(5))[2]) // under a week says nothing yet
        assertEquals(CarFacts.Tyre(33.0, false, .7).days!!, 30.0, .1)
    }

    @Test fun chargesSay() {
        fun r(min: Int, soc: Double, kw: Double) = ChargeLog.Reading(min * 60_000L, soc, kw, 25.0, 26.0)
        val c = (0..120).map { r(it, 40 + it * .3, 7.0) } // 7 kW for 2 h = 14 kWh for 36 %
        assertEquals(14 / .36, CarFacts.capacity(c)!!, .01); assertNull(CarFacts.capacity(c.take(60))); assertNull(CarFacts.capacity(c.take(20) + c.drop(40)))
        assertEquals(75, CarFacts.stopAt(logged.curves[true]!!)); assertEquals(80, CarFacts.stopAt(emptyMap()))
        assertEquals(7.0, CarFacts.curve(c)[10]!!, 1e-9)
        val day = 86_400_000L; fun t(d: Long, a: Double, b: Double) = trip(1, 13.0).copy(id = d, start = d * day, end = d * day + 3_600_000, socStart = a, socEnd = b)
        val l = listOf(t(1, 80.0, 70.0), t(4, 69.0, 60.0), t(6, 90.0, 80.0))
        assertNull(CarFacts.parkedPct(l, emptyList())) // the jump to 90 % is a charge
        assertEquals(2 / (5 - 1 / 12.0), CarFacts.parkedPct(listOf(t(1, 80.0, 70.0), t(4, 69.0, 60.0), t(6, 59.0, 50.0)), emptyList())!!, 1e-6)
    }

    @Test fun homeIsWhereDrivesBegin() {
        fun at(lat: Double) = Sample(0, lat = lat, lon = 77.0)
        assertEquals(13.0, CarFacts.home(List(4) { at(13.0) } + listOf(at(13.1), at(13.2), at(13.3)))!!.lat, 1e-3)
        assertNull(CarFacts.home((0..8).map { at(13 + it * .1) }))
    }

    @Test fun wayBackAndCells() {
        fun at(lat: Double) = Sample(0, lat = lat, lon = 77.0, kw = 40.0, cellMin = 3.70, cellMax = 3.74)
        assertEquals(1.4 * 1.112, CarFacts.backKm(listOf(at(13.0), at(13.01)), 9.0)!!, .01) // 1.1 km as the crow flies
        assertEquals(1.0, CarFacts.backKm(listOf(at(13.0), at(13.01)), 1.0)!!, 1e-9)
        assertEquals(40.0, CarFacts.sagMv(List(5) { at(13.0) })!!, .01); assertNull(CarFacts.sagMv(List(4) { at(13.0) }))
    }
}
