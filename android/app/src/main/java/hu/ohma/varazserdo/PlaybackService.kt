package hu.ohma.varazserdo

import android.content.Intent
import android.os.Handler
import android.os.Looper
import androidx.annotation.OptIn
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.extractor.DefaultExtractorsFactory
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaSessionService

/**
 * A hangoskönyv lejátszója. Külön szolgáltatás, ezért a hang szól akkor is,
 * ha kilépsz a könyvből, másik appra váltasz vagy lekapcsolod a képernyőt.
 * Az értesítésben és a zárolt képernyőn is van lejátszásvezérlő.
 */
@OptIn(UnstableApi::class)
class PlaybackService : MediaSessionService() {
    private var session: MediaSession? = null
    private val handler = Handler(Looper.getMainLooper())
    private val saver = object : Runnable {
        override fun run() {
            saveProgress()
            handler.postDelayed(this, 5000)
        }
    }

    override fun onCreate() {
        super.onCreate()
        val extractors = DefaultExtractorsFactory().setConstantBitrateSeekingEnabled(true)
        val player = ExoPlayer.Builder(this)
            .setMediaSourceFactory(DefaultMediaSourceFactory(this, extractors))
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(C.USAGE_MEDIA)
                    .setContentType(C.AUDIO_CONTENT_TYPE_SPEECH)
                    .build(),
                true
            )
            .setHandleAudioBecomingNoisy(true)
            .build()

        val items = ArrayList<MediaItem>()
        for (v in 1..Book.VOLUMES) {
            for (i in 0 until Book.chunks(v)) {
                items.add(
                    MediaItem.Builder()
                        .setMediaId("$v:$i")
                        .setUri(Book.uri(v, i))
                        .setMediaMetadata(
                            MediaMetadata.Builder()
                                .setTitle("$v. kötet")
                                .setArtist("Ohma – A Varázserdő Hőse")
                                .setAlbumTitle("A Varázserdő Hőse")
                                .build()
                        )
                        .build()
                )
            }
        }
        player.setMediaItems(items)
        // ott folytatja, ahol legutóbb abbahagytad
        val vol = Progress.lastVolume(this)
        val (chunk, ms) = Progress.load(this, vol)
        player.seekTo(Book.firstIndex(vol) + chunk, ms)
        player.prepare()

        player.addListener(object : Player.Listener {
            override fun onIsPlayingChanged(isPlaying: Boolean) {
                handler.removeCallbacks(saver)
                if (isPlaying) handler.postDelayed(saver, 5000) else saveProgress()
            }
        })
        session = MediaSession.Builder(this, player).build()
    }

    private fun saveProgress() {
        val p = session?.player ?: return
        if (p.mediaItemCount > 0) Progress.save(this, p.currentMediaItemIndex, p.currentPosition)
    }

    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo): MediaSession? = session

    override fun onTaskRemoved(rootIntent: Intent?) {
        val p = session?.player
        if (p == null || !p.playWhenReady) stopSelf()
    }

    override fun onDestroy() {
        handler.removeCallbacks(saver)
        saveProgress()
        session?.run {
            player.release()
            release()
        }
        session = null
        super.onDestroy()
    }
}
