package dev.saswatch

import dev.saswatch.health.HealthGattService
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import org.json.JSONObject

/**
 * Spotify playlists, fetched by the saswatch iPhone app (it has the internet and the
 * Spotify login) and sent to the watch over Bluetooth. The watch asks with
 * {"op":"playlists"} and starts one with {"op":"play","uri":…}; the iPhone app then
 * tells Spotify on the iPhone to play it. Like a thin client calling a backend.
 */
object PlaylistStore {
    data class Item(val name: String, val uri: String, val tracks: Int, val own: Boolean)

    data class State(
        val items: List<Item> = emptyList(),
        val loading: Boolean = false,
        val error: String? = null,
        val playing: String? = null,
        val updatedAt: Long = 0L,
    )

    private val _state = MutableStateFlow(State())
    val state: StateFlow<State> = _state.asStateFlow()

    /** Ask the iPhone app for the list. */
    fun request() {
        val ok = HealthGattService.active?.sendEvent("""{"op":"playlists"}""") == true
        _state.update {
            if (ok) it.copy(loading = true, error = null)
            else it.copy(loading = false, error = "Open the saswatch app on your iPhone")
        }
    }

    fun play(item: Item) {
        val msg = JSONObject().put("op", "play").put("uri", item.uri).toString()
        val ok = HealthGattService.active?.sendEvent(msg) == true
        _state.update {
            if (ok) it.copy(playing = item.uri, error = null) else it.copy(error = "iPhone app not connected")
        }
        BridgeLog.i(if (ok) "Playlist: asked iPhone to play ${item.name}" else "Playlist: iPhone app not connected")
    }

    /** The iPhone app just connected: refresh if the screen is waiting for a list. */
    fun onPhoneAppLinked() {
        if (_state.value.loading || _state.value.items.isEmpty()) request()
    }

    /** A JSON message pushed by the iPhone app. */
    fun onPush(o: JSONObject) {
        when (o.optString("op")) {
            "playlists" -> {
                val arr = o.optJSONArray("items")
                val items = (0 until (arr?.length() ?: 0)).mapNotNull { i ->
                    val p = arr!!.optJSONObject(i) ?: return@mapNotNull null
                    Item(p.optString("n"), p.optString("u"), p.optInt("c"), p.optBoolean("o"))
                }
                _state.update {
                    it.copy(items = items, loading = false, error = o.optString("error").ifBlank { null },
                        updatedAt = System.currentTimeMillis())
                }
                BridgeLog.i("Playlist: got ${items.size} from iPhone")
            }
            "played" -> {
                val err = if (o.isNull("error")) null else o.optString("error")
                _state.update { it.copy(error = err) }
                if (err != null) BridgeLog.w("Playlist: $err")
            }
        }
    }
}
