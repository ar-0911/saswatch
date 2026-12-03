package dev.saswatch.health

import android.content.Context
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import dev.saswatch.BridgeLog
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.TimeUnit

/**
 * Phase 4: ships buffered health samples to our Cloudflare Worker.
 *
 * WorkManager runs this roughly every 15 minutes, only when the watch is on
 * Wi‑Fi ("unmetered"), and retries with backoff if the upload fails. Like a cron
 * job with a network precondition and automatic retry.
 *
 * Until the Worker exists, [endpoint] is empty: we keep buffering and upload nothing.
 * Encryption of the payload is added once Adi confirms the design.
 */
class HealthUploader(ctx: Context, params: WorkerParameters) : CoroutineWorker(ctx, params) {

    companion object {
        private const val WORK_NAME = "health-upload"
        private const val PREFS = "health"
        private const val BATCH = 2_000

        fun schedule(ctx: Context) {
            val req = PeriodicWorkRequestBuilder<HealthUploader>(15, TimeUnit.MINUTES)
                .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.UNMETERED).build())
                .build()
            WorkManager.getInstance(ctx).enqueueUniquePeriodicWork(WORK_NAME, ExistingPeriodicWorkPolicy.KEEP, req)
        }

        fun endpoint(ctx: Context): String =
            ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString("endpoint", "").orEmpty()

        fun token(ctx: Context): String =
            ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString("token", "").orEmpty()
    }

    override suspend fun doWork(): Result {
        val ctx = applicationContext
        val url = endpoint(ctx)
        val pending = HealthBuffer.count(ctx)
        if (url.isEmpty()) {
            BridgeLog.i("Health: $pending samples buffered, no upload endpoint set yet")
            return Result.success()
        }
        var sent = 0
        while (true) {
            val batch = HealthBuffer.peek(ctx, BATCH)
            if (batch.isEmpty()) break
            val ok = runCatching { post(url, token(ctx), batch.joinToString("\n")) }
                .onFailure { BridgeLog.w("Health upload failed: ${it.message}") }
                .getOrDefault(false)
            if (!ok) return Result.retry()
            HealthBuffer.drop(ctx, batch.size)
            sent += batch.size
        }
        BridgeLog.i("Health: uploaded $sent samples")
        return Result.success()
    }

    private fun post(url: String, token: String, body: String): Boolean {
        val c = URL(url).openConnection() as HttpURLConnection
        try {
            c.requestMethod = "POST"
            c.doOutput = true
            c.connectTimeout = 15_000
            c.readTimeout = 30_000
            c.setRequestProperty("Content-Type", "application/x-ndjson")
            c.setRequestProperty("Authorization", "Bearer $token")
            c.outputStream.use { it.write(body.toByteArray()) }
            return c.responseCode in 200..299
        } finally {
            c.disconnect()
        }
    }
}
