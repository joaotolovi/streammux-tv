package stream.streammux.tv

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import com.nuvio.tv.BuildConfig
import com.nuvio.tv.core.stream.SourcePrefetchPhase
import com.nuvio.tv.core.stream.SourcePrefetchSignal
import kotlinx.coroutines.delay

/** The page starts its search a moment after it is drawn. */
private const val SEARCH_START_MS = 1_500L

/** Play never stays locked: past this, a press searches by itself. */
private const val LONGEST_WAIT_MS = 45_000L

/** True while StreamMux still looks for the stream of the title on screen. */
@Composable
fun waitsForStream(signal: SourcePrefetchSignal?): Boolean {
    if (!BuildConfig.STREAMMUX) return false
    val searching = signal?.phase == SourcePrefetchPhase.SEARCHING
    val key = signal?.uiKey
    var gaveUp by remember(key, searching) { mutableStateOf(false) }
    LaunchedEffect(key, searching) {
        delay(if (signal == null) SEARCH_START_MS else LONGEST_WAIT_MS)
        gaveUp = true
    }
    return !gaveUp && (searching || signal == null)
}
