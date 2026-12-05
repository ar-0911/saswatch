package dev.saswatch

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import dev.saswatch.ble.Ancs

/**
 * Turns an iPhone notification (from ANCS) into a watch notification.
 *
 * - Only apps on the [Allowlist] are shown.
 * - Each app gets its own look: our own glyph (chat bubble, #, envelope...) on a
 *   coloured circle, and the app name, so you can tell WhatsApp from Slack at a glance.
 * - Messages pop up over the watch face (high-importance "heads-up" notification).
 *   Calls open a full-screen ringing screen ([CallActivity]) with Answer/Decline.
 * - The watch notification id = the iPhone's notification uid, so when the iPhone
 *   says "uid 42 was removed" we remove ours too.
 * - Swiping a notification away only clears it on the watch.
 */
class NotificationPoster(private val context: Context) {

    companion object {
        // New channel ids: Android freezes a channel's settings once created, so
        // changing importance/vibration needs a new id.
        private const val CHANNEL_MESSAGES = "iphone_v2"
        private const val CHANNEL_CALLS = "calls_v2"
        private const val CALL_REQUEST = 9_000
    }

    private val nm = context.getSystemService(NotificationManager::class.java)

    init {
        nm.deleteNotificationChannel("iphone")
        nm.deleteNotificationChannel("calls")
        nm.createNotificationChannel(
            NotificationChannel(CHANNEL_MESSAGES, "iPhone notifications", NotificationManager.IMPORTANCE_HIGH).apply {
                enableVibration(true)
                vibrationPattern = longArrayOf(0, 250, 120, 250)
            },
        )
        nm.createNotificationChannel(
            NotificationChannel(CHANNEL_CALLS, "iPhone calls", NotificationManager.IMPORTANCE_HIGH).apply {
                enableVibration(true)
                vibrationPattern = longArrayOf(0, 800, 600)
            },
        )
        if (android.os.Build.VERSION.SDK_INT >= 34 && !nm.canUseFullScreenIntent()) {
            BridgeLog.w(
                "Full-screen calls not allowed yet. Fix: adb shell appops set dev.saswatch USE_FULL_SCREEN_INTENT allow",
            )
        }
    }

    fun post(n: Ancs.Notification, e: Ancs.Event) {
        Allowlist.markSeen(n.appId)
        val isCall = e.categoryId == Ancs.CAT_INCOMING_CALL
        if (!Allowlist.isAllowed(n.appId, isCall || e.categoryId == Ancs.CAT_MISSED_CALL)) {
            BridgeLog.i("Not on allowlist: ${n.appId}")
            return
        }
        if (e.isPreExisting) return // old notifications already on the iPhone: log only
        if (isCall) postCall(n, e) else postMessage(n, e)
    }

    fun remove(uid: Long) {
        nm.cancel(uid.toInt())
        Inbox.remove(uid)
        if (CallState.ringing.value?.uid == uid) CallState.ringing.value = null
    }

    private fun postMessage(n: Ancs.Notification, e: Ancs.Event) {
        val style = Allowlist.style(n.appId)
        val title = n.title.ifBlank { style.label }
        val text = listOf(n.subtitle, n.message).filter { it.isNotBlank() }.joinToString("\n")

        val b = base(CHANNEL_MESSAGES, style)
            .setContentTitle(title)
            .setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text).setSummaryText(style.label))
            .setCategory(
                if (e.categoryId == Ancs.CAT_EMAIL) NotificationCompat.CATEGORY_EMAIL
                else NotificationCompat.CATEGORY_MESSAGE,
            )
            .setAutoCancel(true)
            .setSilent(e.isSilent || e.eventId == Ancs.EVENT_MODIFIED)

        // Tap the notification: open the full message in our reader.
        b.setContentIntent(
            PendingIntent.getActivity(
                context, n.uid.toInt(), MessageActivity.intent(context, n, style, e.hasNegativeAction),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
            ),
        )
        if (e.hasPositiveAction && n.positiveLabel.isNotBlank()) {
            b.addAction(0, n.positiveLabel, actionIntent(n.uid, Ancs.ACTION_POSITIVE))
        }
        if (e.hasNegativeAction) {
            b.addAction(0, "Clear on iPhone", actionIntent(n.uid, Ancs.ACTION_NEGATIVE))
        }
        nm.notify(n.uid.toInt(), b.build())
        Inbox.add(Inbox.Item(n, style, e.hasNegativeAction))
    }

    private fun postCall(n: Ancs.Notification, e: Ancs.Event) {
        val style = Allowlist.style(n.appId, isCall = true)
        val caller = n.title.ifBlank { "Unknown caller" }
        CallState.ringing.value = CallState.Ringing(n.uid, caller, style.label)

        val fullScreen = PendingIntent.getActivity(
            context, CALL_REQUEST, CallActivity.intent(context),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val b = base(CHANNEL_CALLS, style)
            .setContentTitle(caller)
            .setContentText(style.label)
            .setCategory(NotificationCompat.CATEGORY_CALL)
            .setOngoing(true)
            .setFullScreenIntent(fullScreen, true)
        if (e.hasPositiveAction) b.addAction(0, n.positiveLabel.ifBlank { "Answer" }, actionIntent(n.uid, Ancs.ACTION_POSITIVE))
        if (e.hasNegativeAction) b.addAction(0, n.negativeLabel.ifBlank { "Decline" }, actionIntent(n.uid, Ancs.ACTION_NEGATIVE))

        val notification = b.build()
        // Keep vibrating until answered/declined, like a ringtone.
        notification.flags = notification.flags or Notification.FLAG_INSISTENT
        nm.notify(n.uid.toInt(), notification)
    }

    private fun base(channel: String, style: Allowlist.Style) =
        NotificationCompat.Builder(context, channel)
            .setSmallIcon(style.icon)
            .setColor(style.color)
            .setLargeIcon(badge(style))
            .setSubText(style.label)
            .setPriority(NotificationCompat.PRIORITY_HIGH)

    /** Our glyph, white, on a circle in the app's colour. Like a small avatar. */
    private fun badge(style: Allowlist.Style): Bitmap {
        val size = 96
        val bmp = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = style.color }
        canvas.drawCircle(size / 2f, size / 2f, size / 2f, paint)
        ContextCompat.getDrawable(context, style.icon)?.let { d ->
            val pad = size / 4
            d.setBounds(pad, pad, size - pad, size - pad)
            d.draw(canvas)
        }
        return bmp
    }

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
