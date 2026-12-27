package stream.streammux.tv

import android.content.Context
import androidx.activity.ComponentActivity
import androidx.activity.compose.LocalActivity
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.media3.exoplayer.ExoPlayer
import com.nuvio.tv.core.player.BackgroundTrailerController
import com.nuvio.tv.core.player.BackgroundTrailerRequest
import com.nuvio.tv.core.player.TrailerPlayerPool
import com.nuvio.tv.data.local.PlayerSettingsDataStore
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Play, wherever it was pressed. The loading screen looks for the film and the player prepares it;
 * the title's light version, when it is ready first, plays from the second they start at, across
 * both screens, and the film takes over at the same scene. When the film is ready first it just starts.
 */
@Singleton
class LightStart @Inject constructor(
    @ApplicationContext private val context: Context,
    private val open: OpenTitle,
    private val settings: PlayerSettingsDataStore,
    private val trailers: TrailerPlayerPool,
    private val behind: BackgroundTrailerController
) : FilmAhead {
    /** One press of Play: the screen [owner] looks for its film. */
    private class Play(val owner: Any, val videoId: String, val save: suspend (Long) -> Unit) {
        /** Where a light version seen before, on the title's page, had got to. */
        var from: Long? = null
        var gate: FilmGate? = null
        var attached = false
        /** No light version comes anymore. */
        var alone = false
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var play: Play? = null
    private var look: Job? = null
    private var bring: Job? = null
    private var light: TitlePreview? = null
    private var scene = 0L
    private var player: () -> ExoPlayer? = { null }
    private var pictureOut = false

    override val watched get() = true
    override var onScreen by mutableStateOf(true)
        private set
    override var continuing by mutableStateOf(false)
        private set
    override val previewSeen get() = continuing
    override var paused by mutableStateOf(false)
        private set
    override var still by mutableStateOf<Still?>(null)
        private set

    /**
     * [owner] is about to search for the title. True when the light version was asked for, or is still
     * coming from the title's page. [save] keeps where the person was, until the player can.
     */
    suspend fun expect(owner: Any, metaId: String, videoId: String, save: suspend (Long) -> Unit, stoppedAt: suspend () -> Long?): Boolean {
        if (play?.owner === owner) return true
        end()
        FilmBehind.cannot(settings, context)?.let { Meeting.say("no light version: $it"); return false }
        val mine = Play(owner, videoId, save)
        open.reached(videoId)?.let { mine.from = it.atMs; mine.alone = true }
        val from = if (mine.alone) null else stoppedAt()
        play = mine
        if (from == null) { mine.alone = true; return false }
        open.enter(metaId, videoId, from, play = true)
        look = scope.launch { watchFor(mine) }
        return true
    }

    /** The light version comes: it takes the screen, whichever has it now. */
    private suspend fun watchFor(mine: Play) {
        val preview = open.preview.first { it != null && it.play && it.videoId == mine.videoId } ?: return
        if (mine.alone) return
        light = preview
        scene = preview.atMs
        Meeting.say("the light version starts at ${preview.atMs} ms")
        ask()
        val seen = withTimeoutOrNull(START_MS) { while (!behind.isRendering(preview.url)) delay(LOOK_MS); true } == true
        if (light !== preview) return
        if (!seen) { Meeting.say("the light version did not start"); return leaveLight() }
        paused = false
        continuing = true
        FilmBehind.playing = true
        while (light === preview) {
            now()
            delay(LOOK_MS)
        }
    }

    private fun now(): Long? {
        val preview = light ?: return null
        return trailers.positionOf(preview.url)?.let { preview.atMs + it }?.takeIf { it >= scene }?.also { scene = it }
    }

    private fun ask() {
        val preview = light ?: return
        behind.update(OWNER, BackgroundTrailerRequest(
            videoUrl = preview.url, audioUrl = null, isPaused = paused, cropToFill = false, autoCropLetterbox = false,
            onEnded = {
                if (light === preview) {
                    Meeting.say("the light version ended before the film was ready")
                    leaveLight()
                }
            }
        ))
    }

    /** The light version leaves the screen; the film goes on by itself. */
    private fun leaveLight() {
        if (light == null) return
        now()
        if (continuing) play?.from = scene
        play?.alone = true
        light = null
        continuing = false
        paused = false
        FilmBehind.playing = false
        behind.update(OWNER, null)
        behind.release(OWNER)
        open.endPlay()
    }

    /** The search of [owner] ended with [url], and the player opens it now. */
    fun hand(owner: Any, url: String?) {
        val mine = play?.takeIf { it.owner === owner && it.gate == null } ?: return
        if (url == null || PlayerPresence.addressOf(url, "ping") == null) return end()
        val preview = light
        val start = if (continuing && preview != null) (scene + Meeting.LEAD_MS).coerceAtMost(maxOf(scene, preview.atMs + FilmBehind.PREVIEW_MS)) else mine.from
        val gate = FilmGate(start, play = true)
        mine.gate = gate
        onScreen = false
        pictureOut = false
        FilmGate.leave(url, gate)
        bring = scope.launch { bring(mine, gate) }
    }

    private suspend fun bring(mine: Play, gate: FilmGate) {
        val attached = withTimeoutOrNull(ATTACH_MS) { while (!mine.attached) delay(LOOK_MS); true } == true
        if (!attached) return end()
        // Whichever is ready first starts.
        while (!continuing) {
            val film = player()
            if (mine.alone || open.none.value == mine.videoId || film != null && film.bufferedPosition - film.currentPosition >= FIRST_MS) return showFilm(gate)
            delay(LOOK_MS)
        }
        if (!Meeting.await({ player() }, ::now, { paused }, { Meeting.LAG_MS }) { !continuing }) return showFilm(gate)

        val url = light?.url ?: return showFilm(gate)
        val film = player() ?: return showFilm(gate)
        val loud = film.volume
        trailers.fadeOut(url, Meeting.FADE_MS)
        still = withTimeoutOrNull(STILL_WAIT_MS) { Still.of(trailers.surface?.get()) }
        val off = film.currentPosition - (now() ?: scene)
        film.volume = 0f
        delay(2 * FRAME_MS)
        look?.cancel()
        light = null
        onScreen = true
        behind.update(OWNER, null)
        behind.release(OWNER)
        trailers.yield() // one 4K decoder is all many TVs have
        gate.held = false
        val out = withTimeoutOrNull(PICTURE_WAIT_MS) { while (!pictureOut) delay(FRAME_MS); true } == true
        Meeting.say(if (out) "the film took over, $off ms from the scene" else "the film showed no picture in time")
        scope.launch { Meeting.fadeIn(film, loud) }
        over()
    }

    private fun showFilm(gate: FilmGate) {
        val seen = play?.from
        Meeting.say(if (seen == null) "the film was ready first" else "the film goes on alone from $seen ms")
        leaveLight()
        if (seen != null) Meeting.catchUp(player(), seen)
        trailers.yield()
        onScreen = true
        gate.held = false
        over()
    }

    /** The film plays: nothing of its start is left. */
    private fun over() {
        continuing = false
        paused = false
        still = null
        FilmBehind.playing = false
        look?.cancel()
        play = null
        player = { null }
        save = {}
        open.endPlay()
    }

    /** Play was given up, or something else takes the screen. */
    private fun end() {
        look?.cancel()
        bring?.cancel()
        leaveLight()
        play?.gate?.held = false
        onScreen = true
        over()
    }

    /** The loading screen of [owner] is gone. */
    fun left(owner: Any) { if (play?.owner === owner && play?.gate == null) end() }

    /** The player of [gate] is gone. */
    fun left(gate: FilmGate?) { if (gate != null && play?.gate === gate) end() }

    private var save: (Long) -> Unit = {}

    override fun attach(player: () -> ExoPlayer?, save: (Long) -> Unit, onWatched: () -> Unit) {
        val mine = play?.takeIf { it.gate != null } ?: return
        this.player = player
        this.save = save
        mine.attached = true
    }

    override fun firstPicture() { pictureOut = true }

    /** The player shows its error: over nothing else. */
    override fun failed() {
        val gate = play?.gate ?: return
        if (gate.held) { bring?.cancel(); showFilm(gate) }
    }

    override fun pauseOrGoOn() {
        if (still != null || light == null) return
        paused = !paused
        ask()
    }

    /** The person leaves while the light version plays: where they were is kept. */
    fun giveUp() {
        if (continuing) { now(); keep() }
        end()
    }

    private fun keep() {
        val mine = play ?: return
        val at = maxOf(scene, light?.stoppedAtMs ?: 0L)
        if (mine.attached) save(at) else scope.launch { mine.save(at) }
    }

    /** The app left the screen: on its return the film goes on by itself. */
    internal fun away() {
        if (!continuing) return
        now()
        keep()
        val gate = play?.gate ?: return leaveLight()
        bring?.cancel()
        leaveLight()
        showFilm(gate)
    }

    private companion object {
        const val OWNER = "light_start"
        /** With this much of it on the TV, the film starts as ever. */
        const val FIRST_MS = 1_000L
        const val START_MS = 6_000L
        const val ATTACH_MS = 10_000L
        const val STILL_WAIT_MS = 400L
        const val PICTURE_WAIT_MS = 10_000L
        const val LOOK_MS = 50L
        const val FRAME_MS = 16L
    }
}

/** What shows over the light version, and over its change to the film. */
@Composable
internal fun LightOver(start: LightStart, onBack: () -> Unit) {
    val activity = LocalActivity.current as? ComponentActivity
    DisposableEffect(activity) {
        val gone = LifecycleEventObserver { _, event -> if (event == Lifecycle.Event.ON_PAUSE) start.away() }
        activity?.lifecycle?.addObserver(gone)
        onDispose { activity?.lifecycle?.removeObserver(gone) }
    }
    Box(Modifier.fillMaxSize()) { FilmOnItsWay(start) { start.giveUp(); onBack() } }
}

/** The loading screen while the light version plays: only what stands over it. */
@Composable
internal fun LightOnly(start: LightStart, onBack: () -> Unit) {
    val remote = remember { FocusRequester() }
    LaunchedEffect(Unit) { runCatching { remote.requestFocus() } }
    Box(
        Modifier.fillMaxSize().focusRequester(remote)
            .onPreviewKeyEvent { start.continuing && keyWhileContinuing(start, it.nativeKeyEvent) { start.giveUp(); onBack() } }
            .focusable()
    ) { LightOver(start, onBack) }
}
