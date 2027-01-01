package com.akki.konatrip

import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.runtime.Composable
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.github.takahirom.roborazzi.captureRoboImage
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import kotlin.math.sin

/** Renders each screen with made-up data so the design can be checked without a phone. */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w412dp-h915dp-xxhdpi")
class ScreensTest {
    private val car = CarData(
        socBms = 71.0, socDisplay = 74.5, soh = 96.4, voltage = 341.2, current = 38.5, maxRegenKw = 68.0, maxPowerKw = 99.0,
        battMinC = 24, battMaxC = 24, moduleTemps = listOf(24, 24, 24, 24), inletC = 24,
        cells = List(96) { if (it < 90) 3.78 + 0.006 * sin(it * 0.7) else null }, auxV = 14.1,
        cecKwh = 9150.4, cedKwh = 9840.1, opHours = 1630.0, odoKm = 61234, indoorC = 24.0, outdoorC = 31.0,
        tyres = listOf(36.0 to 34, 36.2 to 35, 34.8 to 33, 35.0 to 33),
    )
    private val samples = (0..1500).map { i ->
        val kmh = 45 + 25 * sin(i / 90.0)
        val kw = 4 + 10 * sin(i / 40.0)
        Sample(i * 1000L, 12.97 + i * 0.00008, 77.59 + 0.004 * sin(i / 200.0), 900 + 20 * sin(i / 300.0), kmh,
            80 - i * 0.006, kw, 28.0 + i * 0.002, Double.NaN, Double.NaN, 31.0 + i * 0.0015,
            volt = 345 - kw * 0.8, amp = kw * 1000 / 345, battMinC = 26.0 + i * 0.002, cellMin = 3.80 - kw * 0.003,
            cellMax = 3.81 - kw * 0.002, inletC = 25.0, auxV = 14.1, socBms = 77 - i * 0.006, maxRegenKw = 68.0,
            maxPowerKw = 99.0, inC = 30.0 - 7 * minOf(1.0, i / 400.0), odo = 61234.0 + i * 0.012,
            tp = listOf(36.0, 36.2, 34.8, 35.0).map { it + i * 0.0006 }, tt = listOf(30.0, 31.0, 29.0, 29.0).map { it + i * 0.002 }, soh = 96.4)
    }

    private fun shot(name: String, ui: @Composable () -> Unit) = captureRoboImage("build/outputs/roborazzi/$name.png") {
        KonaTheme { androidx.compose.runtime.CompositionLocalProvider(LocalStill provides true) { ui() } }
    }

    /** A page as the app shows it: over its light and the car, standing where the camera ends up. */
    private fun page(name: String, page: Page, plugged: Boolean = false, dc: Boolean = false, ui: @Composable () -> Unit) = shot(name) {
        val stage = androidx.compose.runtime.remember { Stage(true).also { it.page = page; it.plugged = plugged; it.dc = dc; it.step(0f) } }
        androidx.compose.foundation.layout.Box(androidx.compose.ui.Modifier.background(Bg)) {
            StageView(stage, true, androidx.compose.ui.unit.Dp(0f))
            androidx.compose.runtime.CompositionLocalProvider(LocalStage provides stage, LocalTint provides page.tint) { ui() }
        }
    }

    @Test @Config(sdk = [34], qualifiers = "w384dp-h2000dp-night-xxhdpi")
    fun home() {
        val ctx = ApplicationProvider.getApplicationContext<android.content.Context>()
        CarStore.save(ctx, car.copy(socDisplay = 40.0)); CarStore.save(ctx, car.copy(socDisplay = 90.0)) // a charge
        val id = System.currentTimeMillis() - 3_600_000
        TripWriter(ctx, id).apply { samples.take(900).forEach { add(it.copy(t = id + it.t)) }; finish() }
        CarStore.save(ctx, car)
        maintenanceData()
        ChargeLog.add(ctx, ChargeSession(now - 26 * 3_600_000L, now - 25 * 3_600_000L, 41.0, 79.0, 15.1, 38.0, true))
        page("home", Page.HOME) { HomeScreen(LiveState(), car.copy(tyres = listOf(28.0 to 34, 36.2 to 35, 34.8 to 33, 35.0 to 33)), System.currentTimeMillis() - 7_200_000, go = {}) }
    }

    /** First start: nothing chosen, nothing read. */
    @Test @Config(sdk = [34], qualifiers = "w384dp-h2000dp-night-xxhdpi")
    fun homeEmpty() = page("home_empty", Page.HOME) { HomeScreen(LiveState(), CarData(), 0L) {} }

    private val now = System.currentTimeMillis()
    private val charge = ChargeSession(now - 70 * 60_000, now, 41.0, 62.4, 8.2, 7.1, true)

    @Test @Config(sdk = [34], qualifiers = "w384dp-h824dp-xxhdpi")
    fun homeCharging() { val c = car.copy(current = -20.5, socDisplay = 62.4)
        page("home_charging", Page.HOME, plugged = true) { HomeScreen(LiveState(running = true, car = c, charge = charge), c, now) {} } }

    @Test @Config(sdk = [34], qualifiers = "w384dp-h1100dp-night-xxhdpi")
    fun drive() { val ctx = withTrip()
        page("drive", Page.DRIVE) { DriveScreen(LiveState(running = true, recording = true, car = car, trip = TripStore.list(ctx).first(), kmh = 54.0), car, (0..290).map { k -> System.currentTimeMillis() - (290 - k) * 1000L to LiveState(car = car.copy(current = 60 * sin(k / 20.0)), kmh = 54.0) }) } }

    @Test @Config(sdk = [34], qualifiers = "w384dp-h6200dp-night-xxhdpi")
    fun battery() { maintenanceData(); page("battery", Page.HEALTH) { HealthScreen(LiveState(), car, System.currentTimeMillis() - 7_200_000) } }

    @Test @Config(sdk = [34], qualifiers = "w384dp-h1100dp-xxhdpi")
    fun cars() = page("cars", Page.CARS) { CarsScreen() }

    /** What a Tiago sends, on the pages that change for it. */
    @Test @Config(sdk = [34], qualifiers = "w384dp-h4600dp-night-xxhdpi")
    fun tiago() {
        val ctx = ApplicationProvider.getApplicationContext<android.content.Context>(); Cars.choose(ctx, CarModel.TIAGO24); Cars.prefs(ctx, "car").edit().putLong("paired", 1).commit()
        try {
            val t = CarData(socBms = 74.5, socDisplay = 74.5, soh = 97.0, voltage = 329.0, current = 24.0, battMinC = 29, battMaxC = 31, inletC = 28, cellMinV = 3.281, cellMaxV = 3.292, cellMinNo = 41, cellMaxNo = 7, odoKm = 18234)
            (0 until 12).forEach { k -> val id = now - (12 - k) * 2 * 86_400_000L - 3_600_000; val top = if (k % 2 == 0) 88.0 else 45.0 // two drives to a charge, the lower half emptying fast
                TripWriter(ctx, id).apply { (0..1500).forEach { i -> val soc = top - i * (if (top > 50) .028 else if (i < 200) .02 else .026); val kw = 7 + 6 * sin(i / 40.0)
                    add(Sample(id + i * 1000L, 12.97 + i * (if (soc < 40) .00002 else .00008), 77.59, 900.0, if (soc < 40) 12.0 else 36.0, soc, kw, 29.0, Double.NaN, Double.NaN, 31.0, volt = 320 - kw, amp = kw * 1000 / 320, cellMin = if (soc < 40) 3.10 else 3.27, cellMax = 3.28, socBms = soc)) }; finish() } }
            CarStore.save(ctx, t)
            page("tiago_cars", Page.CARS) { CarsScreen() }
            page("tiago_home", Page.HOME) { HomeScreen(LiveState(), t, now, go = {}) }
            page("tiago_health", Page.HEALTH) { HealthScreen(LiveState(), t, now) }
            page("tiago_drive", Page.DRIVE) { DriveScreen(LiveState(running = true, car = t, kmh = 42.0), t) }
        } finally { Cars.choose(ctx, CarModel.KONA39) }
    }

    /** The camera's moves end where they should, turn back half way, and come to rest. */
    @Test fun stageMoves() {
        val s = Stage(false)
        fun run(max: Int = 600): Int { var n = 0; while (n < max && s.step(1 / 60f)) n++; return n }
        run(); assertEquals("turn08", s.frame)
        s.page = Page.TYRES; run(20); s.page = Page.HOME; run(); assertEquals("turn08", s.frame)
        s.slots[Page.CHARGE] = 150f; s.page = Page.CARE; assert(run() < 180); assertEquals(1f, s.gone)
        s.page = Page.CHARGE; run(120); assert(s.frame.startsWith("bl")); assertEquals(150f, s.y, 1f) // not plugged in: the battery, no cable
        s.plugged = true; run(240); assert(s.frame.startsWith("cl"))
        s.page = Page.HOME; run(); assertEquals("plug08", s.frame)
        assertEquals(0f, s.gone)
        s.plugged = false; s.page = Page.DRIVE; run(); assertEquals(1f, s.gone) // the readings have the page while driving
        s.page = Page.TRIPS; run(); assertEquals(1f, s.gone)
    }

    @Test @Config(sdk = [34], qualifiers = "w384dp-h3000dp-xxhdpi") fun trips() {
        maintenanceData(); val ctx = ApplicationProvider.getApplicationContext<android.content.Context>()
        listOf(0L, 86_400_000L, 2 * 86_400_000L).forEachIndexed { k, day ->
            val id = System.currentTimeMillis() - 3_600_000 - day
            val w = TripWriter(ctx, id)
            samples.take(600 + k * 400).forEach { w.add(it.copy(t = id + it.t, kw = it.kw * (1 + k * 0.25))) }
            w.finish()
        }
        page("trips", Page.TRIPS) { TripsScreen(LiveState()) {} }
    }

    @Test @Config(sdk = [34], qualifiers = "w412dp-h5200dp-xxhdpi")
    fun tripDetailFull() {
        val ctx = ApplicationProvider.getApplicationContext<android.content.Context>()
        val w = TripWriter(ctx, 1_764_000_000_000)
        samples.forEach { w.add(it.copy(t = 1_764_000_000_000 + it.t)) }
        w.finish()
        shot("trip_detail_full") { TripDetail(TripStore.list(ctx).first()) {} }
        shot("trip_analysis_first") { TripDetail(TripStore.list(ctx).first(), startTab = 1) {} }
        shot("trip_data") { TripDetail(TripStore.list(ctx).first(), startTab = 3) {} }
        shot("trip_graphs") { TripDetail(TripStore.list(ctx).first(), startTab = 2) {} }
    }

    @Test fun setup() = page("setup", Page.SETUP) { SetupScreen() }

    @Test @Config(sdk = [34], qualifiers = "w412dp-h2600dp-xxhdpi")
    fun charging() {
        val now = System.currentTimeMillis(); val h = 3_600_000L; val d = 24 * h
        val s = listOf(
            ChargeSession(now - 9 * h, now - 30 * 60_000, 34.0, 90.0, 21.9, null, false),
            ChargeSession(now - 2 * d - 3 * h, now - 2 * d - 2 * h, 41.0, 79.0, 15.1, 38.0, true, price = 380.0, place = "Tata Power, Indiranagar"),
            ChargeSession(now - 4 * d - 10 * h, now - 4 * d - 2 * h, 22.0, 100.0, 31.5, 7.2, true),
            ChargeSession(now - 64 * d, now - 64 * d + h, 30.0, 80.0, 19.8, 41.0, true, price = 420.0), ChargeSession(now - 35 * d, now - 35 * d + 5 * h, 30.0, 95.0, 25.8, 7.1, true),
            ChargeSession(now - 7 * d - 9 * h, now - 7 * d - h, 48.0, 95.0, 18.6, null, false),
        )
        val months = byMonth(s, now); assert(months.size in 3..4); assertEquals(s.sumOf { it.kwh }, months.sumOf { it.second }, 1e-6)
        page("charging", Page.CHARGE) { ChargingScreen(s, 13.5) }
        page("charging_live", Page.CHARGE, plugged = true) { ChargingScreen(listOf(ChargeSession(now - 70 * 60_000, now, 41.0, 62.4, 8.2, 7.1, true)) + s.drop(1), 12.2, charging = true, kw = 7.0, battC = 29) }
        page("charging_fast", Page.CHARGE, plugged = true, dc = true) { ChargingScreen(listOf(ChargeSession(now - 14 * 60_000, now, 41.0, 62.4, 8.2, 38.0, true)) + s.drop(1), 12.2, charging = true, kw = 36.0, battC = 34) }
    }

    /** Typing the charger's price per unit, on the charge page's own dialog. */
    @OptIn(com.github.takahirom.roborazzi.ExperimentalRoborazziApi::class)
    @Test fun chargeCost() = androidx.test.core.app.ActivityScenario.launch(androidx.activity.ComponentActivity::class.java).use { sc ->
        sc.onActivity { a -> a.setContent { KonaTheme { EditCharge(ChargeSession(now - 3_600_000, now, 41.0, 79.0, 15.0, 38.0, true, price = 330.0), {}) {} } } }
        org.robolectric.shadows.ShadowLooper.idleMainLooper()
        com.github.takahirom.roborazzi.captureScreenRoboImage("build/outputs/roborazzi/charge_cost.png")
    }

    /** A DC fast charge watched live, with the phone away for 8 minutes in the middle (a break in the curves). */
    @Test @Config(sdk = [34], qualifiers = "w412dp-h2200dp-xxhdpi")
    fun chargeDetail() {
        val ctx = ApplicationProvider.getApplicationContext<android.content.Context>()
        val t0 = 1_764_400_000_000L; val m = 60_000L
        for (k in 0..300) {
            val t = t0 + k * 10_000L
            if (t in t0 + 22 * m..t0 + 30 * m) continue // phone disconnected
            val soc = 20 + 60.0 * k / 300
            val kw = when { soc < 54 -> 46.0 - (soc - 20) * 0.04; soc < 72 -> 34.5 + (soc % 3) * 0.2; else -> 24.0 + (soc % 2) * 0.2 } // Kona-like steps
            ChargeLog.record(ctx, if (t < t0 + 22 * m) t0 else t0 + 30 * m, t, soc, kw, (25 + k / 50.0).toInt(), (27 + k / 40.0).toInt())
        }
        val s = ChargeSession(t0, t0 + 50 * m, 20.0, 80.0, 33.1, 46.0, true, price = 595.0, place = "Tata Power, Indiranagar")
        assertEquals(252, ChargeLog.readings(ctx, s).size)
        shot("charge_detail") { ChargeDetail(s, 13.5, false, {}, {}) }
    }

    private fun maintenanceData(): android.content.Context {
        val ctx = ApplicationProvider.getApplicationContext<android.content.Context>()
        val now = System.currentTimeMillis(); val d = 86_400_000L
        (0 until 24).forEach { k ->
            val id = now - (88 - k * 3.7).toLong() * d
            val w = TripWriter(ctx, id)
            samples.take(500).forEachIndexed { i, it -> w.add(it.copy(t = id + it.t, auxV = if (i == 0) 12.45 + 0.1 * sin(k * 1.3) else 14.1,
                cellMin = 3.78 - (if (k > 20) 0.06 else if (k % 5 == 0) 0.0 else 0.02), cellMax = 3.78, kmh = it.kmh * (0.4 + (k % 4) * 0.45), outC = 22.0 + (k * 7 % 15), kw = it.kw * (.85 + (k * 7 % 15) * .03), tp = it.tp.map { p -> p - k * .12 })) }
            w.finish()
        }
        Logbook.save(ctx, LogEntry(1, "tyres", now - 640 * d, 12_100, 31_600.0, title = "4 new tyres", note = "Michelin Primacy 4", everyKm = 10_000))
        Logbook.save(ctx, LogEntry(2, "rotation", now - 240 * d, 20_850, 400.0, everyKm = 10_000))
        Logbook.save(ctx, LogEntry(3, "rotation", now - 50 * d, 52_000, 400.0, note = "Cross", everyKm = 10_000))
        Logbook.save(ctx, LogEntry(4, "battery12v", now - 845 * d, 6_400, 6_200.0, note = "Amaron 45 Ah", everyMonths = 36))
        Logbook.save(ctx, LogEntry(5, "other", now - 180 * d, 44_300, 900.0, title = "Wiper blades"))
        Logbook.save(ctx, LogEntry(6, "service", now - 640 * d, 41_400, 6_400.0, title = "2nd service", place = "Hyundai, Indiranagar"))
        Logbook.save(ctx, LogEntry(7, "service", now - 270 * d, 53_620, 5_250.0, title = "3rd service", place = "Hyundai, Indiranagar",
            items = listOf(LineItem("Brake fluid", false, 1100.0), LineItem("Cabin air filter", false, 850.0), LineItem("Reduction gear oil", false, 900.0),
                LineItem("Wheel alignment and balancing", true, 600.0), LineItem("Periodic maintenance", true, 1200.0)),
            note = "Advised: replace coolant at 60,000 km.", everyKm = 10_000, everyMonths = 12))
        return ctx
    }

    @Test @Config(sdk = [34], qualifiers = "w412dp-h2000dp-xxhdpi")
    fun batteryUneven() { maintenanceData(); shot("battery_uneven") { BatteryTrends(car.copy(cells = List(96) { if (it < 90) 3.78 - (if (it == 40) 0.06 else 0.0) else null })) } }

    @Test @Config(sdk = [34], qualifiers = "w412dp-h1700dp-xxhdpi")
    fun tyres() { maintenanceData(); page("tyres", Page.TYRES) { TyresScreen(car, now - 7_200_000) } }

    @Test @Config(sdk = [34], qualifiers = "w412dp-h1500dp-xxhdpi")
    fun service() { maintenanceData(); page("service", Page.CARE) { CareScreen(car) }; shot("editor") { CareScreen(car, startEdit = newEntry("service", 61234, emptyList())) }; shot("editor_tyre") { CareScreen(car, startEdit = newEntry("tyres", 61234, emptyList())) } }

    @Test @Config(sdk = [34], qualifiers = "w412dp-h1300dp-xxhdpi")
    fun serviceVisit() { maintenanceData(); shot("service_visit") { CareScreen(car, startOpen = 7) } }

    @Test @Config(sdk = [34], qualifiers = "w412dp-h2400dp-xxhdpi")
    fun tripsSpeed() { maintenanceData().let { TripStats.all(it, TripStore.list(it)) }; shot("trips_month") { TripsScreen(LiveState(), startView = 1, startKind = 2) {} }; shot("trips_analysis") { RangeAnalysis(TripStore.list(ApplicationProvider.getApplicationContext()), 96.4) {} } }

    /** With other trips to compare against. */
    @Test @Config(sdk = [34], qualifiers = "w412dp-h5200dp-xxhdpi")
    fun tripAnalysis() { val ctx = maintenanceData(); val id = System.currentTimeMillis() - 3_600_000
        TripWriter(ctx, id).apply { samples.forEachIndexed { i, x -> add(x.copy(t = id + x.t, kmh = if (i % 300 < 40) 0.0 else x.kmh, kw = if (i % 300 < 40) 1.6 else x.kw + 3, tp = x.tp.map { it - 2 })) }; finish() }
        shot("trip_analysis") { TripDetail(TripStore.list(ctx).first { it.id == id }, startTab = 1) {} } }

    @Test @Config(sdk = [34], qualifiers = "w384dp-h824dp-xxhdpi")
    fun app() { maintenanceData(); TABS.forEach { shot("app_${it.name.lowercase()}") { App(it, still = true) } }; shot("app_settings") { App(Page.SETUP, still = true) }; shot("app_tyres") { App(Page.TYRES, still = true) }; shot("app_care") { App(Page.CARE, still = true) } }

    /** The app with its motion running, a few seconds after a finger opens each tab: everything has arrived and nothing crashed. Run it on its own to look at the pictures: after other tests here the clock can stand still. */
    @OptIn(com.github.takahirom.roborazzi.ExperimentalRoborazziApi::class)
    @Test @Config(sdk = [34], qualifiers = "w384dp-h824dp-night-xxhdpi")
    fun appMoving() { maintenanceData(); org.robolectric.Shadows.shadowOf(ApplicationProvider.getApplicationContext<android.app.Application>()).grantPermissions(android.Manifest.permission.ACCESS_FINE_LOCATION)
        CarStore.save(ApplicationProvider.getApplicationContext(), car)
        androidx.test.core.app.ActivityScenario.launch(androidx.activity.ComponentActivity::class.java).use { sc -> org.robolectric.shadows.ShadowChoreographer.setPaused(true); org.robolectric.shadows.ShadowChoreographer.setFrameDelay(java.time.Duration.ofMillis(33))
            fun idle(n: Int) = repeat(n) { org.robolectric.shadows.ShadowLooper.idleMainLooper(100, java.util.concurrent.TimeUnit.MILLISECONDS); Thread.sleep(20) }
            sc.onActivity { a -> a.setContent { KonaTheme { App() } } }; idle(10)
            TABS.forEachIndexed { i, p -> sc.onActivity { a -> val v = a.window.decorView; val x = v.width * (i + .5f) / 4; val y = v.height - 90f; val t = android.os.SystemClock.uptimeMillis() // a finger on the tab
                    listOf(0, 1).forEach { act -> v.dispatchTouchEvent(android.view.MotionEvent.obtain(t, t + act * 40, act, x, y, 0)) } }
                // a page is only laid out here when its picture is taken
                repeat(4) { idle(12); com.github.takahirom.roborazzi.captureScreenRoboImage("build/outputs/roborazzi/moving_${p.name.lowercase()}.png") } } } }

    /** The opening's order: lit, apart, landed in the battery. Before and after it, nothing on Home may wait for it. */
    @Test fun openingOrder() { val o = Opening(); assertEquals(true, o.landed)
        o.start(androidx.compose.ui.geometry.Offset.Zero, 288f, 5000f); assertEquals("a late start still shows the coming apart", 900f, o.t); assertEquals(0f, o.part(0f, 800f))
        o.t = 899f; assertEquals(false, o.parting || o.landed); o.t = 1300f; assertEquals(true, o.parting && !o.landed); assertEquals(.5f, o.part(0f, 800f)); o.t = 1700f; assertEquals(true, o.landed)
        o.t = 100f; o.end(); assertEquals("a tap skips it", true, o.landed) }

    /** The app opening, from the moment Android's own opening screen hands over, and the icons. Run it on its own, as [appMoving]. */
    @Test @Config(sdk = [34], qualifiers = "w412dp-h915dp-night-xxhdpi")
    fun opening() { val ctx = withTrip(); org.robolectric.Shadows.shadowOf(ctx as android.app.Application).grantPermissions(android.Manifest.permission.ACCESS_FINE_LOCATION)
        val d = ctx.resources.displayMetrics.density; val o = Opening()
        listOf(R.drawable.ic_launcher_fg, R.drawable.ic_launcher_mono, R.drawable.mark_opening).forEach { id ->
            val b = android.graphics.Bitmap.createBitmap(432, 432, android.graphics.Bitmap.Config.ARGB_8888); val c = android.graphics.Canvas(b); c.drawColor(0xFF171B20.toInt())
            ctx.getDrawable(id)!!.apply { setBounds(0, 0, 432, 432); draw(c) }
            java.io.File("build/outputs/roborazzi/icon_${ctx.resources.getResourceEntryName(id)}.png").apply { parentFile!!.mkdirs() }.outputStream().use { b.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it) } }
        androidx.test.core.app.ActivityScenario.launch(androidx.activity.ComponentActivity::class.java).use { sc -> org.robolectric.shadows.ShadowChoreographer.setPaused(true); org.robolectric.shadows.ShadowChoreographer.setFrameDelay(java.time.Duration.ofMillis(16))
            fun idle(ms: Long) = repeat((ms / 50).toInt()) { org.robolectric.shadows.ShadowLooper.idleMainLooper(50, java.util.concurrent.TimeUnit.MILLISECONDS); Thread.sleep(15) }
            sc.onActivity { a -> a.setContent { KonaTheme { App(opening = o) } } }; idle(300)
            com.github.takahirom.roborazzi.captureScreenRoboImage("build/outputs/roborazzi/opening_00.png")
            sc.onActivity { a -> val v = a.window.decorView; o.start(androidx.compose.ui.geometry.Offset(v.width / 2f, v.height / 2f), 288 * d, 300f) }
            for (i in 1..20) { idle(100); com.github.takahirom.roborazzi.captureScreenRoboImage("build/outputs/roborazzi/opening_${"%02d".format(i)}_${o.t.toInt()}.png") }
            if (o.t > 300f) assertEquals(false, o.playing) } } // the clock ran

    private fun withTrip(): android.content.Context {
        val ctx = ApplicationProvider.getApplicationContext<android.content.Context>()
        CarStore.save(ctx, car.copy(socDisplay = 40.0)); CarStore.save(ctx, car.copy(socDisplay = 90.0))
        val id = System.currentTimeMillis() - 3_600_000
        TripWriter(ctx, id).apply { samples.take(900).forEach { add(it.copy(t = id + it.t)) }; finish() }
        CarStore.save(ctx, car)
        return ctx
    }
    private val myPhone = listOf("carpic", "soc", "range:w", "outside:r", "cabin", "batt", "last.speed", "full.speed", "last.eff", "full.eff", "cellmap", "full.time:w")
    private val myCar = listOf(CarPage("p.car"), CarPage(title = "Temperatures", tiles = listOf("outside", "cabin", "batt", "coolant", "tyretemps", "full.time")), CarPage("p.trip"))

    /** A dashboard built in the designer: the car on top, then readings two to a row, then battery health. */
    @Test @Config(sdk = [34], qualifiers = "w412dp-h1700dp-xxhdpi")
    fun homeCustom() { val ctx = withTrip(); Dash.setPhone(ctx, myPhone)
        shot("home_custom") { HomeScreen(LiveState(), car, System.currentTimeMillis() - 7_200_000) {} } }

    @Test @Config(sdk = [34], qualifiers = "w412dp-h3400dp-xxhdpi")
    fun designerPhone() { val ctx = withTrip(); Dash.setPhone(ctx, myPhone)
        shot("designer_phone") { DesignerScreen(LiveState(), car, System.currentTimeMillis() - 7_200_000, {}) } }

    @Test @Config(sdk = [34], qualifiers = "w412dp-h1500dp-xxhdpi")
    fun designerCar() { val ctx = withTrip(); Dash.setCar(ctx, myCar)
        shot("designer_car") { DesignerScreen(LiveState(), car, System.currentTimeMillis() - 7_200_000, {}, startTab = 1) } }

    @Test @Config(sdk = [34], qualifiers = "w412dp-h1800dp-xxhdpi")
    fun setupUnits() = shot("setup_units") { SetupScreen() }

    /** Miles, °F, bar and mi/kWh everywhere. */
    @Test @Config(sdk = [34], qualifiers = "w412dp-h5200dp-xxhdpi")
    fun imperial() {
        val ctx = ApplicationProvider.getApplicationContext<android.content.Context>()
        Units.dist = Units.Dist.MI; Units.temp = Units.Temp.F; Units.eff = Units.Eff.MIKWH; Units.press = Units.Press.BAR
        try {
            val w = TripWriter(ctx, 1_764_000_000_000)
            samples.forEach { w.add(it.copy(t = 1_764_000_000_000 + it.t)) }
            w.finish()
            shot("trip_detail_imperial") { TripDetail(TripStore.list(ctx).first()) {} }
            Dash.setPhone(ctx, myPhone)
            captureRoboImage("build/outputs/roborazzi/home_imperial.png") {
                KonaTheme {
                    HomeScreen(LiveState(), car, System.currentTimeMillis()) {} }
            }
        } finally { Units.dist = Units.Dist.KM; Units.temp = Units.Temp.C; Units.eff = Units.Eff.KWH100; Units.press = Units.Press.PSI }
    }
}
