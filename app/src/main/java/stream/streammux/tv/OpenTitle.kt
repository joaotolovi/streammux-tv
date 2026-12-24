package stream.streammux.tv

import android.content.Context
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

/** A piece of the title [metaId], ready to play once, taken from its [atMs]. */
data class TitlePreview(
    val metaId: String,
    val url: String,
    val atMs: Long = 30_000L,
    /** The person stopped at another point, known only as a part of the title. */
    val resumesElsewhere: Boolean = false
)

/**
 * The one connection a title's page has with StreamMux. It asks once for the title's sources; the
 * answer brings a piece of the film as soon as one source opened, then the stream that Play opens.
 */
@Singleton
class OpenTitle @Inject constructor(
    @ApplicationContext private val context: Context,
    @Named("addonPermissive") client: OkHttpClient,
    moshi: Moshi
) {
    private class Page(val metaId: String, val videoId: String, val stoppedAtMs: Long?) {
        var call: Call? = null
        var answered = false
        var left = false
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

    /** The page of [metaId] is on the screen, and Play would open [videoId] from [stoppedAtMs]: 0 is the start, null a point not known in time. */
    @Synchronized
    fun enter(metaId: String, videoId: String, stoppedAtMs: Long? = 0L) {
        if (page?.videoId == videoId && page?.left == false) return
        leave()
        page = Page(metaId, videoId, stoppedAtMs)
    }

    /** The page closed or the player opened: the source of the preview is let go. The search Play waits for goes on. */
    @Synchronized
    fun leave(videoId: String? = null) {
        val open = page ?: return
        if (videoId != null && open.videoId != videoId) return
        open.left = true
        if (open.answered) open.call?.cancel()
        page = null
        shown.value = null
    }

    /** StreamMux's answer to [streamUrl] over the page's connection; null when no page asks or it could not be had this way. */
    suspend fun streams(streamUrl: String, videoId: String): StreamResponseDto? {
        val open = synchronized(this) { page?.takeIf { it.videoId == videoId && it.call == null } } ?: return null
        val url = addressOf(streamUrl, preview = BehindChoice.of(context).value == Behind.FILM, atMs = open.stoppedAtMs ?: 0L) ?: return null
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

    /** The page opens again with the answer still at hand: only its piece of the film is asked for. */
    fun again(videoId: String) {
        if (BehindChoice.of(context).value != Behind.FILM) return
        val streamUrl = synchronized(this) { asked[videoId] } ?: return
        scope.launch { streams(streamUrl, videoId) }
    }

    private fun listen(source: BufferedSource, open: Page, answer: CompletableDeferred<StreamResponseDto?>) {
        readEvents(source) { event, data ->
            when (event) {
                "preview" -> synchronized(this) {
                    if (!open.left) JSONObject(data).let {
                        shown.value = TitlePreview(open.metaId, it.getString("url"), it.optLong("at", 30L) * 1000L, open.stoppedAtMs == null)
                    }
                }
                "streams" -> {
                    answer.complete(answers.fromJson(data))
                    synchronized(this) { open.answered = true; !open.left }
                    return@readEvents !open.left
                }
                "error" -> return@readEvents false
            }
            true
        }
    }

    /** The preview played, or cannot. */
    @Synchronized
    fun previewOver() {
        shown.value = null
        page?.takeIf { it.answered }?.call?.cancel()
    }

    internal companion object {
        /** ".../stream/movie/tt1.json" becomes ".../open/movie/tt1.json". */
        fun addressOf(streamUrl: String, preview: Boolean, atMs: Long = 0L): HttpUrl? {
            val url = streamUrl.toHttpUrlOrNull() ?: return null
            val at = url.pathSize - 3
            if (at < 0 || url.pathSegments[at] != "stream") return null
            return url.newBuilder().setPathSegment(at, "open").apply {
                if (preview) setQueryParameter("preview", "1")
                if (preview && atMs >= 1_000L) setQueryParameter("at", (atMs / 1000L).toString())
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
