package com.roadpulse.app
import org.junit.Test
import org.junit.Assert.assertEquals

class ZonesTest {
    @Test fun boundedGroups() {
        assertEquals(listOf(0.0 to 2, 151.0 to 2),hazardZones(listOf(151.0,0.0,150.0,240.0,500.0)))
        assertEquals(0,hazardZones(emptyList()).size)
    }
}
