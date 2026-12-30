package com.akki.konatrip

import android.content.Context
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.github.takahirom.roborazzi.captureRoboImage
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Choosing the car's screens on the phone. */
@RunWith(AndroidJUnit4::class) @GraphicsMode(GraphicsMode.Mode.NATIVE) @Config(sdk = [34], qualifiers = "w384dp-h900dp-xxhdpi")
class ScreensPanelTest {
    @get:Rule val rule = createComposeRule()
    private val ctx = ApplicationProvider.getApplicationContext<Context>()

    @Test fun pickAndOrder() {
        rule.setContent { KonaTheme { ScreensPanel() } }
        fun tap(what: String) = rule.onNodeWithContentDescription(what).performClick()
        tap("Drive, classic"); assertEquals(listOf(0, 1, 2, 3, 4, 5, 7), Prefs.screens(ctx))
        tap("Move Drive, classic up"); tap("Move Power and speed up"); assertEquals(listOf(1, 0, 2, 3, 4, 7, 5), Prefs.screens(ctx))
        tap("This trip"); tap("Since last charge"); assertEquals(listOf(1, 0, 4, 7, 5), Prefs.screens(ctx))
        rule.onNodeWithText("Classic").performClick(); assertTrue(Prefs.plainCharge(ctx))
        rule.onRoot().captureRoboImage("build/outputs/roborazzi/screens_panel.png")
        listOf("Drive, living scene", "Battery health", "Drive, classic", "Tyres").forEach(::tap); assertEquals(listOf(1), Prefs.screens(ctx))
        rule.onNodeWithContentDescription("Power and speed").assertIsNotEnabled() // the last one stays
    }
}
