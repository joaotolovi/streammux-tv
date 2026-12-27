package stream.streammux.tv

import android.content.Context
import android.hardware.display.DisplayManager
import android.os.SystemClock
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
import androidx.compose.ui.input.key.onPreviewKeyEvent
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
import com.nuvio.tv.core.player.BackgroundTrailerController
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
class FilmGate(
    /** The scene the light version leads to; null leaves the start to the player, which knows where the person stopped. */
    val startAtMs: Long?,
    /** Play was pressed before the film had a player: it is a playback from the start, only its picture waits. */
    val play: Boolean = false
) {
    /** Picture and sound wait: the preview still has the decoder. */
    @Volatile var held = true
    /** Play was pressed: from here on this is a playback like any other. */
    @Volatile var watched = play
    /** The link goes on in the ordinary player: this one's end is not the viewer's. */
    @Volatile var handedOver = false
    private var started = false
    /** Where the player starts, once: a player built anew goes by what the person watched. */
    fun start(): Long? {
        if (if (play) started else watched) return null
        started = true
        return startAtMs
    }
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
    private val behind: BackgroundTrailerController,
    @Named("addonPermissive") private val http: OkHttpClient
) : ViewModel(), FilmAhead {
    internal enum class Step { NONE, PREPARING, COVERING, OPEN, SHOWN, WATCHED }

    internal var step by mutableStateOf(Step.NONE)
        private set
    internal var route by mutableStateOf<String?>(null)
        private set
    override val watched get() = step == Step.WATCHED
    /** The film has the screen's picture, or is about to: the page stands as over a trailer. */
    override val onScreen get() = step == Step.OPEN || step == Step.SHOWN || step == Step.WATCHED
    val shown get() = step == Step.SHOWN || step == Step.WATCHED
    /** The page's picture hides the change from the preview to the film. */
    val covering get() = step == Step.COVERING || step == Step.OPEN

    /**
     * Play was pressed and the film is not ready: the preview goes on in its place, without the page,
     * until the film takes over at the same scene.
     */
    override var continuing by mutableStateOf(false)
        private set
    /** The person paused the preview that goes on. */
    override var paused by mutableStateOf(false)
        private set
    /** The preview's last picture, over the change to the film. */
    override var still by mutableStateOf<Still?>(null)
        private set

    /** The preview that goes on has its picture on the screen: until then the page stays. */
    override var previewSeen by mutableStateOf(false)
        private set

    /** Plays the preview the page kept, in the trailer's place. */
    internal var startPreview: () -> Unit = {}
    /** Ends the preview on the page. */
    internal var endPreview: () -> Unit = {}
    /** The page rests: nothing of it plays or searches while the film is watched. */
    internal var restPage: () -> Unit = {}

    private var videoId: String? = null
    private var link: String? = null
    private var gate: FilmGate? = null
    private var player: () -> ExoPlayer? = { null }
    private var save: (Long) -> Unit = {}
    private var onWatched: () -> Unit = {}
    /** What the light version showed last. */
    private var scene = 0L
    /** The title whose light version goes on. */
    private var going: String? = null
    private var otherwise: (() -> Unit)? = null
    private var pictureOut = false
    private var broken = false
    private var job: Job? = null
    private var lookout: Job? = null
    /** The title whose film was offered already: a Play on it has nothing more to wait for. */
    private var offered: String? = null
    /** What Play would open, on a page that shows the trailer: it is prepared only once Play is pressed. */
    private class Offer(val id: String, val meta: Meta, val video: Video?, val stream: Stream, val url: String)
    private var kept: Offer? = null
    private val calls = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val words = PlayerPresence.shortCalls(http)

    /** The page's preview, as the screen sees it: the button opens when it comes. */
    private var ready by mutableStateOf<TitlePreview?>(null)
    init { viewModelScope.launch { open.preview.collect { ready = it } } }

    /** The search ended with [stream], which Play would open. */
    internal fun offer(meta: Meta, video: Video?, stream: Stream) {
        val id = video?.id ?: meta.id
        offered = id
        val choice = BehindChoice.of(context).value
        if (step != Step.NONE || choice == Behind.NOTHING) return
        val url = stream.getStreamUrl()
        if (url == null || PlayerPresence.addressOf(url, "ping") == null) { because("the link is not a play of StreamMux"); return ordinary() }
        val offer = Offer(id, meta, video, stream, url)
        if (choice == Behind.TRAILER && !continuing) kept = offer else prepare(offer)
    }

    private fun prepare(offer: Offer) {
        kept = null
        job?.cancel()
        job = viewModelScope.launch {
            run(offer)
            // Whatever kept the film from starting here, the person who pressed Play is waiting.
            if (continuing) ordinary()
        }
    }

    /** The search for [id] ended with nothing to play here. */
    internal fun nothing(id: String) {
        offered = id
        if (step == Step.NONE) ordinary()
    }

    private suspend fun run(offer: Offer) {
        val meta = offer.meta
        val video = offer.video
        val stream = offer.stream
        val url = offer.url
        cannot(settings, context)?.let { return because(it) }
        // The list is ready and the preview plays: the person is watching.
        val preview = withTimeoutOrNull(PREVIEW_WAIT_MS) {
            var playing: TitlePreview? = null
            while (playing == null) {
                delay(LOOK_MS)
                playing = open.preview.value?.takeIf { it.metaId == meta.id && (trailers.positionOf(it.url) ?: 0L) > 0L }
            }
            playing
        } ?: run {
            // The page shows its trailer: a light version that still comes waits for Play.
            kept = offer
            return because("no preview plays")
        }
        fun sceneNow() = trailers.positionOf(preview.url)?.let { preview.atMs + it }

        videoId = video?.id ?: meta.id
        link = url
        step = Step.PREPARING
        // Not past the end of the preview: the scene would jump there.
        val entry = FilmGate(((sceneNow() ?: preview.atMs) + Meeting.LEAD_MS).coerceAtMost(preview.atMs + PREVIEW_MS))
        gate = entry
        // Said before the link opens; every screen of the plan may be in use, and only a Play takes one.
        val answer = PlayerPresence.pingOf(url, entry.session, Says.PAGE)?.let { PlayerPresence.ask(words, it).status }
        if (answer != 200 && answer != 204) { because("StreamMux answered $answer"); return if (continuing) ordinary() else drop() }
        because("preparing it from ${(entry.startAtMs ?: 0L) / 1000} s")
        FilmGate.leave(url, entry)
        StreamSidecarSubtitles.set(url, stream.subtitles)
        route = routeOf(meta, video, stream, url)

        var limit = SystemClock.elapsedRealtime() + READY_WAIT_MS
        // Before Play the page's picture covers the change, and the scene goes on under it.
        val ready = Meeting.await({ player() }, ::sceneNow, { paused }, { if (continuing) Meeting.LAG_MS else COVER_MS + DECODER_MS }) {
            val at = SystemClock.elapsedRealtime()
            if (paused) limit = at + READY_WAIT_MS
            broken || at > limit
        }
        if (!ready) { because(if (broken) "its player failed" else "it took too long"); return if (continuing) ordinary() else close() }

        step = Step.COVERING
        val film = player()
        val loud = if (continuing) film?.volume else null
        if (continuing) {
            trailers.fadeOut(preview.url, Meeting.FADE_MS)
            still = withTimeoutOrNull(STILL_WAIT_MS) { Still.of(trailers.surface?.get()) }
            loud?.let { film?.volume = 0f }
            delay(2 * FRAME_MS)
        } else delay(COVER_MS)
        step = Step.OPEN
        endPreview()
        trailers.yield() // one 4K decoder is all many TVs have
        entry.held = false
        val out = withTimeoutOrNull(PICTURE_WAIT_MS) { while (!pictureOut && !broken) delay(FRAME_MS); pictureOut } == true
        because(if (out) "it is on the screen" else "it showed no picture")
        if (loud != null && film != null) viewModelScope.launch { Meeting.fadeIn(film, loud) }
        if (!out) return if (otherwise != null) ordinary() else close()
        step = Step.SHOWN
        if (otherwise != null) return begin()
        delay(ALONE_MS)
        because("nobody pressed Play")
        close()
    }

    /** Why the film did, or did not, take the preview's place. */
    private fun because(what: String) = Meeting.say(what)

    /** The player of the film is on the page. */
    override fun attach(player: () -> ExoPlayer?, save: (Long) -> Unit, onWatched: () -> Unit) {
        this.player = player
        this.save = save
        this.onWatched = onWatched
    }

    /** How much a film wider than the screen grows to cover it. */
    override fun cover(viewModel: com.nuvio.tv.ui.screens.player.PlayerViewModel): Float =
        if (shown) (viewModel.controller.videoAspectRatio / (16f / 9f)).coerceIn(1f, 1.4f) else 1f

    override fun firstPicture() { pictureOut = true }

    override fun failed() { if (!watched) broken = true; if (step == Step.SHOWN) close() }

    /** The title [id] can start with its light version. */
    fun canContinue(id: String): Boolean {
        val preview = ready?.takeIf { it == open.preview.value } ?: return false
        if (preview.videoId != id || preview.play) return false
        return when (step) {
            Step.NONE -> offered != id || kept?.id == id || job?.isActive == true
            Step.PREPARING -> true
            else -> false
        }
    }

    private fun goOn(open: () -> Unit) {
        because("Play goes on with the preview")
        otherwise = open
        continuing = true
        paused = false
        lookout?.cancel()
        val preview = this.open.preview.value
        previewSeen = behind.isRendering(preview?.url)
        if (!previewSeen) startPreview()
        kept?.takeIf { it.id == preview?.videoId && step == Step.NONE && job?.isActive != true }?.let(::prepare)
        scene = preview?.atMs ?: 0L
        going = preview?.videoId
        lookout = viewModelScope.launch {
            val seen = previewSeen || withTimeoutOrNull(PREVIEW_START_MS) { while (!behind.isRendering(preview?.url)) delay(LOOK_MS); true } == true
            if (!seen && continuing) { because("the preview did not start"); return@launch ordinary() }
            previewSeen = true
            // The preview is short: past its end the player's own loading screen says what goes on.
            while (continuing && preview != null && this@FilmBehind.open.preview.value == preview) {
                trailers.positionOf(preview.url)?.let { scene = maxOf(scene, preview.atMs + it) }
                delay(LOOK_MS)
            }
            if (!continuing || step == Step.COVERING || step == Step.OPEN || step == Step.SHOWN) return@launch
            because("the preview ended before the film was ready")
            val entry = gate
            if (step == Step.PREPARING && entry != null && route != null) {
                Meeting.catchUp(player(), scene)
                trailers.yield()
                entry.held = false
                begin()
            } else ordinary()
        }
    }

    /** The film cannot come behind the preview: what was pressed opens as ever. */
    private fun ordinary() {
        val play = otherwise ?: return
        (going ?: videoId ?: offered)?.let { id ->
            // Part of it was seen: the film goes on from there instead of showing it again.
            if (continuing && previewSeen) open.reach(id, scene)
            open.passOn(id)
        }
        if (step != Step.NONE) handOver() else drop()
        play()
    }

    /** OK or play/pause while the preview goes on. */
    override fun pauseOrGoOn() { if (step == Step.NONE || step == Step.PREPARING) paused = !paused }

    /** Back while the preview goes on: the page again, with the preview behind it. */
    internal fun backToPage() {
        if (step != Step.NONE && step != Step.PREPARING) return
        if (previewSeen) save(maxOf(scene, open.preview.value?.stoppedAtMs ?: 0L))
        lookout?.cancel()
        otherwise = null
        continuing = false
        paused = false
    }

    /**
     * Play was pressed on [id]. True when the film behind the page is what plays; when it cannot after
     * all, [open] plays it the ordinary way. False leaves it to the caller.
     */
    fun watch(id: String, open: () -> Unit): Boolean {
        if (watched || continuing) return true
        if (canContinue(id)) { goOn(open); return true }
        if (step == Step.NONE || id != videoId) { close(); this.open.passOn(id); return false }
        when (step) {
            Step.SHOWN -> begin()
            Step.COVERING, Step.OPEN -> otherwise = open
            // Its player is already on the way: the page leaves now, and the player shows its own start.
            else -> gate?.let { trailers.yield(); it.held = false; begin() } ?: run { handOver(); this.open.passOn(id); return false }
        }
        return true
    }

    private fun begin() {
        step = Step.WATCHED
        continuing = false
        paused = false
        still = null
        lookout?.cancel()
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
        going = null
        otherwise = null
        continuing = false
        paused = false
        still = null
        lookout?.cancel()
        pictureOut = false
        broken = false
        player = { null }
        save = {}
        onWatched = {}
        job?.cancel()
    }

    override fun onCleared() {
        close()
        super.onCleared()
    }

    internal companion object {
        const val COVER_MS = 260L
        const val DECODER_MS = 300L
        const val ALONE_MS = 60_000L
        /** What StreamMux sends of the film, less a little. */
        const val PREVIEW_MS = 57_000L
        const val STILL_WAIT_MS = 400L
        /** The preview is ready before Play is offered: past this it is not coming. */
        const val PREVIEW_START_MS = 5_000L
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

        /** What keeps a film from taking over from its light version: only our own player does, on the screen's own mode. */
        internal suspend fun cannot(settings: PlayerSettingsDataStore, context: Context): String? {
            val prefs = settings.playerSettings.first()
            return when {
                prefs.playerPreference != PlayerPreference.INTERNAL -> "films open in ${prefs.playerPreference}"
                prefs.internalPlayerEngine == InternalPlayerEngine.MVP_PLAYER -> "the player's engine is MPV"
                prefs.frameRateMatchingMode != FrameRateMatchingMode.OFF && screenModes(context) > 1 -> "the screen changes its rate for each film"
                else -> null
            }
        }

        private fun screenModes(context: Context): Int =
            (context.getSystemService(Context.DISPLAY_SERVICE) as? DisplayManager)?.getDisplay(Display.DEFAULT_DISPLAY)?.supportedModes?.size ?: 1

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
    // Without the page: the film, or the preview that goes on until it comes.
    val alone = film.watched || film.continuing && film.previewSeen
    DisposableEffect(film.onScreen, alone) {
        FilmBehind.playing = film.onScreen || alone
        FilmBehind.watching = film.watched
        onDispose { FilmBehind.playing = false; FilmBehind.watching = false }
    }
    val pageAlpha = animateFloatAsState(if (alone) 0f else 1f, tween(if (alone || !film.onScreen) 350 else 0), label = "pageOverFilm")
    Box(Modifier.fillMaxSize().onPreviewKeyEvent { film.continuing && keyWhileContinuing(film, it.nativeKeyEvent, film::backToPage) }) {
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
        FilmOnItsWay(film, film::backToPage)
    }
}
