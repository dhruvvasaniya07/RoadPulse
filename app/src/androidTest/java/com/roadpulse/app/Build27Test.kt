package com.roadpulse.app

import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test

class Build27Test {
    @get:Rule val ui = createComposeRule()

    @Test fun categories() {
        val imu = Prefs.vehicle
        var selected: NavigationProfile? = null
        ui.setContent { RoadPulseTheme(false) { CategoryDialog(NavigationProfile.Car,false,{}) { selected=it } } }
        for (profile in NavigationProfile.entries) {
            ui.onNodeWithText(profile.title).performScrollTo().performClick()
            ui.runOnIdle {
                assertEquals(profile,selected)
                assertEquals(imu,Prefs.vehicle)
            }
        }
    }

    @Test fun appearance() {
        val mode = mutableIntStateOf(1)
        ui.setContent {
            RoadPulseTheme(mode.intValue==2) {
                Column { AppearanceOptions(mode.intValue) { mode.intValue=it } }
            }
        }
        listOf("Dark" to 2, "Light" to 1, "System" to 0).forEach { (label,value) ->
            ui.onNodeWithText(label).performClick()
            ui.runOnIdle { assertEquals(value,mode.intValue) }
        }
    }

    @Test fun deletionRequiresConfirmation() {
        val previous = Session.token
        val owner = "user_987654321"
        Session.token = java.util.Base64.getUrlEncoder().encodeToString("987654321:fixture".toByteArray())+".fixture"
        try {
            Prefs.setDeleteUploaded(owner,false)
            ui.setContent { RoadPulseTheme(false) { ClipRetentionOption() } }
            val toggle=ui.onNodeWithText("Delete phone copy after upload")
            toggle.performClick()
            ui.onNodeWithText("Keep copies").performClick()
            ui.runOnIdle { assertFalse(Prefs.deleteUploaded(owner)) }
            toggle.performClick()
            ui.onNodeWithText("Enable deletion").performClick()
            ui.runOnIdle { assertTrue(Prefs.deleteUploaded(owner)) }
            toggle.performClick()
            ui.runOnIdle { assertFalse(Prefs.deleteUploaded(owner)) }
        } finally {
            Session.token = previous
            Prefs.setDeleteUploaded(owner,false)
        }
    }
}
