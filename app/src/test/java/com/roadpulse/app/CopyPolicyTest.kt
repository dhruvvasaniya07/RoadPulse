package com.roadpulse.app

import org.junit.Assert.*
import org.junit.Test

class CopyPolicyTest {
    @Test fun bypassWithinBothBounds() {
        assertNull(copySize(1280, 720))
        assertNull(copySize(720, 1280))
        assertNull(copySize(640, 480))
        assertNotNull(copySize(1281, 720))
        assertNotNull(copySize(900, 900))
    }

    @Test fun orientationAndEvenDimensions() {
        assertEquals(CopySize(1280, 720), copySize(3840, 2160))
        assertEquals(CopySize(720, 1280), copySize(2160, 3840))
        assertEquals(CopySize(960, 720), copySize(1440, 1080))
        for (n in 721..2160) {
            val s = copySize(n, 3840)!!
            assertTrue(s.width in 2..720 && s.height in 2..1280)
            assertEquals(0, (s.width or s.height) and 1)
        }
    }

    @Test fun storageUsesDurationAndSidecars() {
        val reserve = 8L shl 20
        assertEquals(reserve + 31_500_000 + 4096, spaceForCopy(60_000_000, 4096))
        assertEquals(reserve + 1_050_000, spaceForCopy(1_000_001, 0))
        assertTrue(spaceForCopy(7_200_000_000, 0) > Int.MAX_VALUE)
    }

    @Test fun timingAllowsFrameRoundingButRejectsDriftAndTruncation() {
        assertTrue(validTiming(60_000_000, 59_999_000))
        assertTrue(validTiming(60_000_000, 60_001_001))
        assertTrue(validTiming(60_000_000, 59_966_667))
        assertTrue(validTiming(180_041_000, 180_000_011))
        assertTrue(validTiming(60_000_000, 60_080_000))
        assertFalse(validTiming(60_000_000, 60_080_001))
        assertFalse(validTiming(1_000_000, 940_000))
        assertFalse(validTiming(3_600_000_000, 3_599_000_000))
        assertFalse(validTiming(0, 1))
        assertFalse(validTiming(1, 0))
        assertEquals(25L, 1_000_000 / FRAME_INTERVAL_US)
    }

    @Test fun boundedCodecRecoveryOnly() {
        assertFalse(codecRetry(3003, "decoder", 0)) // Media3 already attempted all initializers
        assertTrue(codecRetry(3002, "decoder", 0))
        assertTrue(codecRetry(4003, "encoder", 0))
        assertFalse(codecRetry(4002, "encoder", 1))
        assertFalse(codecRetry(4001, null, 0))
        assertFalse(codecRetry(7002, "encoder", 0))
    }
}
