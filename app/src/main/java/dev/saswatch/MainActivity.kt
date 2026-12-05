package dev.saswatch

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.ContextCompat
import dev.saswatch.health.HealthBuffer
import dev.saswatch.health.HealthSync
import dev.saswatch.ui.WatchActions
import dev.saswatch.ui.WatchApp
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.LaunchedEffect
import kotlinx.coroutines.delay
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import kotlinx.coroutines.launch

/** Runtime permissions the bridge needs. Asked for together, once, when you tap Start. */
val BRIDGE_PERMISSIONS = arrayOf(
    Manifest.permission.BLUETOOTH_ADVERTISE,
    Manifest.permission.BLUETOOTH_CONNECT,
    Manifest.permission.POST_NOTIFICATIONS,
)

/**
 * The app's screens ([WatchApp]: Now playing, Inbox, Health, Settings).
 *
 * The real work happens in [BleBridgeService]; the screens only start/stop it
 * and show what it's doing (like a small dashboard for a daemon). This file keeps
 * the permission dialogs, which Android ties to the activity.
 */
class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        BridgeLog.i("App opened on ${Build.MODEL}, Android API ${Build.VERSION.SDK_INT}")
        Allowlist.init(this)
        setContent { BridgeScreen() }
    }
}

@Composable
fun BridgeScreen() {
    val context = LocalContext.current

    // The system "Allow?" dialog. When it closes, start if Bluetooth was allowed.
    val askPermissions = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions(),
    ) { result ->
        val btOk = result[Manifest.permission.BLUETOOTH_ADVERTISE] == true &&
            result[Manifest.permission.BLUETOOTH_CONNECT] == true
        if (btOk) BleBridgeService.start(context) else BridgeLog.w("Bluetooth permission denied")
    }

    // ---- Phase 4: health permissions. Android makes you ask for "background" body
    // sensors in a second step, after the normal one is granted.
    val scope = rememberCoroutineScope()
    var healthCount by remember { mutableIntStateOf(HealthBuffer.count(context)) }
    var healthOn by remember { mutableStateOf(HealthSync.isOn(context)) }
    // Refresh the "samples waiting" number every 30 s while the screen is open.
    LaunchedEffect(Unit) {
        while (true) {
            healthCount = HealthBuffer.count(context)
            healthOn = HealthSync.isOn(context)
            delay(30_000)
        }
    }
    val askBackgroundSensors = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions(),
    ) { result ->
        if (!result.values.all { it }) BridgeLog.w("Background sensors not fully allowed: some data only while the app is open")
        scope.launch {
            runCatching { HealthSync.enable(context) }.onFailure { BridgeLog.w("Health: ${it.message}", it) }
            BleBridgeService.restartSensors(context)
            healthOn = HealthSync.isOn(context)
            healthCount = HealthBuffer.count(context)
        }
    }
    val askHealth = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions(),
    ) { result ->
        if (HealthSync.PERMISSIONS.all { result[it] == true }) askBackgroundSensors.launch(HealthSync.BACKGROUND_PERMISSIONS)
        else BridgeLog.w("Health permissions denied")
    }

    WatchApp(
        actions = WatchActions(
            startBridge = {
                val missing = BRIDGE_PERMISSIONS.filter {
                    ContextCompat.checkSelfPermission(context, it) != PackageManager.PERMISSION_GRANTED
                }
                if (missing.isEmpty()) BleBridgeService.start(context)
                else askPermissions.launch(missing.toTypedArray())
            },
            stopBridge = { BleBridgeService.stop(context) },
            toggleHealth = {
                healthCount = HealthBuffer.count(context)
                if (healthOn) {
                    scope.launch {
                        runCatching { HealthSync.disable(context) }.onFailure { BridgeLog.w("Health: ${it.message}", it) }
                        healthOn = HealthSync.isOn(context)
                    }
                } else {
                    askHealth.launch(HealthSync.PERMISSIONS + HealthSync.SAMSUNG_PERMISSIONS)
                }
            },
        ),
        healthOn = healthOn,
        healthWaiting = healthCount,
    )
}
