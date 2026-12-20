package com.roadpulse.app

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LoginPageTest {
    @Test fun initialPage() {
        assertTrue(openCreateAccount(false, ""))
        assertFalse(openCreateAccount(true, ""))
        assertFalse(openCreateAccount(false, "returning"))
    }
}
