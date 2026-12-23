package stream.streammux.tv.live

import android.content.Context
import android.os.Handler
import android.os.Looper
import androidx.annotation.OptIn
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.datasource.HttpDataSource
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.hls.HlsMediaSource
import androidx.media3.exoplayer.upstream.DefaultLoadErrorHandlingPolicy
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import stream.streammux.tv.StreamMux

enum class LiveStatus { IDLE, OPENING, PLAYING, DOWN }

/** One player for the whole tab: changing channel changes only what it reads. */
@OptIn(UnstableApi::class)
class LivePlayer(context: Context) {
    private val _status = MutableStateFlow(LiveStatus.IDLE)
    val status: StateFlow<LiveStatus> = _status

    private val main = Handler(Looper.getMainLooper())
    private val sources = HlsMediaSource.Factory(
        // The server may try more than one list before the first picture.
        DefaultHttpDataSource.Factory().setUserAgent(StreamMux.PLAYER_AGENT).setConnectTimeoutMs(10_000).setReadTimeoutMs(60_000)
    ).setAllowChunklessPreparation(true).setLoadErrorHandlingPolicy(object : DefaultLoadErrorHandlingPolicy() {
        // The server already tried every list before it says no: asking it over and over only delays the answer.
        override fun getMinimumLoadableRetryCount(dataType: Int) =
            if (dataType == C.DATA_TYPE_MANIFEST && _status.value == LiveStatus.OPENING) 0 else super.getMinimumLoadableRetryCount(dataType)
    })
    private var link: String? = null
    private var failures = 0
    private val again = Runnable { link?.let(::load) }

    val player: ExoPlayer = ExoPlayer.Builder(
        context, DefaultRenderersFactory(context).setExtensionRendererMode(DefaultRenderersFactory.EXTENSION_RENDERER_MODE_ON).setEnableDecoderFallback(true)
    )
        .setLoadControl(DefaultLoadControl.Builder().setBufferDurationsMs(4_000, 20_000, 500, 1_500).build())
        .setAudioAttributes(AudioAttributes.Builder().setUsage(C.USAGE_MEDIA).setContentType(C.AUDIO_CONTENT_TYPE_MOVIE).build(), true)
        .setHandleAudioBecomingNoisy(true)
        .build()

    init {
        player.addListener(object : Player.Listener {
            override fun onRenderedFirstFrame() { failures = 0; _status.value = LiveStatus.PLAYING }
            override fun onPlaybackStateChanged(state: Int) {
                // Radio-like channels have no first frame to wait for.
                if (state == Player.STATE_READY && player.videoFormat == null && player.audioFormat != null) _status.value = LiveStatus.PLAYING
                if (state == Player.STATE_ENDED) retry()
            }
            override fun onPlayerError(error: PlaybackException) {
                if (error.errorCode == PlaybackException.ERROR_CODE_BEHIND_LIVE_WINDOW) {
                    player.seekToDefaultPosition()
                    player.prepare()
                    return
                }
                val refused = generateSequence<Throwable>(error) { it.cause }.any {
                    it is HttpDataSource.InvalidResponseCodeException && it.responseCode in 400..499
                }
                if (refused) _status.value = LiveStatus.DOWN else retry()
            }
        })
    }

    fun open(url: String) {
        main.removeCallbacks(again)
        link = url
        failures = 0
        load(url)
    }

    private fun load(url: String) {
        _status.value = LiveStatus.OPENING
        player.setMediaSource(sources.createMediaSource(MediaItem.fromUri(url)))
        player.prepare()
        player.playWhenReady = true
    }

    private fun retry() {
        failures++
        if (failures > RETRIES) { _status.value = LiveStatus.DOWN; return }
        _status.value = LiveStatus.OPENING
        main.removeCallbacks(again)
        main.postDelayed(again, 1_000L * failures)
    }

    fun stop() {
        main.removeCallbacks(again)
        link = null
        player.stop()
        player.clearMediaItems()
        _status.value = LiveStatus.IDLE
    }

    fun release() {
        main.removeCallbacks(again)
        link = null
        player.release()
    }

    private companion object { const val RETRIES = 2 }
}
