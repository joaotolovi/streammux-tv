package stream.streammux.tv.live

import android.content.Context
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

data class LiveTvState(
    val lineup: LiveLineup? = null,
    val sections: List<LiveSection> = emptyList(),
    val section: LiveSection = LiveSection.Folder(0),
    val channels: List<LiveChannel> = emptyList(),
    /** A channel's number is its place in the whole lineup, the same in every tab. */
    val numbers: Map<Int, Int> = emptyMap(),
    val favorites: Set<Int> = emptySet()
)

@OptIn(ExperimentalCoroutinesApi::class)
@HiltViewModel
class LiveTvViewModel @Inject constructor(
    @ApplicationContext private val context: Context,
    private val repository: LiveTvRepository
) : ViewModel() {
    private val section = MutableStateFlow<LiveSection?>(null)
    private val _search = MutableStateFlow("")
    val search: StateFlow<String> = _search
    val timetable = repository.timetable

    val state: StateFlow<LiveTvState> = combine(repository.lineup, repository.favorites, repository.recent, section, _search) { lineup, favorites, recent, chosen, search ->
        if (lineup == null) return@combine LiveTvState()
        val sections = lineup.sections(favorites, recent)
        val shown = chosen?.takeIf(sections::contains) ?: sections.firstOrNull { it is LiveSection.Folder } ?: LiveSection.Search
        LiveTvState(
            lineup, sections, shown,
            lineup.channelsOf(shown, favorites, recent, search, System.currentTimeMillis() / 1000),
            lineup.channels.withIndex().associate { (index, channel) -> channel.id to index + 1 },
            favorites.toHashSet()
        )
    }.flowOn(Dispatchers.Default).stateIn(viewModelScope, SharingStarted.Eagerly, LiveTvState())

    private val _failed = MutableStateFlow(false)
    val failed: StateFlow<Boolean> = _failed

    /** The channel on the screen, or the one it is about to change to. */
    private val _playing = MutableStateFlow<LiveChannel?>(null)
    val playing: StateFlow<LiveChannel?> = _playing
    private val _player = MutableStateFlow<LivePlayer?>(null)
    val player: StateFlow<LivePlayer?> = _player
    val status: StateFlow<LiveStatus> = _player.flatMapLatest { it?.status ?: flowOf(LiveStatus.IDLE) }
        .stateIn(viewModelScope, SharingStarted.Eagerly, LiveStatus.IDLE)

    private var tuning: Job? = null
    private var zapList: List<LiveChannel> = emptyList()

    fun shown() { viewModelScope.launch { _failed.value = !repository.refresh(REFRESH_MS) && repository.lineup.value == null } }

    fun retry() { _failed.value = false; shown() }

    fun choose(chosen: LiveSection) { section.value = chosen }
    fun search(text: String) { _search.value = text }
    fun toggleFavorite(channel: LiveChannel) = repository.toggleFavorite(channel.id)

    fun loadGuide(channels: List<LiveChannel>, from: Long, until: Long) {
        viewModelScope.launch { repository.loadGuide(channels.map { it.id }, from, until) }
    }

    /** [among] is what up and down go through afterwards. */
    fun watch(channel: LiveChannel, among: List<LiveChannel> = state.value.channels) {
        zapList = among
        tune(channel, 0)
    }

    /** Holding the key runs through the names; only the channel it stops on is opened. */
    fun zap(step: Int) {
        val list = zapList.ifEmpty { state.value.channels }
        if (list.isEmpty()) return
        val at = list.indexOfFirst { it.id == _playing.value?.id }
        tune(list[(if (at < 0) 0 else at + step).mod(list.size)], ZAP_SETTLE_MS)
    }

    fun watchNumber(number: Int) {
        val channel = state.value.lineup?.channels?.getOrNull(number - 1) ?: return
        watch(channel, state.value.lineup?.channels?.filter { it.folder == channel.folder }.orEmpty())
    }

    fun zapList(): List<LiveChannel> = zapList

    private fun tune(channel: LiveChannel, settleMs: Long) {
        val link = state.value.lineup?.link(channel) ?: return
        _playing.value = channel
        tuning?.cancel()
        tuning = viewModelScope.launch {
            delay(settleMs)
            (_player.value ?: LivePlayer(context).also { _player.value = it }).open(link)
            delay(WATCHED_MS)
            repository.watched(channel.id)
        }
    }

    /** Leaving the tab gives the channel's place back to the lists. */
    fun leave() {
        tuning?.cancel()
        _player.value?.let { player -> _player.value = null; player.release(); }
        _playing.value = null
    }

    override fun onCleared() = leave()

    private companion object {
        const val REFRESH_MS = 5 * 60_000L
        const val ZAP_SETTLE_MS = 350L
        /** A channel only passed by is not a recent one. */
        const val WATCHED_MS = 15_000L
    }
}
