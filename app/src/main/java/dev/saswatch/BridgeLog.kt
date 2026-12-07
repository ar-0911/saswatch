package dev.saswatch

import android.util.Log
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** The log tag. Filter on it with `adb logcat -s saswatch` (or `make logs`). */
const val TAG = "saswatch"

/**
 * One place to log from anywhere in the app.
 *
 * Every line goes to logcat (for your Mac) AND to a small in-memory ring buffer
 * that the watch screen shows. Think of it as a log shipper with two sinks:
 * syslog, plus a "tail -n 40" panel on the device itself.
 *
 * `status` is a one-line summary for the top of the screen ("Advertising…",
 * "Connected to iPhone", ...), like a health-check string.
 */
object BridgeLog {
    private const val MAX_LINES = 40
    private val timeFmt = SimpleDateFormat("HH:mm:ss", Locale.US)

    private val _lines = MutableStateFlow<List<String>>(emptyList())
    val lines: StateFlow<List<String>> = _lines.asStateFlow()

    private val _status = MutableStateFlow("Stopped")
    val status: StateFlow<String> = _status.asStateFlow()

    fun i(msg: String) {
        Log.i(TAG, msg)
        add(msg)
    }

    fun w(msg: String, t: Throwable? = null) {
        Log.w(TAG, msg, t)
        add("⚠ $msg")
    }

    fun status(s: String) {
        _status.value = s
        i("STATUS: $s")
    }

    private fun add(msg: String) {
        val line = "${timeFmt.format(Date())} $msg"
        _lines.update { (it + line).takeLast(MAX_LINES) }
    }
}
