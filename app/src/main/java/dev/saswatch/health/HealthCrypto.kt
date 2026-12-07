package dev.saswatch.health

import android.content.Context
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.security.SecureRandom
import java.util.Base64
import java.util.zip.GZIPInputStream
import java.util.zip.GZIPOutputStream
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

/**
 * End-to-end encryption for health batches that travel through Cloudflare.
 *
 * Analogy: client-side encryption before writing to S3. Cloudflare only stores
 * opaque blobs; only the watch and your iPhone hold the key.
 *
 * - One random 256-bit key, made on the watch the first time it's needed and kept
 *   in the app's private storage. The iPhone app gets it once over the paired
 *   (already encrypted) Bluetooth link, never over the internet.
 * - Each batch: gzip, then AES-256-GCM (encrypts + detects tampering) with a fresh
 *   random 12-byte nonce.
 * - Wire format (text, so it fits the D1 TEXT column):
 *     "v1:" + base64( nonce(12) || ciphertext || tag(16) )
 */
object HealthCrypto {
    const val PREFIX = "v1:"
    private const val KEY_PREF = "e2e_key"
    private const val NONCE_LEN = 12
    private const val TAG_BITS = 128
    /** Bound into every ciphertext, so a blob can't be replayed as some other kind of data. */
    private val AAD = "saswatch/health/v1".toByteArray()
    private val rng = SecureRandom()

    /** The shared key, created on first use. */
    fun key(ctx: Context): ByteArray {
        val prefs = ctx.getSharedPreferences("health", Context.MODE_PRIVATE)
        prefs.getString(KEY_PREF, null)?.let { return Base64.getDecoder().decode(it) }
        val k = ByteArray(32).also(rng::nextBytes)
        prefs.edit().putString(KEY_PREF, Base64.getEncoder().encodeToString(k)).apply()
        return k
    }

    fun seal(key: ByteArray, plaintext: String): String {
        val nonce = ByteArray(NONCE_LEN).also(rng::nextBytes)
        val c = Cipher.getInstance("AES/GCM/NoPadding")
        c.init(Cipher.ENCRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(TAG_BITS, nonce))
        c.updateAAD(AAD)
        val ct = c.doFinal(gzip(plaintext.toByteArray()))
        return PREFIX + Base64.getEncoder().encodeToString(nonce + ct)
    }

    /** The iPhone does the same in Swift (CryptoKit AES.GCM). Here for tests. */
    fun open(key: ByteArray, sealed: String): String {
        require(sealed.startsWith(PREFIX)) { "unknown format" }
        val raw = Base64.getDecoder().decode(sealed.removePrefix(PREFIX))
        val c = Cipher.getInstance("AES/GCM/NoPadding")
        c.init(Cipher.DECRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(TAG_BITS, raw, 0, NONCE_LEN))
        c.updateAAD(AAD)
        return String(gunzip(c.doFinal(raw, NONCE_LEN, raw.size - NONCE_LEN)))
    }

    private fun gzip(b: ByteArray): ByteArray =
        ByteArrayOutputStream().also { o -> GZIPOutputStream(o).use { it.write(b) } }.toByteArray()

    private fun gunzip(b: ByteArray): ByteArray = GZIPInputStream(ByteArrayInputStream(b)).use { it.readBytes() }
}
