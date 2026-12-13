package one.vafa.tv2

import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import androidx.media3.common.*
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaSessionService

fun Channel.mediaItem() = MediaItem.Builder()
    .setMediaId(id)
    .setUri(playbackUri())
    .setMimeType(when (kind) {
        "hls" -> MimeTypes.APPLICATION_M3U8
        "mp3" -> MimeTypes.AUDIO_MPEG
        else -> null
    })
    .setMediaMetadata(MediaMetadata.Builder().setTitle(name).setArtist("TV2").build())
    .build()

class PlaybackService : MediaSessionService() {
    private lateinit var session: MediaSession
    private val handler = Handler(Looper.getMainLooper())
    private val checkpoint = object : Runnable {
        override fun run() {
            recordPlayback()
            if (session.player.isPlaying) handler.postDelayed(this, 15_000)
        }
    }

    private fun recordPlayback() {
        val player = session.player
        (application as TVApp).viewingTime.update(
            player.currentMediaItem?.mediaId, player.isPlaying, SystemClock.elapsedRealtime())
    }

    override fun onCreate() {
        super.onCreate()
        val player = nativePlayer(this).apply {
            setAudioAttributes(AudioAttributes.DEFAULT, true)
            setHandleAudioBecomingNoisy(true)
        }
        session = MediaSession.Builder(this, player).build()
        player.addListener(object : Player.Listener {
            override fun onEvents(player: Player, events: Player.Events) {
                if (events.containsAny(Player.EVENT_IS_PLAYING_CHANGED, Player.EVENT_MEDIA_ITEM_TRANSITION)) {
                    handler.removeCallbacks(checkpoint)
                    checkpoint.run()
                }
            }
        })
    }

    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo) = session

    override fun onDestroy() {
        handler.removeCallbacks(checkpoint)
        (application as TVApp).viewingTime.update(null, false, SystemClock.elapsedRealtime())
        session.player.release()
        session.release()
        super.onDestroy()
    }
}
