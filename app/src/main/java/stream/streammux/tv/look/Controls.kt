package stream.streammux.tv.look

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.ClickableSurfaceDefaults
import androidx.tv.material3.Icon
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Surface
import androidx.tv.material3.Text
import com.nuvio.tv.ui.util.rememberRawSvgPainter

internal val PillShape = RoundedCornerShape(50)

/** The text styles of the look, in the app's own font. */
internal object Type {
    val genres @Composable get() = style(12.5f, 16f, FontWeight.Medium)
    val body @Composable get() = style(12f, 15.5f, FontWeight.Normal)
    val info @Composable get() = style(12f, 16f, FontWeight.Medium)
    val button @Composable get() = style(14.5f, 18f, FontWeight.SemiBold)
    val row @Composable get() = style(16f, 20f, FontWeight.SemiBold)
    val badge @Composable get() = style(8f, 10f, FontWeight.Bold)
    val caption @Composable get() = style(10f, 13f, FontWeight.Medium)

    @Composable
    fun style(size: Float, line: Float, weight: FontWeight): TextStyle = MaterialTheme.typography.bodyMedium.copy(
        fontSize = size.sp, lineHeight = line.sp, fontWeight = weight, letterSpacing = (size * -.011f).sp
    )
}

/** White under the focus with near-black ink; at rest a breath of white when chosen, or [rest]. */
@Composable
internal fun Pill(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    selected: Boolean = false,
    rest: Color = Color.Transparent,
    padding: Dp = 16.dp,
    content: @Composable RowScope.() -> Unit
) = Surface(
    onClick = onClick,
    modifier = modifier.height(Gauge.Control),
    shape = ClickableSurfaceDefaults.shape(PillShape),
    scale = ClickableSurfaceDefaults.scale(focusedScale = 1f),
    colors = ClickableSurfaceDefaults.colors(
        containerColor = if (selected) Color.White.copy(alpha = .16f) else rest,
        contentColor = if (selected || rest != Color.Transparent) Color.White else Tone.Control,
        focusedContainerColor = Tone.Focus,
        focusedContentColor = Tone.Ink,
        pressedContainerColor = Color.White.copy(alpha = .8f),
        pressedContentColor = Tone.Ink
    )
) {
    Row(
        Modifier.height(Gauge.Control).padding(horizontal = padding), verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp), content = content
    )
}

/** The first button of a title. */
@Composable
internal fun PlayPill(text: String, onClick: () -> Unit, modifier: Modifier = Modifier, icon: ImageVector = Icons.Rounded.PlayArrow) =
    Pill(onClick, modifier, rest = Tone.Glass, padding = 14.dp) {
        Icon(icon, null, Modifier.size(20.dp))
        Text(text, Modifier.padding(end = 4.dp), style = Type.button, maxLines = 1)
    }

/** The ones after it: a glyph on a disc of glass, or bare when [disc] is off. */
@Composable
internal fun RoundButton(
    icon: ImageVector, label: String, onClick: () -> Unit, modifier: Modifier = Modifier, disc: Boolean = true, glyph: Dp = 17.dp
) = Surface(
    onClick = onClick,
    modifier = modifier.size(Gauge.Control).semantics { contentDescription = label },
    shape = ClickableSurfaceDefaults.shape(CircleShape),
    scale = ClickableSurfaceDefaults.scale(focusedScale = 1f),
    colors = ClickableSurfaceDefaults.colors(
        containerColor = if (disc) Tone.Glass else Color.Transparent, contentColor = Color.White,
        focusedContainerColor = Tone.Focus, focusedContentColor = Tone.Ink,
        pressedContainerColor = Color.White.copy(alpha = .8f), pressedContentColor = Tone.Ink
    )
) { Box(Modifier.fillMaxSize(), Alignment.Center) { Icon(icon, null, Modifier.size(glyph)) } }

/** A badge in one colour, always: an outline with its letters, or [filled] with the letters cut in dark. */
@Composable
internal fun Badge(text: String, modifier: Modifier = Modifier, filled: Boolean = false, large: Boolean = false) = Box(
    modifier.height(if (large) 17.dp else 11.5.dp).then(
        if (filled) Modifier.background(Tone.Badge, RoundedCornerShape(2.5.dp)) else Modifier.border(.9.dp, Tone.Badge, RoundedCornerShape(2.5.dp))
    ).padding(horizontal = if (large) 6.dp else 3.5.dp),
    Alignment.Center
) { Text(text, style = if (large) Type.style(11f, 14f, FontWeight.Bold) else Type.badge, color = if (filled) Tone.Ink else Tone.Badge, maxLines = 1) }

/** In the library or not, as the reference draws it. */
internal fun libraryGlyph(saved: Boolean): ImageVector = if (saved) Icons.Rounded.Check else Icons.Rounded.Add

/** One line of a list at the side of a page: bare at rest, a white pill under the focus. */
@Composable
internal fun SideItem(
    title: String, icon: ImageVector?, rawIcon: Int?, chosen: Boolean, onClick: () -> Unit, modifier: Modifier, onFocused: () -> Unit
) = Pill(
    onClick, modifier.fillMaxWidth().onFocusChanged { if (it.isFocused) onFocused() }
        .semantics { role = Role.Tab; selected = chosen; contentDescription = title },
    selected = chosen, padding = 11.dp
) {
    if (rawIcon != null) Icon(rememberRawSvgPainter(rawIcon), null, Modifier.size(16.dp)) else if (icon != null) Icon(icon, null, Modifier.size(16.dp))
    Text(title, Modifier.padding(start = 3.dp), style = Type.style(13f, 18f, FontWeight.Medium), maxLines = 1, overflow = TextOverflow.Ellipsis)
}

/** The disc under a round button that upstream draws. */
internal fun focusFill(focused: Boolean): Color = if (focused) Tone.Focus else Color.White.copy(alpha = .10f)

/** Material's buttons as plain discs: no finger-sized room around them and no grey over the one in focus. */
@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
@Composable
internal fun PlainDiscs(content: @Composable () -> Unit) {
    if (!com.nuvio.tv.BuildConfig.STREAMMUX) return content()
    androidx.compose.runtime.CompositionLocalProvider(
        androidx.compose.material3.LocalMinimumInteractiveComponentSize provides Dp.Unspecified,
        androidx.compose.material3.LocalRippleConfiguration provides null, content = content
    )
}
