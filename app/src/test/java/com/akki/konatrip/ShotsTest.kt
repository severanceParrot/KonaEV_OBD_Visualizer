package com.akki.konatrip

import android.content.Context
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.Modifier
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.github.takahirom.roborazzi.captureRoboImage
import org.junit.After
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** The pages with a destination, a door open and a colour picked. Apart from [ArrivalTest] and named to run late: a page that loads in the background keeps a later Compose-rule test from ever being idle. */
@RunWith(AndroidJUnit4::class) @GraphicsMode(GraphicsMode.Mode.NATIVE) @Config(sdk = [34], qualifiers = "w384dp-h1900dp-night-xxhdpi")
class ShotsTest {
    private val ctx = ApplicationProvider.getApplicationContext<Context>(); private val now = System.currentTimeMillis()
    private fun line(high: List<Double>, minutes: Double = 60.0) = Goal("Airport", 39.2, minutes, List(100) { 13.0 + it * .00358 to 77.6 }, high)
    @After fun back() { Goals.set(ctx, null); Coat.set(ctx, null); Cars.choose(ctx, CarModel.KONA39); Coat.set(ctx, null); Snapshot.sendApplyNotifications(); org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idle() } // or the next test with a Compose rule waits for these changes for ever

    private fun shot(name: String, page: Page, ui: @Composable () -> Unit) = captureRoboImage("build/outputs/roborazzi/new_$name.png") { KonaTheme { CompositionLocalProvider(LocalStill provides true) {
        val stage = remember { Stage(true).also { it.page = page; it.step(0f) } }; Box(Modifier.background(Bg)) { StageView(stage, true, androidx.compose.ui.unit.Dp(0f)); CompositionLocalProvider(LocalStage provides stage, LocalTint provides page.tint) { ui() } } } } }

    @Test fun pages() {
        val high = List(100) { 900 + 60 * kotlin.math.sin(it / 14.0) + it * 1.2 }
        val k = CarData(socBms = 52.0, socDisplay = 54.0, soh = 96.4, voltage = 341.2, current = 38.5, battMinC = 24, battMaxC = 24, auxV = 14.1, outdoorC = 31.0, doors = listOf(false, true, false, false, false, true))
        for (i in 1..4) TripStore.save(ctx, now - i * 86_400_000L, List(900) { j -> Sample(now - i * 86_400_000L + j * 1000L, 13.0, 77.6, 900.0, 40.0, 80 - j * .004, 5.5 + i % 2, 28.0) })
        shot("trips_empty_goal", Page.TRIPS) { TripsScreen(LiveState(), k) {} }
        shot("places", Page.TRIPS) { Column { Places(listOf(Triple("City Mall, 3 Ring Road, Old Town, Mysuru, Karnataka", .0, .0), Triple("City Market, Mysuru, Karnataka", .0, .0), Triple("Mysuru", .0, .0))) {} } }
        Coat.set(ctx, 0x1F4FA8); Goals.set(ctx, line(high)); shot("home", Page.HOME) { HomeScreen(LiveState(running = true, car = k), k, now) {} }; shot("trips_goal", Page.TRIPS) { TripsScreen(LiveState(running = true, car = k), k) {} }
        shot("cars", Page.CARS) { CarsScreen() }
        Cars.choose(ctx, CarModel.TIAGO24); Coat.set(ctx, 0xB3202A); Goals.set(ctx, line(high)); val t = CarData(socBms = 31.0, socDisplay = 31.0, soh = 95.0, voltage = 320.0, current = -40.0, battMinC = 29, battMaxC = 31, regenLevel = 2, doors = listOf(false, false, true, false, null, null))
        shot("tiago_drive", Page.DRIVE) { DriveScreen(LiveState(running = true, car = t, kmh = 42.0, at = 13.1 to 77.6), t) }
        shot("tiago_cars", Page.CARS) { CarsScreen() }
        shot("tiago_health", Page.HEALTH) { Column { HealthScreen(LiveState(), t, now) } }
    }
}
