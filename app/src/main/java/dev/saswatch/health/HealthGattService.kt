package dev.saswatch.health

import android.annotation.SuppressLint
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothGatt
import android.bluetooth.BluetoothGattCharacteristic
import android.bluetooth.BluetoothGattDescriptor
import android.bluetooth.BluetoothGattServer
import android.bluetooth.BluetoothGattService
import android.content.Context
import android.os.Handler
import android.os.Looper
import dev.saswatch.BridgeLog
import dev.saswatch.PlaylistStore
import dev.saswatch.ble.CCCD
import java.util.UUID

/**
 * Phase 4: lets the saswatch iPhone app pull health data straight from the watch
 * over the Bluetooth link that's already open for notifications (no internet).
 *
 * Here the roles flip: the iPhone *app* is the client and the watch is the server,
 * like the app calling a tiny API on the watch. Every characteristic requires an
 * encrypted link, so only your paired iPhone can use it.
 *
 *   KEY      read    32-byte encryption key, so the app can also open the blobs
 *                    that went via Cloudflare. Read once during app setup.
 *   CONTROL  write   0x01 = "send me the next batch"
 *                    0x02 + batchId(u16 LE) = "got it, you can delete it"
 *   DATA     notify  one batch, in frames:
 *                    batchId(u16 LE) seq(u16 LE) flags(u8) payload...
 *                    flags bit0 = last frame, bit1 = nothing to send.
 *                    Joined payloads = the same "v1:..." sealed text as the
 *                    Cloudflare path, so the app has one decoder.
 *   EVENTS   notify  small JSON messages from the watch to the app:
 *                    {"op":"playlists"} {"op":"play","uri":…} {"op":"data"}
 *   PUSH     write   app → watch, in frames: seq(u16 LE) flags(u8, bit0 last) payload;
 *                    joined payload = one JSON message (e.g. the playlist list).
 *
 * Main thread only. [BleBridgeService] forwards the GATT server callbacks here.
 */
@SuppressLint("MissingPermission")
class HealthGattService(private val ctx: Context) {

    companion object {
        val SERVICE: UUID = UUID.fromString("7e1f0000-5a5e-4a7c-b5d1-0e2b8c9f4a10")
        val KEY: UUID = UUID.fromString("7e1f0001-5a5e-4a7c-b5d1-0e2b8c9f4a10")
        val CONTROL: UUID = UUID.fromString("7e1f0002-5a5e-4a7c-b5d1-0e2b8c9f4a10")
        val DATA: UUID = UUID.fromString("7e1f0003-5a5e-4a7c-b5d1-0e2b8c9f4a10")
        val EVENTS: UUID = UUID.fromString("7e1f0004-5a5e-4a7c-b5d1-0e2b8c9f4a10")
        val PUSH: UUID = UUID.fromString("7e1f0005-5a5e-4a7c-b5d1-0e2b8c9f4a10")

        /** The running instance, so screens can send events (one GATT server per app). */
        @Volatile var active: HealthGattService? = null

        const val OP_PULL: Byte = 0x01
        const val OP_ACK: Byte = 0x02
        const val FLAG_LAST = 0x01
        const val FLAG_EMPTY = 0x02
        private const val HEADER = 5
        /** Smaller than the Wi‑Fi batch: about 10 s of Bluetooth time each. */
        private const val BATCH = 500
        /** If the app vanishes mid-batch, give the batch back to the queue. */
        private const val LEASE_MS = 60_000L
        private const val DATA_HINT_MS = 10 * 60_000L

        /** Pure framing, so it can be unit-tested without Bluetooth. */
        fun frames(batchId: Int, payload: ByteArray, maxFrame: Int): List<ByteArray> {
            val chunk = (maxFrame - HEADER).coerceAtLeast(1)
            if (payload.isEmpty()) return listOf(header(batchId, 0, FLAG_LAST or FLAG_EMPTY))
            val parts = payload.toList().chunked(chunk)
            return parts.mapIndexed { i, part ->
                header(batchId, i, if (i == parts.lastIndex) FLAG_LAST else 0) + part.toByteArray()
            }
        }

        private fun header(batchId: Int, seq: Int, flags: Int) = byteArrayOf(
            batchId.toByte(), (batchId shr 8).toByte(), seq.toByte(), (seq shr 8).toByte(), flags.toByte(),
        )
    }

    private val main = Handler(Looper.getMainLooper())
    private var server: BluetoothGattServer? = null
    private lateinit var dataChar: BluetoothGattCharacteristic
    private lateinit var eventsChar: BluetoothGattCharacteristic
    private var eventSubscriber: BluetoothDevice? = null
    private val pushParts = java.io.ByteArrayOutputStream()
    private val mtu = mutableMapOf<String, Int>()

    private var subscriber: BluetoothDevice? = null
    private var nextBatchId = 1
    private var inFlightId = -1
    private var inFlightCount = 0
    /** Pending notifications: (characteristic, bytes). One in flight at a time. */
    private val outbox = ArrayDeque<Pair<BluetoothGattCharacteristic, ByteArray>>()
    private var sending = false

    private val leaseExpired = Runnable {
        BridgeLog.w("Health BT: iPhone never confirmed batch $inFlightId, keeping the data")
        releaseLease()
    }

    /** Publish the service on the watch's GATT server. */
    fun addTo(server: BluetoothGattServer) {
        this.server = server
        val svc = BluetoothGattService(SERVICE, BluetoothGattService.SERVICE_TYPE_PRIMARY)
        svc.addCharacteristic(
            BluetoothGattCharacteristic(
                KEY, BluetoothGattCharacteristic.PROPERTY_READ, BluetoothGattCharacteristic.PERMISSION_READ_ENCRYPTED,
            ),
        )
        svc.addCharacteristic(
            BluetoothGattCharacteristic(
                CONTROL, BluetoothGattCharacteristic.PROPERTY_WRITE, BluetoothGattCharacteristic.PERMISSION_WRITE_ENCRYPTED,
            ),
        )
        dataChar = BluetoothGattCharacteristic(
            DATA, BluetoothGattCharacteristic.PROPERTY_NOTIFY, BluetoothGattCharacteristic.PERMISSION_READ_ENCRYPTED,
        ).apply {
            addDescriptor(
                BluetoothGattDescriptor(
                    CCCD,
                    BluetoothGattDescriptor.PERMISSION_READ_ENCRYPTED or BluetoothGattDescriptor.PERMISSION_WRITE_ENCRYPTED,
                ),
            )
        }
        svc.addCharacteristic(dataChar)
        eventsChar = BluetoothGattCharacteristic(
            EVENTS, BluetoothGattCharacteristic.PROPERTY_NOTIFY, BluetoothGattCharacteristic.PERMISSION_READ_ENCRYPTED,
        ).apply {
            addDescriptor(
                BluetoothGattDescriptor(
                    CCCD,
                    BluetoothGattDescriptor.PERMISSION_READ_ENCRYPTED or BluetoothGattDescriptor.PERMISSION_WRITE_ENCRYPTED,
                ),
            )
        }
        svc.addCharacteristic(eventsChar)
        svc.addCharacteristic(
            BluetoothGattCharacteristic(
                PUSH, BluetoothGattCharacteristic.PROPERTY_WRITE, BluetoothGattCharacteristic.PERMISSION_WRITE_ENCRYPTED,
            ),
        )
        active = this
        main.postDelayed(dataHint, DATA_HINT_MS)
        if (!server.addService(svc)) BridgeLog.w("Health BT: could not add service")
    }

    /** Server shut down: forget everything. */
    fun detach() {
        reset()
        server = null
        if (active === this) active = null
        main.removeCallbacks(dataHint)
    }

    /** iPhone link dropped: clear per-connection state, keep the service published. */
    fun reset() {
        subscriber = null
        eventSubscriber = null
        pushParts.reset()
        outbox.clear()
        sending = false
        mtu.clear()
        releaseLease()
    }

    fun onDisconnected(device: BluetoothDevice) {
        mtu.remove(device.address)
        if (device == eventSubscriber) eventSubscriber = null
        if (device == subscriber) {
            subscriber = null
            outbox.clear()
            sending = false
            releaseLease()
        }
    }

    fun onMtuChanged(device: BluetoothDevice, value: Int) {
        mtu[device.address] = value
    }

    /** Returns true if the request was for our service (and we answered it). */
    fun onRead(device: BluetoothDevice, requestId: Int, offset: Int, uuid: UUID): Boolean {
        if (uuid != KEY) return false
        val key = HealthCrypto.key(ctx)
        val s = server ?: return true
        if (offset > key.size) {
            s.sendResponse(device, requestId, BluetoothGatt.GATT_INVALID_OFFSET, offset, null)
        } else {
            s.sendResponse(device, requestId, BluetoothGatt.GATT_SUCCESS, offset, key.copyOfRange(offset, key.size))
            if (offset == 0) BridgeLog.i("Health BT: iPhone app read the encryption key")
        }
        return true
    }

    fun onWrite(device: BluetoothDevice, requestId: Int, uuid: UUID, value: ByteArray, needsResponse: Boolean): Boolean {
        if (uuid != CONTROL && uuid != PUSH) return false
        val ok = if (uuid == PUSH) handlePush(value) else handleControl(device, value)
        if (needsResponse) {
            server?.sendResponse(
                device, requestId, if (ok) BluetoothGatt.GATT_SUCCESS else BluetoothGatt.GATT_REQUEST_NOT_SUPPORTED, 0, null,
            )
        }
        return true
    }

    fun onDescriptorWrite(
        device: BluetoothDevice, requestId: Int, d: BluetoothGattDescriptor, value: ByteArray, needsResponse: Boolean,
    ): Boolean {
        if ((d.characteristic.uuid != DATA && d.characteristic.uuid != EVENTS) || d.uuid != CCCD) return false
        val on = value.isNotEmpty() && (value[0].toInt() and 0x01) != 0
        if (d.characteristic.uuid == EVENTS) {
            eventSubscriber = if (on) device else if (device == eventSubscriber) null else eventSubscriber
            BridgeLog.i("Phone app: events ${if (on) "on" else "off"}")
            if (needsResponse) server?.sendResponse(device, requestId, BluetoothGatt.GATT_SUCCESS, 0, null)
            if (on) {
                PlaylistStore.onPhoneAppLinked()
                sendEvent("""{"op":"profile"}""") // ask for height/weight/age/sex (for body composition)
            }
            return true
        }
        subscriber = if (on) device else if (device == subscriber) null else subscriber
        BridgeLog.i("Health BT: iPhone app ${if (on) "subscribed" else "unsubscribed"}")
        if (needsResponse) server?.sendResponse(device, requestId, BluetoothGatt.GATT_SUCCESS, 0, null)
        return true
    }

    fun onDescriptorRead(device: BluetoothDevice, requestId: Int, d: BluetoothGattDescriptor): Boolean {
        if ((d.characteristic.uuid != DATA && d.characteristic.uuid != EVENTS) || d.uuid != CCCD) return false
        val who = if (d.characteristic.uuid == EVENTS) eventSubscriber else subscriber
        val v = if (device == who) byteArrayOf(1, 0) else byteArrayOf(0, 0)
        server?.sendResponse(device, requestId, BluetoothGatt.GATT_SUCCESS, 0, v)
        return true
    }

    fun onNotificationSent() {
        sending = false
        pump()
    }

    private fun handleControl(device: BluetoothDevice, v: ByteArray): Boolean {
        if (v.isEmpty()) return false
        return when (v[0]) {
            OP_PULL -> { startBatch(device); true }
            OP_ACK -> {
                if (v.size < 3) return false
                val id = (v[1].toInt() and 0xFF) or ((v[2].toInt() and 0xFF) shl 8)
                if (id == inFlightId) {
                    HealthBuffer.drop(ctx, inFlightCount)
                    BridgeLog.i("Health BT: iPhone saved $inFlightCount samples")
                    HealthGlance.synced("BLUETOOTH")
                    releaseLease()
                }
                true
            }
            else -> false
        }
    }

    private fun startBatch(device: BluetoothDevice) {
        if (device != subscriber) {
            BridgeLog.w("Health BT: pull before subscribing to DATA")
            return
        }
        if (inFlightId >= 0) return // already sending one; the app waits for it
        if (!HealthBuffer.drainLock.tryAcquire()) {
            // The Wi‑Fi uploader holds the queue right now: say "nothing" and let the app retry.
            queueFrames(Companion.frames(0, ByteArray(0), maxFrame(device)))
            return
        }
        val batch = HealthBuffer.peek(ctx, BATCH)
        if (batch.isEmpty()) {
            HealthBuffer.drainLock.release()
            queueFrames(Companion.frames(0, ByteArray(0), maxFrame(device)))
            return
        }
        val id = nextBatchId
        nextBatchId = if (nextBatchId >= 0xFFFF) 1 else nextBatchId + 1
        inFlightId = id
        inFlightCount = batch.size
        main.postDelayed(leaseExpired, LEASE_MS)
        val sealed = HealthCrypto.seal(HealthCrypto.key(ctx), batch.joinToString("\n")).toByteArray()
        queueFrames(Companion.frames(id, sealed, maxFrame(device)))
        BridgeLog.i("Health BT: sending ${batch.size} samples as batch $id")
    }

    /** Biggest notification that fits: negotiated MTU minus 3 bytes of ATT header. */
    private fun maxFrame(device: BluetoothDevice) = (mtu[device.address] ?: 23) - 3

    private fun queueFrames(frames: List<ByteArray>) {
        outbox.addAll(frames.map { dataChar to it })
        pump()
    }

    /** True if the iPhone app is listening for events right now. */
    val phoneAppLinked: Boolean get() = eventSubscriber != null

    /** Send a small JSON message to the iPhone app. False if it isn't connected. */
    fun sendEvent(json: String): Boolean {
        if (eventSubscriber == null || server == null) return false
        outbox.add(eventsChar to json.toByteArray())
        pump()
        return true
    }

    /** Collect PUSH frames; on the last one, hand the JSON to whoever handles it. */
    private fun handlePush(v: ByteArray): Boolean {
        if (v.size < 3) return false
        val seq = (v[0].toInt() and 0xFF) or ((v[1].toInt() and 0xFF) shl 8)
        if (seq == 0) pushParts.reset()
        pushParts.write(v, 3, v.size - 3)
        if (v[2].toInt() and 0x01 != 0) {
            val json = pushParts.toString(Charsets.UTF_8.name())
            pushParts.reset()
            runCatching {
                val o = org.json.JSONObject(json)
                if (o.optString("op") == "profile") Measure.onProfile(ctx, o) else PlaylistStore.onPush(o)
            }
                .onFailure { BridgeLog.w("Phone app: bad message (${it.message})") }
        }
        return true
    }

    /** Every few minutes, if data is waiting and the app listens, nudge it to pull. */
    private val dataHint = object : Runnable {
        override fun run() {
            if (eventSubscriber != null && inFlightId < 0 && HealthBuffer.count(ctx) > 0) sendEvent("{\"op\":\"data\"}")
            main.postDelayed(this, DATA_HINT_MS)
        }
    }

    private fun pump() {
        if (sending) return
        val s = server ?: return
        val (ch, frame) = outbox.firstOrNull() ?: return
        val dev = (if (ch === eventsChar) eventSubscriber else subscriber) ?: run { outbox.removeFirst(); pump(); return }
        outbox.removeFirst()
        val rc = s.notifyCharacteristicChanged(dev, ch, false, frame)
        if (rc == BluetoothGatt.GATT_SUCCESS) {
            sending = true // wait for onNotificationSent before the next frame
        } else {
            BridgeLog.w("Health BT: notify failed ($rc), dropping this transfer")
            outbox.clear()
            releaseLease()
        }
    }

    private fun releaseLease() {
        main.removeCallbacks(leaseExpired)
        if (inFlightId >= 0) {
            inFlightId = -1
            inFlightCount = 0
            HealthBuffer.drainLock.release()
        }
    }
}
