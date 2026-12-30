package com.roadpulse.app

import org.junit.Assert.*
import org.junit.Test

class RouteLineTest {
    private val line = RouteLine(listOf(NavPoint(19.0,73.0),NavPoint(19.01,73.0)))
    private val fix = line.match(NavPoint(19.001,73.0),0.0)
    @Test fun forwardOnly() {
        assertEquals(111.2,fix.along,0.1)
        assertEquals(49,ahead(fix,listOf(30.0,160.0,190.0),10.0))
        assertNull(ahead(fix,listOf(40.0),20.0))
        assertNull(ahead(line.match(NavPoint(19.001,73.0),180.0),listOf(160.0),20.0))
    }
    @Test fun speedWindow() {
        assertNull(ahead(fix,listOf(155.0),0.0))
        assertNull(ahead(fix,listOf(220.0),5.0))
        assertEquals(109,ahead(fix,listOf(220.0),15.0))
        assertNull(ahead(fix,listOf(370.0),40.0))
    }
    @Test fun offRoute() {
        val other = line.match(NavPoint(19.001,73.0004))
        assertTrue(other.gap>35)
        assertNull(ahead(other,listOf(180.0),20.0))
    }

    @Test fun stationaryAndDriftNeverRequest() {
        val gate=RerouteGate()
        for(i in 0..12) {
            assertFalse(gate.update(i*1000L,90.0,0.1,5.0))
            assertFalse(gate.update(i*1000L,90.0,10.0,23.0))
            assertFalse(gate.update(i*1000L,25.0,10.0,4.0))
        }
    }
    @Test fun sustainedDeviationAndCooldown() {
        val gate=RerouteGate()
        for(i in 0..5) assertFalse(gate.update(i*1000L,40.0,8.0,5.0))
        assertTrue(gate.update(6000L,40.0,8.0,5.0))
        gate.requested(6000L)
        for(i in 7..56) assertFalse(gate.update(i*1000L,40.0,8.0,5.0))
        assertTrue(gate.update(57000L,40.0,8.0,5.0))
    }
    @Test fun gapResetsTimer() {
        val gate=RerouteGate()
        assertFalse(gate.update(0,80.0,12.0,6.0))
        assertFalse(gate.update(7000,80.0,12.0,6.0))
    }
    @Test fun compareRoutesAndSimulateDrive() {
        val points=listOf(NavPoint(19.002,73.0), NavPoint(19.007,73.0))
        val other=RouteLine(listOf(NavPoint(19.0,73.0),NavPoint(19.005,73.001),NavPoint(19.01,73.0)))
        val reports=line.reportOffsets(points)
        assertEquals(2,reports.size)
        assertEquals(0,other.reportOffsets(points).size)
        assertEquals(1,bestChoice(listOf(RouteScore(2,8),RouteScore(0,10),RouteScore(0,12))))
        val warnings=(0..110).mapNotNull { i ->
            val match=line.match(NavPoint(19.0+i*0.00009,73.0),0.0)
            ahead(match,reports,10.0)
        }
        assertTrue(warnings.size>=12)
        assertTrue(warnings.all { it in 5..80 })
    }

    @Test fun mapThemes() {
        for (phone in listOf(true,false)) {
            assertTrue(mapNight("Dark",phone))
            assertFalse(mapNight("Light",phone))
            assertEquals(phone,mapNight("Automatic",phone))
        }
    }
}
