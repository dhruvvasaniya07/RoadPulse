package com.roadpulse.app
import org.junit.Assert.*
import org.junit.Test

class RoadHealthTest {
    @Test fun sparse() {
        assertNull(roadIndex(1000.0,emptyList()))
        assertNull(roadIndex(1000.0,listOf(RoadEvidence(true,true,91.0))))
        assertNull(roadIndex(85.0,listOf(RoadEvidence(true,true,1.0))))
    }
    @Test fun strongerEvidence() {
        fun score(c:Boolean,b:Boolean,d:Double)=roadIndex(1000.0,listOf(RoadEvidence(c,b,d)))!!
        assertTrue(score(true,true,0.0)<score(true,false,0.0))
        assertTrue(score(false,false,30.0)>score(true,false,0.0))
    }
    @Test fun vehicleTradeoff() {
        assertTrue(profileCost(100.0,1.0,VehicleProfile.Car,false)<120)
        assertTrue(profileCost(100.0,1.0,VehicleProfile.Motorcycle,false)>120)
        assertTrue(profileCost(100.0,1.0,VehicleProfile.Car,true)>120)
    }
    @Test fun rainWarning() {
        assertNull(ahead(Match(0.0,0.0),listOf(110.0),10.0,8))
        assertEquals(110,ahead(Match(0.0,0.0),listOf(110.0),10.0,12))
        assertNull(ahead(Match(0.0,25.0),listOf(110.0),10.0,12))
    }
}
