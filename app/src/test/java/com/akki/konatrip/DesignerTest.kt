package com.akki.konatrip

import android.content.Context
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.github.takahirom.roborazzi.captureRoboImage
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Changing the phone's dashboard in place. */
@RunWith(AndroidJUnit4::class) @GraphicsMode(GraphicsMode.Mode.NATIVE) @Config(sdk = [34], qualifiers = "w384dp-h824dp-xxhdpi")
class DesignerTest {
    @get:Rule val rule = createComposeRule()
    private val ctx = ApplicationProvider.getApplicationContext<Context>()
    @After fun back() = Cars.choose(ctx, CarModel.KONA39)
    private val kona = CarData(socBms = 71.0, socDisplay = 74.0, soh = 96.4, voltage = 341.0, current = 0.0, battMinC = 24, battMaxC = 26, cells = List(96) { if (it < 90) 3.78 + it % 7 * .002 else null }, cellMaxV = 3.79, cellMinV = 3.78, auxV = 14.1,
        odoKm = 61234, indoorC = 24.0, outdoorC = 31.0, tyres = listOf(36.0 to 34, 36.2 to 35, 34.8 to 33, 35.0 to 33), cedKwh = 9840.1)
    private val ids get() = Dash.phone(ctx)
    private fun open(car: CarData) = rule.setContent { KonaTheme { DesignerScreen(LiveState(), car, 1L, {}) } }
    private fun tap(tag: String) { rule.onNodeWithTag(tag).performClick(); rule.waitForIdle() }
    private fun shot(n: String) { rule.waitForIdle(); rule.onRoot().captureRoboImage("build/outputs/roborazzi/$n.png") }

    @Test fun changeItInPlace() {
        Dash.setPhone(ctx, listOf("soc:w", "soh", "odo", "outside", "cabin", "cellmap", "tyres:w", "carpic", "range")); open(kona); shot("board")
        tap("w:soh"); shot("board_tools"); rule.onNodeWithText("Full width").performClick(); assertEquals("soh:w", ids[1])
        rule.onNodeWithContentDescription("Move earlier").performClick(); assertEquals(listOf("soh:w", "soc:w", "odo"), ids.take(3))
        rule.onNodeWithText("Remove").performClick(); assertEquals(listOf("soc:w", "odo", "outside", "cabin", "cellmap", "tyres:w", "carpic", "range"), ids)
        // hold the second tile and carry it to the first
        rule.onNodeWithTag("board").performTouchInput { val from = Offset(width * .25f, 300 * density); down(from); advanceEventTime(viewConfiguration.longPressTimeoutMillis + 100); moveBy(Offset(0f, -40f)); moveBy(Offset(0f, -110 * density)) }
        shot("board_drag"); rule.onNodeWithTag("board").performTouchInput { up() }; assertEquals(listOf("odo", "soc:w"), ids.take(2))
    }

    @Test fun addWidgets() {
        Dash.setPhone(ctx, listOf("soc:w", "odo")); open(kona)
        rule.onNodeWithText("Add widgets").performClick(); shot("board_add"); tap("add:speed"); tap("add:odo"); assertEquals(listOf("soc:w", "speed"), ids)
        tap("add:speed"); rule.onNodeWithText("‹ Back").performClick(); shot("board_one"); assertEquals(listOf("soc:w"), ids)
    }

    @Test fun tiago() {
        Cars.choose(ctx, CarModel.TIAGO24)
        open(CarData(socBms = 74.5, socDisplay = 74.5, soh = 97.0, battMinC = 29, battMaxC = 31, cellMinV = 3.281, cellMaxV = 3.292)); shot("board_tiago")
        rule.onNodeWithText("Add widgets").performClick(); rule.onNodeWithText("Tyres").assertDoesNotExist(); shot("board_tiago_add")
    }
}
