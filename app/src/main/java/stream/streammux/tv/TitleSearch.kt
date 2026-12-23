package stream.streammux.tv

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import com.nuvio.tv.BuildConfig
import com.nuvio.tv.domain.model.Meta
import com.nuvio.tv.domain.model.Stream
import com.nuvio.tv.domain.model.Video
import com.nuvio.tv.domain.repository.StreamRepository
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.withTimeoutOrNull

/** Passing through a page asks for nothing: each question makes StreamMux search every source of the account. */
private const val SETTLE_MS = 400L

/** A series knows its next episode a moment after the page opens. */
private const val NEXT_EPISODE_MS = 3_000L

/** Play never stays locked: past this, a press goes on by itself. */
private const val LONGEST_WAIT_MS = 45_000L

/**
 * Searches while the title's page is open. The repository keeps the search running and its answer
 * for a while, and Play asks it the same question, so the press finds the stream already chosen.
 */
@HiltViewModel
class TitleSearch @Inject constructor(private val streams: StreamRepository) : ViewModel() {
    suspend fun known(meta: Meta, video: Video?): Boolean =
        !streams.getCachedStreamsFromAllAddons(meta.apiType, video?.id ?: meta.id, video?.season, video?.episode).isNullOrEmpty()

    /** The stream StreamMux answered with, if it already has. */
    suspend fun first(meta: Meta, video: Video?): Stream? =
        streams.getCachedStreamsFromAllAddons(meta.apiType, video?.id ?: meta.id, video?.season, video?.episode)
            ?.flatMap { it.streams }?.firstOrNull { it.description.orEmpty().contains("Vídeo: ") || it.title.orEmpty().contains("Vídeo: ") }

    suspend fun search(meta: Meta, video: Video?) = streams.getStreamsFromAllAddons(
        type = meta.apiType, videoId = video?.id ?: meta.id, season = video?.season, episode = video?.episode, contentId = meta.id
    ).collect()
}

/** True while StreamMux still looks for the stream that Play would open. */
@Composable
fun searchesStream(meta: Meta, video: Video?, nextEpisodeKnown: Boolean): Boolean {
    if (!BuildConfig.STREAMMUX) return false
    val search: TitleSearch = hiltViewModel()
    val id = video?.id ?: meta.id
    var searching by remember(id) { mutableStateOf(true) }
    LaunchedEffect(id, nextEpisodeKnown) {
        if (!nextEpisodeKnown) delay(NEXT_EPISODE_MS)
        if (!search.known(meta, video)) {
            delay(SETTLE_MS)
            withTimeoutOrNull(LONGEST_WAIT_MS) { search.search(meta, video) }
        }
        searching = false
    }
    return searching
}
