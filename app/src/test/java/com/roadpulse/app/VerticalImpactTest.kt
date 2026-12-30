package com.roadpulse.app

import org.junit.Assert.assertEquals
import org.junit.Test

class VerticalImpactTest {
    @Test fun orientationAndFallback() {
        val g = floatArrayOf(0f, 9.81f, 0f)
        assertEquals(0.0, verticalImpact(6f,0f,2f,g), 0.001)
        assertEquals(5.0, verticalImpact(0f,-5f,0f,g), 0.001)
        assertEquals(5.0, verticalImpact(3f,4f,0f,FloatArray(3)), 0.001)
    }
}
