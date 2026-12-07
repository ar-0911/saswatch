package dev.saswatch

import android.content.Context
import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.wear.compose.material.Button
import androidx.wear.compose.material.ButtonDefaults
import androidx.wear.compose.material.Icon
import androidx.wear.compose.material.MaterialTheme
import androidx.wear.compose.material.Text
import dev.saswatch.ble.Ancs
import kotlinx.coroutines.flow.MutableStateFlow

/**
 * The incoming-call state, shared between the Bluetooth service (which knows
 * when a call starts and stops on the iPhone) and the full-screen call screen.
 */
object CallState {
    data class Ringing(val uid: Long, val caller: String, val app: String)

    /** null = no call ringing. */
    val ringing = MutableStateFlow<Ringing?>(null)
}

/**
 * Full-screen incoming call, like the native phone app's ringing screen.
 *
 * Android opens it through the notification's "full-screen intent", which is
 * allowed to turn the screen on and show over the watch face. It closes itself
 * when the call stops ringing on the iPhone (answered, declined or missed).
 */
class CallActivity : ComponentActivity() {

    companion object {
        fun intent(ctx: Context) = Intent(ctx, CallActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // Show over the watch face and wake the screen.
        setShowWhenLocked(true)
        setTurnScreenOn(true)
        setContent {
            val call by CallState.ringing.collectAsState()
            // Call ended on the iPhone: close this screen.
            LaunchedEffect(call) { if (call == null) finish() }
            call?.let { c ->
                CallScreen(
                    caller = c.caller,
                    app = c.app,
                    onAnswer = { act(c.uid, Ancs.ACTION_POSITIVE) },
                    onDecline = { act(c.uid, Ancs.ACTION_NEGATIVE) },
                )
            }
        }
    }

    private fun act(uid: Long, actionId: Int) {
        startService(
            Intent(this, BleBridgeService::class.java)
                .setAction(BleBridgeService.ACTION_ANCS)
                .putExtra(BleBridgeService.EXTRA_UID, uid)
                .putExtra(BleBridgeService.EXTRA_ACTION_ID, actionId),
        )
        finish()
    }
}

@Composable
private fun CallScreen(caller: String, app: String, onAnswer: () -> Unit, onDecline: () -> Unit) {
    MaterialTheme {
        Box(
            modifier = Modifier.fillMaxSize().background(Color.Black).padding(16.dp),
            contentAlignment = Alignment.Center,
        ) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Text(app, style = MaterialTheme.typography.caption2, color = Color.Gray)
                Spacer(Modifier.height(4.dp))
                Text(
                    caller,
                    style = MaterialTheme.typography.title2,
                    textAlign = TextAlign.Center,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                Spacer(Modifier.height(16.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(24.dp)) {
                    Button(
                        onClick = onDecline,
                        colors = ButtonDefaults.buttonColors(backgroundColor = Color(0xFFE53935)),
                        modifier = Modifier.size(ButtonDefaults.LargeButtonSize),
                    ) {
                        Icon(
                            painter = painterResource(R.drawable.ic_app_phone),
                            contentDescription = "Decline",
                            modifier = Modifier.size(28.dp),
                        )
                    }
                    Button(
                        onClick = onAnswer,
                        colors = ButtonDefaults.buttonColors(backgroundColor = Color(0xFF43A047)),
                        modifier = Modifier.size(ButtonDefaults.LargeButtonSize),
                    ) {
                        Icon(
                            painter = painterResource(R.drawable.ic_app_phone),
                            contentDescription = "Answer",
                            modifier = Modifier.size(28.dp),
                        )
                    }
                }
            }
        }
    }
}
