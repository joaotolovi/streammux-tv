package stream.streammux.tv

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.nuvio.tv.ui.components.SourceChipStatus
import com.nuvio.tv.ui.screens.stream.StreamScreenUiState
import kotlinx.coroutines.delay

/** How often a title that brought nothing is searched again before anybody hears of it. */
internal object SearchAgain {
    private val afterFailure = longArrayOf(2_000L, 5_000L, 10_000L, 20_000L, 30_000L)
    private val afterNothing = longArrayOf(3_000L, 10_000L)

    /** The wait before the next search, null when there is none. [failed]: StreamMux did not answer, so it may be on its way back. */
    fun waitMs(attempt: Int, failed: Boolean): Long? = (if (failed) afterFailure else afterNothing).getOrNull(attempt)
}

/**
 * True while the title's stream is still looked for, or was handed to a player: the screen shows
 * its loading picture. False once nothing came in every search, or without a plan, for the message.
 */
@Composable
internal fun keepsSearching(state: StreamScreenUiState, dialogOpen: Boolean, again: () -> Unit, leave: () -> Unit): Boolean {
    val noPlan = PlanState.missing.collectAsStateWithLifecycle().value != null
    val now by rememberUpdatedState(state)
    val goBack by rememberUpdatedState(leave)
    var attempt by remember { mutableIntStateOf(0) }
    var gaveUp by remember { mutableStateOf(false) }
    var asked by remember { mutableStateOf(false) }
    var opened by remember { mutableStateOf(false) }
    val opening = state.autoPlayStream != null || state.autoPlayPlaybackInfo != null
    LaunchedEffect(opening, dialogOpen) {
        if (opening || dialogOpen) opened = true
        if (dialogOpen) asked = true
    }

    // Coming back from a player that was opened here: there is nothing to do on this screen.
    var stopped by remember { mutableStateOf(false) }
    LifecycleEventEffect(Lifecycle.Event.ON_STOP) { stopped = true }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        if (stopped && opened && !now.externalPlayerOverlayVisible) goBack()
        stopped = false
    }

    val empty = state.autoPlayDecided && !state.isLoading && !state.showDirectAutoPlayOverlay &&
        !state.externalPlayerOverlayVisible && !opening && !dialogOpen && !noPlan
    LaunchedEffect(empty) {
        if (!empty) return@LaunchedEffect
        if (asked) {
            // The question was closed without an answer; a player that opens covers this screen first.
            delay(LEFT_MS)
            return@LaunchedEffect goBack()
        }
        delay(SETTLED_MS)
        opened = false
        val wait = SearchAgain.waitMs(attempt, failed = now.error != null || now.sourceChips.any { it.status == SourceChipStatus.ERROR })
        if (wait == null) {
            gaveUp = true
            return@LaunchedEffect
        }
        delay(wait)
        attempt++
        again()
    }
    LaunchedEffect(state.isLoading) {
        if (state.isLoading && gaveUp) {
            gaveUp = false
            attempt = 0
        }
    }
    return !gaveUp && !noPlan
}

/** The search's end and the stream it chose reach the screen one after the other. */
private const val SETTLED_MS = 700L
private const val LEFT_MS = 3_000L
