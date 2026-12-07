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
 * A timeout, or a request the stack refuses to start, usually means the link is
 * wedged (every later request fails too). Then the queue drops everything and
 * calls [onStall], so the owner can tear the connection down and start fresh,
 * like a health check failing and the load balancer recycling the backend.
 *
 * Must be used from the main thread only (the service hops every callback onto it).
 */
class GattOpQueue {
    private class Op(val name: String, val run: () -> Boolean)

    private val ops = ArrayDeque<Op>()
    private var current: Op? = null
    private val handler = Handler(Looper.getMainLooper())
    private val timeout = Runnable {
        val name = current?.name ?: "?"
        BridgeLog.w("GATT op timed out: $name")
        stall(name)
    }

    /** Called (on the main thread) when the link looks wedged. */
    var onStall: ((String) -> Unit)? = null

    private fun stall(name: String) {
        handler.removeCallbacks(timeout)
        ops.clear()
        current = null
        // Post, so the owner never re-enters the queue from inside next().
        handler.post { onStall?.invoke(name) }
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
                stall(op.name)
                return
            }
        }
    }
}
