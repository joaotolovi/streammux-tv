package stream.streammux.tv.live

import android.view.KeyEvent
import androidx.compose.foundation.background
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Star
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.tv.material3.Icon
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import com.nuvio.tv.R
import com.nuvio.tv.ui.components.placeholderCardShimmer
import com.nuvio.tv.ui.components.rememberPlaceholderShimmerOffsetState
import com.nuvio.tv.ui.theme.NuvioTheme
import com.nuvio.tv.ui.theme.accentBrush
import com.nuvio.tv.ui.util.rememberLongPressKeyTracker
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch

internal const val SLOT = 1800L
/** How far ahead the grid goes. */
internal const val GUIDE_AHEAD = 24 * 3600L
private const val PAGE = 5
private val MinuteWidth = 5.dp
private val RowHeight = 56.dp
private val ChannelColumn = 236.dp

private fun span(seconds: Long): Dp = MinuteWidth * (seconds / 60f)

/** Where the grid is looking: [cursor] is the moment under the focus, [start] the left edge. */
internal data class GuideView(val cursor: Long, val start: Long) {
    companion object { fun at(now: Long) = GuideView(now, now - now % SLOT) }
}

@Composable
internal fun LiveGuideGrid(
    state: LiveTvState, timetable: Map<Int, List<LiveShow>>, playing: Int?, now: Long, view: GuideView, list: LazyListState,
    rows: MutableMap<Int, FocusRequester>, clock: (Long) -> String, onView: (GuideView) -> Unit, onVisible: (List<LiveChannel>) -> Unit,
    onFocus: (LiveChannel) -> Unit, onUp: () -> Unit, onWatch: (LiveChannel) -> Unit, onHold: (LiveChannel) -> Unit, modifier: Modifier
) {
    val channels = state.channels
    val scope = rememberCoroutineScope()
    LaunchedEffect(channels) {
        snapshotFlow { list.layoutInfo.visibleItemsInfo.let { (it.firstOrNull()?.index ?: 0) to (it.lastOrNull()?.index ?: 0) } }
            .distinctUntilChanged().collect { (first, last) ->
                // A few rows more than the screen shows, so scrolling finds them ready.
                if (channels.isNotEmpty()) onVisible(channels.subList((first - 8).coerceIn(0, channels.size), (last + 16).coerceIn(0, channels.size)))
            }
    }
    fun go(from: Int, step: Int, held: Boolean) {
        val target = from + step
        if (target < 0) { if (!held) onUp(); return }
        val index = target.coerceAtMost(channels.lastIndex)
        val row = rows.getOrPut(channels[index].id) { FocusRequester() }
        val seen = list.layoutInfo.visibleItemsInfo
        val room = seen.size.coerceAtLeast(3)
        scope.launch {
            // The focused row stays about a third of the way down.
            val top = (index - room / 3).coerceAtLeast(0)
            if (seen.none { it.index == index }) { list.scrollToItem(top); withFrameNanos { } }
            runCatching { row.requestFocus() }
            list.animateScrollToItem(top)
        }
    }
    BoxWithConstraints(modifier) {
        val visible = ((maxWidth - ChannelColumn) / MinuteWidth).toLong() * 60
        Column {
            Row(Modifier.fillMaxWidth().height(28.dp)) {
                Spacer(Modifier.width(ChannelColumn))
                TimeBar(view.start, visible, now, clock, Modifier.weight(1f).fillMaxHeight())
            }
            Box(Modifier.fillMaxSize().clipToBounds()) {
                // Behind the shows, so it never crosses a title.
                if (now in view.start until view.start + visible) Box(
                    Modifier.padding(start = ChannelColumn + span(now - view.start)).width(2.dp).fillMaxHeight().background(NuvioTheme.palette.accentBrush())
                )
                LazyColumn(Modifier.fillMaxSize(), list, verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    itemsIndexed(channels, key = { _, channel -> channel.id }, contentType = { _, _ -> 0 }) { index, channel ->
                        GuideRow(
                            channel, state.numbers[channel.id] ?: 0, channel.id in state.favorites, timetable[channel.id] ?: channel.shows,
                            channel.id == playing, now, view, visible, clock, rows.getOrPut(channel.id) { FocusRequester() },
                            onView, { onFocus(channel) }, { step, held -> go(index, step, held) }, { onWatch(channel) }, { onHold(channel) }
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun TimeBar(start: Long, visible: Long, now: Long, clock: (Long) -> String, modifier: Modifier) {
    Box(modifier.clipToBounds()) {
        // The hour under the mark of now would only be a smudge.
        for (slot in start until start + visible step SLOT) if (now - slot !in -200..820) Text(
            clock(slot), Modifier.align(Alignment.CenterStart).offset(x = span(slot - start) + 6.dp),
            color = NuvioTheme.colors.TextTertiary, style = MaterialTheme.typography.labelMedium, maxLines = 1
        )
        if (now in start until start + visible) Text(
            clock(now), Modifier.align(Alignment.CenterStart).offset(x = (span(now - start) - 24.dp).coerceAtLeast(0.dp))
                .clip(RoundedCornerShape(6.dp)).background(NuvioTheme.palette.accentBrush()).padding(horizontal = 6.dp, vertical = 2.dp),
            color = NuvioTheme.colors.OnSecondary, style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.SemiBold, maxLines = 1
        )
    }
}

@Composable
private fun GuideRow(
    channel: LiveChannel, number: Int, favorite: Boolean, shows: List<LiveShow>, playing: Boolean, now: Long, view: GuideView, visible: Long,
    clock: (Long) -> String, focus: FocusRequester, onView: (GuideView) -> Unit, onFocus: () -> Unit, onStep: (Int, Boolean) -> Unit,
    onWatch: () -> Unit, onHold: () -> Unit
) {
    var focused by remember { mutableStateOf(false) }
    val press = rememberLongPressKeyTracker()
    var held by remember { mutableStateOf(false) }

    fun move(step: Int): Boolean {
        val current = shows.indexOfFirst { it.airs(view.cursor) }
        val target = when {
            current >= 0 -> shows.getOrNull(current + step)
            step > 0 -> shows.firstOrNull { it.start > view.cursor }
            else -> shows.lastOrNull { it.stop <= view.cursor }
        } ?: return false
        if (target.stop <= now) return false
        val cursor = maxOf(target.start, now)
        val start = when {
            cursor < view.start -> cursor - cursor % SLOT
            cursor >= view.start + visible - SLOT -> cursor - cursor % SLOT - SLOT
            else -> view.start
        }
        onView(GuideView(cursor, maxOf(start, now - now % SLOT)))
        return true
    }

    Row(
        Modifier.fillMaxWidth().height(RowHeight).clip(ItemShape)
            .background(if (focused) NuvioTheme.colors.TextPrimary.copy(alpha = .06f) else Color.Transparent)
            .focusRequester(focus)
            .onFocusChanged { focused = it.isFocused; if (it.isFocused) onFocus() }
            .onPreviewKeyEvent { event ->
                val key = event.nativeKeyEvent
                val down = key.action == KeyEvent.ACTION_DOWN
                if (isSelect(key.keyCode)) {
                    if (down && key.repeatCount == 0) held = false
                    if (!press.handle(key, ::isSelect) { held = true; onHold() } && !down && !held) onWatch()
                    return@onPreviewKeyEvent true
                }
                if (!down) return@onPreviewKeyEvent false
                when (key.keyCode) {
                    KeyEvent.KEYCODE_DPAD_UP -> onStep(-1, key.repeatCount > 0)
                    KeyEvent.KEYCODE_DPAD_DOWN -> onStep(1, key.repeatCount > 0)
                    KeyEvent.KEYCODE_CHANNEL_UP, KeyEvent.KEYCODE_PAGE_UP -> onStep(-PAGE, true)
                    KeyEvent.KEYCODE_CHANNEL_DOWN, KeyEvent.KEYCODE_PAGE_DOWN -> onStep(PAGE, true)
                    KeyEvent.KEYCODE_DPAD_RIGHT -> move(1)
                    // Nothing earlier: the key goes on and opens the side menu.
                    KeyEvent.KEYCODE_DPAD_LEFT -> return@onPreviewKeyEvent move(-1) || key.repeatCount > 0
                    KeyEvent.KEYCODE_MENU -> onHold()
                    else -> return@onPreviewKeyEvent false
                }
                true
            }
            .focusable(),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Row(Modifier.width(ChannelColumn).padding(start = 4.dp, end = 10.dp), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Box(Modifier.width(3.dp).height(24.dp).clip(RoundedCornerShape(2.dp)).then(if (playing) Modifier.background(NuvioTheme.palette.accentBrush()) else Modifier))
            Text("$number", Modifier.width(32.dp), color = NuvioTheme.colors.TextTertiary, style = MaterialTheme.typography.labelMedium,
                textAlign = TextAlign.End, maxLines = 1, softWrap = false)
            ChannelLogo(channel, Modifier.size(52.dp, 34.dp))
            Text(channel.name, Modifier.weight(1f), color = if (focused || playing) NuvioTheme.colors.TextPrimary else NuvioTheme.colors.TextSecondary,
                style = MaterialTheme.typography.bodyMedium, fontWeight = if (focused || playing) FontWeight.SemiBold else FontWeight.Medium,
                maxLines = 2, overflow = TextOverflow.Ellipsis)
            if (favorite) Icon(Icons.Filled.Star, null, Modifier.size(12.dp), tint = NuvioTheme.colors.Rating)
        }
        Box(Modifier.weight(1f).fillMaxHeight().clipToBounds()) {
            val end = view.start + visible
            val seen = shows.filter { it.stop > view.start && it.start < end }
            val selected = if (focused) seen.firstOrNull { it.airs(view.cursor) } else null
            if (seen.isEmpty() || (focused && selected == null)) Box(
                Modifier.fillMaxSize().padding(vertical = 3.dp).liveFocus(focused, CellShape).clip(CellShape)
                    .background(NuvioTheme.colors.TextPrimary.copy(alpha = .03f)).padding(horizontal = 12.dp),
                contentAlignment = Alignment.CenterStart
            ) {
                if (seen.isEmpty()) Text(stringResource(R.string.smx_tv_no_guide), color = NuvioTheme.colors.TextTertiary, style = MaterialTheme.typography.bodySmall, maxLines = 1)
            }
            seen.forEach { show ->
                val from = maxOf(show.start, view.start)
                val width = span(minOf(show.stop, end) - from) - 3.dp
                if (width > 4.dp) ShowCell(show, show === selected, now, clock, Modifier.offset(x = span(from - view.start)).padding(vertical = 3.dp).width(width).fillMaxHeight(), width)
            }
        }
    }
}

@Composable
private fun ShowCell(show: LiveShow, selected: Boolean, now: Long, clock: (Long) -> String, modifier: Modifier, width: Dp) {
    val airing = show.airs(now)
    Box(modifier.liveFocus(selected, CellShape).clip(CellShape).background(when {
        selected -> NuvioTheme.colors.Secondary.copy(alpha = .30f)
        airing -> NuvioTheme.colors.TextPrimary.copy(alpha = .10f)
        else -> NuvioTheme.colors.TextPrimary.copy(alpha = .05f)
    })) {
        if (width >= 40.dp) Column(Modifier.align(Alignment.CenterStart).padding(horizontal = 10.dp)) {
            Text(show.title, color = if (selected || airing) NuvioTheme.colors.TextPrimary else NuvioTheme.colors.TextSecondary,
                style = MaterialTheme.typography.bodyMedium, fontWeight = if (selected || airing) FontWeight.SemiBold else FontWeight.Normal,
                maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (width >= 96.dp) Text("${clock(show.start)} – ${clock(show.stop)}", color = NuvioTheme.colors.TextTertiary, style = MaterialTheme.typography.labelSmall, maxLines = 1)
        }
        if (airing) Box(Modifier.align(Alignment.BottomStart).fillMaxWidth(show.progress(now)).height(2.dp).background(NuvioTheme.palette.accentBrush()))
    }
}

/** The grid's own shape while the first answer comes. */
@Composable
internal fun LiveGuideSkeleton(modifier: Modifier) {
    val shimmer = rememberPlaceholderShimmerOffsetState("liveGuide")
    val tone = NuvioTheme.colors.TextPrimary.copy(alpha = .05f)
    Column(modifier.clipToBounds().padding(top = 28.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        repeat(6) {
            Row(Modifier.fillMaxWidth().height(RowHeight), verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.width(ChannelColumn).padding(start = 47.dp, end = 10.dp)) {
                    Box(Modifier.size(52.dp, 34.dp).clip(CellShape).placeholderCardShimmer(shimmer, tone))
                }
                Box(Modifier.weight(1f).fillMaxHeight().padding(vertical = 3.dp).clip(CellShape).placeholderCardShimmer(shimmer, tone))
            }
        }
    }
}
