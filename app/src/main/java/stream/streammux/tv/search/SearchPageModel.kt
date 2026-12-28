package stream.streammux.tv.search

import android.content.Context
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.nuvio.tv.core.player.TrailerPlayerPool
import com.nuvio.tv.core.tmdb.TmdbService
import com.nuvio.tv.data.trailer.TrailerPlaybackSource
import com.nuvio.tv.data.trailer.TrailerService
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch
import stream.streammux.tv.Behind
import stream.streammux.tv.BehindChoice
import stream.streammux.tv.look.Pictures

/** What the covers on the page are of. */
internal data class Wish(val text: String = "", val genre: String = "", val tag: String = "", val kind: String = "all")

/** The covers that are up; [next] is the page after them, 0 at the end. */
internal data class Shown(val wish: Wish, val titles: List<Title>, val next: Int, val hints: List<Pick> = emptyList())

@HiltViewModel
internal class SearchPageModel @Inject constructor(
    @ApplicationContext private val context: Context,
    private val client: ExploreClient,
    private val trailers: TrailerService,
    private val tmdb: TmdbService,
    val pool: TrailerPlayerPool
) : ViewModel() {
    var board by mutableStateOf(Board()); private set
    var text by mutableStateOf(""); private set
    var menu by mutableStateOf<List<Pick>>(emptyList()); private set
    /** A theme chosen among the hints, outside any genre. */
    var theme by mutableStateOf<Pick?>(null); private set
    var shown by mutableStateOf<Shown?>(null); private set
    var loading by mutableStateOf(true); private set
    var failed by mutableStateOf(false); private set
    /** Counts what the remote did: whatever waits for the page to rest begins again. */
    var touches by mutableIntStateOf(0); private set
    /** The cover that was closed, or whose title was opened, does not grow again until one moves. */
    var closed by mutableStateOf(false)
    var trailer by mutableStateOf<Pair<String, TrailerPlaybackSource>?>(null); private set
    var mic = false

    val hints: List<Pick> get() = shown?.takeIf { it.wish.text.isNotEmpty() }?.hints.orEmpty()
    val lines: List<Pick> get() = if (text.isBlank()) menu else hints
    val tags: List<Pick> get() = if (text.isBlank()) board.genre?.let { menu.getOrNull(it) }?.tags.orEmpty() else emptyList()
    val room: Room get() = Room(lines.size, text.isNotBlank(), tags.size, shown?.titles?.size ?: 0, mic)
    /** The title under the remote. */
    val title: Title? get() = if (board.zone == Zone.COVERS) shown?.titles?.getOrNull(board.cover) else null

    private val wish by derivedStateOf {
        val kind = KINDS[board.kind]
        if (text.isNotBlank()) Wish(text = text.trim().replace(Regex("\\s+"), " "), kind = kind)
        else theme?.let { Wish(tag = it.id, kind = kind) }
            ?: board.genre?.let { menu.getOrNull(it) }?.let { Wish(genre = it.id, tag = it.tags.getOrNull(board.tag)?.id.orEmpty(), kind = kind) }
            ?: Wish(kind = kind)
    }
    private val known = object : LinkedHashMap<Wish, Shown>(32, .75f, true) {
        override fun removeEldestEntry(eldest: Map.Entry<Wish, Shown>) = size > 48
    }
    /** A hint was chosen: the remote goes to the covers as they come. */
    private var toCovers = false
    private var more: Job? = null
    private var hunt: Job? = null

    init {
        viewModelScope.launch {
            while (menu.isEmpty()) {
                attempt { menu = client.menu(context.resources.configuration.locales[0]) }
                if (menu.isEmpty()) delay(AGAIN_MS)
            }
        }
        viewModelScope.launch { snapshotFlow { wish }.distinctUntilChanged().collectLatest(::bring) }
        viewModelScope.launch { snapshotFlow { title }.distinctUntilChanged().collectLatest { it?.let { title -> complete(title) } } }
    }

    /** False when the remote is at the edge: the page around it takes the key. */
    fun move(way: Way): Boolean {
        val next = board.move(way, room)
        touches++
        if (next == null) return way != Way.LEFT || board.zone !in setOf(Zone.FIELD, Zone.KEYS, Zone.LIST)
        go(next)
        return true
    }

    private fun go(next: Board) {
        if (next.genre != board.genre) theme = null
        if (next != board) { closed = false; toCovers = false; dropTrailer() }
        board = next
        askMore()
    }

    /** False when there is nothing on this page left to go back from. */
    fun back(): Boolean {
        touches++
        val next = board.back(room)
        when {
            next != null -> go(next)
            text.isNotEmpty() -> write("")
            theme != null -> theme = null
            else -> return false
        }
        return true
    }

    fun write(value: String) {
        if (value == text) return
        touches++
        theme = null
        text = value.take(MOST_LETTERS)
        board = board.copy(genre = null, tag = 0, cover = 0, line = 0, zone = if (board.zone == Zone.LIST) Zone.KEYS else board.zone)
    }

    fun type(letter: Char) = write(if (letter == ' ' && (text.isEmpty() || text.endsWith(' '))) text else text + letter)
    fun erase() = write(text.dropLast(1))

    /** OK in the list on the left. */
    fun choose() {
        touches++
        val line = lines.getOrNull(board.line) ?: return
        when {
            text.isBlank() -> board.move(Way.RIGHT, room)?.let(::go)
            line.kind == "genre" -> {
                val at = menu.indexOfFirst { it.id == line.id }
                write("")
                if (at >= 0) board = board.copy(zone = Zone.LIST, line = at, genre = at)
            }
            line.kind == "theme" -> { write(""); theme = line; toCovers = true }
            else -> { write(line.name); toCovers = true }
        }
    }

    private suspend fun bring(wish: Wish) {
        known[wish]?.let { put(it); return }
        loading = true
        delay(if (shown == null) 0L else if (wish.text.isNotEmpty()) TYPING_MS else PASSING_MS)
        while (true) {
            attempt {
                val answer = if (wish.text.isNotEmpty()) client.find(wish.text, wish.kind).let { Shown(wish, it.titles, 0, it.hints) }
                else client.titles(wish.genre, wish.tag, wish.kind, 1).let { Shown(wish, it.titles, it.next) }
                known[wish] = answer
                put(answer)
                return
            }
            failed = true
            delay(AGAIN_MS)
        }
    }

    private fun put(answer: Shown) {
        more?.cancel()
        shown = answer
        loading = false
        failed = false
        val covers = answer.titles.size
        board = board.copy(cover = 0, line = if (text.isNotBlank()) board.line.coerceAtMost(maxOf(0, answer.hints.lastIndex)) else board.line).let {
            when {
                toCovers && covers > 0 -> it.copy(zone = Zone.COVERS)
                it.zone == Zone.COVERS && covers == 0 -> it.toPanel(room)
                it.zone == Zone.LIST && text.isNotBlank() && answer.hints.isEmpty() -> it.copy(zone = Zone.KEYS)
                else -> it
            }
        }
        toCovers = false
        askMore()
    }

    /** The next page is asked for before its rows come into sight. */
    private fun askMore() {
        val now = shown ?: return
        if (now.next == 0 || more?.isActive == true || board.cover / Board.COLUMNS < (now.titles.size - 1) / Board.COLUMNS - ROWS_AHEAD) return
        more = viewModelScope.launch {
            attempt {
                val page = client.titles(now.wish.genre, now.wish.tag, now.wish.kind, now.next)
                val whole = shown?.takeIf { it.wish == now.wish }?.let { it.copy(titles = (it.titles + page.titles).distinctBy(Title::key), next = page.next) } ?: return@attempt
                shown = whole
                known[now.wish] = whole
                more = null
                askMore()
            }
        }
    }

    /** The covers of a search come without their whole sheet. */
    private suspend fun complete(title: Title) {
        Pictures.know(title.id, title.wide)
        if (!title.brief) return
        delay(RESTING_MS)
        attempt {
            val whole = client.sheet(title).let { it.copy(poster = title.poster, wide = it.wide ?: title.wide, name = title.name.ifEmpty { it.name }) }
            val now = shown ?: return
            shown = now.copy(titles = now.titles.map { if (it.key == title.key) whole else it }).also { known[it.wish] = it }
        }
    }

    /** Looks for the trailer of a title the remote rests on, so that it is there when its cover has grown. */
    fun seekTrailer(title: Title) {
        if (trailer?.first == title.key || BehindChoice.of(context).value == Behind.NOTHING) return
        hunt?.cancel()
        hunt = viewModelScope.launch {
            attempt {
                val number = title.tmdb.takeIf { it > 0 }?.toString() ?: tmdb.ensureTmdbId(title.id, title.type)
                trailers.getTrailerPlaybackSource(title.name, title.year.ifEmpty { null }, number, title.type, thorough = true)?.let { trailer = title.key to it }
            }
        }
    }

    private fun dropTrailer() { hunt?.cancel(); trailer = null }

    /** The trailer that plays in the cover goes on in the title's page. */
    fun carryOn(title: Title) {
        val source = trailer?.takeIf { it.first == title.key }?.second ?: return
        pool.beginHandoff(title.id, source.videoUrl, source.audioUrl, source.youtubeKey)
    }

    suspend fun address(): String? = client.address()

    private inline fun attempt(work: () -> Unit) {
        try { work() } catch (left: CancellationException) { throw left } catch (e: Exception) { android.util.Log.w("SearchPage", e.message.orEmpty().substringBefore("http")) }
    }

    private companion object {
        val KINDS = listOf("all", "movie", "series")
        const val PASSING_MS = 220L
        const val TYPING_MS = 180L
        const val RESTING_MS = 160L
        const val AGAIN_MS = 4_000L
        const val ROWS_AHEAD = 3
        const val MOST_LETTERS = 60
    }
}
