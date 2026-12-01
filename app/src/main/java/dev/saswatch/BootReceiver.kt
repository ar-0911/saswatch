package dev.saswatch

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

/**
 * Phase 3: start the bridge when the watch boots, like `systemctl enable`.
 * Only if you left it running (tapped Start, not Stop) before the reboot.
 */
class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Intent.ACTION_BOOT_COMPLETED) return
        if (!BleBridgeService.isEnabled(context)) return
        BridgeLog.i("Boot: starting bridge")
        try {
            BleBridgeService.start(context)
        } catch (e: Exception) {
            // [UNVERIFIED] Newer Android versions limit which services may start at boot.
            BridgeLog.w("Couldn't start bridge at boot", e)
        }
    }
}
