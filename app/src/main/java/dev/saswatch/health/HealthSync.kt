package dev.saswatch.health

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.content.ContextCompat
import androidx.health.services.client.HealthServices
import androidx.health.services.client.data.DataType
import androidx.health.services.client.data.PassiveListenerConfig
import dev.saswatch.BridgeLog
import kotlinx.coroutines.guava.await

/**
 * Phase 4: turns background health collection on or off.
 *
 * We register [PassiveDataService] with Health Services once; from then on Wear OS
 * delivers data to it even when our app isn't running, and the registration
 * survives app restarts (but not reboots or reinstalls: we re-register at start).
 */
object HealthSync {

    /**
     * Android 16+ (API 36, the watch runs 37) split BODY_SENSORS into finer
     * "health.*" permissions. Health Services checks the new names there, so we
     * must ask for those; older watches still use BODY_SENSORS. Strings, because
     * we compile against API 35 where the constants don't exist yet.
     */
    private val NEW_HEALTH_PERMS = Build.VERSION.SDK_INT >= 36

    /** Permissions health collection needs. The background one is asked separately (Android rule). */
    val PERMISSIONS: Array<String> = if (NEW_HEALTH_PERMS) {
        arrayOf("android.permission.health.READ_HEART_RATE", Manifest.permission.ACTIVITY_RECOGNITION)
    } else {
        arrayOf(Manifest.permission.BODY_SENSORS, Manifest.permission.ACTIVITY_RECOGNITION)
    }

    /** "Also while the app is closed." Must be asked after [PERMISSIONS] are granted. */
    val BACKGROUND_PERMISSION: String = if (NEW_HEALTH_PERMS) {
        "android.permission.health.READ_HEALTH_DATA_IN_BACKGROUND"
    } else {
        Manifest.permission.BODY_SENSORS_BACKGROUND
    }

    fun hasPermissions(ctx: Context) = PERMISSIONS.all {
        ContextCompat.checkSelfPermission(ctx, it) == PackageManager.PERMISSION_GRANTED
    }

    suspend fun enable(ctx: Context) {
        if (!hasPermissions(ctx)) {
            BridgeLog.w("Health: sensor/activity permission not granted")
            return
        }
        val client = HealthServices.getClient(ctx).passiveMonitoringClient
        val caps = client.getCapabilitiesAsync().await()
        val wanted = setOf(DataType.HEART_RATE_BPM, DataType.STEPS_DAILY, DataType.CALORIES_DAILY)
        val supported = wanted.filter { it in caps.supportedDataTypesPassiveMonitoring }.toSet()
        BridgeLog.i("Health: watch supports ${supported.map { it.name }}")
        val config = PassiveListenerConfig.builder()
            .setDataTypes(supported)
            .setShouldUserActivityInfoBeRequested(true)
            .build()
        client.setPassiveListenerServiceAsync(PassiveDataService::class.java, config).await()
        HealthUploader.schedule(ctx)
        BridgeLog.i("Health: collection on")
    }

    suspend fun disable(ctx: Context) {
        HealthServices.getClient(ctx).passiveMonitoringClient.clearPassiveListenerServiceAsync().await()
        BridgeLog.i("Health: collection off")
    }
}
