package dev.saswatch

import android.content.Context
import android.support.v4.media.MediaMetadataCompat
import android.support.v4.media.session.MediaSessionCompat
import android.support.v4.media.session.PlaybackStateCompat
import dev.saswatch.ble.Ams
import dev.saswatch.ble.AmsClient
import dev.saswatch.ble.MediaState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/**
 * Makes the iPhone's "now playing" look like a local media player to the watch,
 * so the watch's OWN media controls (Media controller, music tile, the now-playing
 * screen that pops up) can drive Spotify/Apple Music on the iPhone.
 *
 * Analogy: a reverse proxy. Wear OS only talks to on-watch "media sessions"; we
 * publish one that forwards every button press to the iPhone over AMS.
 * [UNVERIFIED] that One UI Watch's media controller picks up third-party sessions.
 */
class IphoneMediaSession(ctx: Context) {
    private val session = MediaSessionCompat(ctx, "saswatch-iphone").apply {
        setCallback(object : MediaSessionCompat.Callback() {
            override fun onPlay() = AmsClient.send(Ams.CMD_PLAY)
            override fun onPause() = AmsClient.send(Ams.CMD_PAUSE)
            override fun onSkipToNext() = AmsClient.send(Ams.CMD_NEXT)
            override fun onSkipToPrevious() = AmsClient.send(Ams.CMD_PREVIOUS)
        })
    }
    private var job: Job? = null

    fun start() {
        job = CoroutineScope(Dispatchers.Main).launch { AmsClient.state.collect(::apply) }
    }

    fun stop() {
        job?.cancel()
        session.isActive = false
        session.release()
    }

    private fun apply(m: MediaState) {
        if (!m.connected || m.title.isBlank()) {
            session.isActive = false
            return
        }
        session.setMetadata(
            MediaMetadataCompat.Builder()
                .putString(MediaMetadataCompat.METADATA_KEY_TITLE, m.title)
                .putString(MediaMetadataCompat.METADATA_KEY_ARTIST, m.artist)
                .putString(MediaMetadataCompat.METADATA_KEY_ALBUM, m.player)
                .build(),
        )
        session.setPlaybackState(
            PlaybackStateCompat.Builder()
                .setActions(
                    PlaybackStateCompat.ACTION_PLAY or PlaybackStateCompat.ACTION_PAUSE or
                        PlaybackStateCompat.ACTION_PLAY_PAUSE or PlaybackStateCompat.ACTION_SKIP_TO_NEXT or
                        PlaybackStateCompat.ACTION_SKIP_TO_PREVIOUS,
                )
                .setState(
                    if (m.playing) PlaybackStateCompat.STATE_PLAYING else PlaybackStateCompat.STATE_PAUSED,
                    PlaybackStateCompat.PLAYBACK_POSITION_UNKNOWN, if (m.playing) 1f else 0f,
                )
                .build(),
        )
        session.isActive = true
    }
}
