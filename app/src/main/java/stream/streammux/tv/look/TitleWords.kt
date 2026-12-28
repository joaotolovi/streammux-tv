package stream.streammux.tv.look

import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.expandVertically
import android.icu.text.DateFormat
import android.icu.util.ULocale
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.tv.material3.Text
import com.nuvio.tv.R
import com.nuvio.tv.domain.model.Meta
import com.nuvio.tv.domain.model.Video
import com.nuvio.tv.ui.util.localizedContentType
import com.nuvio.tv.ui.util.localizedGenreLabel
import java.time.Instant
import java.time.LocalDate
import java.time.OffsetDateTime
import java.time.ZoneOffset
import java.util.Date
import java.util.Locale

/** What a title says of itself between its lettering and its buttons. */
@Composable
internal fun TitleWords(
    meta: Meta, video: Video?, imdb: Float?, tmdb: Float?, trailer: Boolean, play: FocusRequester?,
    onFocused: () -> Unit, onReadAll: () -> Unit, onCut: (Boolean) -> Unit
) {
    val context = LocalContext.current
    val genres = remember(meta.genres, meta.apiType) {
        (listOf(localizedContentType(context, meta.apiType)) + meta.genres.take(2).map { localizedGenreLabel(context, it) })
            .filter(String::isNotBlank).joinToString(" · ")
    }
    val facts = remember(meta, video?.id) {
        val runtime = video?.runtime?.let(::hoursAndMinutes) ?: meta.runtime?.let(::minutesIn)?.let(::hoursAndMinutes)
        listOfNotNull(dated(video?.released ?: meta.released) ?: meta.releaseInfo?.trim()?.takeIf(String::isNotEmpty), runtime).joinToString(" · ")
    }
    Column {
        GenreLine(genres, meta.ageRating?.trim())
        // Over a trailer there is nothing to read: the title comes down to the buttons, which stay where they are.
        AnimatedVisibility(
            !trailer, enter = fadeIn(tween(350, 150)) + expandVertically(tween(400), Alignment.Top),
            exit = fadeOut(tween(300)) + shrinkVertically(tween(600), Alignment.Top)
        ) {
            Column {
                meta.description?.takeIf(String::isNotBlank)?.let {
                    Spacer(Modifier.height(10.dp))
                    Synopsis(it, play, onFocused, onReadAll, onCut)
                }
                val told = facts.isNotEmpty() || imdb != null || tmdb != null
                if (told) Spacer(Modifier.height(9.dp))
                if (told) Row(Modifier.height(16.dp), Arrangement.spacedBy(6.dp), Alignment.CenterVertically) {
                    if (facts.isNotEmpty()) Text(facts, style = Type.info, color = Tone.Info, maxLines = 1)
                    imdb?.let { Score("IMDb", String.format(Locale.getDefault(), "%.1f", it)) }
                    tmdb?.let { Score("TMDB", "${(it * 10).toInt()}%") }
                }
            }
        }
        Spacer(Modifier.height(15.dp))
    }
}

/** What Play opens, right under it. The line is there from the start, so that nothing moves when the answer comes. */
@Composable
internal fun PlayBadges(badges: List<String>) = Box(Modifier.padding(top = 9.dp).height(17.dp)) {
    AnimatedVisibility(badges.isNotEmpty(), enter = fadeIn(tween(350)), exit = fadeOut(tween(150))) {
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) { badges.forEach { Badge(it, filled = it == "4K", large = true) } }
    }
}

@Composable
private fun Score(source: String, value: String) = Row(horizontalArrangement = Arrangement.spacedBy(3.5.dp), verticalAlignment = Alignment.CenterVertically) {
    Badge(source)
    Text(value, style = Type.info, color = Tone.Info, maxLines = 1)
}

/** Four lines; when there is more, it takes the focus from below and opens in full. */
@Composable
private fun Synopsis(text: String, play: FocusRequester?, onFocused: () -> Unit, onReadAll: () -> Unit, onCut: (Boolean) -> Unit) {
    var cut by remember(text) { mutableStateOf(false) }
    var focused by remember { mutableStateOf(false) }
    val readMore = stringResource(R.string.hero_synopsis_read_more)
    Text(
        text, style = Type.body, color = if (focused) Tone.Info else Tone.Synopsis, maxLines = 4, overflow = TextOverflow.Ellipsis,
        onTextLayout = { if (cut != it.hasVisualOverflow) { cut = it.hasVisualOverflow; onCut(cut) } },
        // The room around the words is there with and without the focus, so that nothing moves.
        modifier = Modifier.offset(x = (-8).dp)
            .onFocusChanged { focused = it.isFocused; if (it.isFocused) onFocused() }
            .focusProperties { canFocus = cut; up = FocusRequester.Cancel; if (play != null) down = play }
            .background(if (focused) Color.White.copy(alpha = .12f) else Color.Transparent, RoundedCornerShape(7.dp))
            .clickable(remember { MutableInteractionSource() }, null, enabled = cut, onClick = onReadAll)
            .semantics { contentDescription = if (cut) "$text $readMore" else text }
            .padding(horizontal = 8.dp, vertical = 4.dp).width(330.dp)
    )
}

/** Who is in it and who made it, at the right end of the buttons' line: the labels fainter than the names. */
@Composable
internal fun Credits(meta: Meta, modifier: Modifier = Modifier) {
    val starring = stringResource(R.string.smx_starring)
    val directing = stringResource(R.string.smx_directing)
    val text = remember(meta, starring, directing) {
        val cast = meta.castMembers.filterNot { it.character in setOf("Creator", "Director", "Writer") }.map { it.name }.ifEmpty { meta.cast }.take(3)
        buildAnnotatedString {
            fun line(label: String, names: List<String>) {
                if (names.isEmpty()) return
                if (length > 0) append('\n')
                withStyle(SpanStyle(color = Color.White.copy(alpha = .60f))) { append("$label ") }
                append(names.joinToString(", "))
            }
            line(starring, cast)
            line(directing, meta.director.take(2))
        }
    }
    if (text.isNotEmpty()) Text(text, modifier.width(214.dp), style = Type.body, color = Tone.Synopsis, maxLines = 4, overflow = TextOverflow.Ellipsis)
}

private fun dated(raw: String?): String? {
    if (raw.isNullOrBlank()) return null
    val day = runCatching { OffsetDateTime.parse(raw).toLocalDate() }.getOrNull()
        ?: runCatching { LocalDate.parse(raw.take(10)) }.getOrNull() ?: return null
    val format = DateFormat.getPatternInstance(DateFormat.YEAR_ABBR_MONTH_DAY, ULocale.getDefault())
    format.timeZone = android.icu.util.TimeZone.GMT_ZONE
    return format.format(Date.from(Instant.from(day.atStartOfDay(ZoneOffset.UTC))))
}

private fun minutesIn(raw: String): Int? {
    val hours = Regex("(\\d+)\\s*h").find(raw)?.groupValues?.get(1)?.toInt()
    val minutes = Regex("(\\d+)\\s*m").find(raw)?.groupValues?.get(1)?.toInt()
    return (if (hours != null || minutes != null) (hours ?: 0) * 60 + (minutes ?: 0) else raw.filter(Char::isDigit).toIntOrNull())?.takeIf { it > 0 }
}

internal fun hoursAndMinutes(total: Int): String? = when {
    total <= 0 -> null
    total < 60 -> "$total min"
    total % 60 == 0 -> "${total / 60} h"
    else -> "${total / 60} h ${total % 60} min"
}
