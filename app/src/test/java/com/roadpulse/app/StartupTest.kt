package com.roadpulse.app
import org.junit.Test
import org.junit.Assert.assertTrue

class StartupTest {
    @Test fun uploadRules() {
        assertTrue(uploadSummary(false,true,false,false).contains("Manual"))
        assertTrue(uploadSummary(true,true,true,true).contains("Waiting"))
        assertTrue(uploadSummary(true,false,true,true).contains("Mobile data allowed"))
        assertTrue(uploadSummary(true,true,false,false).contains("Offline"))
    }
}
