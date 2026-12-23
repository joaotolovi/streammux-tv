package stream.streammux.tv.look

import android.content.Context
import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.tween
import androidx.compose.animation.core.updateTransition
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.tv.material3.Text
import com.nuvio.tv.R
import com.nuvio.tv.domain.model.CollectionFolder
import com.nuvio.tv.domain.model.Meta
import com.nuvio.tv.domain.model.MetaPreview
import com.nuvio.tv.ui.screens.home.ContinueWatchingItem
import com.nuvio.tv.ui.screens.home.extractYearOrRange
import com.nuvio.tv.ui.util.localizeEpisodeTitle
import com.nuvio.tv.ui.util.localizedContentType
import com.nuvio.tv.ui.util.localizedGenreLabel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest

/** What the card under the focus tells of its title, above the rows. */
@Immutable
internal data class Told(
    val id: String, val type: String, val source: String?, val name: String, val logo: String?,
    val line: String, val age: String?, val synopsis: String?, val picture: String?
)

private fun lineOf(context: Context, type: String, genres: List<String>, year: String?) =
    (listOf(localizedContentType(context, type)) + genres.take(2).map { localizedGenreLabel(context, it) } + listOfNotNull(year))
        .filter(String::isNotBlank).joinToString(" · ")

private fun String?.orEmptyFor(known: Boolean) = if (known) orEmpty() else this

private fun String?.filled() = this?.trim()?.takeIf(String::isNotEmpty)

/** A channel has only its logo, too small and too loud to fill a page: its name and what is on now stand on plain black. */
private fun MetaPreview.isChannel() = apiType == "tv" || apiType == "channel"

internal fun MetaPreview.told(context: Context) = Told(
    id, apiType, sourceAddonBaseUrl, name, logo.takeUnless { isChannel() }, lineOf(context, apiType, genres, extractYearOrRange(releaseInfo)),
    ageRating.filled(), description.filled().orEmptyFor(isChannel()), if (isChannel()) "" else background.filled() ?: landscapePoster.filled()
)

/** The one half watched is known by its episode, which says more there than the genres do. */
internal fun ContinueWatchingItem.told(context: Context): Told {
    fun line(type: String, season: Int?, episode: Int?, title: String?, genres: List<String>, year: String?) =
        if (season == null || episode == null) lineOf(context, type, genres, year)
        else listOfNotNull(context.getString(R.string.season_episode_format, season, episode), title.filled()?.localizeEpisodeTitle(context)).joinToString(" · ")
    return when (this) {
        is ContinueWatchingItem.InProgress -> with(progress) {
            Told(
                contentId, contentType, null, name, logo,
                line(contentType, season, episode, episodeTitle, genres, extractYearOrRange(releaseInfo)),
                null, episodeDescription.filled(), backdrop.filled() ?: episodeThumbnail.filled()
            )
        }
        is ContinueWatchingItem.NextUp -> with(info) {
            Told(
                contentId, contentType, null, name, logo, line(contentType, season, episode, episodeTitle, genres, null),
                null, episodeDescription.filled(), backdrop.filled() ?: thumbnail.filled()
            )
        }
    }
}

internal fun CollectionFolder.told() = Told(id, "", null, title, titleLogoUrl, "", null, null, heroBackdropUrl.filled() ?: coverImageUrl.filled())

private fun Told.with(meta: Meta) = copy(
    logo = logo.filled() ?: meta.logo, age = age ?: meta.ageRating.filled(),
    synopsis = synopsis ?: meta.description.filled(), picture = picture ?: meta.backdropUrl.filled()
)

/**
 * The words of the title under the focus, in the place the first title had. Passing over a row of cards costs nothing:
 * the words follow once the focus rests on one, its picture right after them, and then those of the cards [beside] it are
 * made ready.
 */
@OptIn(androidx.compose.animation.ExperimentalAnimationApi::class)
@Composable
internal fun Spotlight(
    focused: () -> Told?, meta: suspend (Told) -> Meta?, onPicture: (String?) -> Unit, beside: () -> List<String>, shown: () -> Float, modifier: Modifier = Modifier
) {
    var at by remember { mutableStateOf<Told?>(null) }
    val ask by rememberUpdatedState(meta)
    val picture by rememberUpdatedState(onPicture)
    val under by rememberUpdatedState(focused)
    val next by rememberUpdatedState(beside)
    val context = LocalContext.current
    LaunchedEffect(Unit) {
        snapshotFlow { under() }.collectLatest { told ->
            if (told == null) return@collectLatest
            Pictures.know(told.id, told.picture)
            if (at != null) delay(WORDS_MS)
            // The same title again, as after a refresh of its row: what was already looked up for it stays.
            if (at?.id != told.id || at?.line != told.line) at = told
            delay(PICTURE_MS)
            var full = at ?: told
            // What is known is shown at once, and only what is missing is waited for.
            val known = full.picture?.also { picture(it) }
            if (full.type.isNotEmpty() && (full.synopsis == null || full.picture == null)) {
                ask(full)?.let { full = full.with(it); at = full; Pictures.know(full.id, full.picture) }
            }
            if (known == null) picture(full.picture.orEmpty())
            delay(NEXT_MS)
            next().forEach { Scenes.of(context, it) }
        }
    }
    Box(modifier.fillMaxWidth().height(RowsTop - WordsAbove).graphicsLayer { alpha = shown(); compositingStrategy = CompositingStrategy.ModulateAlpha }) {
        updateTransition(at, label = "spotlight").Crossfade(
            Modifier.align(Alignment.BottomStart), tween(220), contentKey = { it?.id to it?.line }
        ) { told ->
            if (told != null) Column(Modifier.padding(start = Gauge.Margin)) {
                TitleArt(told.logo, told.name)
                if (told.line.isNotEmpty()) {
                    Spacer(Modifier.height(10.dp))
                    GenreLine(told.line, told.age)
                }
                told.synopsis.filled()?.let {
                    Spacer(Modifier.height(8.dp))
                    Text(it, Modifier.width(384.dp), style = Type.body, color = Tone.Control, maxLines = 4, overflow = TextOverflow.Ellipsis)
                }
            }
        }
    }
}

/** A row that leaves upwards is gone before it reaches the words. */
internal fun Modifier.underWords(list: LazyListState, key: Any): Modifier = graphicsLayer {
    compositingStrategy = CompositingStrategy.ModulateAlpha
    val top = list.layoutInfo.visibleItemsInfo.firstOrNull { it.key == key }?.offset ?: return@graphicsLayer
    alpha = ((top - (RowsTop - ROW_FADE).toPx()) / (ROW_FADE - 12.dp).toPx()).coerceIn(0f, 1f)
}

/** Where the row under the focus stands, its name first: under the words, with the next row's name in sight below. */
internal val RowsTop = 268.dp
internal val RowHeading = 32.dp
private val WordsAbove = 16.dp
private val ROW_FADE = 110.dp

private const val WORDS_MS = 90L
private const val PICTURE_MS = 60L
private const val NEXT_MS = 200L
