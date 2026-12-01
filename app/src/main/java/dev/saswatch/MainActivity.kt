package dev.saswatch

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.wear.compose.foundation.lazy.ScalingLazyColumn
import androidx.wear.compose.foundation.lazy.items
import androidx.wear.compose.material.Chip
import androidx.wear.compose.material.ChipDefaults
import androidx.wear.compose.material.MaterialTheme
import androidx.wear.compose.material.Text
import androidx.wear.compose.material.ToggleChip
import androidx.wear.compose.material.Switch
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.wear.compose.material.CompactChip
import dev.saswatch.ble.Ams
import dev.saswatch.ble.AmsClient

/** Runtime permissions the bridge needs. Asked for together, once, when you tap Start. */
val BRIDGE_PERMISSIONS = arrayOf(
    Manifest.permission.BLUETOOTH_ADVERTISE,
    Manifest.permission.BLUETOOTH_CONNECT,
    Manifest.permission.POST_NOTIFICATIONS,
)

/**
 * The app's one screen: status line, Start/Stop buttons, and the live log.
 *
 * The real work happens in [BleBridgeService]; this screen only starts/stops it
 * and shows what it's doing (like a tiny dashboard for a daemon).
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
    val status by BridgeLog.status.collectAsState()
    val lines by BridgeLog.lines.collectAsState()
    val media by AmsClient.state.collectAsState()
    val allowed by Allowlist.allowed.collectAsState()
    val seen by Allowlist.seen.collectAsState()

    // The system "Allow?" dialog. When it closes, start if Bluetooth was allowed.
    val askPermissions = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions(),
    ) { result ->
        val btOk = result[Manifest.permission.BLUETOOTH_ADVERTISE] == true &&
            result[Manifest.permission.BLUETOOTH_CONNECT] == true
        if (btOk) BleBridgeService.start(context) else BridgeLog.w("Bluetooth permission denied")
    }

    MaterialTheme {
        ScalingLazyColumn(modifier = Modifier.fillMaxWidth()) {
            item {
                Text(
                    text = "saswatch",
                    style = MaterialTheme.typography.title2,
                    color = MaterialTheme.colors.primary,
                )
            }
            item {
                Text(text = status, textAlign = TextAlign.Center, style = MaterialTheme.typography.body2)
            }
            item {
                Chip(
                    onClick = {
                        val missing = BRIDGE_PERMISSIONS.filter {
                            ContextCompat.checkSelfPermission(context, it) != PackageManager.PERMISSION_GRANTED
                        }
                        if (missing.isEmpty()) BleBridgeService.start(context)
                        else askPermissions.launch(missing.toTypedArray())
                    },
                    label = { Text("Start") },
                    colors = ChipDefaults.primaryChipColors(),
                    modifier = Modifier.fillMaxWidth(),
                )
            }
            item {
                Chip(
                    onClick = { BleBridgeService.stop(context) },
                    label = { Text("Stop") },
                    colors = ChipDefaults.secondaryChipColors(),
                    modifier = Modifier.fillMaxWidth(),
                )
            }
            // ---- Phase 2: media controls (shown once the iPhone's media service is connected)
            if (media.connected) {
                item {
                    Text(
                        text = if (media.title.isBlank()) "Nothing playing" else "${media.title}\n${media.artist}",
                        textAlign = TextAlign.Center,
                        style = MaterialTheme.typography.caption1,
                    )
                }
                item {
                    Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        CompactChip(onClick = { AmsClient.send(Ams.CMD_PREVIOUS) }, label = { Text("⏮") })
                        CompactChip(
                            onClick = { AmsClient.send(Ams.CMD_TOGGLE) },
                            label = { Text(if (media.playing) "⏸" else "▶") },
                        )
                        CompactChip(onClick = { AmsClient.send(Ams.CMD_NEXT) }, label = { Text("⏭") })
                    }
                }
                item {
                    Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        CompactChip(onClick = { AmsClient.send(Ams.CMD_VOLUME_DOWN) }, label = { Text("Vol −") })
                        CompactChip(onClick = { AmsClient.send(Ams.CMD_VOLUME_UP) }, label = { Text("Vol +") })
                    }
                }
            }
            // ---- Phase 1b: which iPhone apps may notify the watch
            item { Text("Notify me from", style = MaterialTheme.typography.caption2, color = Color.Gray) }
            items(seen.sortedBy { Allowlist.label(it) }) { appId ->
                ToggleChip(
                    checked = appId in allowed,
                    onCheckedChange = { Allowlist.setAllowed(appId, it) },
                    label = { Text(Allowlist.label(appId)) },
                    toggleControl = { Switch(checked = appId in allowed) },
                    modifier = Modifier.fillMaxWidth(),
                )
            }
            // Newest log line first.
            items(lines.reversed()) { line ->
                Text(text = line, fontSize = 10.sp, color = Color.LightGray)
            }
        }
    }
}
