package stream.streammux.tv.search

import android.view.KeyEvent
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.tv.material3.Text
import coil3.SingletonImageLoader
import com.nuvio.tv.LocalContentFocusRequester
import com.nuvio.tv.LocalSidebarExpanded
import com.nuvio.tv.R
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import stream.streammux.tv.look.Lights
import stream.streammux.tv.look.LocalBesideMenu
import stream.streammux.tv.look.Pictures
import stream.streammux.tv.look.PillShape
import stream.streammux.tv.look.Tone
import stream.streammux.tv.look.Type

// Measured from the left edge of the screen; the page itself begins beside the menu.
private val PanelLeft = 70.dp
internal val PanelWidth = 202.dp
private val CoversLeft = 302.dp
private val HeadTop = 28.dp
internal val HeadHeight = 38.dp
private val TagsTop = 77.dp
private val CoversTop = 83.dp
private val CoversTopUnderTags = 124.dp

/** How long the remote rests on a cover before it grows, and when its trailer is looked for. */
private const val GROW_MS = 3_000L
private const val SEEK_MS = 700L

/**
 * The search page: letters and genres on the left, covers on the right. On a cover the left side tells of the title,
 * and after a while the cover grows and plays its trailer. The page moves the remote itself, see [Board].
 */
@Composable
fun SearchPage(onOpen: (id: String, type: String, addon: String) -> Unit) = SearchPage(hiltViewModel(), onOpen)

@Composable
internal fun SearchPage(model: SearchPageModel, onOpen: (id: String, type: String, addon: String) -> Unit) {
    val context = LocalContext.current
    val density = LocalDensity.current
    val scope = rememberCoroutineScope()
    val content = LocalContentFocusRequester.current
    val focus = remember(content) { if (content === FocusRequester.Default) FocusRequester() else content }
    val menuOpen = LocalSidebarExpanded.current
    val voice = rememberVoice { model.write(it) }
    model.mic = voice.offered
    var resumed by remember { mutableStateOf(false) }
    var hasFocus by remember { mutableStateOf(false) }
    var writing by remember { mutableStateOf(false) }
    /** The cover that is grown. Told by its title, so that it is over the moment the remote is elsewhere. */
    var grownKey by remember { mutableStateOf<String?>(null) }
    /** What the remote had done when a title was opened: until it does more, the page stays as it is. */
    var leftAt by remember { mutableIntStateOf(-1) }
    var pressed by remember { mutableStateOf(false) }
    val growth = remember { Growth() }
    val board = model.board
    val shown = model.shown
    val title = model.title
    val grown = title != null && grownKey == title.key

    LifecycleResumeEffect(Unit) { resumed = true; onPauseOrDispose { resumed = false } }
    LaunchedEffect(resumed, menuOpen, writing) {
        if (!resumed || menuOpen || writing) return@LaunchedEffect
        repeat(3) { withFrameNanos { }; if (!hasFocus) runCatching { focus.requestFocus() } }
    }

    // The remote rests on a cover: its trailer is looked for, and then it grows, with or without one.
    LaunchedEffect(title?.key, model.touches, resumed, menuOpen, model.closed) {
        if (leftAt == model.touches) return@LaunchedEffect
        grownKey = null
        if (title == null || !resumed || menuOpen || model.closed) return@LaunchedEffect
        delay(SEEK_MS)
        val rested = model.title ?: return@LaunchedEffect
        SingletonImageLoader.get(context).enqueue(widePicture(context, density, rested.wide))
        model.seekTrailer(rested)
        delay(GROW_MS - SEEK_MS)
        model.title?.takeIf { it.wide != null }?.let { grownKey = it.key }
    }
    val trailer = model.trailer?.takeIf { it.first == title?.key }?.second
    var sounding by remember { mutableStateOf<String?>(null) }
    // One at a time: the sound that goes down begins where the one that came up was stopped.
    LaunchedEffect(grown, sounding) {
        val url = sounding ?: return@LaunchedEffect
        if (grown) model.pool.fadeIn(url, 1_400) else { model.pool.fadeOut(url, 120); sounding = null }
    }
    LaunchedEffect(Unit) { snapshotFlow { growth.value.value }.collect { Lights.down.floatValue = it.coerceIn(0f, 1f) } }
    DisposableEffect(Unit) { onDispose { Lights.down.floatValue = 0f; if (leftAt == model.touches) model.closed = true } }

    fun close(): Boolean = grown.also { if (it) { grownKey = null; model.closed = true } }

    fun open() {
        val chosen = model.title ?: return
        Pictures.know(chosen.id, chosen.wide)
        scope.launch {
            val addon = model.address().orEmpty()
            if (grownKey == chosen.key && sounding != null) model.carryOn(chosen)
            leftAt = model.touches
            onOpen(chosen.id, chosen.type, addon)
        }
    }

    fun press() {
        val at = model.board
        when (at.zone) {
            Zone.FIELD -> writing = true
            Zone.MIC -> voice.listen()
            Zone.KEYS -> when (at.key) {
                Board.SPACE -> model.type(' ')
                Board.DELETE -> model.erase()
                else -> model.type(Board.LETTERS[at.key])
            }
            Zone.LIST -> model.choose()
            Zone.KINDS, Zone.TAGS -> model.move(Way.DOWN)
            Zone.COVERS -> open()
        }
    }

    BackHandler(enabled = !menuOpen && (grown || writing || board.back(model.room) != null || model.text.isNotEmpty() || model.theme != null)) {
        if (writing) writing = false else if (!close()) model.back()
    }

    fun onKey(event: KeyEvent): Boolean {
        if (writing) return false
        val down = event.action == KeyEvent.ACTION_DOWN
        val way = when (event.keyCode) {
            KeyEvent.KEYCODE_DPAD_LEFT -> Way.LEFT
            KeyEvent.KEYCODE_DPAD_RIGHT -> Way.RIGHT
            KeyEvent.KEYCODE_DPAD_UP -> Way.UP
            KeyEvent.KEYCODE_DPAD_DOWN -> Way.DOWN
            else -> null
        }
        if (way != null) return if (down) model.move(way) else false
        when (event.keyCode) {
            KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_NUMPAD_ENTER -> {
                // Letters come as the button goes down, and hold to erase; everything else once it is let go.
                val letters = model.board.zone == Zone.KEYS
                if (down && event.repeatCount == 0) { pressed = true; if (letters) press() }
                else if (down && letters && model.board.key == Board.DELETE) press()
                else if (!down && pressed) { pressed = false; if (!letters) press() }
                return true
            }
            KeyEvent.KEYCODE_DEL -> { if (down) model.erase(); return true }
            KeyEvent.KEYCODE_SEARCH, KeyEvent.KEYCODE_VOICE_ASSIST -> if (voice.offered) { if (down && event.repeatCount == 0) voice.listen(); return true }
        }
        // A keyboard, or the phone used as one.
        val letter = event.unicodeChar.takeIf { it >= 32 && !event.isCtrlPressed && !event.isMetaPressed } ?: return false
        if (down) model.type(letter.toChar().lowercaseChar())
        return true
    }

    val spoken = spoken(model)
    Box(
        Modifier.fillMaxSize().background(Tone.Page).focusRequester(focus).onFocusChanged { hasFocus = it.isFocused }
            .onKeyEvent { onKey(it.nativeKeyEvent) }.focusable()
            .semantics { contentDescription = spoken; liveRegion = LiveRegionMode.Polite }
    ) {
        val inset = LocalBesideMenu.current
        val tags = model.tags
        val top = if (tags.isEmpty()) CoversTop else CoversTopUnderTags
        val covers = Modifier.offset(x = CoversLeft - inset)

        if (shown == null) {
            if (model.failed) Note(stringResource(R.string.smx_search_failed), covers) else BlankCovers(top, covers)
        } else if (shown.titles.isEmpty()) {
            if (!model.loading) Note(if (shown.wish.text.isEmpty()) stringResource(R.string.smx_search_nothing) else stringResource(R.string.smx_search_nothing_for, shown.wish.text), covers)
        } else Covers(
            shown, board, model.loading, top, growth, grown, trailer,
            onVisible = { sounding = it },
            onEnded = { close() }, modifier = covers
        )

        // The house lights go down. In place first: a dimmed layer cuts off what is outside of it.
        fun Modifier.dimmed() = graphicsLayer { alpha = 1f - .6f * growth.value.value.coerceIn(0f, 1f) }
        Head(model, Modifier.offset(x = CoversLeft - inset, y = HeadTop).width(GrownWidth).height(HeadHeight).dimmed())
        if (tags.isNotEmpty()) Tags(tags, board, Modifier.offset(x = CoversLeft - inset, y = TagsTop).dimmed())

        Box(Modifier.offset(x = PanelLeft - inset, y = HeadTop).width(PanelWidth)) {
            AnimatedContent(
                title, contentKey = { it?.key }, label = "left side",
                transitionSpec = {
                    (fadeIn(tween(240, 60)) + slideInVertically(tween(300, 40)) { with(density) { 7.dp.roundToPx() } }) togetherWith fadeOut(tween(70))
                }
            ) { told ->
                if (told == null) Panel(model, voice, writing, onWritten = { writing = false })
                // What is told follows the title: its sheet may be completed while it is up.
                else Sheet(if (told.key == title?.key) title else told, Modifier.width(PanelWidth))
            }
        }
    }
}

/** What the covers are of, and films or series. */
@Composable
private fun Head(model: SearchPageModel, modifier: Modifier) = Row(modifier, verticalAlignment = Alignment.CenterVertically) {
    val board = model.board
    val name = when {
        model.text.isNotBlank() -> stringResource(R.string.network_results_title)
        else -> model.theme?.name ?: board.genre?.let { model.menu.getOrNull(it)?.name } ?: stringResource(R.string.smx_trending_today)
    }
    Text(name, Modifier.weight(1f), style = Type.style(22f, 28f, FontWeight.Bold), color = Tone.Title, maxLines = 1, overflow = TextOverflow.Ellipsis)
    Row(Modifier.background(Color.White.copy(alpha = .08f), PillShape).padding(3.dp)) {
        listOf(R.string.library_type_all, R.string.nav_movies, R.string.nav_series).forEachIndexed { at, word ->
            Lit(stringResource(word), board.zone == Zone.KINDS && board.kind == at, board.kind == at, 12f, 25.dp, 13.dp, rest = Color.Transparent)
        }
    }
}

/** A word in a pill: white under the remote, a breath of white when chosen. */
@Composable
private fun Lit(text: String, focused: Boolean, chosen: Boolean, size: Float, height: androidx.compose.ui.unit.Dp, side: androidx.compose.ui.unit.Dp, modifier: Modifier = Modifier, rest: Color) =
    Box(
        modifier.height(height).background(if (focused) Tone.Focus else if (chosen) Color.White.copy(alpha = .19f) else rest, PillShape).padding(horizontal = side),
        Alignment.Center
    ) { Text(text, style = Type.style(size, size + 4, FontWeight.SemiBold), color = if (focused) Tone.Ink else if (chosen) Tone.Title else Tone.Body, maxLines = 1) }

/** The themes of a genre in one line, which moves along with the remote. */
@Composable
private fun Tags(tags: List<Pick>, board: Board, modifier: Modifier) {
    val places = remember(tags) { androidx.compose.runtime.mutableStateMapOf<Int, IntRange>() }
    val density = LocalDensity.current
    val room = with(density) { TagsRoom.toPx() }
    val whole = places[tags.lastIndex]?.last ?: 0
    val at = places[board.tag]
    // The one under the remote stays clear of both ends.
    val to = if (at == null || whole <= room) 0f else ((at.first + at.last) / 2f - room * .42f).coerceIn(0f, maxOf(0f, whole - room))
    val shift by animateFloatAsState(to, glide(12f), label = "themes")
    Row(
        modifier.width(TagsRoom).height(30.dp).fadedEnd({ shift > 1f }, { shift < whole - room - 1f })
            .layoutFree().graphicsLayer { translationX = -shift },
        Arrangement.spacedBy(7.dp)
    ) {
        tags.forEachIndexed { i, tag ->
            Lit(
                tag.name, board.zone == Zone.TAGS && board.tag == i, board.tag == i, 12.5f, 30.dp, 14.dp,
                Modifier.placed { x, width -> places[i] = x..x + width }, rest = Color.White.copy(alpha = .08f)
            )
        }
    }
}

private val TagsRoom = 648.dp

@Composable
private fun Note(text: String, modifier: Modifier) = Box(modifier.offset(y = 240.dp).width(GrownWidth), Alignment.Center) {
    Text(text, style = Type.style(15f, 21f, FontWeight.Medium), color = Tone.Body)
}

/** What a screen reader says as the remote moves. */
@Composable
private fun spoken(model: SearchPageModel): String {
    val board = model.board
    return when (board.zone) {
        Zone.FIELD -> stringResource(R.string.smx_search) + " " + model.text
        Zone.MIC -> stringResource(R.string.cd_voice_search)
        Zone.KEYS -> when (board.key) { Board.SPACE -> stringResource(R.string.smx_space); Board.DELETE -> stringResource(R.string.smx_erase); else -> Board.LETTERS[board.key].toString() }
        Zone.LIST -> model.lines.getOrNull(board.line)?.name.orEmpty()
        Zone.KINDS -> stringResource(listOf(R.string.library_type_all, R.string.nav_movies, R.string.nav_series)[board.kind])
        Zone.TAGS -> model.tags.getOrNull(board.tag)?.name.orEmpty()
        Zone.COVERS -> model.title?.let { "${it.name}, ${it.year}" }.orEmpty()
    }
}
