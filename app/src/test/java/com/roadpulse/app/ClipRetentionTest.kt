package com.roadpulse.app

import org.junit.Assert.assertEquals
import org.junit.Test

class ClipRetentionTest {
    @Test fun requireAllDeletionConditions() {
        for (flags in 0..15) {
            for (status in listOf("queued","uploading","analysing","error","done")) {
                for (id in listOf(null,0,-1,42)) {
                    assertEquals(flags == 11 && status == "done" && id == 42,
                        ClipRetention.shouldDelete(flags and 1 != 0, flags and 2 != 0,
                            flags and 4 != 0, flags and 8 != 0, status, id))
                }
            }
        }
    }
}
