package stream.streammux.tv

import android.content.Context
import android.os.SystemClock
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.mutableStateOf
import com.nuvio.tv.data.remote.dto.StreamResponseDto
import com.squareup.moshi.Moshi
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Named
import javax.inject.Singleton
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import okhttp3.Call
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import okio.BufferedSource
import org.json.JSONObject

/** What plays by itself behind a title's page. */
internal enum class Behind { TRAILER, FILM, NOTHING }

internal object BehindChoice {
    private const val KEY = "behind"
    private var chosen: MutableState<Behind>? = null
    private fun kept(context: Context) = context.applicationContext.getSharedPreferences("open_title", Context.MODE_PRIVATE)

    @Synchronized
    fun of(context: Context): MutableState<Behind> = chosen ?: mutableStateOf(
        Behind.entries.find { it.name == kept(context).getString(KEY, null) } ?: Behind.TRAILER
    ).also { chosen = it }

    fun next(context: Context) {
        val state = of(context)
        state.value = Behind.entries[(state.value.ordinal + 1) % Behind.entries.size]
        kept(context).edit().putString(KEY, state.value.name).apply()
    }
}

/**
 * The light version of the title [metaId]: about a minute of it in the main language of the profile,
 * ready to play once, long before the best one is. Its first picture is the title's at [atMs].
 */
data class TitlePreview(
    val metaId: String,
    val url: String,
    val atMs: Long,
    val videoId: String = metaId,
    /** Where the person had stopped; 0 at the start. */
    val stoppedAtMs: Long = 0L,
    /** Play asked for it; otherwise the title's page did. */
    val play: Boolean = false
)

/** The light version of [videoId] was watched up to [atMs], and the film goes on from there. */
internal class Reached(val videoId: String, val atMs: Long)

/**
 * The one connection a title's page, or Play, has with StreamMux. It asks once for the title's
 * sources; the answer brings the light version as soon as one source opened, then the stream that
 * Play opens.
 */
@Singleton
class OpenTitle @Inject constructor(
    @ApplicationContext private val context: Context,
    @Named("addonPermissive") client: OkHttpClient,
    moshi: Moshi
) {
    private class Page(val metaId: String, val videoId: String, val stoppedAtMs: Long?, var play: Boolean) {
        /** Play was pressed on the page: what comes next takes the connection as it is. */
        var passing = false
        /** Its question asked for the light version; null while nothing was asked. */
        var light: Boolean? = null
        var call: Call? = null
        var answered = false
        var left = false
        /** Its preview is not wanted anymore: with the answer in hand, the connection ends. */
        var previewOver = false
    }

    private val http = client.newBuilder().addInterceptor(StreamMux.patience).build()
    private val answers = moshi.adapter(StreamResponseDto::class.java)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val shown = MutableStateFlow<TitlePreview?>(null)
    private var page: Page? = null
    private val asked = object : LinkedHashMap<String, String>(16, .75f, true) {
        override fun removeEldestEntry(eldest: Map.Entry<String, String>) = size > 24
    }

    val preview: StateFlow<TitlePreview?> = shown

    private val without = MutableStateFlow<String?>(null)
    /** The title that has no light version in the main language of the profile. */
    val none: StateFlow<String?> = without

    private var reached: Pair<Reached, Long>? = null

    /** The light version of [videoId] played up to [atMs]: whoever opens the film now starts there. */
    internal fun reach(videoId: String, atMs: Long) { reached = Reached(videoId, atMs) to SystemClock.elapsedRealtime() }

    internal fun reached(videoId: String): Reached? {
        val last = reached?.takeIf { SystemClock.elapsedRealtime() - it.second < REACHED_MS }?.first?.takeIf { it.videoId == videoId }
        reached = null
        return last
    }

    /**
     * The page of [metaId] is on the screen, and Play would open [videoId] from [stoppedAtMs]: 0 is the
     * start, null a point not known in time. With [play], Play was pressed: it goes on with what the
     * page already asked.
     */
    @Synchronized
    fun enter(metaId: String, videoId: String, stoppedAtMs: Long? = 0L, play: Boolean = false) {
        val open = page
        if (open?.videoId == videoId && (open.play == play || play && open.passing && open.light != false)) {
            open.passing = false
            open.play = play
            shown.value = shown.value?.copy(play = play)
            return
        }
        end()
        without.value = null
        page = Page(metaId, videoId, stoppedAtMs, play)
    }

    /** Play was pressed on the page of [videoId]: the page's end does not end what it asked for. */
    @Synchronized
    fun passOn(videoId: String) {
        val open = page?.takeIf { it.videoId == videoId && !it.play } ?: return
        open.passing = true
        scope.launch {
            delay(PASS_MS)
            synchronized(this@OpenTitle) { if (page === open && open.passing) end() }
        }
    }

    /** The page closed: the source of the light version is let go. The search Play waits for goes on. */
    @Synchronized
    fun leave(videoId: String? = null) {
        val open = page ?: return
        if (open.play || open.passing || videoId != null && open.videoId != videoId) return
        end()
    }

    /** Play has its film, or was given up. */
    @Synchronized
    fun endPlay() { if (page?.play == true) end() }

    private fun end() {
        val open = page ?: return
        open.left = true
        if (open.answered) open.call?.cancel()
        page = null
        shown.value = null
    }

    /** StreamMux's answer to [streamUrl] over the page's connection; null when no page asks or it could not be had this way. */
    suspend fun streams(streamUrl: String, videoId: String): StreamResponseDto? {
        val open = synchronized(this) { page?.takeIf { it.videoId == videoId && it.call == null } } ?: return null
        // From a point known only as a part of the title there is nothing to show.
        val light = open.stoppedAtMs != null && (open.play || BehindChoice.of(context).value != Behind.NOTHING)
        open.light = light
        if (!light) hasNone(open)
        val url = addressOf(streamUrl, preview = light, atMs = open.stoppedAtMs ?: 0L) ?: return null
        val call = http.newCall(Request.Builder().url(url).header("Accept", "text/event-stream").build())
        synchronized(this) { open.call = call; asked[videoId] = streamUrl }
        val answer = CompletableDeferred<StreamResponseDto?>()
        scope.launch {
            try {
                call.execute().use { response ->
                    if (response.isSuccessful) response.body?.source()?.let { listen(it, open, answer) }
                }
            } catch (_: Exception) {
                // Closed by the page, or lost: whoever still waits asks the ordinary way.
            } finally {
                answer.complete(null)
            }
        }
        try {
            return answer.await()
        } catch (stopped: kotlinx.coroutines.CancellationException) {
            call.cancel()
            throw stopped
        }
    }

    @Synchronized
    private fun hasNone(open: Page) { if (page === open && shown.value == null) without.value = open.videoId }

    /** The title opens again with the answer still at hand: only its light version is asked for. */
    fun again(videoId: String) {
        if (synchronized(this) { page?.play != true } && BehindChoice.of(context).value == Behind.NOTHING) return
        val streamUrl = synchronized(this) { asked[videoId] } ?: return
        scope.launch { streams(streamUrl, videoId) }
    }

    private fun listen(source: BufferedSource, open: Page, answer: CompletableDeferred<StreamResponseDto?>) {
        readEvents(source) { event, data ->
            when (event) {
                "preview" -> synchronized(this) {
                    if (!open.left) JSONObject(data).let {
                        // An older StreamMux may offer another language: that is no light version.
                        if (!it.optBoolean("dubbed")) return@let hasNone(open)
                        shown.value = TitlePreview(
                            open.metaId, it.getString("url"), it.optLong("atMs", it.optLong("at", START_S) * 1000L), open.videoId,
                            open.stoppedAtMs ?: 0L, open.play
                        )
                    }
                }
                "nopreview" -> hasNone(open)
                "streams" -> {
                    answer.complete(answers.fromJson(data))
                    synchronized(this) { open.answered = true }
                    // StreamMux says when there is none; this is for an answer without that word.
                    scope.launch { delay(NONE_AFTER_MS); hasNone(open) }
                    return@readEvents synchronized(this) { !open.left && !open.previewOver }
                }
                "error" -> return@readEvents false
            }
            true
        }
    }

    /** The page is done with its light version. */
    @Synchronized
    fun previewOver() {
        if (page?.play == true || page?.passing == true) return
        shown.value = null
        page?.let { it.previewOver = true; if (it.answered) it.call?.cancel() }
    }

    internal companion object {
        /** Where the light version of a title begins that was not started yet: past the first black pictures. */
        const val START_S = 5L
        const val PASS_MS = 4_000L
        const val NONE_AFTER_MS = 15_000L
        const val REACHED_MS = 120_000L

        /** ".../stream/movie/tt1.json" becomes ".../open/movie/tt1.json". */
        fun addressOf(streamUrl: String, preview: Boolean, atMs: Long = 0L): HttpUrl? {
            val url = streamUrl.toHttpUrlOrNull() ?: return null
            val at = url.pathSize - 3
            if (at < 0 || url.pathSegments[at] != "stream") return null
            return url.newBuilder().setPathSegment(at, "open").apply {
                if (preview) {
                    setQueryParameter("preview", "1")
                    setQueryParameter("at", (if (atMs >= 1_000L) atMs / 1000L else START_S).toString())
                    setQueryParameter("voice", "main")
                }
            }.build()
        }

        /** Server-sent events, until the stream ends or [heard] says it is enough. */
        fun readEvents(source: BufferedSource, heard: (event: String, data: String) -> Boolean) {
            var event = ""
            val data = StringBuilder()
            while (true) {
                val line = source.readUtf8Line() ?: return
                when {
                    line.isEmpty() -> {
                        if (event.isNotEmpty() && !heard(event, data.toString())) return
                        event = ""
                        data.clear()
                    }
                    line.startsWith("event:") -> event = line.substring(6).trim()
                    line.startsWith("data:") -> data.append(line.substring(5).trim())
                }
            }
        }
    }
}
