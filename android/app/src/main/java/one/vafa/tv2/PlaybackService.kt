package one.vafa.tv2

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
    override fun onCreate() {
        super.onCreate()
        val player = nativePlayer(this).apply {
            setAudioAttributes(AudioAttributes.DEFAULT, true)
            setHandleAudioBecomingNoisy(true)
        }
        session = MediaSession.Builder(this, player).build()
    }

    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo) = session

    override fun onDestroy() {
        session.player.release()
        session.release()
        super.onDestroy()
    }
}
