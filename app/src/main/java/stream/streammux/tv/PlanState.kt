package stream.streammux.tv

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import com.nuvio.tv.BuildConfig
import com.nuvio.tv.R
import com.nuvio.tv.domain.model.Stream
import com.nuvio.tv.ui.theme.NuvioTheme
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/** A plan may be activated on the phone while the TV shows the title: Play unlocks by itself. */
private const val ASK_AGAIN_MS = 20_000L

/** Without an active plan StreamMux answers a search with one link, to the account's page. */
object PlanState {
    /** [managed] accounts get their access from somebody else; [askAgain] repeats the refused search. */
    class Missing(val managed: Boolean, val askAgain: suspend () -> Unit)

    private val state = MutableStateFlow<Missing?>(null)
    val missing: StateFlow<Missing?> = state

    val icon get() = Icons.Rounded.Lock

    /** Learns from StreamMux's answer to [request] and takes the link to the account's page out of it. */
    fun hear(request: String, answer: List<Stream>, askAgain: suspend () -> Unit): List<Stream> {
        if (!StreamMux.serves(request)) return answer
        val offered = answer.filterNot { it.externalUrl?.contains("/account?upgrade=") == true }
        state.value = if (offered.size == answer.size) null else Missing("/managed/" in request, askAgain)
        return offered
    }
}

/** Non-null while the account has no active plan. */
@Composable
fun missingPlan(): PlanState.Missing? {
    if (!BuildConfig.STREAMMUX) return null
    val missing by PlanState.missing.collectAsStateWithLifecycle()
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(lifecycle, missing != null) {
        if (missing == null) return@LaunchedEffect
        lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            while (true) {
                delay(ASK_AGAIN_MS)
                PlanState.missing.value?.askAgain?.invoke()
            }
        }
    }
    return missing
}

/** What to do about it, in one line. */
@Composable
fun PlanState.Missing.hint(): String =
    stringResource(if (managed) R.string.smx_plan_missing_managed else R.string.smx_plan_missing_hint)

/** Takes the place of "no streams" on the page that lists them. */
@Composable
fun NoPlan(missing: PlanState.Missing) {
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(NuvioTheme.spacing.md),
        modifier = Modifier.padding(NuvioTheme.spacing.xxl)
    ) {
        Text(
            text = stringResource(R.string.smx_plan_missing),
            style = MaterialTheme.typography.titleMedium,
            color = NuvioTheme.colors.TextPrimary
        )
        Text(
            text = missing.hint(),
            style = MaterialTheme.typography.bodyMedium,
            color = NuvioTheme.extendedColors.textSecondary,
            textAlign = TextAlign.Center
        )
    }
}
