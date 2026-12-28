package stream.streammux.tv.search

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.Backspace
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material.icons.rounded.Search
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.layout.positionInParent
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import androidx.tv.material3.Icon
import androidx.tv.material3.Text
import com.nuvio.tv.R
import stream.streammux.tv.look.PillShape
import stream.streammux.tv.look.Tone
import stream.streammux.tv.look.Type

private val KeyHeight = 29.dp
private val KeyStep = 31.dp
private val KeysTop = 50.dp
/** The name of the list, under the letters and in their place once they folded. */
private val ListTop = 281.dp
private val ListTopFolded = 54.dp
private val LineHeight = 29.dp
private val LinesBelow = 17.dp
private const val LINES_IN_SIGHT = 15
private const val LINES_UNDER_LETTERS = 7

/** The field, the letters, and below them the genres or what the text may become. */
@Composable
internal fun Panel(model: SearchPageModel, voice: Voice, writing: Boolean, onWritten: () -> Unit) {
    val board = model.board
    val folded by animateFloatAsState(if (board.folded(model.room)) 1f else 0f, glide(12f), label = "letters")
    Box(Modifier.width(PanelWidth).height(512.dp)) {
        Field(model, voice, writing, onWritten)
        Box(Modifier.offset(y = KeysTop).graphicsLayer {
            compositingStrategy = CompositingStrategy.ModulateAlpha
            alpha = (1f - 1.8f * folded).coerceAtLeast(0f)
            translationY = -40.dp.toPx() * folded
        }) { Letters(if (board.zone == Zone.KEYS) board.key else -1) }

        val hints = model.text.isNotBlank()
        val lines = model.lines
        if (lines.isNotEmpty()) Box(Modifier.offset(y = ListTopFolded).height(512.dp - ListTopFolded).fillMaxWidth().clipToBounds()) {
            Box(Modifier.graphicsLayer { translationY = (ListTop - ListTopFolded).toPx() * (1f - folded) }) {
                Text(
                    stringResource(if (hints) R.string.smx_hints else R.string.smx_genres), Modifier.padding(start = 12.dp),
                    style = Type.style(11.5f, 15f, FontWeight.SemiBold), color = Tone.Label
                )
                Lines(model, lines, hints)
            }
            // The last lines of a list that goes on leave into the page.
            if (lines.size > LINES_UNDER_LETTERS) Box(Modifier.align(Alignment.BottomCenter).fillMaxWidth().height(75.dp).background(Brush.verticalGradient(listOf(Color.Transparent, Tone.Page))))
        }
    }
}

@Composable
private fun Lines(model: SearchPageModel, lines: List<Pick>, hints: Boolean) {
    val board = model.board
    val at = if (board.zone == Zone.LIST) board.line else board.genre ?: 0
    // The line under the remote is never among the ones that fade.
    val last = (lines.size - LINES_IN_SIGHT + 2).coerceAtLeast(0)
    val shift by animateFloatAsState((at - LINES_IN_SIGHT + 5).coerceIn(0, last).toFloat(), glide(14f), label = "list")
    val typed = model.text.trim()
    Box(Modifier.offset(y = LinesBelow).fillMaxWidth().height(LineHeight * (LINES_IN_SIGHT + 1)).clipToBounds()) {
        lines.forEachIndexed { i, line ->
            val focused = board.zone == Zone.LIST && board.line == i
            Box(
                Modifier.graphicsLayer { translationY = (i - shift) * LineHeight.toPx(); alpha = if (i - shift < -.9f) 0f else 1f }.fillMaxWidth().height(LineHeight)
                    .background(if (focused) Tone.Focus else Color.Transparent, PillShape).padding(horizontal = 12.dp),
                Alignment.CenterStart
            ) {
                val chosen = !hints && board.genre == i
                val weight = if (focused || chosen) FontWeight.SemiBold else FontWeight.Medium
                val rest = Color.White.copy(alpha = .62f)
                val text = if (hints && !focused && line.name.startsWith(typed, ignoreCase = true)) buildAnnotatedString {
                    append(line.name)
                    addStyle(androidx.compose.ui.text.SpanStyle(color = Color.White), 0, typed.length)
                } else buildAnnotatedString { append(line.name) }
                Text(text, style = Type.style(14.5f, 19f, weight), color = if (focused) Tone.Ink else if (chosen) Tone.Title else rest, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}

@Composable
private fun Letters(focused: Int) = Box(Modifier.width(PanelWidth)) {
    val width = PanelWidth / Board.KEY_COLUMNS
    Board.LETTERS.forEachIndexed { i, letter ->
        Key(i == focused, Modifier.offset(width * (i % Board.KEY_COLUMNS), KeyStep * (i / Board.KEY_COLUMNS)).width(width)) { color, weight ->
            Text(letter.toString(), style = Type.style(15f, 19f, weight), color = color)
        }
    }
    val row = KeyStep * Board.LETTER_ROWS
    Key(focused == Board.SPACE, Modifier.offset(y = row).width(width * 3)) { color, weight ->
        Text(stringResource(R.string.smx_space), style = Type.style(12.5f, 16f, weight), color = color, maxLines = 1)
    }
    Key(focused == Board.DELETE, Modifier.offset(width * 3, row).width(width * 3)) { color, _ ->
        Icon(Icons.AutoMirrored.Outlined.Backspace, null, Modifier.size(16.dp), color)
    }
}

@Composable
private fun Key(focused: Boolean, modifier: Modifier, content: @Composable (Color, FontWeight) -> Unit) = Box(
    modifier.height(KeyHeight).background(if (focused) Tone.Focus else Color.Transparent, RoundedCornerShape(7.dp)), Alignment.Center
) { content(if (focused) Tone.Ink else Tone.Control, if (focused) FontWeight.SemiBold else FontWeight.Medium) }

/** What was typed. OK on it opens the keyboard of the TV, for letters that are not on the page. */
@Composable
private fun Field(model: SearchPageModel, voice: Voice, writing: Boolean, onWritten: () -> Unit) {
    val board = model.board
    val focused = board.zone == Zone.FIELD && !writing
    val ink = if (focused) Tone.Ink else Tone.Title
    Row(
        Modifier.width(PanelWidth).height(HeadHeight).background(if (focused) Tone.Focus else Color.White.copy(alpha = if (writing) .18f else .1f), PillShape).padding(start = 13.dp, end = 5.dp),
        Arrangement.spacedBy(9.dp), Alignment.CenterVertically
    ) {
        Icon(Icons.Rounded.Search, null, Modifier.size(17.dp), if (focused) Tone.Ink else Tone.Row)
        Box(Modifier.weight(1f), Alignment.CenterStart) {
            val typed = Type.style(15.5f, 20f, FontWeight.SemiBold)
            when {
                writing -> TvKeyboard(model, typed, onWritten)
                voice.listening && model.text.isEmpty() -> Text(stringResource(R.string.smx_listening), style = Type.style(14f, 18f, FontWeight.Medium), color = Tone.Body, maxLines = 1)
                model.text.isEmpty() -> Text(stringResource(R.string.smx_search), style = Type.style(14f, 18f, FontWeight.Medium), color = if (focused) Tone.Ink else Tone.Row, maxLines = 1)
                // The end of a long text is what is being typed.
                else -> Row(Modifier.clipToBounds().endFirst(), verticalAlignment = Alignment.CenterVertically) {
                    Text(model.text.replace(' ', '\u00A0'), style = typed, color = ink, maxLines = 1, softWrap = false)
                    Box(Modifier.padding(start = 1.5.dp).size(1.5.dp, 18.dp).background(ink))
                }
            }
        }
        if (voice.offered) {
            val on = board.zone == Zone.MIC
            val beat by animateFloatAsState(if (voice.listening) 1f else 0f, tween(300), label = "listening")
            Box(Modifier.size(28.dp).background(if (on) Tone.Focus else Color.White.copy(alpha = .2f * beat), CircleShape), Alignment.Center) {
                Icon(Icons.Rounded.Mic, null, Modifier.size(16.dp), if (on || focused) Tone.Ink else if (voice.listening) Tone.Title else Tone.Row)
            }
        }
    }
}

@Composable
private fun TvKeyboard(model: SearchPageModel, style: androidx.compose.ui.text.TextStyle, onWritten: () -> Unit) {
    val focus = remember { FocusRequester() }
    val keyboard = LocalSoftwareKeyboardController.current
    var value by remember { mutableStateOf(TextFieldValue(model.text, TextRange(model.text.length))) }
    var had by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { withFrameNanos { }; runCatching { focus.requestFocus() }; keyboard?.show() }
    fun done() { keyboard?.hide(); onWritten() }
    BasicTextField(
        value, { value = it; model.write(it.text) },
        Modifier.fillMaxWidth().focusRequester(focus).onFocusChanged { if (it.isFocused) had = true else if (had) onWritten() }
            .onPreviewKeyEvent {
                // The remote leaves the field up or down: the page takes over again.
                val code = it.nativeKeyEvent.keyCode
                if (code != android.view.KeyEvent.KEYCODE_DPAD_DOWN && code != android.view.KeyEvent.KEYCODE_DPAD_UP) return@onPreviewKeyEvent false
                done()
                true
            },
        textStyle = style.copy(color = Tone.Title), singleLine = true, cursorBrush = SolidColor(Color.White),
        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search), keyboardActions = KeyboardActions(onSearch = { done() })
    )
}

// ---- small helpers of the page's layout ----

/** A line that is longer than its room shows its end. */
private fun Modifier.endFirst() = layout { it, room ->
    val placed = it.measure(room.copy(minWidth = 0, maxWidth = Constraints.Infinity))
    val width = minOf(placed.width, room.maxWidth)
    layout(width, placed.height) { placed.place(width - placed.width, 0) }
}

/** The line may be as long as it needs, and begins where its room begins. */
internal fun Modifier.layoutFree() = layout { it, room ->
    val placed = it.measure(room.copy(minWidth = 0, maxWidth = Constraints.Infinity))
    layout(room.maxWidth, placed.height) { placed.place(0, 0) }
}

internal fun Modifier.placed(at: (x: Int, width: Int) -> Unit) = onPlaced { at(it.positionInParent().x.toInt(), it.size.width) }

/** What runs out of its room fades there instead of being cut. */
internal fun Modifier.fadedEnd(start: () -> Boolean, end: () -> Boolean) = graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }.drawWithContent {
    drawContent()
    val wide = 70.dp.toPx() / size.width
    drawRect(
        Brush.horizontalGradient(0f to if (start()) Color.Transparent else Color.Black, wide to Color.Black, 1f - wide to Color.Black, 1f to if (end()) Color.Transparent else Color.Black),
        blendMode = BlendMode.DstIn
    )
}
