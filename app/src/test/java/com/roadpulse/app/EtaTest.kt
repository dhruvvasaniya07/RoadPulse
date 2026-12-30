package com.roadpulse.app
import org.junit.Assert.*
import org.junit.Test
class EtaTest {
    private fun pace(speed:Double):Double {
        val p=RoutePace()
        return (0..120).map { p.sample(it*1000L,speed,12.0) }.last()
    }
    @Test fun progress() {
        assertEquals(300.0,secondsLeft(600.0,1000.0,500.0,1.0),0.01)
        assertEquals(0.0,secondsLeft(600.0,1000.0,12.0,1.0),0.01)
    }
    @Test fun speedBlend() {
        assertTrue(pace(6.0)>1.0)
        assertTrue(pace(20.0)<1.0)
        assertTrue(pace(0.0) in 1.0..1.49)
        assertEquals(1.0,pace(12.0),0.001)
    }
    @Test fun staleAndInvalid() {
        val p=RoutePace()
        for(i in 0..80) p.sample(i*1000L,5.0,12.0)
        assertTrue(p.sample(80000,Double.NaN,12.0)>1.0)
        assertEquals(1.0,p.sample(110000,0.0,12.0),0.001)
        assertEquals(1.0,p.sample(111000,0.0,12.0),0.001)
    }
    @Test fun labels() {
        assertEquals("1 min",durationLabel(59.5))
        assertEquals("1 hr",durationLabel(3600.0))
        assertEquals("1 hr 1 min",durationLabel(3601.0))
    }
}
