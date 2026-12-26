package stream.streammux.tv

import android.util.Log
import androidx.media3.exoplayer.ExoPlayer
import com.nuvio.tv.ui.screens.player.PlayerRuntimeController
import com.nuvio.tv.ui.screens.player.isPartySynced
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * On some TVs a skip brings the sound back and leaves the picture behind: black, frozen, or a few
 * pictures a second. Seen for [BAD_LOOKS] seconds of a film that plays, it is mended once per skip.
 */
internal object AfterSkip {
    const val LOOK_MS = 1_000L
    const val BAD_LOOKS = 3
    const val GOOD_LOOKS = 3
    /** Any film shows more than twenty pictures a second. */
    const val FEW_PICTURES = 8
    /** Seconds looked at after a skip, played or not. */
    const val MOST_LOOKS = 60
    private const val PAUSE_MS = 300L

    enum class Verdict { UNSURE, FINE, NO_PICTURE, SLOW }

    /** Judges the seconds after a skip, one by one. */
    class Judge {
        private var good = 0
        private var bad = 0
        private var shownInBad = 0

        /** [playing]: the film moved on through the whole second. */
        fun second(playing: Boolean, shown: Int, dropped: Int): Verdict {
            if (!playing) {
                good = 0
                bad = 0
                shownInBad = 0
                return Verdict.UNSURE
            }
            if (shown < FEW_PICTURES || dropped > shown) {
                good = 0
                bad++
                shownInBad += shown
                return if (bad < BAD_LOOKS) Verdict.UNSURE else if (shownInBad == 0) Verdict.NO_PICTURE else Verdict.SLOW
            }
            bad = 0
            shownInBad = 0
            good++
            return if (good < GOOD_LOOKS) Verdict.UNSURE else Verdict.FINE
        }
    }

    fun watch(controller: PlayerRuntimeController, player: ExoPlayer) = with(controller) {
        // Its own jump is no skip, and a start has its own watch (Tunnel).
        if (mendingSkip || !pictureSeen) return@with
        skipWatch?.cancel()
        skipWatch = scope.launch {
            val first = verdict(controller, player) ?: return@launch
            Log.w("AfterSkip", "$first at ${player.currentPosition}, tunnel ${_uiState.value.tunnelingEnabled}")
            val tunnel = _uiState.value.tunnelingEnabled
            when {
                // A pause would reach everybody who watches along.
                isPartySynced -> if (tunnel) Tunnel.leave(controller)
                tunnel && first == Verdict.NO_PICTURE -> {
                    player.pause()
                    delay(PAUSE_MS)
                    if (exoPlayer !== player || userPausedManually) return@launch
                    player.play()
                    if (verdict(controller, player) != null) Tunnel.leave(controller)
                }
                skipMendUseless -> if (tunnel) Tunnel.leave(controller)
                else -> {
                    mendingSkip = true
                    try {
                        player.seekTo(player.currentPosition)
                    } finally {
                        mendingSkip = false
                    }
                    if (verdict(controller, player) != null) {
                        // The TV is slow with this film, not with the skip.
                        skipMendUseless = true
                        if (tunnel) Tunnel.leave(controller)
                    }
                }
            }
        }
    }

    /** What is wrong with the picture; null when it is fine or nothing can be said. */
    private suspend fun verdict(controller: PlayerRuntimeController, player: ExoPlayer): Verdict? {
        val judge = Judge()
        repeat(MOST_LOOKS) {
            val counters = player.videoDecoderCounters?.apply { ensureUpdated() } ?: return null
            val shown = counters.renderedOutputBufferCount
            val dropped = counters.droppedBufferCount
            val from = player.currentPosition
            val playing = player.isPlaying && player.playbackParameters.speed == 1f
            delay(LOOK_MS)
            if (controller.exoPlayer !== player) return null
            // Another decoder counts from zero.
            if (player.videoDecoderCounters !== counters) return@repeat
            counters.ensureUpdated()
            val moved = player.currentPosition - from
            val found = judge.second(
                playing = playing && player.isPlaying && moved in LOOK_MS * 7 / 10..LOOK_MS * 2,
                shown = counters.renderedOutputBufferCount - shown,
                dropped = counters.droppedBufferCount - dropped
            )
            when (found) {
                Verdict.UNSURE -> Unit
                Verdict.FINE -> return null
                Verdict.NO_PICTURE, Verdict.SLOW -> return found
            }
        }
        return null
    }
}
