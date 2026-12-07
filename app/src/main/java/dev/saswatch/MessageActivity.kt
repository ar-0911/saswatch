package dev.saswatch

import android.content.Context
import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextAlign
import androidx.wear.compose.foundation.lazy.ScalingLazyColumn
import androidx.wear.compose.material.Chip
import androidx.wear.compose.material.ChipDefaults
import androidx.wear.compose.material.MaterialTheme
import androidx.wear.compose.material.Text
import dev.saswatch.ble.Ancs

/**
 * Full-screen reader for one iPhone notification: tap a notification on the watch
 * and the whole message (or email preview) opens here, scrollable with the bezel.
 */
class MessageActivity : ComponentActivity() {

    companion object {
        private const val X_UID = "uid"
        private const val X_APP = "app"
        private const val X_COLOR = "color"
        private const val X_TITLE = "title"
        private const val X_SUBTITLE = "subtitle"
        private const val X_BODY = "body"
        private const val X_CAN_CLEAR = "canClear"

        fun intent(ctx: Context, n: Ancs.Notification, style: Allowlist.Style, canClear: Boolean) =
            Intent(ctx, MessageActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                .putExtra(X_UID, n.uid)
                .putExtra(X_APP, style.label)
                .putExtra(X_COLOR, style.color)
                .putExtra(X_TITLE, n.title)
                .putExtra(X_SUBTITLE, n.subtitle)
                .putExtra(X_BODY, n.message)
                .putExtra(X_CAN_CLEAR, canClear)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val uid = intent.getLongExtra(X_UID, -1)
        val app = intent.getStringExtra(X_APP).orEmpty()
        val color = Color(intent.getIntExtra(X_COLOR, 0xFF607D8B.toInt()))
        val title = intent.getStringExtra(X_TITLE).orEmpty()
        val subtitle = intent.getStringExtra(X_SUBTITLE).orEmpty()
        val body = intent.getStringExtra(X_BODY).orEmpty()
        val canClear = intent.getBooleanExtra(X_CAN_CLEAR, false)

        setContent {
            MaterialTheme {
                ScalingLazyColumn(modifier = Modifier.fillMaxWidth()) {
                    item { Text(app, color = color, style = MaterialTheme.typography.caption1) }
                    item { Text(title, style = MaterialTheme.typography.title3, textAlign = TextAlign.Center) }
                    if (subtitle.isNotBlank()) {
                        item { Text(subtitle, style = MaterialTheme.typography.body2, textAlign = TextAlign.Center) }
                    }
                    item { Text(body, style = MaterialTheme.typography.body1, modifier = Modifier.fillMaxWidth()) }
                    if (canClear) {
                        item {
                            Chip(
                                onClick = {
                                    startService(
                                        Intent(this@MessageActivity, BleBridgeService::class.java)
                                            .setAction(BleBridgeService.ACTION_ANCS)
                                            .putExtra(BleBridgeService.EXTRA_UID, uid)
                                            .putExtra(BleBridgeService.EXTRA_ACTION_ID, Ancs.ACTION_NEGATIVE),
                                    )
                                    finish()
                                },
                                label = { Text("Clear on iPhone") },
                                colors = ChipDefaults.secondaryChipColors(),
                                modifier = Modifier.fillMaxWidth(),
                            )
                        }
                    }
                }
            }
        }
    }
}
