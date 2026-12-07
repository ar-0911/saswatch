package dev.saswatch.ble

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Checks the ANCS byte formats against hand-built packets (no Bluetooth needed). */
class AncsTest {

    @Test
    fun parsesNotificationSourceEvent() {
        // Added, flags=PreExisting|Positive|Negative, IncomingCall, count 1, uid 0x01020304
        val e = Ancs.parseEvent(byteArrayOf(0, 0x1C, 1, 1, 4, 3, 2, 1))!!
        assertEquals(Ancs.EVENT_ADDED, e.eventId)
        assertEquals(Ancs.CAT_INCOMING_CALL, e.categoryId)
        assertEquals(0x01020304L, e.uid)
        assertTrue(e.isPreExisting && e.hasPositiveAction && e.hasNegativeAction)
    }

    @Test
    fun buildsPerformActionCommand() {
        assertArrayEquals(byteArrayOf(2, 5, 0, 0, 0, 1), Ancs.performActionCommand(5, Ancs.ACTION_NEGATIVE))
    }

    @Test
    fun getAttributesCommandHasMaxLengths() {
        val cmd = Ancs.getAttributesCommand(7)
        // cmd(1) uid(4) appId(1) title(3) subtitle(3) message(3) pos(1) neg(1)
        assertEquals(17, cmd.size)
        assertEquals(0, cmd[0].toInt())
        assertEquals(7, cmd[1].toInt())
    }

    @Test
    fun assemblesResponseSplitAcrossPackets() {
        val body = attr(0, "net.whatsapp.WhatsApp") + attr(1, "Mum") + attr(2, "") +
            attr(3, "Dinner at 8?") + attr(6, "") + attr(7, "Clear")
        val full = byteArrayOf(0, 9, 0, 0, 0) + body
        val a = Ancs.ResponseAssembler()
        assertNull(a.feed(full.copyOfRange(0, 10)))
        assertNull(a.feed(full.copyOfRange(10, 30)))
        val n = a.feed(full.copyOfRange(30, full.size))
        assertNotNull(n)
        assertEquals(9L, n!!.uid)
        assertEquals("net.whatsapp.WhatsApp", n.appId)
        assertEquals("Mum", n.title)
        assertEquals("Dinner at 8?", n.message)
        assertEquals("Clear", n.negativeLabel)
    }

    private fun attr(id: Int, v: String): ByteArray {
        val b = v.toByteArray()
        return byteArrayOf(id.toByte(), (b.size and 0xFF).toByte(), (b.size shr 8).toByte()) + b
    }
}
