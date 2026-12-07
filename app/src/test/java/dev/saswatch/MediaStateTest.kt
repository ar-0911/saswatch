package dev.saswatch

import dev.saswatch.ble.MediaState
import org.junit.Assert.assertEquals
import org.junit.Test

class MediaStateTest {
    @Test fun positionMovesWhilePlaying() {
        val m = MediaState(playing = true, rate = 1f, elapsed = 10f, elapsedAt = 1_000L)
        assertEquals(15f, m.positionAt(6_000L), 0.01f)
    }

    @Test fun positionStaysWhilePaused() {
        val m = MediaState(playing = false, rate = 0f, elapsed = 42f, elapsedAt = 1_000L)
        assertEquals(42f, m.positionAt(60_000L), 0.01f)
    }
}
