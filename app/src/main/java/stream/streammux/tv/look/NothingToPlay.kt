package stream.streammux.tv.look

import androidx.compose.foundation.background
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.ErrorOutline
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.tv.material3.Icon
import androidx.tv.material3.Text
import com.nuvio.tv.R

/** No source, or the answer failed: said quietly, with the one thing that can be done about it. */
@Composable
internal fun NothingToPlay(message: String, retry: String, onRetry: () -> Unit) =
    Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
        Icon(Icons.Outlined.ErrorOutline, null, Modifier.size(34.dp), Tone.Row)
        Spacer(Modifier.height(14.dp))
        Text(message, Modifier.widthIn(max = 340.dp), Tone.Control, style = Type.style(14f, 20f, FontWeight.Medium), textAlign = TextAlign.Center)
        Spacer(Modifier.height(20.dp))
        Pill(onRetry, rest = Tone.Glass) { Text(retry, style = Type.button, maxLines = 1) }
    }

/** Over the player, once every other way to play was tried. */
@Composable
internal fun CannotPlay(message: String, onRetry: () -> Unit) {
    val focus = remember { FocusRequester() }
    Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = .86f)).focusRequester(focus).focusGroup(), Alignment.Center) {
        NothingToPlay(message, stringResource(R.string.smx_signin_retry), onRetry)
    }
    LaunchedEffect(Unit) { runCatching { focus.requestFocus() } }
}
