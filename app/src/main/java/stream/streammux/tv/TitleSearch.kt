package stream.streammux.tv

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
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
import com.nuvio.tv.domain.model.WatchProgress
import com.nuvio.tv.domain.repository.StreamRepository
import com.nuvio.tv.domain.repository.WatchProgressRepository
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.firstOrNull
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
class TitleSearch @Inject constructor(
    private val streams: StreamRepository,
    private val open: OpenTitle,
    private val progress: WatchProgressRepository
) : ViewModel() {
    suspend fun enter(meta: Meta, video: Video?) = open.enter(meta.id, video?.id ?: meta.id, stoppedAt(meta, video))

    /** Where Play goes on: 0 from the start, null when only a part of the title is known. */
    private suspend fun stoppedAt(meta: Meta, video: Video?): Long? {
        val season = video?.season
        val episode = video?.episode
        return (if (season != null && episode != null) progress.getEpisodeProgress(meta.id, season, episode) else progress.getProgress(meta.id)).stoppedAt()
    }
    fun again(meta: Meta, video: Video?) = open.again(video?.id ?: meta.id)
    fun leave(meta: Meta, video: Video?) = open.leave(video?.id ?: meta.id)

    suspend fun known(meta: Meta, video: Video?): Boolean =
        !streams.getCachedStreamsFromAllAddons(meta.apiType, video?.id ?: meta.id, video?.season, video?.episode).isNullOrEmpty()

    /** The stream StreamMux answered with, if it already has. */
    suspend fun first(meta: Meta, video: Video?): Stream? =
        streams.getCachedStreamsFromAllAddons(meta.apiType, video?.id ?: meta.id, video?.season, video?.episode)
            ?.flatMap { it.streams }?.firstOrNull { it.description.orEmpty().contains("Vídeo: ") || it.title.orEmpty().contains("Vídeo: ") }

    /** The play StreamMux prepared, which Play opens. */
    suspend fun play(meta: Meta, video: Video?): Stream? = first(meta, video)
        ?: streams.getCachedStreamsFromAllAddons(meta.apiType, video?.id ?: meta.id, video?.season, video?.episode)
            ?.flatMap { it.streams }?.firstOrNull { stream -> stream.getStreamUrl()?.let { PlayerPresence.addressOf(it, "ping") } != null }

    suspend fun search(meta: Meta, video: Video?) = streams.getStreamsFromAllAddons(
        type = meta.apiType, videoId = video?.id ?: meta.id, season = video?.season, episode = video?.episode, contentId = meta.id
    ).collect()
}

/** Where the person stopped: 0 at the start, null when only a part of the title is known. */
internal suspend fun Flow<WatchProgress?>.stoppedAt(): Long? {
    val saved = withTimeoutOrNull(1_000L) { firstOrNull() }?.takeIf { it.isInProgress() } ?: return 0L
    return saved.position.takeIf { it > 0L }
}

/** True while StreamMux still looks for the stream that Play would open. */
@Composable
fun searchesStream(meta: Meta, video: Video?, nextEpisodeKnown: Boolean): Boolean {
    if (!BuildConfig.STREAMMUX) return false
    val search: TitleSearch = hiltViewModel()
    val id = video?.id ?: meta.id
    var searching by remember(id) { mutableStateOf(true) }
    val film = LocalFilmBehind.current
    DisposableEffect(id) { onDispose { search.leave(meta, video) } }
    LaunchedEffect(id, nextEpisodeKnown) {
        if (!nextEpisodeKnown) delay(NEXT_EPISODE_MS)
        if (!search.known(meta, video)) {
            delay(SETTLE_MS)
            search.enter(meta, video)
            withTimeoutOrNull(LONGEST_WAIT_MS) { search.search(meta, video) }
        } else {
            search.enter(meta, video)
            search.again(meta, video)
        }
        searching = false
        if (film != null) search.play(meta, video).let { if (it != null) film.offer(meta, video, it) else film.nothing(id) }
    }
    return searching
}
