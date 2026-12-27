package stream.streammux.tv

import android.util.Log
import androidx.media3.exoplayer.ExoPlayer
import com.nuvio.tv.ui.screens.player.PlayerViewModel
import kotlinx.coroutines.delay

/** What a film's player goes by while something else has the screen: the page of its title, or its light version. */
interface FilmAhead {
    /** Play was pressed on it. */
    val watched: Boolean
    /** The film has the screen's picture, or is about to. */
    val onScreen: Boolean
    /** Play was pressed and the film is not ready: the light version plays, and the film takes over at the same scene. */
    val continuing: Boolean
    /** The light version has its picture on the screen. */
    val previewSeen: Boolean
    /** The person paused the light version. */
    val paused: Boolean
    /** The light version's last picture, over the change to the film. */
    val still: Still?

    fun attach(player: () -> ExoPlayer?, save: (Long) -> Unit, onWatched: () -> Unit)
    fun cover(viewModel: PlayerViewModel): Float = 1f
    fun firstPicture()
    fun failed()
    fun pauseOrGoOn()
}

/** The film, held at a scene ahead, and the light version that plays towards it. */
internal object Meeting {
    /** What must be on the TV before the light version gives its place up. */
    const val ENOUGH_MS = 5_000L
    /** How far ahead of the light version the film starts: about what it takes to get there. */
    const val LEAD_MS = 9_000L
    /** The light version's sound fades and its last picture is taken: the film goes on from that very scene. */
    const val LAG_MS = 250L
    const val FADE_MS = 200L
    const val OFF_MS = 150L
    private const val AHEAD_MS = 400L
    private const val SEEKS = 4
    private const val LOOK_MS = 100L
    private const val FRAME_MS = 16L

    sealed interface Next {
        data object Wait : Next
        data object Now : Next
        data class Seek(val toMs: Long) : Next
    }

    /** [scene] is what the light version shows, [at] where the film waits, [upTo] what it holds. */
    fun next(scene: Long, at: Long, upTo: Long, lag: Long, seeks: Int): Next {
        val late = scene + lag - at
        return when {
            // The light version went past the film. That part is here already, or will be.
            late > OFF_MS && seeks < SEEKS -> if (upTo - scene > ENOUGH_MS + lag + AHEAD_MS) Next.Seek(scene + lag + AHEAD_MS) else Next.Wait
            late < 0 || upTo - at < ENOUGH_MS -> Next.Wait
            else -> Next.Now
        }
    }

    /** Waits until the film can take over: true, or false once [until] says it is over. */
    suspend fun await(player: () -> ExoPlayer?, scene: () -> Long?, paused: () -> Boolean, lag: () -> Long, until: () -> Boolean): Boolean {
        var seeks = 0
        while (!until()) {
            val film = player()
            val now = scene()
            var near = false
            if (film != null && now != null && !paused()) when (val next = next(now, film.currentPosition, film.bufferedPosition, lag(), seeks)) {
                Next.Now -> return true
                is Next.Seek -> { seeks++; film.seekTo(next.toMs) }
                Next.Wait -> near = film.currentPosition - lag() - now in 0..LOOK_MS * 2
            }
            delay(if (near) FRAME_MS else LOOK_MS)
        }
        return false
    }

    /** The light version ended first: the film does not repeat what was seen. */
    fun catchUp(film: ExoPlayer?, scene: Long) {
        if (film != null && scene - film.currentPosition > 1_000L) film.seekTo(scene)
    }

    suspend fun fadeIn(film: ExoPlayer, loud: Float) {
        for (part in 1..8) {
            runCatching { film.volume = loud * part / 8f }
            delay(FADE_MS / 8)
        }
    }

    fun say(what: String) { Log.i("FilmBehind", what) }
}
