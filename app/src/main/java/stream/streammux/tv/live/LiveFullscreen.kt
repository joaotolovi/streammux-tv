package stream.streammux.tv.live

import android.view.KeyEvent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import com.nuvio.tv.R
import com.nuvio.tv.ui.components.LoadingIndicator
import com.nuvio.tv.ui.theme.NuvioTheme
import kotlinx.coroutines.delay

private const val BANNER_MS = 4_000L
private const val DIGITS_MS = 1_600L

/** Over the picture: up and down change channel, left lists them, digits go straight to one. */
@Composable
internal fun BoxScope.LiveFullscreen(
    channel: LiveChannel, number: Int, shows: List<LiveShow>, status: LiveStatus, now: Long, clock: (Long) -> String, numbers: Map<Int, Int>,
    list: () -> List<LiveChannel>, onZap: (Int) -> Unit, onNumber: (Int) -> Unit, onWatch: (LiveChannel) -> Unit,
    panel: Boolean, onPanel: (Boolean) -> Unit
) {
    val focus = remember { FocusRequester() }
    var banner by remember { mutableStateOf(true) }
    var touched by remember { mutableIntStateOf(0) }
    var digits by remember { mutableStateOf("") }
    LaunchedEffect(channel.id, touched) { banner = true; delay(BANNER_MS); banner = false }
    LaunchedEffect(digits) {
        if (digits.isEmpty()) return@LaunchedEffect
        delay(DIGITS_MS)
        digits.toIntOrNull()?.let(onNumber)
        digits = ""
    }
    LaunchedEffect(panel) { if (!panel) { withFrameNanos { }; runCatching { focus.requestFocus() } } }

    Box(Modifier.fillMaxSize().focusRequester(focus).onPreviewKeyEvent { event ->
        val key = event.nativeKeyEvent
        val digit = key.keyCode - if (key.keyCode >= KeyEvent.KEYCODE_NUMPAD_0) KeyEvent.KEYCODE_NUMPAD_0 else KeyEvent.KEYCODE_0
        val ours = digit in 0..9 || isSelect(key.keyCode) || key.keyCode in KEYS
        if (!ours) return@onPreviewKeyEvent false
        if (key.action != KeyEvent.ACTION_DOWN) return@onPreviewKeyEvent true
        when {
            digit in 0..9 -> if (key.repeatCount == 0 && digits.length < 4) digits += digit
            isSelect(key.keyCode) -> if (key.repeatCount == 0) touched++
            key.keyCode == KeyEvent.KEYCODE_DPAD_LEFT -> if (key.repeatCount == 0) onPanel(true)
            key.keyCode == KeyEvent.KEYCODE_DPAD_RIGHT -> touched++
            // Up is the channel above in the grid; the CH+ key goes the way of a TV set.
            key.keyCode == KeyEvent.KEYCODE_DPAD_UP || key.keyCode == KeyEvent.KEYCODE_CHANNEL_DOWN -> onZap(-1)
            else -> onZap(1)
        }
        true
    }.focusable())

    if (status == LiveStatus.OPENING) LoadingIndicator(Modifier.align(Alignment.Center).size(48.dp))
    if (status == LiveStatus.DOWN) Text(
        stringResource(R.string.smx_tv_down), Modifier.align(Alignment.Center).clip(ItemShape).background(Color.Black.copy(alpha = .7f)).padding(horizontal = 20.dp, vertical = 14.dp),
        color = Color.White, style = MaterialTheme.typography.titleMedium, textAlign = TextAlign.Center
    )
    if (digits.isNotEmpty()) Text(
        digits, Modifier.align(Alignment.TopEnd).padding(40.dp).clip(ItemShape).background(Color.Black.copy(alpha = .7f)).padding(horizontal = 20.dp, vertical = 10.dp),
        color = Color.White, style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.SemiBold
    )
    AnimatedVisibility((banner || status != LiveStatus.PLAYING) && !panel, Modifier.align(Alignment.BottomCenter), enter = fadeIn(), exit = fadeOut()) {
        Banner(channel, number, shows, now, clock)
    }
    if (panel) ChannelPanel(channel, list(), numbers, now, onWatch = { onWatch(it); onPanel(false) })
}

private val KEYS = setOf(
    KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_DPAD_DOWN, KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_DPAD_RIGHT,
    KeyEvent.KEYCODE_CHANNEL_UP, KeyEvent.KEYCODE_CHANNEL_DOWN
)

@Composable
private fun Banner(channel: LiveChannel, number: Int, shows: List<LiveShow>, now: Long, clock: (Long) -> String) {
    val current = shows.firstOrNull { it.airs(now) }
    val next = shows.firstOrNull { it.start >= (current?.stop ?: now) }
    Row(
        Modifier.fillMaxWidth().background(Brush.verticalGradient(listOf(Color.Transparent, Color.Black.copy(alpha = .88f)))).padding(start = 48.dp, end = 48.dp, top = 72.dp, bottom = 36.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(20.dp)
    ) {
        ChannelLogo(channel, Modifier.size(104.dp, 66.dp))
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(5.dp)) {
            Text(listOf("$number", channel.name, channel.quality).filter(String::isNotEmpty).joinToString("  ·  "), color = Color.White.copy(alpha = .75f),
                style = MaterialTheme.typography.labelLarge, maxLines = 1)
            Text(current?.title ?: channel.name, color = Color.White, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold,
                maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (current != null) Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(clock(current.start), color = Color.White.copy(alpha = .75f), style = MaterialTheme.typography.labelMedium)
                ProgressLine(current.progress(now), Modifier.width(280.dp))
                Text(clock(current.stop), color = Color.White.copy(alpha = .75f), style = MaterialTheme.typography.labelMedium)
            }
            if (next != null) Text(stringResource(R.string.smx_tv_next, clock(next.start), next.title), color = Color.White.copy(alpha = .6f),
                style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        Text(clock(now), color = Color.White, style = MaterialTheme.typography.titleMedium)
    }
}

@Composable
private fun ChannelPanel(current: LiveChannel, channels: List<LiveChannel>, numbers: Map<Int, Int>, now: Long, onWatch: (LiveChannel) -> Unit) {
    val at = channels.indexOfFirst { it.id == current.id }.coerceAtLeast(0)
    val list = rememberLazyListState((at - 3).coerceAtLeast(0))
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { withFrameNanos { }; runCatching { focus.requestFocus() } }
    LazyColumn(
        Modifier.fillMaxHeight().width(400.dp).background(Color.Black.copy(alpha = .82f)), list,
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 24.dp), verticalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        itemsIndexed(channels, key = { _, channel -> channel.id }) { index, channel ->
            var focused by remember { mutableStateOf(false) }
            Row(
                Modifier.fillMaxWidth().then(if (index == at) Modifier.focusRequester(focus) else Modifier).onFocusChanged { focused = it.isFocused }
                    .onPreviewKeyEvent { event ->
                        val key = event.nativeKeyEvent
                        when {
                            isSelect(key.keyCode) -> { if (key.action == KeyEvent.ACTION_UP) onWatch(channel); true }
                            // Sideways there is nothing to go to; Back closes the list.
                            key.keyCode == KeyEvent.KEYCODE_DPAD_LEFT || key.keyCode == KeyEvent.KEYCODE_DPAD_RIGHT -> true
                            else -> false
                        }
                    }
                    .liveFocus(focused, ItemShape).clip(ItemShape).background(if (focused) NuvioTheme.colors.Secondary.copy(alpha = .30f) else Color.Transparent)
                    .focusable().padding(horizontal = 10.dp, vertical = 7.dp),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Text("${numbers[channel.id] ?: ""}", Modifier.width(34.dp), color = Color.White.copy(alpha = .55f), style = MaterialTheme.typography.labelMedium, textAlign = TextAlign.End, maxLines = 1)
                ChannelLogo(channel, Modifier.size(52.dp, 34.dp))
                Column(Modifier.weight(1f)) {
                    Text(channel.name, color = Color.White, style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.Ellipsis,
                        fontWeight = if (index == at) FontWeight.SemiBold else FontWeight.Medium)
                    channel.shows.firstOrNull { it.airs(now) }?.let {
                        Text(it.title, color = Color.White.copy(alpha = .6f), style = MaterialTheme.typography.labelSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
            }
        }
    }
}
