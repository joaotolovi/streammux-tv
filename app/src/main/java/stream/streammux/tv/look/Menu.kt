package stream.streammux.tv.look

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import com.nuvio.tv.LocalSidebarExpanded
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.layout
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.tv.material3.ClickableSurfaceDefaults
import androidx.tv.material3.Icon
import androidx.tv.material3.Surface
import androidx.tv.material3.Text
import com.nuvio.tv.DrawerItem
import com.nuvio.tv.R
import com.nuvio.tv.ui.components.ProfileAvatarCircle
import com.nuvio.tv.ui.theme.NuvioTheme
import com.nuvio.tv.ui.util.rememberRawSvgPainter

internal val MenuWidth = 230.dp

/** What the closed menu takes from the left of every page that has it. */
internal val RailInset = 40.dp

/** How far the menu pushed this page to the right; nothing on the pages without it. */
internal val LocalBesideMenu = compositionLocalOf { 0.dp }

/** The page begins beside the menu, but its picture and its rows run on beneath it to the edge of the screen. */
@Composable
internal fun Modifier.underMenu(): Modifier {
    val beside = LocalBesideMenu.current
    if (beside <= 0.dp) return this
    return layout { it, room ->
        val more = beside.roundToPx()
        val placed = it.measure(room.copy(minWidth = room.maxWidth + more, maxWidth = room.maxWidth + more))
        layout(room.maxWidth, placed.height) { placed.placeRelative(-more, 0) }
    }
}

/** What a page does while the menu is open over it: its words leave, as half of them would stick out beside the menu. */
@Stable
internal class BesideMenu {
    private val shown = Animatable(1f)
    private var opened = false

    /** Read it while drawing only. */
    val words get() = shown.value

    /** True once after each time the menu was open. */
    fun takeReturn() = opened.also { opened = false }

    /** On its own, so that opening the menu does not rebuild the page. */
    @Composable
    fun Watch() {
        val open = LocalSidebarExpanded.current
        LaunchedEffect(open) {
            if (open) opened = true
            shown.animateTo(if (open) 0f else 1f, tween(if (open) 160 else 260))
        }
    }
}

/** A card dissolves as it slides under the menu, so that none is ever seen cut or behind the icons. */
@Composable
internal fun Modifier.slipsUnderMenu(row: LazyListState, index: Int): Modifier =
    if (LocalBesideMenu.current <= 0.dp) this else graphicsLayer {
        compositingStrategy = CompositingStrategy.ModulateAlpha
        val past = row.layoutInfo.visibleItemsInfo.firstOrNull { it.index == index }?.offset ?: 0
        alpha = (1f + past / SlipWidth.toPx()).coerceIn(0f, 1f)
    }

private val SlipWidth = 64.dp
private val Edge = 28.dp
private val RowGap = 4.dp
private val RowHeight = 54.dp

/** The pages stand as one group in the middle; with many of them the rows get lower so as to stay clear of the profile and the logo. */
private fun rowHeight(inner: Dp, rows: Int) =
    if (rows == 0) RowHeight else ((inner - (RowHeight + 8.dp) * 2 - RowGap * (rows - 1)) / rows).coerceIn(38.dp, RowHeight)

/** The page darkens towards the menu's edge. Nothing is blurred: that would copy the whole page on every frame. */
@Composable
internal fun MenuShade(width: Dp, solid: Float, strength: () -> Float, modifier: Modifier = Modifier, near: Float = .92f) = Box(
    modifier.width(width).fillMaxHeight().drawWithCache {
        val shade = Brush.horizontalGradient(0f to Color.Black, solid to Color.Black.copy(alpha = near), 1f to Color.Transparent)
        onDrawBehind { strength().let { if (it > 0f) drawRect(shade, alpha = it) } }
    }
)

/** How far a page darkens the menu beside it, from 0 to 1, while something on it plays. Read it while drawing only. */
internal object Lights {
    val down = androidx.compose.runtime.mutableFloatStateOf(0f)
}

/** The closed menu: who is watching, the pages with the current one marked, and our symbol. */
@Composable
internal fun Rail(
    items: List<DrawerItem>, selectedRoute: String?, profile: String, profileColor: String, avatar: String?, showProfile: Boolean,
    onOpen: () -> Unit, modifier: Modifier = Modifier
) = BoxWithConstraints(
    modifier.width(62.dp).fillMaxHeight().graphicsLayer {
        compositingStrategy = CompositingStrategy.ModulateAlpha
        alpha = 1f - Lights.down.floatValue / 2
    }.focusProperties { canFocus = false }.clickable(onClick = onOpen).padding(vertical = Edge)
) {
    if (showProfile && profile.isNotEmpty()) Box(Modifier.height(RowHeight).padding(start = 17.dp), Alignment.Center) {
        ProfileAvatarCircle(profile, profileColor, size = 28.dp, avatarImageUrl = avatar, imageCrossfade = false)
    }
    val height = rowHeight(maxHeight, items.size)
    Column(Modifier.align(Alignment.CenterStart), Arrangement.spacedBy(RowGap)) {
        items.forEach { item ->
            val chosen = item.route == selectedRoute
            Row(Modifier.height(height).padding(start = 10.dp), Arrangement.spacedBy(9.dp), Alignment.CenterVertically) {
                Mark(chosen)
                Glyph(item, if (chosen) Tone.Title else Tone.Row, 18.dp)
            }
        }
    }
    Box(Modifier.align(Alignment.BottomStart).padding(start = 20.dp).size(22.dp, 26.dp), Alignment.Center) {
        Image(painterResource(R.drawable.smx_mark), null, Modifier.height(25.dp))
    }
}

@Composable
private fun Mark(shown: Boolean) = Box(
    Modifier.size(3.dp, 16.dp).background(if (shown) NuvioTheme.colors.Secondary else Color.Transparent, CircleShape)
)

/** The open menu: the profile above, the pages in the middle, our name below. */
@Composable
internal fun Menu(
    items: List<DrawerItem>, selectedRoute: String?, canFocus: Boolean,
    requesters: Map<String, FocusRequester>, onFocused: (Int) -> Unit, onClick: (String) -> Unit,
    profile: String, profileColor: String, avatar: String?, showProfile: Boolean, onProfile: () -> Unit
) = BoxWithConstraints(Modifier.width(MenuWidth).fillMaxHeight().padding(start = 20.dp, end = 12.dp, top = Edge, bottom = Edge)) {
    if (showProfile && profile.isNotEmpty()) MenuRow(
        profile, null, false, canFocus, 46.dp, Modifier.align(Alignment.TopStart), { onFocused(items.size) }, onProfile,
    ) { ProfileAvatarCircle(profile, profileColor, size = 32.dp, avatarImageUrl = avatar, imageCrossfade = false) }
    val height = rowHeight(maxHeight, items.size)
    Column(Modifier.align(Alignment.CenterStart).fillMaxWidth(), Arrangement.spacedBy(RowGap)) {
        items.forEachIndexed { index, item ->
            MenuRow(
                item.label, item, selectedRoute == item.route, canFocus, height.coerceAtMost(46.dp),
                Modifier.padding(vertical = (height - height.coerceAtMost(46.dp)) / 2).focusRequester(requesters.getValue(item.route)),
                { onFocused(index) }, { onClick(item.route) }
            )
        }
    }
    Image(
        painterResource(R.drawable.smx_wordmark), stringResource(R.string.app_name),
        Modifier.align(Alignment.BottomStart).padding(start = 20.dp).height(28.dp)
    )
}

@Composable
private fun MenuRow(
    label: String, item: DrawerItem?, chosen: Boolean, canFocus: Boolean, height: Dp, modifier: Modifier, onFocused: () -> Unit, onClick: () -> Unit,
    picture: @Composable () -> Unit = {}
) {
    var focused by remember { mutableStateOf(false) }
    val tint = if (focused) Tone.Ink else if (chosen) Tone.Title else Tone.Control
    Surface(
        onClick = onClick,
        modifier = modifier.fillMaxWidth().height(height)
            .onFocusChanged { focused = it.isFocused; if (it.isFocused) onFocused() }
            .focusProperties { this.canFocus = canFocus }
            .semantics { role = Role.Tab; selected = chosen; contentDescription = label },
        shape = ClickableSurfaceDefaults.shape(PillShape),
        scale = ClickableSurfaceDefaults.scale(focusedScale = 1f),
        colors = ClickableSurfaceDefaults.colors(
            containerColor = Color.Transparent, focusedContainerColor = Color.White.copy(alpha = .93f),
            pressedContainerColor = Color.White.copy(alpha = .8f)
        )
    ) {
        Row(Modifier.fillMaxSize().padding(start = if (item == null) 8.dp else 10.dp, end = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            if (item != null) {
                Mark(chosen && !focused)
                Spacer(Modifier.width(10.dp))
                Glyph(item, tint, 18.dp)
            } else picture()
            Text(
                label, Modifier.padding(start = 12.dp), style = Type.style(15f, 20f, if (chosen || focused || item == null) FontWeight.SemiBold else FontWeight.Medium),
                color = tint, maxLines = 1, overflow = TextOverflow.Ellipsis
            )
        }
    }
}

@Composable
private fun Glyph(item: DrawerItem, tint: Color, size: Dp) {
    val square = Modifier.size(size)
    item.icon?.let { Icon(it, null, square, tint) } ?: item.iconRes?.let { Icon(rememberRawSvgPainter(it), null, square, tint) }
}
