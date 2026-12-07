package dev.saswatch.health

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

/**
 * Latest readings for the watch's Health screen. The real data goes to the
 * [HealthBuffer] queue for the iPhone; this is just a "last value" cache on the
 * side, like a gauge metric next to the log stream. In memory only: it shows
 * dashes after an app restart until new readings arrive (a few minutes).
 */
object HealthGlance {
    data class Glance(
        val hr: Int? = null,
        val hrAt: Long = 0L,
        val hrvMs: Double? = null,
        val steps: Long? = null,
        val skinC: Double? = null,
        val spo2: Int? = null,
        val syncedAt: Long = 0L,
        val syncedVia: String = "",
    )

    private val _state = MutableStateFlow(Glance())
    val state: StateFlow<Glance> = _state.asStateFlow()

    fun heartRate(bpm: Int, at: Long) = _state.update { if (at >= it.hrAt) it.copy(hr = bpm, hrAt = at) else it }
    fun hrv(ms: Double) = _state.update { it.copy(hrvMs = ms) }
    fun steps(n: Long) = _state.update { it.copy(steps = n) }
    fun spo2(v: Int) = _state.update { it.copy(spo2 = v) }
    fun skin(c: Double) = _state.update { it.copy(skinC = c) }
    fun synced(via: String) = _state.update { it.copy(syncedAt = System.currentTimeMillis(), syncedVia = via) }
}
