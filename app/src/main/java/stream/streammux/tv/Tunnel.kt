package stream.streammux.tv

import android.content.Context
import android.os.Build
import android.util.Log
import androidx.media3.common.C
import androidx.media3.common.PlaybackException
import androidx.media3.exoplayer.ExoPlayer
import com.nuvio.tv.ui.screens.player.AspectMode
import com.nuvio.tv.ui.screens.player.PlayerRuntimeController
import com.nuvio.tv.ui.screens.player.scheduleDeferredPlayerReinitialize
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Films shown by the TV itself ("tunneling"): the TV pairs each picture with its sound, and the app
 * only hands it the film. A TV that cannot do it goes back to the ordinary way on its own.
 */
internal object Tunnel {
    private const val KEY = "no_picture"
    /** How long the sound may play before the first picture. */
    const val NO_PICTURE_MS = 4_000L
    private const val LOOK_MS = 250L

    private fun kept(context: Context) = context.applicationContext.getSharedPreferences("tunnel", Context.MODE_PRIVATE)

    /** False on a TV that once showed no picture this way, until its system changes. */
    fun worksOn(context: Context): Boolean = kept(context).getString(KEY, null) != Build.FINGERPRINT

    fun failedOn(context: Context) = kept(context).edit().putString(KEY, Build.FINGERPRINT).apply()

    /** The TV neither stretches the picture nor changes the speed of a film it shows by itself. */
    fun fits(speed: Float, aspect: AspectMode): Boolean = speed == 1f && aspect == AspectMode.ORIGINAL

    /** Errors that a TV unable to tunnel gives for a film that is fine. */
    fun mayCause(code: Int): Boolean = code in DECODER_ERRORS || code in SOUND_ERRORS

    private val DECODER_ERRORS = PlaybackException.ERROR_CODE_DECODER_INIT_FAILED..PlaybackException.ERROR_CODE_DECODING_RESOURCES_RECLAIMED
    private val SOUND_ERRORS = PlaybackException.ERROR_CODE_AUDIO_TRACK_INIT_FAILED..PlaybackException.ERROR_CODE_AUDIO_TRACK_OFFLOAD_INIT_FAILED

    /** The film started this way: the sound that plays with no picture ends it. */
    fun watch(controller: PlayerRuntimeController, player: ExoPlayer) = with(controller) {
        tunnelWatch?.cancel()
        tunnelWatch = scope.launch {
            var played = 0L
            while (!pictureSeen && played < NO_PICTURE_MS) {
                delay(LOOK_MS)
                if (exoPlayer !== player || tunnelLeft) return@launch
                if (player.isPlaying) played += LOOK_MS
            }
            if (pictureSeen) return@launch
            Log.w("Tunnel", "no picture after ${played}ms of sound")
            failedOn(context)
            leave(controller)
        }
    }

    /** From here on this player shows its films the ordinary way; the one that plays goes on where it is. */
    fun leave(controller: PlayerRuntimeController) = with(controller) {
        tunnelLeft = true
        if (!_uiState.value.tunnelingEnabled) return@with
        _uiState.update { it.copy(tunnelingEnabled = false) }
        trackSelector?.let { it.setParameters(it.buildUponParameters().setTunnelingEnabled(false)) }
    }

    /** True when the film starts again the ordinary way, for an error this way may have caused. */
    fun startsAgain(controller: PlayerRuntimeController, error: PlaybackException, positionMs: Long): Boolean = with(controller) {
        if (!_uiState.value.tunnelingEnabled || !mayCause(error.errorCode)) return false
        Log.w("Tunnel", "starts again without it: ${error.errorCodeName}")
        tunnelLeft = true
        // Only a film that never showed a picture says something about the TV, and only if it then plays.
        tunnelSuspected = !pictureSeen
        scheduleDeferredPlayerReinitialize(fromPositionMs = positionMs)
        true
    }

    /** The player says a film shown by the TV has started before its picture is out. */
    suspend fun awaitPicture(controller: PlayerRuntimeController) {
        withTimeoutOrNull(NO_PICTURE_MS) {
            while (controller._uiState.value.tunnelingEnabled && !controller.pictureSeen) delay(16)
        }
    }

    fun firstPicture(controller: PlayerRuntimeController) = with(controller) {
        pictureSeen = true
        if (tunnelSuspected) {
            tunnelSuspected = false
            failedOn(context)
        }
    }

    /** The screen may take the film's own rate, when it can without going dark. */
    fun rateHint(appChangesRate: Boolean): Int =
        if (appChangesRate) C.VIDEO_CHANGE_FRAME_RATE_STRATEGY_OFF else C.VIDEO_CHANGE_FRAME_RATE_STRATEGY_ONLY_IF_SEAMLESS
}
