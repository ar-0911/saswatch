package dev.saswatch

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

/**
 * Phase 3: start the bridge when the watch boots or the app is updated, like `systemctl enable`.
 * Only if you left it running (tapped Start, not Stop) before the reboot.
 */
class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        // Boot, or this app was just updated (installDebug kills the running service).
        if (intent.action != Intent.ACTION_BOOT_COMPLETED && intent.action != Intent.ACTION_MY_PACKAGE_REPLACED) return
        if (!BleBridgeService.isEnabled(context)) return
        BridgeLog.i("${intent.action?.substringAfterLast('.')}: starting bridge")
        try {
            BleBridgeService.start(context)
        } catch (e: Exception) {
            // [UNVERIFIED] Newer Android versions limit which services may start at boot.
            BridgeLog.w("Couldn't start bridge at boot", e)
        }
    }
}
