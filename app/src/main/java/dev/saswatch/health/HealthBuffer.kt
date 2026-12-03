package dev.saswatch.health

import android.content.Context
import org.json.JSONObject
import java.io.File

/**
 * Phase 4: an append-only queue of health samples on the watch, waiting to be uploaded.
 *
 * One JSON object per line ("JSON Lines"), like a local log file that a shipper
 * (the uploader) tails and truncates once the server acknowledged it.
 * Survives reboots and the app being killed. Capped so a long offline stretch
 * can't fill the watch's storage.
 */
object HealthBuffer {
    private const val FILE = "health-buffer.jsonl"
    private const val MAX_LINES = 50_000 // ~ a week of 1/min heart rate plus extras

    private fun file(ctx: Context) = File(ctx.filesDir, FILE)

    @Synchronized
    fun append(ctx: Context, records: List<JSONObject>) {
        if (records.isEmpty()) return
        val f = file(ctx)
        f.appendText(records.joinToString("\n", postfix = "\n") { it.toString() })
        trimIfNeeded(f)
    }

    /** Oldest [max] records, for one upload batch. */
    @Synchronized
    fun peek(ctx: Context, max: Int): List<String> {
        val f = file(ctx)
        if (!f.exists()) return emptyList()
        return f.useLines { lines -> lines.filter { it.isNotBlank() }.take(max).toList() }
    }

    /** Drop the first [n] records (after the server confirmed them). */
    @Synchronized
    fun drop(ctx: Context, n: Int) {
        val f = file(ctx)
        if (!f.exists()) return
        val rest = f.readLines().filter { it.isNotBlank() }.drop(n)
        f.writeText(if (rest.isEmpty()) "" else rest.joinToString("\n", postfix = "\n"))
    }

    @Synchronized
    fun count(ctx: Context): Int {
        val f = file(ctx)
        if (!f.exists()) return 0
        return f.useLines { lines -> lines.count { it.isNotBlank() } }
    }

    private fun trimIfNeeded(f: File) {
        val lines = f.readLines().filter { it.isNotBlank() }
        if (lines.size > MAX_LINES) {
            f.writeText(lines.takeLast(MAX_LINES).joinToString("\n", postfix = "\n"))
        }
    }
}
