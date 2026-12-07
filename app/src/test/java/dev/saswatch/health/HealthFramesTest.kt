package dev.saswatch.health

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Test

class HealthFramesTest {
    @Test fun splitsAndReassembles() {
        val payload = ByteArray(1000) { (it % 251).toByte() }
        val frames = HealthGattService.frames(batchId = 0x1234, payload = payload, maxFrame = 182)
        assertEquals(6, frames.size) // 177 payload bytes per frame
        frames.forEachIndexed { i, f ->
            assertEquals(0x34, f[0].toInt() and 0xFF)
            assertEquals(0x12, f[1].toInt() and 0xFF)
            assertEquals(i, (f[2].toInt() and 0xFF) or ((f[3].toInt() and 0xFF) shl 8))
            assertEquals(if (i == frames.lastIndex) HealthGattService.FLAG_LAST else 0, f[4].toInt())
            assert(f.size <= 182)
        }
        val joined = frames.flatMap { it.drop(5) }.toByteArray()
        assertArrayEquals(payload, joined)
    }

    @Test fun emptyBatchIsOneFlaggedFrame() {
        val frames = HealthGattService.frames(0, ByteArray(0), 20)
        assertEquals(1, frames.size)
        assertEquals(HealthGattService.FLAG_LAST or HealthGattService.FLAG_EMPTY, frames[0][4].toInt())
    }
}
