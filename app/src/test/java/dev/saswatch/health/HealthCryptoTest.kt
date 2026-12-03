package dev.saswatch.health

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class HealthCryptoTest {
    private val key = ByteArray(32) { it.toByte() }
    private val batch = (1..500).joinToString("\n") { """{"t":"hr","ts":$it,"v":72}""" }

    @Test fun roundTrip() {
        val sealed = HealthCrypto.seal(key, batch)
        assertTrue(sealed.startsWith("v1:"))
        assertEquals(batch, HealthCrypto.open(key, sealed))
    }

    @Test fun freshNonceEachTime() {
        assertNotEquals(HealthCrypto.seal(key, batch), HealthCrypto.seal(key, batch))
    }

    @Test fun gzipShrinksRepetitiveData() {
        assertTrue(HealthCrypto.seal(key, batch).length < batch.length / 3)
    }

    @Test fun wrongKeyOrTamperingFails() {
        val sealed = HealthCrypto.seal(key, batch)
        val other = ByteArray(32) { 7 }
        try { HealthCrypto.open(other, sealed); fail("wrong key accepted") } catch (_: Exception) {}
        val flipped = sealed.dropLast(4) + (if (sealed[sealed.length - 4] == 'A') "B" else "A") + sealed.takeLast(3)
        try { HealthCrypto.open(key, flipped); fail("tampered blob accepted") } catch (_: Exception) {}
    }
}
