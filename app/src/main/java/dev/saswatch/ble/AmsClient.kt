package dev.saswatch.ble

import android.annotation.SuppressLint
import android.bluetooth.BluetoothGatt
import android.bluetooth.BluetoothGattCharacteristic
import android.bluetooth.BluetoothGattService
import dev.saswatch.BridgeLog
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import java.util.UUID

/**
 * Phase 2: Apple Media Service (AMS) client. "Now playing" + remote control for
 * whatever app plays audio on the iPhone (Spotify, Music, podcasts...).
 *
 * Same shape as ANCS: the iPhone is the server, we're the client.
 *  - Entity Update: we say which fields we want (track title, artist, play state,
 *    volume); the iPhone then pushes changes. Like a watch/subscribe API.
 *  - Remote Command: we write one byte, e.g. 2 = play/pause, 3 = next track.
 *
 * Spec: Apple "AMS Specification".
 */
object Ams {
    val SERVICE: UUID = UUID.fromString("89D3502B-0F36-433A-8EF4-C502AD55F8DC")
    val REMOTE_COMMAND: UUID = UUID.fromString("9B3C81D8-57B1-4A8A-B8DF-0E56F7CA51C2")
    val ENTITY_UPDATE: UUID = UUID.fromString("2F7CABCE-808D-411F-9A0C-BB92BA96C102")

    const val CMD_PLAY = 0
    const val CMD_PAUSE = 1
    const val CMD_TOGGLE = 2
    const val CMD_NEXT = 3
    const val CMD_PREVIOUS = 4
    const val CMD_VOLUME_UP = 5
    const val CMD_VOLUME_DOWN = 6
    const val CMD_LIKE = 11 // only if the iPhone app supports it (see MediaState.commands)

    const val ENTITY_PLAYER = 0
    const val ENTITY_TRACK = 2

    const val PLAYER_NAME = 0
    const val PLAYER_PLAYBACK_INFO = 1 // "state,rate,elapsed" e.g. "1,1.0,42.3" (state 1 = playing)
    const val PLAYER_VOLUME = 2 // "0.0".."1.0"

    const val TRACK_ARTIST = 0
    const val TRACK_ALBUM = 1
    const val TRACK_TITLE = 2
    const val TRACK_DURATION = 3

    data class Update(val entity: Int, val attribute: Int, val truncated: Boolean, val value: String)

    fun parseUpdate(b: ByteArray): Update? {
        if (b.size < 3) return null
        return Update(b[0].u(), b[1].u(), b[2].u() and 1 != 0, String(b, 3, b.size - 3, Charsets.UTF_8))
    }
}

data class MediaState(
    val connected: Boolean = false,
    val player: String = "",
    val playing: Boolean = false,
    val title: String = "",
    val artist: String = "",
    val volume: Float? = null,
    /** Seconds into the track at [elapsedAt] (wall clock ms), moving at [rate] (1.0 = playing). */
    val elapsed: Float = 0f,
    val elapsedAt: Long = 0L,
    val rate: Float = 0f,
    /** Track length in seconds, 0 if unknown. */
    val duration: Float = 0f,
    /** Remote commands the current iPhone player accepts (Ams.CMD_*). */
    val commands: List<Int> = emptyList(),
) {
    /** Where the track is now, extrapolated like the iPhone does between updates. */
    fun positionAt(now: Long): Float =
        if (elapsedAt == 0L) elapsed else elapsed + rate * (now - elapsedAt) / 1000f
}

@SuppressLint("MissingPermission")
class AmsClient(private val queue: GattOpQueue) {
    private var gatt: BluetoothGatt? = null
    private var remote: BluetoothGattCharacteristic? = null

    companion object {
        /** Shared with the screen (there is only ever one AMS connection). */
        val state: MutableStateFlow<MediaState> = MutableStateFlow(MediaState())
        private var active: AmsClient? = null

        /** Called by the screen's buttons. No-op when no iPhone is connected. */
        fun send(command: Int) {
            active?.command(command) ?: BridgeLog.w("Media: not connected")
        }
    }

    val isAttached get() = gatt != null

    fun attach(gatt: BluetoothGatt, service: BluetoothGattService): Boolean {
        val rc = service.getCharacteristic(Ams.REMOTE_COMMAND)
        val eu = service.getCharacteristic(Ams.ENTITY_UPDATE)
        if (rc == null || eu == null) {
            BridgeLog.w("AMS characteristics missing")
            return false
        }
        this.gatt = gatt
        remote = rc
        active = this
        queue.subscribe(gatt, eu, "AMS Entity Update")
        queue.subscribe(gatt, rc, "AMS Remote Command")
        // Register interest: entity id followed by the attribute ids we want.
        queue.write(
            gatt, eu,
            byteArrayOf(Ams.ENTITY_PLAYER.toByte(), Ams.PLAYER_NAME.toByte(), Ams.PLAYER_PLAYBACK_INFO.toByte(), Ams.PLAYER_VOLUME.toByte()),
            "AMS register player",
        )
        queue.write(
            gatt, eu,
            byteArrayOf(Ams.ENTITY_TRACK.toByte(), Ams.TRACK_ARTIST.toByte(), Ams.TRACK_TITLE.toByte(), Ams.TRACK_DURATION.toByte()),
            "AMS register track",
        )
        state.update { it.copy(connected = true) }
        BridgeLog.i("AMS: subscribing")
        return true
    }

    fun detach() {
        gatt = null
        remote = null
        if (active === this) active = null
        state.value = MediaState()
    }

    fun onCharacteristicChanged(uuid: UUID, value: ByteArray): Boolean {
        when (uuid) {
            Ams.ENTITY_UPDATE -> Ams.parseUpdate(value)?.let(::applyUpdate)
            Ams.REMOTE_COMMAND -> {
                val cmds = value.map { it.u() }
                state.update { it.copy(commands = cmds) }
                BridgeLog.i("AMS: iPhone supports commands $cmds")
            }
            else -> return false
        }
        return true
    }

    private fun applyUpdate(u: Ams.Update) {
        state.update { s ->
            when (u.entity to u.attribute) {
                Ams.ENTITY_PLAYER to Ams.PLAYER_NAME -> s.copy(player = u.value)
                Ams.ENTITY_PLAYER to Ams.PLAYER_PLAYBACK_INFO -> {
                    // "state,rate,elapsed", e.g. "1,1.0,42.3". Fields can be empty.
                    val f = u.value.split(',')
                    s.copy(
                        playing = f.getOrNull(0) == "1",
                        rate = f.getOrNull(1)?.toFloatOrNull() ?: 0f,
                        elapsed = f.getOrNull(2)?.toFloatOrNull() ?: 0f,
                        elapsedAt = System.currentTimeMillis(),
                    )
                }
                Ams.ENTITY_PLAYER to Ams.PLAYER_VOLUME -> s.copy(volume = u.value.toFloatOrNull())
                Ams.ENTITY_TRACK to Ams.TRACK_TITLE -> s.copy(title = u.value)
                Ams.ENTITY_TRACK to Ams.TRACK_ARTIST -> s.copy(artist = u.value)
                Ams.ENTITY_TRACK to Ams.TRACK_DURATION -> s.copy(duration = u.value.toFloatOrNull() ?: 0f)
                else -> s
            }
        }
        if (u.entity == Ams.ENTITY_TRACK && u.attribute == Ams.TRACK_TITLE) {
            BridgeLog.i("Now playing: ${u.value}")
        }
    }

    private fun command(cmd: Int) {
        val g = gatt ?: return
        val rc = remote ?: return
        queue.write(g, rc, byteArrayOf(cmd.toByte()), "AMS command $cmd")
    }
}
