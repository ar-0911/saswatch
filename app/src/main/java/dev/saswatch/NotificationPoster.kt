package dev.saswatch

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import androidx.core.app.NotificationCompat
import dev.saswatch.ble.Ancs

/**
 * Phase 1b: turns an iPhone notification (from ANCS) into a real watch notification.
 *
 * - Only apps on the [Allowlist] are shown.
 * - The watch notification id = the iPhone's notification uid, so when the iPhone
 *   says "uid 42 was removed" we can remove ours too (keeps both sides in sync).
 * - Buttons map to ANCS actions: calls get Answer / Decline; messages get "Clear on
 *   iPhone". Tapping one sends a command back to the iPhone through [BleBridgeService].
 * - Swiping a notification away only clears it on the watch.
 */
class NotificationPoster(private val context: Context) {

    companion object {
        private const val CHANNEL_MESSAGES = "iphone"
        private const val CHANNEL_CALLS = "calls"
    }

    private val nm = context.getSystemService(NotificationManager::class.java)

    init {
        nm.createNotificationChannel(
            NotificationChannel(CHANNEL_MESSAGES, "iPhone notifications", NotificationManager.IMPORTANCE_HIGH),
        )
        nm.createNotificationChannel(
            NotificationChannel(CHANNEL_CALLS, "iPhone calls", NotificationManager.IMPORTANCE_HIGH).apply {
                enableVibration(true)
                vibrationPattern = longArrayOf(0, 600, 400, 600, 400, 600, 400, 600)
            },
        )
    }

    fun post(n: Ancs.Notification, e: Ancs.Event) {
        Allowlist.markSeen(n.appId)
        val isCall = e.categoryId == Ancs.CAT_INCOMING_CALL
        if (!Allowlist.isAllowed(n.appId, isCall || e.categoryId == Ancs.CAT_MISSED_CALL)) {
            BridgeLog.i("Not on allowlist: ${n.appId}")
            return
        }
        if (e.isPreExisting) return // old notifications already on the iPhone: log only

        val app = Allowlist.label(n.appId)
        val title = n.title.ifBlank { app }
        val text = listOf(n.subtitle, n.message).filter { it.isNotBlank() }.joinToString("\n")

        val b = NotificationCompat.Builder(context, if (isCall) CHANNEL_CALLS else CHANNEL_MESSAGES)
            .setSmallIcon(if (isCall) android.R.drawable.sym_call_incoming else android.R.drawable.stat_notify_chat)
            .setContentTitle(title)
            .setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setSubText(app)
            .setAutoCancel(true)
            .setSilent(e.isSilent || e.eventId == Ancs.EVENT_MODIFIED)
            .setPriority(NotificationCompat.PRIORITY_HIGH)

        if (isCall) {
            b.setCategory(NotificationCompat.CATEGORY_CALL).setOngoing(true)
            if (e.hasPositiveAction) b.addAction(0, n.positiveLabel.ifBlank { "Answer" }, actionIntent(n.uid, Ancs.ACTION_POSITIVE))
            if (e.hasNegativeAction) b.addAction(0, n.negativeLabel.ifBlank { "Decline" }, actionIntent(n.uid, Ancs.ACTION_NEGATIVE))
        } else {
            b.setCategory(NotificationCompat.CATEGORY_MESSAGE)
            if (e.hasPositiveAction && n.positiveLabel.isNotBlank()) {
                b.addAction(0, n.positiveLabel, actionIntent(n.uid, Ancs.ACTION_POSITIVE))
            }
            if (e.hasNegativeAction) {
                b.addAction(0, "Clear on iPhone", actionIntent(n.uid, Ancs.ACTION_NEGATIVE))
            }
        }
        nm.notify(n.uid.toInt(), b.build())
    }

    fun remove(uid: Long) = nm.cancel(uid.toInt())

    private fun actionIntent(uid: Long, actionId: Int): PendingIntent {
        val i = Intent(context, BleBridgeService::class.java)
            .setAction(BleBridgeService.ACTION_ANCS)
            .putExtra(BleBridgeService.EXTRA_UID, uid)
            .putExtra(BleBridgeService.EXTRA_ACTION_ID, actionId)
        // Unique request code per (uid, action) so the two buttons don't overwrite each other.
        val requestCode = (uid.toInt() shl 1) or actionId
        return PendingIntent.getService(context, requestCode, i, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
    }
}
