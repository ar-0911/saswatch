package dev.saswatch.health

import android.os.SystemClock
import androidx.health.services.client.PassiveListenerService
import androidx.health.services.client.data.DataPointContainer
import androidx.health.services.client.data.DataType
import androidx.health.services.client.data.UserActivityInfo
import dev.saswatch.BridgeLog
import org.json.JSONObject
import java.time.Instant

/**
 * Phase 4: Wear OS Health Services calls this in the background with batches of
 * new measurements (it decides when, to save battery: typically every few minutes,
 * sooner when the screen is on). We just convert them to JSON and append them to
 * [HealthBuffer]. Think of it as a webhook receiver that writes to a local queue.
 *
 * Health Services timestamps samples as "time since the watch booted", so we
 * convert them to wall-clock time with the boot instant.
 */
class PassiveDataService : PassiveListenerService() {

    override fun onNewDataPointsReceived(dataPoints: DataPointContainer) {
        val boot = Instant.ofEpochMilli(System.currentTimeMillis() - SystemClock.elapsedRealtime())
        val out = ArrayList<JSONObject>()

        dataPoints.getData(DataType.HEART_RATE_BPM).forEach { p ->
            out += JSONObject()
                .put("t", "hr")
                .put("ts", p.getTimeInstant(boot).toEpochMilli())
                .put("v", p.value)
        }
        dataPoints.getData(DataType.STEPS_DAILY).forEach { p ->
            out += JSONObject()
                .put("t", "steps_daily")
                .put("start", p.getStartInstant(boot).toEpochMilli())
                .put("end", p.getEndInstant(boot).toEpochMilli())
                .put("v", p.value)
        }
        dataPoints.getData(DataType.CALORIES_DAILY).forEach { p ->
            out += JSONObject()
                .put("t", "kcal_daily")
                .put("start", p.getStartInstant(boot).toEpochMilli())
                .put("end", p.getEndInstant(boot).toEpochMilli())
                .put("v", p.value)
        }
        dataPoints.getData(DataType.HEART_RATE_BPM).maxByOrNull { it.getTimeInstant(boot) }?.let {
            HealthGlance.heartRate(it.value.toInt(), it.getTimeInstant(boot).toEpochMilli())
        }
        dataPoints.getData(DataType.STEPS_DAILY).lastOrNull()?.let { HealthGlance.steps(it.value) }
        HealthBuffer.append(this, out)
        BridgeLog.i("Health: +${out.size} samples (buffer ${HealthBuffer.count(this)})")
    }

    /**
     * "User started/stopped exercising" events. This is how we spot workouts
     * (Samsung Health or Strava on the watch) without access to their data:
     * we record start, end and type, and the iPhone turns the pair into a workout.
     * [UNVERIFIED] that Samsung Health workouts are reported here on One UI Watch.
     */
    override fun onUserActivityInfoReceived(info: UserActivityInfo) {
        val o = JSONObject()
            .put("t", "activity")
            .put("ts", info.stateChangeTime.toEpochMilli())
            .put("state", info.userActivityState.name)
        info.exerciseInfo?.let { o.put("exercise", it.exerciseType.name) }
        HealthBuffer.append(this, listOf(o))
        Measure.asleep = info.userActivityState.name == "USER_ACTIVITY_ASLEEP"
        BridgeLog.i("Health: activity ${info.userActivityState.name} ${info.exerciseInfo?.exerciseType?.name ?: ""}")
    }
}
