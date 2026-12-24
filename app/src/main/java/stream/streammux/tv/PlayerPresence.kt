package stream.streammux.tv

import java.io.IOException
import java.util.UUID
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlin.coroutines.resume
import okhttp3.Call
import okhttp3.Callback
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response

/** What a player does with a play of StreamMux. */
internal enum class Says { PAGE, PLAYING, PAUSED }

/**
 * Tells StreamMux what the player does: every few seconds while it is open, at once when it pauses
 * or goes on, and when it closes. A pause keeps the play ready; leaving it frees its source and its
 * screen of the plan right then; silence ends it a little later.
 */
internal class PlayerPresence(
    client: OkHttpClient,
    private val session: String,
    /** This app chooses when the source changes (FilmKeeper), and StreamMux never does. */
    private val decides: () -> Boolean = { true },
    /** What StreamMux answers of the play's source. */
    private val heard: (link: String, answer: Answer) -> Unit = { _, _ -> },
    /** The link that plays and what it does; null while no play is on the screen. Read on the main thread. */
    private val now: () -> Pair<String, Says>?
) {
    private val http = shortCalls(client)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var loop: Job? = null

    fun start() {
        if (loop != null) return
        loop = scope.launch {
            val talk = Talk()
            try {
                while (isActive) {
                    val doing = now()
                    watching = doing != null
                    talk.next(doing, System.nanoTime() / 1_000_000L).forEach { send(it) }
                    delay(LOOK_MS)
                }
            } finally {
                watching = false
                withContext(NonCancellable) { talk.next(null, 0L).forEach { send(it) } }
            }
        }
    }

    /** [handedOver]: the same link goes on in another player, so nobody left it. */
    fun stop(handedOver: Boolean = false) {
        silent = handedOver
        loop?.cancel()
    }

    @Volatile private var silent = false

    private suspend fun send(word: Word) {
        if (silent) return
        val url = if (word.says == null) closeOf(word.link, session) else pingOf(word.link, session, word.says, decides())
        val answer = url?.let { ask(http, it) } ?: return
        if (word.says != null) heard(word.link, answer)
    }

    /** [status] is HTTP's, 0 when nothing answered. */
    internal class Answer(val status: Int, val body: String)

    internal class Word(val link: String, val says: Says?)

    /** Turns what the player does into what StreamMux must hear. */
    internal class Talk {
        private var last: Pair<String, Says>? = null
        private var at = 0L

        fun next(now: Pair<String, Says>?, clockMs: Long): List<Word> {
            val before = last
            val words = mutableListOf<Word>()
            if (before != null && before.first != now?.first) words += Word(before.first, null)
            if (now != null && (now != before || clockMs - at >= EVERY_MS)) {
                words += Word(now.first, now.second)
                at = clockMs
            }
            last = now
            return words
        }
    }

    internal companion object {
        const val EVERY_MS = 10_000L
        const val LOOK_MS = 500L

        /** A play of StreamMux is on the screen. */
        @Volatile var watching = false
            private set

        fun newSession(): String = UUID.randomUUID().toString()

        /** A word that does not get through soon is not worth waiting for: the next one is. */
        fun shortCalls(client: OkHttpClient): OkHttpClient = client.newBuilder().callTimeout(6, TimeUnit.SECONDS).build()

        fun pingOf(link: String, session: String, says: Says, decides: Boolean = true): HttpUrl? =
            addressOf(link, "ping")?.newBuilder()?.setQueryParameter("s", session)?.setQueryParameter("state", says.name.lowercase(java.util.Locale.ROOT))
                ?.apply { if (decides) setQueryParameter("decides", "1") }?.build()

        fun anotherOf(link: String, session: String, need: Need, second: Long): HttpUrl? =
            addressOf(link, "another")?.newBuilder()?.setQueryParameter("s", session)?.setQueryParameter("why", need.why.word)
                ?.setQueryParameter("at", second.toString())?.setQueryParameter("max", need.maxMbps.toString())?.build()

        fun closeOf(link: String, session: String): HttpUrl? =
            addressOf(link, "close")?.newBuilder()?.setQueryParameter("s", session)?.build()

        /** ".../mux/ID/playlist.m3u8?k" becomes ".../mux/ID/ping?k"; null for a link that is not a play of StreamMux. */
        fun addressOf(link: String, what: String): HttpUrl? {
            val url = link.toHttpUrlOrNull() ?: return null
            val last = url.pathSize - 1
            if (last < 2 || url.pathSegments[last] != "playlist.m3u8" || url.pathSegments[last - 2] != "mux") return null
            return url.newBuilder().setPathSegment(last, what).build()
        }

        suspend fun ask(http: OkHttpClient, url: HttpUrl): Answer = suspendCancellableCoroutine { waits ->
            val call = http.newCall(Request.Builder().url(url).post(ByteArray(0).toRequestBody()).build())
            waits.invokeOnCancellation { call.cancel() }
            call.enqueue(object : Callback {
                override fun onFailure(call: Call, e: IOException) = waits.resume(Answer(0, ""))
                override fun onResponse(call: Call, response: Response) =
                    waits.resume(response.use { Answer(it.code, runCatching { it.body?.string() }.getOrNull().orEmpty()) })
            })
        }
    }
}
