package dev.saswatch.health

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.IBinder
import android.os.SystemClock
import androidx.core.app.NotificationCompat
import androidx.health.services.client.ExerciseUpdateCallback
import androidx.health.services.client.HealthServices
import androidx.health.services.client.data.Availability
import androidx.health.services.client.data.DataType
import androidx.health.services.client.data.ExerciseConfig
import androidx.health.services.client.data.ExerciseLapSummary
import androidx.health.services.client.data.ExerciseType
import androidx.health.services.client.data.ExerciseUpdate
import androidx.health.services.client.data.LocationAvailability
import dev.saswatch.BridgeLog
import dev.saswatch.MainActivity
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.guava.await
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject
import java.time.Instant

/**
 * Workout mode: records a run/walk/ride/hike with GPS route, distance, pace and heart
 * rate using Health Services' exercise API (the same engine Samsung Health uses).
 * When you stop, the whole workout becomes one "workout" record in [HealthBuffer]
 * and travels to the iPhone like everything else (route included).
 *
 * Runs as a foreground service so it keeps recording with the screen off, like a
 * job that holds a lease on the GPS until it's done.
 */
class WorkoutService : Service() {

    data class Live(
        val active: Boolean = false,
        val type: String = "RUNNING",
        val startMs: Long = 0L,
        val hr: Int? = null,
        val distanceM: Double = 0.0,
        val kcal: Double = 0.0,
        val gps: Boolean = false,
        val error: String? = null,
    ) {
        /** Average pace so far, seconds per km. */
        fun paceSecPerKm(now: Long): Int? =
            if (distanceM < 50) null else (((now - startMs) / 1000.0) / (distanceM / 1000)).toInt()
    }

    companion object {
        private const val ACTION_START = "start"
        private const val ACTION_STOP = "stop"
        private const val EXTRA_TYPE = "type"
        private const val CHANNEL = "workout"
        private const val NOTIF_ID = 7

        val TYPES = listOf("RUNNING" to "Run", "WALKING" to "Walk", "BIKING" to "Ride", "HIKING" to "Hike")

        private val _live = MutableStateFlow(Live())
        val live: StateFlow<Live> = _live.asStateFlow()

        fun start(ctx: Context, type: String) {
            ctx.startForegroundService(Intent(ctx, WorkoutService::class.java).setAction(ACTION_START).putExtra(EXTRA_TYPE, type))
        }

        fun stop(ctx: Context) {
            ctx.startService(Intent(ctx, WorkoutService::class.java).setAction(ACTION_STOP))
        }
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private var hrSeries = JSONArray()
    private var route = JSONArray()
    private val hrValues = ArrayList<Double>()
    private var elevGain = 0.0
    private var lastHrSample = 0L
    private var ending = false

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_START -> if (!_live.value.active) begin(intent.getStringExtra(EXTRA_TYPE) ?: "RUNNING")
            ACTION_STOP -> finish()
        }
        return START_NOT_STICKY
    }

    private fun begin(type: String) {
        foreground()
        hrSeries = JSONArray(); route = JSONArray(); hrValues.clear(); elevGain = 0.0; ending = false
        _live.value = Live(active = true, type = type, startMs = System.currentTimeMillis())
        scope.launch {
            runCatching {
                val client = HealthServices.getClient(this@WorkoutService).exerciseClient
                val exType = when (type) {
                    "WALKING" -> ExerciseType.WALKING
                    "BIKING" -> ExerciseType.BIKING
                    "HIKING" -> ExerciseType.HIKING
                    else -> ExerciseType.RUNNING
                }
                val caps = client.getCapabilitiesAsync().await().getExerciseTypeCapabilities(exType)
                val wanted = setOf(
                    DataType.HEART_RATE_BPM, DataType.DISTANCE_TOTAL, DataType.CALORIES_TOTAL,
                    DataType.LOCATION, DataType.ELEVATION_GAIN_TOTAL,
                )
                val types = wanted.filter { it in caps.supportedDataTypes }.toSet()
                client.setUpdateCallback(callback)
                client.startExerciseAsync(
                    ExerciseConfig.builder(exType)
                        .setDataTypes(types)
                        .setIsAutoPauseAndResumeEnabled(false)
                        .setIsGpsEnabled(DataType.LOCATION in types)
                        .build(),
                ).await()
                BridgeLog.i("Workout: ${type.lowercase()} started (${types.map { it.name }})")
            }.onFailure {
                BridgeLog.w("Workout: couldn't start (${it.message})", it)
                _live.update { s -> s.copy(active = false, error = it.message ?: "Couldn't start") }
                stopSelf()
            }
        }
    }

    private fun finish() {
        if (!_live.value.active || ending) { stopSelf(); return }
        ending = true
        scope.launch {
            runCatching { HealthServices.getClient(this@WorkoutService).exerciseClient.endExerciseAsync().await() }
                .onFailure { BridgeLog.w("Workout: end failed (${it.message})"); save() }
            // The final ExerciseUpdate (state ENDED) arrives in the callback and saves.
        }
    }

    private val callback = object : ExerciseUpdateCallback {
        override fun onExerciseUpdateReceived(update: ExerciseUpdate) {
            val boot = Instant.ofEpochMilli(System.currentTimeMillis() - SystemClock.elapsedRealtime())
            val m = update.latestMetrics
            m.getData(DataType.HEART_RATE_BPM).forEach { p ->
                val ts = p.getTimeInstant(boot).toEpochMilli()
                hrValues += p.value
                // Keep about one point per 5 s for the chart; the average uses every reading.
                if (ts - lastHrSample >= 5_000) { hrSeries.put(JSONArray().put(ts).put(p.value.toInt())); lastHrSample = ts }
            }
            m.getData(DataType.LOCATION).forEach { p ->
                val l = p.value
                route.put(JSONArray().put(p.getTimeInstant(boot).toEpochMilli()).put(l.latitude).put(l.longitude).put(l.altitude))
            }
            m.getData(DataType.ELEVATION_GAIN_TOTAL)?.let { elevGain = it.total }
            _live.update { s ->
                s.copy(
                    hr = m.getData(DataType.HEART_RATE_BPM).lastOrNull()?.value?.toInt() ?: s.hr,
                    distanceM = m.getData(DataType.DISTANCE_TOTAL)?.total ?: s.distanceM,
                    kcal = m.getData(DataType.CALORIES_TOTAL)?.total ?: s.kcal,
                )
            }
            if (update.exerciseStateInfo.state.isEnded) save()
        }

        override fun onAvailabilityChanged(dataType: DataType<*, *>, availability: Availability) {
            if (availability is LocationAvailability) {
                _live.update { it.copy(gps = availability == LocationAvailability.ACQUIRED_TETHERED || availability == LocationAvailability.ACQUIRED_UNTETHERED) }
            }
        }

        override fun onLapSummaryReceived(lapSummary: ExerciseLapSummary) {}
        override fun onRegistered() {}
        override fun onRegistrationFailed(throwable: Throwable) {
            BridgeLog.w("Workout: updates not available (${throwable.message})")
        }
    }

    private fun save() {
        val s = _live.value
        if (!s.active) return
        val end = System.currentTimeMillis()
        val rec = JSONObject()
            .put("t", "workout").put("start", s.startMs).put("end", end).put("type", s.type)
            .put("dist_m", s.distanceM).put("kcal", s.kcal).put("elev_m", elevGain)
            .put("avg_hr", if (hrValues.isEmpty()) JSONObject.NULL else hrValues.average())
            .put("max_hr", hrValues.maxOrNull() ?: JSONObject.NULL)
            .put("route", route).put("hr_series", hrSeries)
        HealthBuffer.append(this, listOf(rec))
        BridgeLog.i("Workout saved: ${"%.2f".format(s.distanceM / 1000)} km, ${route.length()} GPS points")
        _live.value = Live(type = s.type)
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    private fun foreground() {
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel(CHANNEL, "Workout", NotificationManager.IMPORTANCE_LOW))
        val open = PendingIntent.getActivity(this, 1, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        val n: Notification = NotificationCompat.Builder(this, CHANNEL)
            .setSmallIcon(android.R.drawable.ic_menu_mylocation)
            .setContentTitle("saswatch workout")
            .setContentText("Recording")
            .setOngoing(true)
            .setContentIntent(open)
            .setCategory(NotificationCompat.CATEGORY_WORKOUT)
            .build()
        startForeground(NOTIF_ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_HEALTH or ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION)
    }

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }
}
