package stream.streammux.tv.live

import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Search
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.tv.material3.Icon
import androidx.tv.material3.LocalContentColor
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import com.nuvio.tv.R
import com.nuvio.tv.ui.theme.NuvioTheme
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import stream.streammux.tv.look.RailInset
import stream.streammux.tv.look.Pill

/** The tab hides the app's menu while the channel fills the screen. */
val LocalLiveImmersive = compositionLocalOf<(Boolean) -> Unit> { {} }

private const val SECTION_SETTLE_MS = 180L

@Composable
fun LiveTvScreen(viewModel: LiveTvViewModel = hiltViewModel()) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val timetable by viewModel.timetable.collectAsStateWithLifecycle()
    val playing by viewModel.playing.collectAsStateWithLifecycle()
    val player by viewModel.player.collectAsStateWithLifecycle()
    val status by viewModel.status.collectAsStateWithLifecycle()
    val failed by viewModel.failed.collectAsStateWithLifecycle()
    val search by viewModel.search.collectAsStateWithLifecycle()
    val now by produceState(System.currentTimeMillis() / 1000) { while (true) { delay(15_000); value = System.currentTimeMillis() / 1000 } }
    val clock = rememberClock()
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val immersive = LocalLiveImmersive.current
    var fullscreen by remember { mutableStateOf(false) }
    var panel by remember { mutableStateOf(false) }
    var focused by remember { mutableStateOf<LiveChannel?>(null) }
    var view by remember { mutableStateOf(GuideView.at(System.currentTimeMillis() / 1000)) }
    val rows = remember(state.section) { mutableMapOf<Int, FocusRequester>() }
    val list = rememberSaveable(state.section, saver = LazyListState.Saver) { LazyListState() }
    val tabs = remember { FocusRequester() }
    var corner by remember { mutableStateOf<Rect?>(null) }

    LaunchedEffect(Unit) { while (true) { viewModel.shown(); delay(5 * 60_000L) } }
    LifecycleEventEffect(Lifecycle.Event.ON_STOP) { fullscreen = false; viewModel.leave() }
    DisposableEffect(fullscreen) { immersive(fullscreen); onDispose { immersive(false) } }
    DisposableEffect(Unit) { onDispose { viewModel.leave() } }
    // Time went by: what is on now is where the grid starts.
    LaunchedEffect(now) { if (view.cursor < now || view.start < now - now % SLOT) view = GuideView(maxOf(view.cursor, now), maxOf(view.start, now - now % SLOT)) }

    fun enterGrid() {
        scope.launch {
            val id = (playing ?: focused)?.id
            val index = state.channels.indexOfFirst { it.id == id }.coerceAtLeast(0)
            val channel = state.channels.getOrNull(index) ?: return@launch
            if (list.layoutInfo.visibleItemsInfo.none { it.index == index }) list.scrollToItem((index - 2).coerceAtLeast(0))
            repeat(2) { withFrameNanos { } }
            rows[channel.id]?.let { runCatching { it.requestFocus() } }
        }
    }
    val ready = state.lineup != null
    LaunchedEffect(ready) { if (ready) enterGrid() }
    BackHandler(enabled = fullscreen) { if (panel) panel = false else { fullscreen = false; enterGrid() } }
    BackHandler(enabled = !fullscreen && player != null) { viewModel.leave() }

    Box(Modifier.fillMaxSize().background(NuvioTheme.colors.Background)) {
        BoxWithConstraints(Modifier.fillMaxSize().padding(start = 40.dp + RailInset, end = 24.dp, top = 18.dp)) {
            val top = (maxHeight * .37f).coerceIn(150.dp, 230.dp)
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Row(Modifier.fillMaxWidth().height(top), horizontalArrangement = Arrangement.spacedBy(24.dp)) {
                    Info(focused, focused?.let { state.numbers[it.id] }, focused?.let { timetable[it.id] ?: it.shows }.orEmpty(), view.cursor, now, clock,
                        locked = state.lineup?.playable == false, Modifier.weight(1f).fillMaxHeight().padding(top = 44.dp))
                    Box(Modifier.fillMaxHeight().aspectRatio(16f / 9f).onGloballyPositioned { corner = it.boundsInRoot() }.clip(ItemShape).background(Color.Black), contentAlignment = Alignment.Center) {
                        val shown = playing ?: focused
                        if (player == null && shown != null) ChannelLogo(shown, Modifier.size(150.dp, 96.dp))
                    }
                }
                when {
                    failed && !ready -> Failed { viewModel.retry() }
                    !ready -> LiveGuideSkeleton(Modifier.fillMaxSize())
                    else -> {
                        Sections(state, tabs, search, viewModel::choose, viewModel::search, ::enterGrid)
                        if (state.channels.isEmpty()) Text(
                            stringResource(if (search.isBlank()) R.string.smx_tv_search_hint else R.string.smx_tv_nothing),
                            Modifier.padding(start = 12.dp, top = 24.dp), color = NuvioTheme.colors.TextSecondary, style = MaterialTheme.typography.bodyLarge
                        ) else LiveGuideGrid(
                            state, timetable, playing?.id, now, view, list, rows, clock,
                            onView = { view = it },
                            onVisible = { viewModel.loadGuide(it, now - now % SLOT, now - now % 3600 + GUIDE_AHEAD) },
                            onFocus = { focused = it },
                            onUp = { runCatching { tabs.requestFocus() } },
                            onWatch = { channel ->
                                if (state.lineup?.link(channel) != null) {
                                    if (playing?.id != channel.id || status == LiveStatus.DOWN) viewModel.watch(channel)
                                    fullscreen = true
                                }
                            },
                            onHold = { channel ->
                                val added = viewModel.toggleFavorite(channel)
                                Toast.makeText(context, context.getString(if (added) R.string.smx_tv_favorite_added else R.string.smx_tv_favorite_removed, channel.name), Toast.LENGTH_SHORT).show()
                            },
                            modifier = Modifier.fillMaxSize().focusProperties { canFocus = !fullscreen }
                        )
                    }
                }
            }
        }
        val density = LocalDensity.current
        val place = corner
        player?.let { live ->
            if (fullscreen) Box(Modifier.fillMaxSize().background(Color.Black))
            LiveVideo(live, if (fullscreen || place == null) Modifier.fillMaxSize() else with(density) {
                Modifier.offset(place.left.toDp(), place.top.toDp()).size(place.width.toDp(), place.height.toDp())
            })
        }
        if (!fullscreen && place != null && player != null && status == LiveStatus.DOWN) Box(
            with(density) { Modifier.offset(place.left.toDp(), place.top.toDp()).size(place.width.toDp(), place.height.toDp()) }.clip(ItemShape).background(Color.Black).padding(20.dp),
            contentAlignment = Alignment.Center
        ) { Text(stringResource(R.string.smx_tv_down), color = Color.White, style = MaterialTheme.typography.bodyMedium, textAlign = TextAlign.Center) }
        val channel = playing
        if (fullscreen && channel != null) LiveFullscreen(
            channel, state.numbers[channel.id] ?: 0, timetable[channel.id] ?: channel.shows, status, now, clock, state.numbers, viewModel::zapList,
            onZap = viewModel::zap, onNumber = viewModel::watchNumber, onWatch = { viewModel.watch(it, viewModel.zapList()) }, panel = panel, onPanel = { panel = it }
        )
    }
}

@Composable
private fun Info(channel: LiveChannel?, number: Int?, shows: List<LiveShow>, cursor: Long, now: Long, clock: (Long) -> String, locked: Boolean, modifier: Modifier) {
    if (channel == null) {
        Box(modifier) { Text(stringResource(R.string.smx_tv_title), color = NuvioTheme.colors.TextPrimary, style = MaterialTheme.typography.headlineMedium) }
        return
    }
    val show = shows.firstOrNull { it.airs(cursor) }
    Column(modifier, verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            ChannelLogo(channel, Modifier.size(64.dp, 42.dp))
            Text(listOf(number?.toString().orEmpty(), channel.name, channel.quality).filter(String::isNotEmpty).joinToString("  ·  "),
                color = NuvioTheme.colors.TextSecondary, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        Text(show?.title ?: channel.name, color = NuvioTheme.colors.TextPrimary, style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.SemiBold,
            maxLines = 1, overflow = TextOverflow.Ellipsis)
        if (locked) {
            Text(stringResource(R.string.smx_plan_missing_hint), color = NuvioTheme.colors.TextSecondary, style = MaterialTheme.typography.bodyMedium)
            return@Column
        }
        if (show != null) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                if (show.airs(now)) LiveTag()
                Text("${clock(show.start)} – ${clock(show.stop)}", color = NuvioTheme.colors.TextSecondary, style = MaterialTheme.typography.labelLarge, maxLines = 1)
                if (show.airs(now)) ProgressLine(show.progress(now), Modifier.width(180.dp))
            }
            if (show.desc.isNotBlank()) Text(show.desc, Modifier.weight(1f, fill = false), color = NuvioTheme.colors.TextSecondary,
                style = MaterialTheme.typography.bodyMedium, maxLines = 3, overflow = TextOverflow.Ellipsis)
        }
    }
}

/** Passing over a folder shows it; the short wait keeps a fast run along the tabs smooth. */
@Composable
private fun Sections(state: LiveTvState, tabs: FocusRequester, search: String, onChoose: (LiveSection) -> Unit, onSearch: (String) -> Unit, onDown: () -> Unit) {
    var hovered by remember { mutableStateOf<LiveSection?>(null) }
    LaunchedEffect(hovered) { hovered?.let { delay(SECTION_SETTLE_MS); onChoose(it) } }
    val field = remember { FocusRequester() }
    val keyboard = LocalSoftwareKeyboardController.current
    LazyRow(
        Modifier.fillMaxWidth().onFocusChanged { if (!it.hasFocus) hovered = null }.onPreviewKeyEvent {
            if (it.key == Key.DirectionDown && state.channels.isNotEmpty()) { if (it.type == KeyEventType.KeyDown) { keyboard?.hide(); onDown() }; true } else false
        },
        contentPadding = PaddingValues(horizontal = 4.dp, vertical = 4.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically
    ) {
        items(state.sections, key = { it.toString() }) { section ->
            val chosen = section == state.section
            Pill(
                onClick = { onChoose(section); if (section == LiveSection.Search) runCatching { field.requestFocus(); keyboard?.show() } else onDown() },
                modifier = Modifier.then(if (chosen) Modifier.focusRequester(tabs) else Modifier).onFocusChanged { if (it.isFocused) hovered = section },
                selected = chosen
            ) {
                if (section == LiveSection.Search) {
                    Icon(Icons.Filled.Search, stringResource(R.string.smx_tv_search), Modifier.size(18.dp))
                    if (chosen) BasicTextField(
                        search, onSearch, Modifier.width(240.dp).focusRequester(field), singleLine = true,
                        textStyle = MaterialTheme.typography.bodyMedium.copy(color = LocalContentColor.current), cursorBrush = SolidColor(LocalContentColor.current),
                        keyboardOptions = KeyboardOptions(autoCorrectEnabled = false, imeAction = ImeAction.Search),
                        keyboardActions = KeyboardActions(onSearch = { keyboard?.hide(); onDown() })
                    )
                } else Text(
                    when (section) {
                        LiveSection.Favorites -> stringResource(R.string.smx_tv_favorites)
                        LiveSection.Recent -> stringResource(R.string.smx_tv_recent)
                        is LiveSection.Folder -> state.lineup?.folders?.getOrNull(section.index).orEmpty()
                        LiveSection.Search -> ""
                    },
                    style = MaterialTheme.typography.labelLarge, maxLines = 1
                )
            }
        }
    }
}

@Composable
private fun Failed(onRetry: () -> Unit) {
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { withFrameNanos { }; runCatching { focus.requestFocus() } }
    Column(Modifier.fillMaxWidth().padding(top = 40.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(16.dp)) {
        Text(stringResource(R.string.smx_tv_failed), color = NuvioTheme.colors.TextSecondary, style = MaterialTheme.typography.bodyLarge, textAlign = TextAlign.Center)
        Pill(onRetry, Modifier.focusRequester(focus), rest = Color.White.copy(alpha = .12f)) { Text(stringResource(R.string.smx_signin_retry)) }
    }
}
