package dev.saswatch.health

import android.content.Context
import android.os.Handler
import android.os.Looper
import dev.saswatch.BridgeLog
import com.samsung.android.service.health.tracking.ConnectionListener
import com.samsung.android.service.health.tracking.HealthTracker
import com.samsung.android.service.health.tracking.HealthTrackerException
import com.samsung.android.service.health.tracking.HealthTrackingService
import com.samsung.android.service.health.tracking.data.DataPoint
import com.samsung.android.service.health.tracking.data.HealthTrackerType
import com.samsung.android.service.health.tracking.data.ValueKey
import org.json.JSONArray
import org.json.JSONObject
import kotlin.math.sqrt

/**
 * Phase 4c (experimental): Samsung's own sensor kit, for what Health Services
 * doesn't give us on this watch: beat-to-beat intervals (HRV), skin conductance
 * (EDA, a stress signal) and skin temperature. Needs "Developer mode" on in
 * Settings > Apps > Health Sensor Service, or connecting fails.
 *
 * The SDK pushes data many times a minute. Storing every beat would fill the
 * buffer in hours, so we roll it up into one record per minute per sensor
 * (like downsampling metrics before shipping them).
 *
 * Main thread only. [UNVERIFIED] which trackers keep running while the screen is off.
 */
class SamsungSensors(private val ctx: Context) {

    private val main = Handler(Looper.getMainLooper())
    private var service: HealthTrackingService? = null
    private val trackers = mutableListOf<HealthTracker>()

    // One-minute rollups.
    private var minuteStart = 0L
    private val ibis = ArrayList<Int>()
    private val hrs = ArrayList<Int>()
    private val eda = ArrayList<Float>()
    private val skin = ArrayList<Float>()
    private val flushTimer = object : Runnable {
        override fun run() { flush(); main.postDelayed(this, 60_000) }
    }

    fun start() {
        if (service != null) return
        val s = HealthTrackingService(object : ConnectionListener {
            override fun onConnectionSuccess() {
                main.post { onConnected() }
            }
            override fun onConnectionEnded() {
                main.post { BridgeLog.i("Samsung sensors: connection ended") }
            }
            override fun onConnectionFailed(e: HealthTrackerException) {
                main.post {
                    BridgeLog.w("Samsung sensors: connect failed (code ${e.errorCode}): ${e.message}. Is Developer mode on?")
                    service = null
                }
            }
        }, ctx)
        service = s
        BridgeLog.i("Samsung sensors: connecting")
        s.connectService()
    }

    fun stop() {
        main.removeCallbacks(flushTimer)
        main.removeCallbacks(retry)
        trackers.forEach { runCatching { it.unsetEventListener() } }
        trackers.clear()
        flush()
        runCatching { service?.disconnectService() }
        service = null
    }

    private fun onConnected() {
        val s = service ?: return
        val cap = s.trackingCapability
        val supported = cap.supportHealthTrackerTypes
        BridgeLog.i("Samsung sensors: connected, SDK platform ${cap.version}")
        android.util.Log.i("saswatch", "CAPS samsung: ${supported.map { it.name }.sorted()}")

        startIf(supported, HealthTrackerType.HEART_RATE_CONTINUOUS, "HR+IBI") { points ->
            for (p in points) {
                val hr = p.getValue(ValueKey.HeartRateSet.HEART_RATE) ?: 0
                val hrStatus = p.getValue(ValueKey.HeartRateSet.HEART_RATE_STATUS) ?: -1
                if (hr > 0 && hrStatus == 1) hrs += hr
                val list = p.getValue(ValueKey.HeartRateSet.IBI_LIST).orEmpty()
                val st = p.getValue(ValueKey.HeartRateSet.IBI_STATUS_LIST).orEmpty()
                list.forEachIndexed { i, ibi ->
                    // Status 0 = good beat [UNVERIFIED meaning]; also drop impossible gaps (<30 or >200 bpm).
                    // A dropped beat is kept as 0, a "gap marker", so HRV never compares beats
                    // that weren't really next to each other.
                    ibis += if (st.getOrNull(i) == 0 && ibi in 300..2000) ibi else 0
                }
            }
        }
        startIf(supported, HealthTrackerType.EDA_CONTINUOUS, "EDA") { points ->
            for (p in points) {
                val v = p.getValue(ValueKey.EdaSet.SKIN_CONDUCTANCE) ?: continue
                if ((p.getValue(ValueKey.EdaSet.STATUS) ?: -1) == 0 && v > 0f) eda += v
            }
        }
        startIf(supported, HealthTrackerType.SKIN_TEMPERATURE_CONTINUOUS, "skin temp") { points ->
            for (p in points) {
                val v = p.getValue(ValueKey.SkinTemperatureSet.OBJECT_TEMPERATURE) ?: continue
                if ((p.getValue(ValueKey.SkinTemperatureSet.STATUS) ?: -1) == 0) skin += v
            }
        }
        minuteStart = System.currentTimeMillis()
        main.postDelayed(flushTimer, 60_000)
    }

    private fun startIf(
        supported: List<HealthTrackerType>, type: HealthTrackerType, label: String, onData: (List<DataPoint>) -> Unit,
    ) {
        if (type !in supported) {
            BridgeLog.i("Samsung sensors: $label not supported here")
            return
        }
        val t = runCatching { service!!.getHealthTracker(type) }.getOrElse {
            BridgeLog.w("Samsung sensors: $label tracker failed: ${it.message}")
            return
        }
        var first = true
        t.setEventListener(object : HealthTracker.TrackerEventListener {
            override fun onDataReceived(list: List<DataPoint>) {
                main.post {
                    if (first) { BridgeLog.i("Samsung sensors: first $label data"); first = false }
                    onData(list)
                }
            }
            override fun onFlushCompleted() {}
            override fun onError(e: HealthTracker.TrackerError) {
                main.post {
                    BridgeLog.w("Samsung sensors: $label error $e")
                    // Usually a missing permission. Try again later, in case it gets granted.
                    if (e == HealthTracker.TrackerError.PERMISSION_ERROR) scheduleRetry()
                }
            }
        })
        trackers += t
        BridgeLog.i("Samsung sensors: $label on")
    }

    private val retry = Runnable {
        BridgeLog.i("Samsung sensors: retrying")
        stop()
        start()
    }

    private fun scheduleRetry() {
        main.removeCallbacks(retry)
        main.postDelayed(retry, 5 * 60_000L)
    }

    /** Write this minute's rollups to the buffer and start a new minute. */
    private fun flush() {
        if (minuteStart == 0L) return
        val now = System.currentTimeMillis()
        val out = ArrayList<JSONObject>()
        if (ibis.isNotEmpty() || hrs.isNotEmpty()) {
            out += JSONObject().put("t", "ibi_min").put("ts", minuteStart).put("end", now)
                .put("hr", if (hrs.isEmpty()) JSONObject.NULL else hrs.average().toInt())
                .put("rmssd", rmssd(ibis) ?: JSONObject.NULL)
                .put("n", ibis.count { it > 0 })
                .put("ibi", JSONArray(compact(ibis))) // negative = that many dropped beats
        }
        if (eda.isNotEmpty()) {
            out += JSONObject().put("t", "eda_min").put("ts", minuteStart).put("end", now)
                .put("mean", eda.average()).put("min", eda.min().toDouble()).put("max", eda.max().toDouble())
        }
        if (skin.isNotEmpty()) {
            out += JSONObject().put("t", "skin_temp").put("ts", minuteStart).put("end", now).put("v", skin.average())
        }
        if (hrs.isNotEmpty()) HealthGlance.heartRate(hrs.average().toInt(), now)
        rmssd(ibis)?.let { HealthGlance.hrv(it) }
        if (skin.isNotEmpty()) HealthGlance.skin(skin.average())
        ibis.clear(); hrs.clear(); eda.clear(); skin.clear()
        minuteStart = now
        if (out.isNotEmpty()) {
            HealthBuffer.append(ctx, out)
            val r = out.firstOrNull { it.getString("t") == "ibi_min" }
            BridgeLog.i("Samsung sensors: minute saved (${out.size} records${r?.let { ", HRV ${it.opt("rmssd")} ms" } ?: ""})")
        }
    }

    companion object {
        /** Shrink runs of dropped beats: [800, 0, 0, 0, 790] -> [800, -3, 790]. */
        fun compact(ibi: List<Int>): List<Int> {
            val out = ArrayList<Int>()
            for (v in ibi) {
                if (v > 0) out += v
                else if (out.isNotEmpty() && out.last() < 0) out[out.lastIndex] = out.last() - 1
                else out += -1
            }
            return out
        }

        /**
         * RMSSD: the standard short-term HRV number (ms), from successive beat-to-beat
         * differences. Cleaned like most wearables do:
         *  - 0 in [ibi] marks a dropped beat; pairs across it are skipped.
         *  - A beat more than 20% off the previous one is an extra/missed beat
         *    (the "1479, 761, 1457" pattern) and breaks the chain too.
         *  - Fewer than 30 clean pairs: not enough to say anything, return null.
         */
        fun rmssd(ibi: List<Int>): Double? {
            var sum = 0.0
            var pairs = 0
            var prev = 0
            for (cur in ibi) {
                if (cur <= 0) { prev = 0; continue }
                if (prev > 0) {
                    val d = (cur - prev).toDouble()
                    if (kotlin.math.abs(d) <= 0.2 * prev) {
                        sum += d * d
                        pairs++
                    } else {
                        prev = 0 // ectopic: don't use this beat as the next reference
                        continue
                    }
                }
                prev = cur
            }
            if (pairs < 30) return null
            return Math.round(sqrt(sum / pairs) * 10) / 10.0
        }
    }
}
