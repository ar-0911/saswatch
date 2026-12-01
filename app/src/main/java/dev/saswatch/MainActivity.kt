package dev.saswatch

import android.os.Build
import android.os.Bundle
import android.util.Log
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.wear.compose.material.MaterialTheme
import androidx.wear.compose.material.Text
import androidx.wear.compose.material.TimeText

// A log "tag" is like a syslog program name. Filter on it with:
//   adb logcat -s saswatch
// Every later phase (Bluetooth, notifications) will log under this tag too.
private const val TAG = "saswatch"

/**
 * An Activity is one screen plus its lifecycle (created, shown, hidden, destroyed).
 * Android calls onCreate() when the user opens the app, a bit like a request
 * handler being invoked for a new connection.
 */
class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        // Proves the logging pipeline works end to end (watch -> adb -> your Mac).
        Log.i(TAG, "Hello from saswatch on ${Build.MODEL}, Android API ${Build.VERSION.SDK_INT}")

        // setContent hands the screen over to Compose: we describe WHAT the UI
        // should look like, and Compose works out how to draw it.
        setContent {
            HelloScreen(
                model = Build.MODEL,               // the watch's model code, e.g. "SM-L5xx"
                apiLevel = Build.VERSION.SDK_INT,  // e.g. 37 on the Watch8 Classic (Wear OS 7)
            )
        }
    }
}

/**
 * A @Composable function is a UI building block. Same inputs -> same UI,
 * like a pure function or a Terraform module with variables.
 */
@Composable
fun HelloScreen(model: String, apiLevel: Int) {
    MaterialTheme {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(Color.Black),   // black = pixels off on AMOLED = less battery
            contentAlignment = Alignment.Center,
        ) {
            // The clock along the top curve of the round screen.
            TimeText()

            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center,
                modifier = Modifier.padding(horizontal = 24.dp),
            ) {
                Text(
                    text = "saswatch",
                    style = MaterialTheme.typography.title1,
                    color = MaterialTheme.colors.primary,
                )
                Spacer(Modifier.height(6.dp))
                Text(
                    text = "Phase 0: hello, wrist",
                    style = MaterialTheme.typography.body1,
                    textAlign = TextAlign.Center,
                )
                Spacer(Modifier.height(6.dp))
                Text(
                    text = "$model · API $apiLevel",
                    style = MaterialTheme.typography.caption2,
                    color = Color.Gray,
                    textAlign = TextAlign.Center,
                )
            }
        }
    }
}

// Lets Android Studio render the screen in its design pane without a watch.
@Preview(device = "id:wearos_large_round", showSystemUi = true)
@Composable
fun HelloScreenPreview() {
    HelloScreen(model = "Preview", apiLevel = 36)
}
