package dev.saswatch.health

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RmssdTest {
    @Test fun tooFewBeats() = assertNull(SamsungSensors.rmssd(listOf(800, 810, 790)))

    @Test fun alternatingBeats() {
        // Differences are all +-20 ms, so RMSSD = 20.
        val ibi = List(40) { if (it % 2 == 0) 800 else 820 }
        assertEquals(20.0, SamsungSensors.rmssd(ibi)!!, 0.01)
    }

    @Test fun ectopicBeatsAndGapsAreIgnored() {
        val clean = List(40) { if (it % 2 == 0) 800 else 820 }
        val noisy = clean.take(20) + listOf(1479, 761, 1457) + listOf(0) + clean.drop(20)
        assertEquals(20.0, SamsungSensors.rmssd(noisy)!!, 0.01)
    }

    @Test fun realWindowFromWatch() {
        // Window 2 from a real watch, 3 Dec: was 200 ms before cleaning.
        val ibi = listOf(957,925,962,1064,1066,860,912,965,971,987,971,950,933,946,999,967,891,918,832,813,808,826,853,815,837,843,818,783,897,906,979,1016,969,997,954,924,919,925,855,1479,761,1457,815,831,846,841,835,887,878)
        val r = SamsungSensors.rmssd(ibi)!!
        assertTrue("rmssd=$r", r in 20.0..60.0)
    }

    @Test fun compactGaps() =
        assertEquals(listOf(800, -3, 790, -1), SamsungSensors.compact(listOf(800, 0, 0, 0, 790, 0)))

    @Test fun ectopicNextToGapExcluded() {
        val clean = List(40) { if (it % 2 == 0) 800 else 820 }
        assertEquals(20.0, SamsungSensors.rmssd(clean + listOf(830, 1511, 0, 0))!!, 0.5)
    }
}
