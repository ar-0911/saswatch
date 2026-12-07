package dev.saswatch.ble

import java.util.UUID

/**
 * Apple Notification Center Service (ANCS): the wire format.
 *
 * Pure Kotlin, no Android code, so it can be unit-tested on a laptop.
 *
 * The iPhone is the SERVER here (it owns the notifications) and the watch is the
 * CLIENT. Three "characteristics" (think: three endpoints on one service):
 *
 *  - Notification Source (iPhone -> watch, push): tiny 8-byte "something changed"
 *    events. Like an SNS message that only carries an ID.
 *  - Control Point (watch -> iPhone, request): "give me the title/body for ID X",
 *    or "press the Accept/Decline button for ID X".
 *  - Data Source (iPhone -> watch, push): the answers to Control Point requests,
 *    possibly split over several packets that we must stitch back together.
 *
 * Spec: Apple "ANCS Specification" (developer.apple.com).
 */
object Ancs {
    val SERVICE: UUID = UUID.fromString("7905F431-B5CE-4E99-A40F-4B1E122D00D0")
    val NOTIFICATION_SOURCE: UUID = UUID.fromString("9FBF120D-6301-42D9-8C58-25E699A21DBD")
    val CONTROL_POINT: UUID = UUID.fromString("69D1D8F3-45E1-49A8-9821-9BBDFDAAD9D9")
    val DATA_SOURCE: UUID = UUID.fromString("22EAC6E9-24D6-4BB5-BE44-B36ACE7C7BFB")

    // EventID
    const val EVENT_ADDED = 0
    const val EVENT_MODIFIED = 1
    const val EVENT_REMOVED = 2

    // EventFlags (bit mask)
    const val FLAG_SILENT = 1 shl 0
    const val FLAG_IMPORTANT = 1 shl 1
    const val FLAG_PRE_EXISTING = 1 shl 2
    const val FLAG_POSITIVE_ACTION = 1 shl 3
    const val FLAG_NEGATIVE_ACTION = 1 shl 4

    // CategoryID
    const val CAT_OTHER = 0
    const val CAT_INCOMING_CALL = 1
    const val CAT_MISSED_CALL = 2
    const val CAT_VOICEMAIL = 3
    const val CAT_SOCIAL = 4
    const val CAT_SCHEDULE = 5
    const val CAT_EMAIL = 6

    // CommandID (Control Point)
    const val CMD_GET_NOTIFICATION_ATTRIBUTES = 0
    const val CMD_PERFORM_NOTIFICATION_ACTION = 2

    // NotificationAttributeID
    const val ATTR_APP_IDENTIFIER = 0
    const val ATTR_TITLE = 1
    const val ATTR_SUBTITLE = 2
    const val ATTR_MESSAGE = 3
    const val ATTR_POSITIVE_ACTION_LABEL = 6
    const val ATTR_NEGATIVE_ACTION_LABEL = 7

    // ActionID
    const val ACTION_POSITIVE = 0 // e.g. "Accept" on a call
    const val ACTION_NEGATIVE = 1 // e.g. "Decline" on a call, "Clear" on a message

    fun categoryName(id: Int): String = when (id) {
        0 -> "Other"; 1 -> "IncomingCall"; 2 -> "MissedCall"; 3 -> "Voicemail"
        4 -> "Social"; 5 -> "Schedule"; 6 -> "Email"; 7 -> "News"
        8 -> "HealthAndFitness"; 9 -> "BusinessAndFinance"; 10 -> "Location"
        11 -> "Entertainment"; else -> "Unknown($id)"
    }

    fun eventName(id: Int): String = when (id) {
        EVENT_ADDED -> "Added"; EVENT_MODIFIED -> "Modified"; EVENT_REMOVED -> "Removed"
        else -> "Unknown($id)"
    }

    /** The attributes we ask for, with max lengths (bytes). Order matters for parsing. */
    val REQUESTED_ATTRIBUTES: List<Pair<Int, Int?>> = listOf(
        ATTR_APP_IDENTIFIER to null,
        ATTR_TITLE to 128,
        ATTR_SUBTITLE to 200,
        ATTR_MESSAGE to 2000, // bytes; iOS itself may send less (e.g. an email preview, not the whole body)
        ATTR_POSITIVE_ACTION_LABEL to null,
        ATTR_NEGATIVE_ACTION_LABEL to null,
    )

    /** One 8-byte Notification Source packet, decoded. */
    data class Event(
        val eventId: Int,
        val flags: Int,
        val categoryId: Int,
        val categoryCount: Int,
        val uid: Long,
    ) {
        val isPreExisting get() = flags and FLAG_PRE_EXISTING != 0
        val isSilent get() = flags and FLAG_SILENT != 0
        val hasPositiveAction get() = flags and FLAG_POSITIVE_ACTION != 0
        val hasNegativeAction get() = flags and FLAG_NEGATIVE_ACTION != 0

        override fun toString() =
            "${eventName(eventId)} uid=$uid cat=${categoryName(categoryId)} flags=0x${flags.toString(16)}"
    }

    fun parseEvent(b: ByteArray): Event? {
        if (b.size < 8) return null
        return Event(
            eventId = b[0].u(),
            flags = b[1].u(),
            categoryId = b[2].u(),
            categoryCount = b[3].u(),
            uid = readU32(b, 4),
        )
    }

    /** Control Point request: "send me the attributes of notification [uid]". */
    fun getAttributesCommand(uid: Long): ByteArray {
        val out = ArrayList<Byte>()
        out += CMD_GET_NOTIFICATION_ATTRIBUTES.toByte()
        out += u32(uid).toList()
        for ((attr, maxLen) in REQUESTED_ATTRIBUTES) {
            out += attr.toByte()
            if (maxLen != null) {
                out += (maxLen and 0xFF).toByte()
                out += ((maxLen shr 8) and 0xFF).toByte()
            }
        }
        return out.toByteArray()
    }

    /** Control Point request: "press the positive/negative button of notification [uid]". */
    fun performActionCommand(uid: Long, actionId: Int): ByteArray =
        byteArrayOf(CMD_PERFORM_NOTIFICATION_ACTION.toByte()) + u32(uid) + byteArrayOf(actionId.toByte())

    /** A fully fetched notification. */
    data class Notification(
        val uid: Long,
        val appId: String,
        val title: String,
        val subtitle: String,
        val message: String,
        val positiveLabel: String,
        val negativeLabel: String,
    )

    /**
     * Re-assembles one Data Source response that may arrive in several packets
     * (like reading a TCP stream until you have a whole HTTP response).
     * Feed it packets; it returns the Notification once every attribute arrived.
     */
    class ResponseAssembler {
        private var buf = ByteArray(0)

        fun reset() { buf = ByteArray(0) }

        fun feed(packet: ByteArray): Notification? {
            buf += packet
            return tryParse()
        }

        private fun tryParse(): Notification? {
            if (buf.size < 5) return null
            if (buf[0].u() != CMD_GET_NOTIFICATION_ATTRIBUTES) {
                // Not a response we understand: drop it so we don't get stuck.
                buf = ByteArray(0)
                return null
            }
            val uid = readU32(buf, 1)
            val values = HashMap<Int, String>()
            var pos = 5
            repeat(REQUESTED_ATTRIBUTES.size) {
                if (pos + 3 > buf.size) return null
                val attr = buf[pos].u()
                val len = buf[pos + 1].u() or (buf[pos + 2].u() shl 8)
                if (pos + 3 + len > buf.size) return null
                values[attr] = String(buf, pos + 3, len, Charsets.UTF_8)
                pos += 3 + len
            }
            buf = ByteArray(0)
            return Notification(
                uid = uid,
                appId = values[ATTR_APP_IDENTIFIER].orEmpty(),
                title = values[ATTR_TITLE].orEmpty(),
                subtitle = values[ATTR_SUBTITLE].orEmpty(),
                message = values[ATTR_MESSAGE].orEmpty(),
                positiveLabel = values[ATTR_POSITIVE_ACTION_LABEL].orEmpty(),
                negativeLabel = values[ATTR_NEGATIVE_ACTION_LABEL].orEmpty(),
            )
        }
    }
}

// --- little-endian helpers (BLE is little-endian, like x86) ---

internal fun Byte.u(): Int = toInt() and 0xFF

internal fun readU32(b: ByteArray, off: Int): Long =
    (b[off].u().toLong()) or
        (b[off + 1].u().toLong() shl 8) or
        (b[off + 2].u().toLong() shl 16) or
        (b[off + 3].u().toLong() shl 24)

internal fun u32(v: Long): ByteArray = byteArrayOf(
    (v and 0xFF).toByte(),
    ((v shr 8) and 0xFF).toByte(),
    ((v shr 16) and 0xFF).toByte(),
    ((v shr 24) and 0xFF).toByte(),
)
