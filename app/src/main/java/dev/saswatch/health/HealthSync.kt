package dev.saswatch.health

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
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

    /** Permissions health collection needs. BODY_SENSORS_BACKGROUND is asked separately (Android rule). */
    val PERMISSIONS = arrayOf(
        Manifest.permission.BODY_SENSORS,
        Manifest.permission.ACTIVITY_RECOGNITION,
    )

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
