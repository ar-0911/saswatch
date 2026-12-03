package dev.saswatch.health

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class RmssdTest {
    @Test fun tooFewBeats() = assertNull(SamsungSensors.rmssd(listOf(800, 810, 790)))

    @Test fun alternatingBeats() {
        // Differences are all +-20 ms, so RMSSD = 20.
        val ibi = List(20) { if (it % 2 == 0) 800 else 820 }
        assertEquals(20.0, SamsungSensors.rmssd(ibi)!!, 0.01)
    }
}
