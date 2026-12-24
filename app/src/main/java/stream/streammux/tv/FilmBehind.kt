package stream.streammux.tv

import android.content.Context
import android.hardware.display.DisplayManager
import android.util.Log
import android.view.Display
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.graphics.graphicsLayer
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.viewModelScope
import androidx.media3.exoplayer.ExoPlayer
import androidx.navigation.NavBackStackEntry
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import com.nuvio.tv.core.player.TrailerPlayerPool
import com.nuvio.tv.data.local.FrameRateMatchingMode
import com.nuvio.tv.data.local.InternalPlayerEngine
import com.nuvio.tv.data.local.PlayerPreference
import com.nuvio.tv.data.local.PlayerSettingsDataStore
import com.nuvio.tv.domain.model.Meta
import com.nuvio.tv.domain.model.Stream
import com.nuvio.tv.domain.model.Video
import com.nuvio.tv.domain.model.resolveContentLanguage
import com.nuvio.tv.ui.navigation.LocalDetailChildOverlayVisible
import com.nuvio.tv.ui.navigation.Screen
import com.nuvio.tv.ui.screens.player.StreamSidecarSubtitles
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Named
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.OkHttpClient

/** What the player of a film goes by while nobody pressed Play on it. */
class FilmGate(val startAtMs: Long) {
    /** Picture and sound wait: the preview still has the decoder. */
    @Volatile var held = true
    /** Play was pressed: from here on this is a playback like any other. */
    @Volatile var watched = false
    /** The link goes on in the ordinary player: this one's end is not the viewer's. */
    @Volatile var handedOver = false
    /** What StreamMux knows this opening of the player by. */
    val session = PlayerPresence.newSession()

    companion object {
        private var next: Pair<String, FilmGate>? = null

        fun leave(url: String, gate: FilmGate) { next = url to gate }

        /** The gate left for the player of [url], once: Play opens the same link without one. */
        fun take(url: String?): FilmGate? {
            val gate = next?.takeIf { it.first == url }?.second
            next = null
            return gate
        }
    }
}

/**
 * The film itself behind its title's page. While the preview plays, the real player prepares the
 * film from the same scene, takes the preview's place, and Play only takes the page away from
 * before it. For StreamMux it is a play like any other, with its own screen of the plan; on the
 * TV it is one only once Play is pressed: until then it leaves no progress and no history.
 */
@HiltViewModel
class FilmBehind @Inject constructor(
    @ApplicationContext private val context: Context,
    private val open: OpenTitle,
    private val settings: PlayerSettingsDataStore,
    private val trailers: TrailerPlayerPool,
    @Named("addonPermissive") private val http: OkHttpClient
) : ViewModel() {
    internal enum class Step { NONE, PREPARING, COVERING, OPEN, SHOWN, WATCHED }

    internal var step by mutableStateOf(Step.NONE)
        private set
    internal var route by mutableStateOf<String?>(null)
        private set
    val watched get() = step == Step.WATCHED
    /** The film has the screen's picture, or is about to: the page stands as over a trailer. */
    val onScreen get() = step == Step.OPEN || step == Step.SHOWN || step == Step.WATCHED
    val shown get() = step == Step.SHOWN || step == Step.WATCHED
    /** The page's picture hides the change from the preview to the film. */
    val covering get() = step == Step.COVERING || step == Step.OPEN

    /** Ends the preview on the page. */
    internal var endPreview: () -> Unit = {}
    /** The page rests: nothing of it plays or searches while the film is watched. */
    internal var restPage: () -> Unit = {}

    private var videoId: String? = null
    private var link: String? = null
    private var gate: FilmGate? = null
    private var player: () -> ExoPlayer? = { null }
    private var onWatched: () -> Unit = {}
    private var otherwise: (() -> Unit)? = null
    private var pictureOut = false
    private var broken = false
    private var job: Job? = null
    private val calls = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val words = PlayerPresence.shortCalls(http)

    /** The search ended with [stream], which Play would open. */
    internal fun offer(meta: Meta, video: Video?, stream: Stream) {
        if (step != Step.NONE || BehindChoice.of(context).value != Behind.FILM) return
        val url = stream.getStreamUrl() ?: return
        if (PlayerPresence.addressOf(url, "ping") == null) return because("the link is not a play of StreamMux")
        job?.cancel()
        job = viewModelScope.launch { run(meta, video, stream, url) }
    }

    private suspend fun run(meta: Meta, video: Video?, stream: Stream, url: String) {
        val prefs = settings.playerSettings.first()
        // The film goes from the page to the player as it is: only our own player, on the screen's own mode.
        if (prefs.playerPreference != PlayerPreference.INTERNAL) return because("films open in ${prefs.playerPreference}")
        if (prefs.internalPlayerEngine == InternalPlayerEngine.MVP_PLAYER) return because("the player's engine is MPV")
        if (prefs.frameRateMatchingMode != FrameRateMatchingMode.OFF && screenModes() > 1) return because("the screen changes its rate for each film")
        // The list is ready and the preview plays: the person is watching.
        val preview = withTimeoutOrNull(PREVIEW_WAIT_MS) {
            var playing: TitlePreview? = null
            while (playing == null) {
                delay(LOOK_MS)
                playing = open.preview.value?.takeIf { it.metaId == meta.id && (trailers.positionOf(it.url) ?: 0L) > 0L }
            }
            playing
        } ?: return because("no preview plays")
        if (preview.resumesElsewhere) return because("where the person stopped is not known in time")
        fun sceneNow() = trailers.positionOf(preview.url)?.let { preview.atMs + it }

        videoId = video?.id ?: meta.id
        link = url
        step = Step.PREPARING
        val entry = FilmGate((sceneNow() ?: preview.atMs) + LEAD_MS)
        gate = entry
        // Said before the link opens; every screen of the plan may be in use, and only a Play takes one.
        val answer = PlayerPresence.pingOf(url, entry.session, Says.PAGE)?.let { PlayerPresence.ask(words, it).status }
        if (answer != 200 && answer != 204) { because("StreamMux answered $answer"); return drop() }
        because("preparing it from ${entry.startAtMs / 1000} s")
        FilmGate.leave(url, entry)
        StreamSidecarSubtitles.set(url, stream.subtitles)
        route = routeOf(meta, video, stream, url)

        val ready = withTimeoutOrNull(READY_WAIT_MS) {
            var moved = false
            while (!broken) {
                delay(LOOK_MS)
                val film = player() ?: continue
                val buffered = film.bufferedPosition - film.currentPosition
                if (buffered < ENOUGH_MS) continue
                val scene = sceneNow() ?: return@withTimeoutOrNull true
                val late = scene - film.currentPosition
                if (late > LATE_MS && !moved && film.bufferedPosition - scene > ENOUGH_MS) {
                    // The preview went past the scene the film waits at; that part is already here.
                    moved = true
                    film.seekTo(scene + COVER_MS + DECODER_MS)
                    continue
                }
                if (late >= -(COVER_MS + DECODER_MS)) return@withTimeoutOrNull true
            }
            false
        }
        if (ready != true) { because(if (broken) "its player failed" else "it took too long"); return close() }

        step = Step.COVERING
        delay(COVER_MS)
        step = Step.OPEN
        endPreview()
        trailers.yield() // one 4K decoder is all many TVs have
        entry.held = false
        val out = withTimeoutOrNull(PICTURE_WAIT_MS) { while (!pictureOut && !broken) delay(FRAME_MS); pictureOut } == true
        because(if (out) "it is on the screen" else "it showed no picture")
        if (!out) {
            val play = otherwise
            if (play != null) { handOver(); play() } else close()
            return
        }
        step = Step.SHOWN
        if (otherwise != null) return begin()
        delay(ALONE_MS)
        because("nobody pressed Play")
        close()
    }

    /** Why the film did, or did not, take the preview's place. */
    private fun because(what: String) { Log.i("FilmBehind", what) }

    private fun screenModes(): Int =
        (context.getSystemService(Context.DISPLAY_SERVICE) as? DisplayManager)?.getDisplay(Display.DEFAULT_DISPLAY)?.supportedModes?.size ?: 1

    /** The player of the film is on the page. */
    internal fun attach(player: () -> ExoPlayer?, onWatched: () -> Unit) {
        this.player = player
        this.onWatched = onWatched
    }

    /** How much a film wider than the screen grows to cover it. */
    internal fun cover(viewModel: com.nuvio.tv.ui.screens.player.PlayerViewModel): Float =
        if (shown) (viewModel.controller.videoAspectRatio / (16f / 9f)).coerceIn(1f, 1.4f) else 1f

    internal fun firstPicture() { pictureOut = true }

    internal fun failed() { if (!watched) broken = true; if (step == Step.SHOWN) close() }

    /**
     * Play was pressed on [id]. True when the film behind the page is what plays; when it cannot after
     * all, [open] plays it the ordinary way. False leaves it to the caller.
     */
    fun watch(id: String, open: () -> Unit): Boolean {
        if (watched) return true
        if (step == Step.NONE || id != videoId) { close(); return false }
        when (step) {
            Step.SHOWN -> begin()
            Step.COVERING, Step.OPEN -> otherwise = open
            // Its player is already on the way: the page leaves now, and the player shows its own start.
            else -> gate?.let { trailers.yield(); it.held = false; begin() } ?: run { handOver(); return false }
        }
        return true
    }

    private fun begin() {
        step = Step.WATCHED
        gate?.watched = true
        onWatched()
        restPage()
        job?.cancel()
    }

    /** The same link opens now in the ordinary player: what was prepared serves it. */
    fun handOver() {
        if (step == Step.NONE || watched) return
        gate?.handedOver = true
        gate?.held = true // its player goes; the ordinary one has the decoder
        drop()
    }

    /** The page was left, or nobody pressed Play: the film ends and its source is let go. */
    fun close() {
        if (watched) return
        // Its player says so too; this covers one that never came to be.
        val session = gate?.session
        if (step != Step.NONE && session != null) link?.let { PlayerPresence.closeOf(it, session) }?.let { calls.launch { PlayerPresence.ask(words, it) } }
        drop()
    }

    /** The person came back from the film to the page. */
    fun finish() = drop()

    private fun drop() {
        step = Step.NONE
        route = null
        gate = null
        link = null
        videoId = null
        otherwise = null
        pictureOut = false
        broken = false
        player = { null }
        onWatched = {}
        job?.cancel()
    }

    override fun onCleared() {
        close()
        super.onCleared()
    }

    internal companion object {
        /** How far ahead of the preview the film starts: about what it takes to get there. */
        const val LEAD_MS = 9_000L
        /** What must be on the TV before the preview gives its place up. */
        const val ENOUGH_MS = 5_000L
        const val LATE_MS = 1_500L
        const val COVER_MS = 260L
        const val DECODER_MS = 300L
        const val ALONE_MS = 60_000L
        const val PREVIEW_WAIT_MS = 60_000L
        const val READY_WAIT_MS = 90_000L
        const val PICTURE_WAIT_MS = 10_000L
        const val LOOK_MS = 100L
        const val FRAME_MS = 16L

        fun routeOf(meta: Meta, video: Video?, stream: Stream, url: String): String = Screen.Player.createRoute(
            streamUrl = url,
            title = meta.name,
            streamName = stream.name ?: stream.addonName,
            year = meta.releaseInfo.takeIf { video == null },
            headers = stream.behaviorHints?.proxyHeaders?.request,
            contentId = meta.id,
            contentType = meta.apiType,
            contentName = meta.name,
            poster = video?.thumbnail ?: meta.poster,
            backdrop = meta.backdropUrl,
            logo = meta.logo,
            videoId = video?.id ?: meta.id,
            season = video?.season,
            episode = video?.episode,
            episodeTitle = video?.title,
            bingeGroup = stream.behaviorHints?.bingeGroup,
            autoPlayNav = true,
            filename = stream.behaviorHints?.filename,
            videoHash = stream.behaviorHints?.videoHash,
            videoSize = stream.behaviorHints?.videoSize,
            addonName = stream.addonName,
            addonLogo = stream.addonLogo,
            streamDescription = stream.description,
            contentLanguage = meta.resolveContentLanguage(),
            audioDelayMs = stream.behaviorHints?.audioDelayMs,
            audioDelayLanguage = stream.behaviorHints?.audioDelayLanguage,
            streamType = stream.declaredType
        )

        /** A film behind a page has the screen; the app shows nothing of its own over it. */
        var playing by mutableStateOf(false)
        var watching by mutableStateOf(false)
    }
}

internal val LocalFilmBehind = staticCompositionLocalOf<FilmBehind?> { null }

private const val EMPTY = "film_none"

/** The player of the film under the page of its title. Play fades the page and hands the remote to the player. */
@OptIn(ExperimentalComposeUiApi::class)
@Composable
internal fun FilmUnderPage(film: FilmBehind, player: @Composable (NavBackStackEntry) -> Unit, page: @Composable () -> Unit) {
    val nav = rememberNavController()
    val route = film.route
    LaunchedEffect(route) {
        if (route != null) nav.navigate(route) else nav.popBackStack(EMPTY, inclusive = false)
    }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    DisposableEffect(lifecycle, film) {
        val gone = LifecycleEventObserver { _, event -> if (event == Lifecycle.Event.ON_PAUSE) film.close() }
        lifecycle.addObserver(gone)
        onDispose { lifecycle.removeObserver(gone) }
    }
    val childOver = LocalDetailChildOverlayVisible.current
    LaunchedEffect(childOver) { if (childOver) film.close() }
    DisposableEffect(film.onScreen, film.watched) {
        FilmBehind.playing = film.onScreen
        FilmBehind.watching = film.watched
        onDispose { FilmBehind.playing = false; FilmBehind.watching = false }
    }
    val pageAlpha = animateFloatAsState(if (film.watched) 0f else 1f, tween(if (film.watched) 350 else 0), label = "pageOverFilm")
    Box(Modifier.fillMaxSize()) {
        Box(
            Modifier.fillMaxSize()
                .focusProperties { onEnter = { if (!film.watched) cancelFocusChange() } }
                .focusGroup()
        ) {
            NavHost(
                navController = nav, startDestination = EMPTY, modifier = Modifier.fillMaxSize(),
                enterTransition = { EnterTransition.None }, exitTransition = { ExitTransition.None },
                popEnterTransition = { EnterTransition.None }, popExitTransition = { ExitTransition.None }
            ) {
                composable(EMPTY) {}
                composable(Screen.Player.route) { player(it) }
            }
        }
        Box(
            Modifier.fillMaxSize()
                .graphicsLayer { alpha = pageAlpha.value }
                .drawWithContent { if (pageAlpha.value > 0f) drawContent() }
                .focusProperties { onEnter = { if (film.watched) cancelFocusChange() } }
                .focusGroup()
        ) {
            CompositionLocalProvider(LocalFilmBehind provides film) { page() }
        }
    }
}
