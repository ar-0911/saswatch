package dev.saswatch.ble

import android.annotation.SuppressLint
import android.bluetooth.BluetoothGatt
import android.bluetooth.BluetoothGattCharacteristic
import android.bluetooth.BluetoothGattService
import android.os.Handler
import android.os.Looper
import dev.saswatch.BridgeLog
import java.util.UUID

/**
 * The ANCS client: turns the iPhone's notification feed into [Ancs.Notification]s.
 *
 * Flow (one notification):
 *   1. Notification Source pushes "Added uid=42 cat=Social".
 *   2. We write "get attributes of 42" to the Control Point.
 *   3. Data Source pushes back app id / title / message (maybe in pieces).
 *   4. We hand the finished notification to [Listener.onNotification].
 *
 * Only one attribute request is in flight at a time (simplest correct option,
 * ANCS responses don't say which request they answer except by uid).
 *
 * Main thread only.
 */
@SuppressLint("MissingPermission")
class AncsClient(
    private val queue: GattOpQueue,
    private val listener: Listener,
) {
    interface Listener {
        fun onNotification(n: Ancs.Notification, event: Ancs.Event)
        fun onRemoved(uid: Long)
    }

    private val handler = Handler(Looper.getMainLooper())
    private var gatt: BluetoothGatt? = null
    private var controlPoint: BluetoothGattCharacteristic? = null
    private val assembler = Ancs.ResponseAssembler()
    private val toFetch = ArrayDeque<Ancs.Event>()
    private var inFlight: Ancs.Event? = null
    private var preExistingSeen = 0

    /** If an answer never completes, give up after 4 s and move on. */
    private val fetchTimeout = Runnable {
        BridgeLog.w("ANCS: no full answer for ${inFlight?.uid}, skipping")
        inFlight = null
        assembler.reset()
        pump()
    }

    val isAttached get() = gatt != null

    /** Wire up to a discovered ANCS service. Returns false if it's incomplete. */
    fun attach(gatt: BluetoothGatt, service: BluetoothGattService): Boolean {
        val ns = service.getCharacteristic(Ancs.NOTIFICATION_SOURCE)
        val cp = service.getCharacteristic(Ancs.CONTROL_POINT)
        val ds = service.getCharacteristic(Ancs.DATA_SOURCE)
        if (ns == null || cp == null || ds == null) {
            BridgeLog.w("ANCS service found but characteristics missing (ns=$ns cp=$cp ds=$ds)")
            return false
        }
        this.gatt = gatt
        controlPoint = cp
        preExistingSeen = 0
        // Apple's spec: subscribe to Data Source FIRST, so no answers are missed.
        queue.subscribe(gatt, ds, "ANCS Data Source")
        queue.subscribe(gatt, ns, "ANCS Notification Source")
        BridgeLog.i("ANCS: subscribing")
        return true
    }

    fun detach() {
        handler.removeCallbacks(fetchTimeout)
        gatt = null
        controlPoint = null
        toFetch.clear()
        inFlight = null
        assembler.reset()
    }

    /** Called for every push from the iPhone. Returns true if it was ours. */
    fun onCharacteristicChanged(uuid: UUID, value: ByteArray): Boolean {
        when (uuid) {
            Ancs.NOTIFICATION_SOURCE -> onEvent(value)
            Ancs.DATA_SOURCE -> onData(value)
            else -> return false
        }
        return true
    }

    /** Called when our write to a characteristic was acknowledged (or refused). */
    fun onCharacteristicWrite(uuid: UUID, status: Int) {
        if (uuid != Ancs.CONTROL_POINT) return
        if (status != BluetoothGatt.GATT_SUCCESS) {
            // 0xA0..0xA3 are ANCS errors: unknown command, invalid command, invalid parameter, action failed.
            BridgeLog.w("ANCS control point error 0x${status.toString(16)}")
            if (inFlight != null) {
                handler.removeCallbacks(fetchTimeout)
                inFlight = null
                assembler.reset()
                pump()
            }
        }
    }

    /** Press the iPhone notification's positive (e.g. Accept) or negative (e.g. Decline/Clear) action. */
    fun performAction(uid: Long, actionId: Int) {
        val g = gatt ?: return
        val cp = controlPoint ?: return
        BridgeLog.i("ANCS: action ${if (actionId == Ancs.ACTION_POSITIVE) "positive" else "negative"} on uid=$uid")
        queue.write(g, cp, Ancs.performActionCommand(uid, actionId), "ANCS action")
    }

    private fun onEvent(value: ByteArray) {
        val e = Ancs.parseEvent(value) ?: run {
            BridgeLog.w("ANCS: short event ${value.hex()}")
            return
        }
        when (e.eventId) {
            Ancs.EVENT_REMOVED -> {
                BridgeLog.i("ANCS event: $e")
                toFetch.removeAll { it.uid == e.uid }
                listener.onRemoved(e.uid)
            }
            else -> {
                if (e.isPreExisting) {
                    // On subscribe, iOS replays everything already in Notification Centre.
                    // Fetch only the first few so we don't flood the watch.
                    preExistingSeen++
                    if (preExistingSeen > 3) return
                }
                BridgeLog.i("ANCS event: $e")
                toFetch.removeAll { it.uid == e.uid }
                toFetch.addLast(e)
                pump()
            }
        }
    }

    private fun onData(value: ByteArray) {
        val n = assembler.feed(value) ?: return
        handler.removeCallbacks(fetchTimeout)
        val ev = inFlight
        inFlight = null
        if (ev != null && ev.uid == n.uid) {
            BridgeLog.i("ANCS notification: [${n.appId}] ${n.title} — ${n.message.take(80)}")
            listener.onNotification(n, ev)
        } else {
            BridgeLog.w("ANCS: answer for unexpected uid ${n.uid}")
        }
        pump()
    }

    private fun pump() {
        if (inFlight != null) return
        val g = gatt ?: return
        val cp = controlPoint ?: return
        val e = toFetch.removeFirstOrNull() ?: return
        inFlight = e
        assembler.reset()
        queue.write(g, cp, Ancs.getAttributesCommand(e.uid), "ANCS get uid=${e.uid}")
        handler.postDelayed(fetchTimeout, 4_000)
    }
}
