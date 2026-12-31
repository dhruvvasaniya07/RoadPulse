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
        assertTrue(profileCost(100.0,1.0,NavigationProfile.Car,false)<120)
        assertTrue(profileCost(100.0,1.0,NavigationProfile.TwoWheeler,false)>120)
        assertTrue(profileCost(100.0,1.0,NavigationProfile.Car,true)>120)
    }
    @Test fun migrationAndDefaults() {
        assertEquals(NavigationProfile.Car,NavigationProfile.restore(null))
        assertEquals(NavigationProfile.Car,NavigationProfile.restore("Van"))
        assertEquals(NavigationProfile.Car,NavigationProfile.restore("unknown"))
        assertEquals(NavigationProfile.TwoWheeler,NavigationProfile.restore("Motorcycle"))
        assertEquals(4,NavigationProfile.entries.size)
        NavigationProfile.entries.forEach { assertEquals(it,NavigationProfile.restore(it.name)) }
    }
    @Test fun emergencyKeepsFastestTimeAndWetAlerts() {
        for(wet in listOf(false,true)) {
            assertEquals(100.0,profileCost(100.0,9.0,NavigationProfile.Emergency,wet),0.001)
        }
        assertEquals(17,NavigationProfile.Emergency.warningLead(true))
        assertEquals(12,NavigationProfile.Heavy.warningLead(false))
        assertTrue(profileCost(100.0,1.0,NavigationProfile.Heavy,false)>120)
        assertEquals(8,NavigationProfile.Car.warningLead(false))
        assertEquals(11,NavigationProfile.TwoWheeler.warningLead(false))
    }
    @Test fun sensorProfilesRemainIndependent() {
        assertEquals(listOf("two_wheeler","auto","car","bus_truck"),VehicleType.entries.map { it.id })
        assertEquals(listOf(60,60,90,120),VehicleType.entries.map { it.calibrationSec })
        assertEquals(VehicleType.AUTO,VehicleType.fromId("auto"))
    }
    @Test fun rainWarning() {
        assertNull(ahead(Match(0.0,0.0),listOf(110.0),10.0,8))
        assertEquals(110,ahead(Match(0.0,0.0),listOf(110.0),10.0,12))
        assertNull(ahead(Match(0.0,25.0),listOf(110.0),10.0,12))
    }
}
