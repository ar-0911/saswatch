package dev.saswatch

import android.content.Context
import android.content.SharedPreferences
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Which iPhone apps may buzz the watch. Editable on the watch (toggles on the main screen).
 *
 * Stored in SharedPreferences: a small key/value file private to the app,
 * like a local config file that survives restarts and reinstalls of the same build.
 *
 * iOS identifies apps by "bundle id" (reverse DNS, like dev.saswatch). We keep:
 *  - `allowed`: bundle ids that show on the watch.
 *  - `seen`:    every bundle id we've ever received, so you can turn new ones on.
 */
object Allowlist {
    /** Phone calls. Also covers WhatsApp/FaceTime calls that come in as "IncomingCall". */
    const val PHONE = "com.apple.mobilephone"

    /** The starting set agreed on 1 Dec 2026. Gmail was "maybe": on by default, easy to turn off. */
    private val DEFAULTS = setOf(
        PHONE,
        "net.whatsapp.WhatsApp",
        "com.tinyspeck.chatlyio", // Slack
        "com.google.Gmail",
    )

    private val FRIENDLY = mapOf(
        PHONE to "Phone",
        "net.whatsapp.WhatsApp" to "WhatsApp",
        "com.tinyspeck.chatlyio" to "Slack",
        "com.google.Gmail" to "Gmail",
        "com.apple.MobileSMS" to "Messages",
        "com.apple.mobilemail" to "Mail",
        "com.apple.facetime" to "FaceTime",
        "com.spotify.client" to "Spotify",
        "com.strava.stravaride" to "Strava",
        "com.apple.mobilecal" to "Calendar",
    )

    private lateinit var prefs: SharedPreferences
    private val _allowed = MutableStateFlow<Set<String>>(emptySet())
    val allowed: StateFlow<Set<String>> = _allowed.asStateFlow()
    private val _seen = MutableStateFlow<Set<String>>(emptySet())
    val seen: StateFlow<Set<String>> = _seen.asStateFlow()

    fun init(context: Context) {
        if (::prefs.isInitialized) return
        prefs = context.applicationContext.getSharedPreferences("allowlist", Context.MODE_PRIVATE)
        _allowed.value = prefs.getStringSet("allowed", null)?.toSet() ?: DEFAULTS
        _seen.value = prefs.getStringSet("seen", null)?.toSet() ?: DEFAULTS
    }

    fun isAllowed(appId: String, isCall: Boolean): Boolean {
        val a = _allowed.value
        return appId in a || (isCall && PHONE in a)
    }

    fun setAllowed(appId: String, on: Boolean) {
        val next = if (on) _allowed.value + appId else _allowed.value - appId
        _allowed.value = next
        prefs.edit().putStringSet("allowed", next).apply()
    }

    fun markSeen(appId: String) {
        if (appId.isEmpty() || appId in _seen.value) return
        val next = _seen.value + appId
        _seen.value = next
        prefs.edit().putStringSet("seen", next).apply()
    }

    fun label(appId: String): String = FRIENDLY[appId] ?: appId.substringAfterLast('.')
}
