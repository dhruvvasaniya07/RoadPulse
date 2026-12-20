package com.roadpulse.app

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AuthTest {
    @Test fun validInput() = assertTrue(validateNewAccount("A.b_1-", "12345678", "12345678").valid)
    @Test fun shortUsername() = assertFalse(validateNewAccount("ab", "12345678", "12345678").valid)
    @Test fun badCharacters() = assertFalse(validateNewAccount("ab@", "12345678", "12345678").valid)
    @Test fun shortPassword() = assertFalse(validateNewAccount("abc", "1234567", "1234567").valid)
    @Test fun mismatch() = assertFalse(validateNewAccount("abc", "12345678", "12345679").valid)
}
