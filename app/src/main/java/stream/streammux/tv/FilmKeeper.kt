package stream.streammux.tv

import android.os.SystemClock
import android.util.Log
import androidx.media3.common.C
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.datasource.HttpDataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.analytics.AnalyticsListener
import androidx.media3.exoplayer.source.LoadEventInfo
import androidx.media3.exoplayer.source.MediaLoadData
import com.nuvio.tv.R
import com.nuvio.tv.core.util.findCause
import com.nuvio.tv.ui.screens.player.PlayerRuntimeController
import com.nuvio.tv.ui.screens.player.currentPlaybackPositionMs
import com.nuvio.tv.ui.screens.player.openAgain
import com.nuvio.tv.ui.screens.player.passTo
import com.nuvio.tv.ui.screens.player.searchLink
import com.nuvio.tv.ui.screens.player.showCannotPlay
import com.nuvio.tv.ui.screens.player.showTrying
import com.nuvio.tv.ui.screens.player.switchToSourceStream
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import okhttp3.OkHttpClient
import org.json.JSONObject

/**
 * Keeps a film of StreamMux playing. Each link is one source from its first to its last second;
 * this app sees what the TV holds and how fast it fills, so it is the one that decides when the
 * film needs another. It asks for the new link while the film goes on, and the player passes to
 * it at the same second once it is ready. It only ever goes down in quality; the next film
 * starts from the best again. An error is tried again, elsewhere if need be, before it is shown.
 */
internal class FilmKeeper(
    client: OkHttpClient,
    private val session: String,
    private val player: PlayerRuntimeController,
    private val scope: CoroutineScope
) {
    private val brief = PlayerPresence.shortCalls(client)
    private val patient = client.newBuilder().addInterceptor(StreamMux.patience).build()
    private val watch = SourceWatch()
    private val tries = Retries()
    private var change: Job? = null
    private var changing: Why? = null
    private var recovery: Job? = null
    private var changes = 0
    private var quietUntil = 0L
    private var playsSince = 0L
    private var heard: Pair<String, Facts>? = null
    private val speed = Speedometer.of(player.context)
    private var measured: ExoPlayer? = null
    private val loads = object : AnalyticsListener {
        override fun onLoadCompleted(time: AnalyticsListener.EventTime, load: LoadEventInfo, media: MediaLoadData) {
            // Only while the film waits at StreamMux is the network what holds it back.
            val ready = heard?.takeIf { it.first == player.currentStreamUrl }?.second?.let { it.aheadMs >= SourceWatch.READY_MS } == true
            if (ready && media.dataType == C.DATA_TYPE_MEDIA && media.trackType != C.TRACK_TYPE_AUDIO && media.trackType != C.TRACK_TYPE_TEXT) {
                speed.loaded(load.bytesLoaded, load.loadDurationMs)
            }
        }
    }

    private fun now() = SystemClock.elapsedRealtime()
    private fun ours(link: String) = PlayerPresence.addressOf(link, "ping") != null

    fun start() {
        scope.launch {
            while (isActive) {
                delay(LOOK_MS)
                look()
            }
        }
    }

    /** StreamMux's answer to the player's last word. */
    fun hear(link: String, answer: PlayerPresence.Answer) {
        Facts.of(answer.body)?.let { heard = link to it }
    }

    private suspend fun look() {
        val exo = player._exoPlayer
        val link = player.currentStreamUrl
        if (exo != null && exo !== measured) {
            measured = exo
            exo.addAnalyticsListener(loads)
        }
        if (exo == null || player.unwatched || !player.hasRenderedFirstFrame || recovery?.isActive == true || !ours(link)) {
            watch.forget()
            playsSince = 0L
            return
        }
        val at = now()
        val held = exo.totalBufferedDuration
        val worried = watch.look(
            SourceWatch.Look(at, link, exo.playWhenReady, exo.currentPosition, held, exo.isLoading, exo.playbackState == Player.STATE_BUFFERING, exo.duration)
        )
        if (!exo.isPlaying) playsSince = 0L else if (playsSince == 0L) playsSince = at
        if (playsSince != 0L && at - playsSince >= HEALTHY_MS) tries.forget()

        if (change?.isActive == true) {
            // It came back by itself: the film stays where it is.
            if (changing == Why.SLOW && !worried && held >= ENOUGH_MS) {
                say("the film recovered; it stays on its link")
                change?.cancel()
            }
            return
        }
        if (changes >= MOST_CHANGES || !exo.playWhenReady) return
        if (heard?.first == link && heard?.second?.lost?.isNotEmpty() == true) {
            if (at >= quietUntil) change(link, Need(Why.SOURCE, gone = true))
            return
        }
        if (!worried || at < quietUntil) return
        quietUntil = at + ASK_EVERY_MS
        val answer = PlayerPresence.pingOf(link, session, Says.PLAYING)?.let { PlayerPresence.ask(brief, it) } ?: return
        val facts = Facts.of(answer.body) ?: return
        val need = watch.need(facts)
        say("holds ${held / 1000} s, fills at ${watch.fill}; source ${facts.mbps} Mbps, ${facts.aheadMs / 1000} s ahead, speed ${facts.speed}: ${need?.why ?: "wait"}")
        if (need != null && player.currentStreamUrl == link) change(link, need)
    }

    private fun change(link: String, need: Need) {
        changing = need.why
        if (need.why == Why.SLOW) speed.stoppedAt(need.maxMbps / SourceWatch.MARGIN)
        change = scope.launch {
            when (another(link, need)) {
                Got.IT -> Unit
                // Every known source was tried: what the title has now may be more.
                Got.NOTHING -> if (!need.gone) quietUntil = now() + NOTHING_ELSE_MS else if (!anew(link)) quietUntil = now() + TRY_LATER_MS
                Got.FAILED -> quietUntil = now() + TRY_LATER_MS
            }
        }
    }

    private enum class Got { IT, NOTHING, FAILED }

    /** Has StreamMux prepare another link, and passes the film to it. */
    private suspend fun another(link: String, need: Need): Got {
        val second = (player.currentPlaybackPositionMs() ?: 0L) / 1000L
        say("asks for another source (${need.why.word}, up to ${need.maxMbps} Mbps) from $second s")
        val url = PlayerPresence.anotherOf(link, session, need, second) ?: return Got.FAILED
        val answer = PlayerPresence.ask(patient, url)
        if (answer.status == 410) return Got.NOTHING.also { say("no other source fits") }
        val next = if (answer.status == 200) runCatching { JSONObject(answer.body).getString("url") }.getOrNull() else null
        if (next == null) return Got.FAILED.also { say("no other source started: ${answer.status}") }
        if (player.currentStreamUrl != link) {
            PlayerPresence.closeOf(next, session)?.let { PlayerPresence.ask(brief, it) }
            return Got.IT
        }
        passed()
        say("passes to the new link")
        player.passTo(next, rebuild = need.why == Why.FORMAT)
        return Got.IT
    }

    /** Searches the title again and opens what it answers. */
    private suspend fun anew(link: String): Boolean {
        say("searches the title again")
        val stream = player.searchLink() ?: return false
        if (player.currentStreamUrl != link) return true
        passed()
        player.switchToSourceStream(stream)
        return true
    }

    private fun passed() {
        changes++
        quietUntil = now() + SETTLE_MS
        watch.forget()
        heard = null
    }

    /** Takes [error] over when the film is ours: it is shown only once nothing else helped. */
    fun caught(error: PlaybackException): Boolean {
        val link = player.currentStreamUrl
        if (player.unwatched || !ours(link)) return false
        val status = error.findCause<HttpDataSource.InvalidResponseCodeException>()?.responseCode
        say("error ${error.errorCodeName} status=$status")
        recovery?.cancel()
        if (status == 403) {
            change?.cancel()
            player.showCannotPlay(R.string.smx_plan_missing_hint)
            return true
        }
        val kind = kindOf(error.errorCode, status)
        // Another source is already on its way: with an answering StreamMux, it is the cure.
        val coming = change?.takeIf { it.isActive && kind != Retries.Kind.NETWORK }
        if (coming == null) change?.cancel()
        val step = tries.next(kind, now())
        recovery = scope.launch {
            player.showTrying()
            coming?.join()
            recover(link, step)
        }
        return true
    }

    /** "Try again" on the error: from the search on. */
    fun retry(): Boolean {
        val link = player.currentStreamUrl
        if (!ours(link)) return false
        tries.forget()
        changes = 0
        recovery?.cancel()
        recovery = scope.launch {
            player.showTrying()
            recover(link, Retries.Step.Anew(0L))
        }
        return true
    }

    private suspend fun recover(link: String, first: Retries.Step) {
        var step = first
        while (player.currentStreamUrl == link) {
            say("tries: $step")
            val done = when (step) {
                is Retries.Step.Again -> { delay(step.afterMs); player.openAgain(); true }
                is Retries.Step.Other -> another(link, Need(step.why)) == Got.IT
                is Retries.Step.Anew -> { delay(step.afterMs); anew(link) }
                Retries.Step.GiveUp -> { player.showCannotPlay(R.string.smx_cannot_play); true }
            }
            if (done) return
            step = tries.next(Retries.Kind.GONE, now())
        }
    }

    internal companion object {
        const val LOOK_MS = 1_000L
        const val ASK_EVERY_MS = 5_000L
        const val HEALTHY_MS = 20_000L
        /** Film enough that the trouble is over. */
        const val ENOUGH_MS = 30_000L
        /** A new link shows what it can before it is judged. */
        const val SETTLE_MS = 45_000L
        const val TRY_LATER_MS = 20_000L
        const val NOTHING_ELSE_MS = 300_000L
        const val MOST_CHANGES = 8

        fun say(what: String) { Log.i("FilmKeeper", what) }

        fun kindOf(errorCode: Int, status: Int?): Retries.Kind = when {
            status != null && status >= 500 -> Retries.Kind.SERVER
            status != null -> Retries.Kind.GONE
            errorCode == PlaybackException.ERROR_CODE_IO_FILE_NOT_FOUND -> Retries.Kind.GONE
            errorCode in 2000..2999 || errorCode == PlaybackException.ERROR_CODE_TIMEOUT -> Retries.Kind.NETWORK
            else -> Retries.Kind.FORMAT
        }
    }
}
