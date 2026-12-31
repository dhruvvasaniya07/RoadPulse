package com.roadpulse.app

import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import org.junit.Rule
import org.junit.Test

// Run on a disposable emulator with a clean install and no camera/location grants.
class ScreenTest {
    @get:Rule val ui = createComposeRule()

    @Test fun loginValidation() {
        ui.setContent { RoadPulseTheme { LoginScreen() } }
        ui.onNodeWithText("Create account").assertExists()
        ui.onNodeWithText("Already have an account? Sign in").performScrollTo().performClick()
        ui.onNodeWithText("Sign in").performScrollTo().performClick()
        ui.onNodeWithText("Enter your username and password.").assertExists()
    }

    @Test fun notice() {
        ui.setContent { RoadPulseTheme { ConsentScreen() } }
        ui.onNodeWithText("Privacy notice").assertExists()
        ui.onNodeWithText("Agree and continue").assertIsNotEnabled()
    }

    @Test fun permissions() {
        ui.setContent { RoadPulseTheme { RecordScreen(null, null, 0, {}, {}, {}) } }
        ui.onNodeWithText("Grant permissions").assertExists()
    }

    @Test fun uploads() {
        ui.setContent { RoadPulseTheme { UploadScreen(null, {}, {}, {}) } }
        ui.onNodeWithText("Local recordings").assertExists()
    }

    @Test fun map() {
        val req = MapRequest("Test map", listOf(MapPt(19.0, 72.8, 1, "Test", "Synthetic", 35.0)))
        ui.setContent { RoadPulseTheme { MapScreen(req, null, {}, {}) } }
        ui.onNodeWithText("1 pothole spot").assertExists()
    }
}
