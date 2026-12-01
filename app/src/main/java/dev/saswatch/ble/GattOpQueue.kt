package dev.saswatch.ble

import android.os.Handler
import android.os.Looper
import dev.saswatch.BridgeLog

/**
 * Android's Bluetooth stack can only do ONE request at a time per connection
 * (write a value, subscribe, change MTU...). Start a second before the first
 * finishes and it silently fails. So every request goes through this FIFO queue,
 * like a single-worker job queue: `enqueue` adds a job, and the Bluetooth callback
 * for that job calls `done()` so the next one can start.
 *
 * A 5-second timeout stops one lost callback from jamming the queue forever.
 *
 * Must be used from the main thread only (the service hops every callback onto it).
 */
class GattOpQueue {
    private class Op(val name: String, val run: () -> Boolean)

    private val ops = ArrayDeque<Op>()
    private var current: Op? = null
    private val handler = Handler(Looper.getMainLooper())
    private val timeout = Runnable {
        BridgeLog.w("GATT op timed out: ${current?.name}")
        current = null
        next()
    }

    fun enqueue(name: String, run: () -> Boolean) {
        ops.addLast(Op(name, run))
        if (current == null) next()
    }

    /** Call from the Bluetooth callback that completes the current op. */
    fun done() {
        handler.removeCallbacks(timeout)
        current = null
        next()
    }

    fun clear() {
        handler.removeCallbacks(timeout)
        ops.clear()
        current = null
    }

    private fun next() {
        while (current == null) {
            val op = ops.removeFirstOrNull() ?: return
            current = op
            val started = try {
                op.run()
            } catch (e: SecurityException) {
                BridgeLog.w("GATT op ${op.name}: missing permission", e)
                false
            }
            if (started) {
                handler.postDelayed(timeout, 5_000)
            } else {
                BridgeLog.w("GATT op failed to start: ${op.name}")
                current = null
            }
        }
    }
}
