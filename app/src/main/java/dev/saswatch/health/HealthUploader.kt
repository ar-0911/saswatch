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
import dev.saswatch.BuildConfig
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
 * Each batch is encrypted on the watch first ([HealthCrypto]), so Cloudflare only
 * ever stores unreadable blobs.
 *
 * The relay URL and watch token come from local.properties at build time
 * (saswatch.relayUrl / saswatch.watchToken, never committed). If they're empty we
 * keep buffering and upload nothing; the Bluetooth path to the iPhone still works.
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
            ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString("endpoint", null)
                ?: BuildConfig.RELAY_URL.trimEnd('/').let { if (it.isEmpty()) "" else "$it/ingest" }

        fun token(ctx: Context): String =
            ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString("token", null)
                ?: BuildConfig.WATCH_TOKEN
    }

    override suspend fun doWork(): Result {
        val ctx = applicationContext
        val url = endpoint(ctx)
        val pending = HealthBuffer.count(ctx)
        if (url.isEmpty()) {
            BridgeLog.i("Health: $pending samples buffered, no upload endpoint set yet")
            return Result.success()
        }
        if (!HealthBuffer.drainLock.tryAcquire()) {
            BridgeLog.i("Health: iPhone is pulling over Bluetooth, skipping Wi‑Fi upload")
            return Result.success()
        }
        try {
            return drain(ctx, url)
        } finally {
            HealthBuffer.drainLock.release()
        }
    }

    private fun drain(ctx: Context, url: String): Result {
        val key = HealthCrypto.key(ctx)
        var sent = 0
        while (true) {
            val batch = HealthBuffer.peek(ctx, BATCH)
            if (batch.isEmpty()) break
            val ok = runCatching { post(url, token(ctx), HealthCrypto.seal(key, batch.joinToString("\n"))) }
                .onFailure { BridgeLog.w("Health upload failed: ${it.message}") }
                .getOrDefault(false)
            if (!ok) return Result.retry()
            HealthBuffer.drop(ctx, batch.size)
            sent += batch.size
        }
        BridgeLog.i("Health: uploaded $sent samples")
        if (sent > 0) HealthGlance.synced("RELAY")
        return Result.success()
    }

    private fun post(url: String, token: String, body: String): Boolean {
        val c = URL(url).openConnection() as HttpURLConnection
        try {
            c.requestMethod = "POST"
            c.doOutput = true
            c.connectTimeout = 15_000
            c.readTimeout = 30_000
            c.setRequestProperty("Content-Type", "text/plain")
            c.setRequestProperty("Authorization", "Bearer $token")
            c.outputStream.use { it.write(body.toByteArray()) }
            return c.responseCode in 200..299
        } finally {
            c.disconnect()
        }
    }
}
