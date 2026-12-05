package dev.saswatch.health

import android.content.Context
import dev.saswatch.BridgeLog
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONObject

/**
 * Spot measurements with Samsung's sensor kit: blood oxygen (SpO2) and body
 * composition (BIA). These are "on demand" sensors: one at a time, about 15–30 s,
 * and the continuous sensors (HR, EDA, skin temp) pause while one runs, because
 * Samsung says they disturb each other. [SamsungSensors] does the sensor work;
 * this object is the shared state the Measure page shows, plus the body profile
 * BIA needs (height, weight, age, sex), which the iPhone app sends over.
 */
object Measure {
    enum class Kind { SPO2, BODY }

    sealed interface State {
        data object Idle : State
        /** [hint] is what to fix ("Hold still", "Ring finger off the key"), null while it's going fine. */
        data class Running(val kind: Kind, val progress: Float, val hint: String?, val auto: Boolean) : State
        data class Done(val kind: Kind, val lines: List<Pair<String, String>>) : State
        data class Failed(val kind: Kind, val message: String) : State
    }

    data class Profile(val heightCm: Float, val weightKg: Float, val age: Int, val female: Boolean, val updated: Long)

    private val _state = MutableStateFlow<State>(State.Idle)
    val state: StateFlow<State> = _state.asStateFlow()

    /** Set by [PassiveDataService] from the watch's own asleep/awake signal. Drives overnight SpO2. */
    @Volatile var asleep = false

    internal fun set(s: State) { _state.value = s }

    fun dismiss() { if (_state.value !is State.Running) _state.value = State.Idle }

    /** Start a measurement from the Measure page. */
    fun start(ctx: Context, kind: Kind) {
        if (_state.value is State.Running) return
        val s = SamsungSensors.active
        when {
            s == null -> set(State.Failed(kind, "Turn on Health in Settings first"))
            kind == Kind.BODY && profile(ctx) == null -> set(State.Failed(kind, "Open saswatch on iPhone to send your height and weight"))
            else -> s.measure(kind, auto = false)
        }
    }

    // ---------------------------------------------------------------- profile

    private const val PREFS = "measure"

    fun profile(ctx: Context): Profile? {
        val p = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val h = p.getFloat("h", 0f)
        val w = p.getFloat("w", 0f)
        if (h <= 0f || w <= 0f) return null
        return Profile(h, w, p.getInt("age", 30), p.getBoolean("female", false), p.getLong("updated", 0))
    }

    /** {"op":"profile","h":178,"w":74.5,"age":34,"female":false} from the iPhone app. */
    fun onProfile(ctx: Context, o: JSONObject) {
        val h = o.optDouble("h", 0.0).toFloat()
        val w = o.optDouble("w", 0.0).toFloat()
        if (h !in 20f..300f || w !in 2f..500f) { BridgeLog.w("Measure: ignored a bad profile"); return }
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putFloat("h", h).putFloat("w", w)
            .putInt("age", o.optInt("age", 30).coerceIn(10, 110))
            .putBoolean("female", o.optBoolean("female", false))
            .putLong("updated", System.currentTimeMillis())
            .apply()
        BridgeLog.i("Measure: body profile from iPhone (${h.toInt()} cm, $w kg)")
    }

    // ---------------------------------------------------------------- status text

    /** Samsung's SpO2 status codes (from their API reference). */
    fun spo2Hint(status: Int): String? = when (status) {
        -4 -> "Keep your arm still"
        -5 -> "Weak signal: tighten the strap"
        -6 -> "Timed out"
        else -> null
    }

    /** Samsung's BIA status codes. 0 = fine; unknown codes get a generic hint. */
    fun biaHint(status: Int): String? = when (status) {
        0 -> null
        4 -> "Watch not touching your wrist"
        7 -> "Middle finger on the top key"
        8 -> "Ring finger on the bottom key"
        9 -> "Both fingers on the keys"
        10 -> "Tighten the strap"
        11 -> "Skin too dry: moisten fingers"
        13, 17 -> "Hold steady"
        14 -> "Keep your hands apart"
        15 -> "Touch only the keys, not the bezel"
        18 -> "Result out of range: check profile on iPhone"
        else -> "Hold steady (code $status)"
    }
}
