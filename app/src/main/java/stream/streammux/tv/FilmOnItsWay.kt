package stream.streammux.tv

import android.graphics.Bitmap
import android.os.Handler
import android.os.Looper
import android.view.KeyEvent
import android.view.PixelCopy
import android.view.SurfaceView
import android.view.View
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Pause
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.Icon
import androidx.tv.material3.Text
import com.nuvio.tv.R
import com.nuvio.tv.ui.components.LoadingIndicator
import kotlin.coroutines.resume
import kotlinx.coroutines.delay
import kotlinx.coroutines.suspendCancellableCoroutine

/** A picture of the preview, and the size it had on the screen: larger than it when it was cropped. */
class Still(val picture: Bitmap, val width: Int, val height: Int) {
    companion object {
        private const val WIDEST = 1920

        /** What [view] shows now; null when it has no layer of its own or the TV does not hand it over. */
        suspend fun of(view: View?): Still? {
            if (view !is SurfaceView || view.width <= 0 || view.height <= 0 || !view.holder.surface.isValid) return null
            val shrink = (WIDEST / view.width.toFloat()).coerceAtMost(1f)
            val picture = Bitmap.createBitmap((view.width * shrink).toInt().coerceAtLeast(1), (view.height * shrink).toInt().coerceAtLeast(1), Bitmap.Config.ARGB_8888)
            val copied = suspendCancellableCoroutine { waiting ->
                try {
                    PixelCopy.request(view, picture, { waiting.resume(it == PixelCopy.SUCCESS) }, Handler(Looper.getMainLooper()))
                } catch (_: IllegalArgumentException) {
                    waiting.resume(false)
                }
            }
            return if (copied) Still(picture, (view.width * view.scaleX).toInt(), (view.height * view.scaleY).toInt()) else null
        }
    }
}

/** The remote while the light version goes on: pause and back. The rest waits for the film. */
internal fun keyWhileContinuing(film: FilmAhead, event: KeyEvent, onBack: () -> Unit): Boolean {
    val pressed = event.action == KeyEvent.ACTION_DOWN && event.repeatCount == 0
    when (event.keyCode) {
        KeyEvent.KEYCODE_BACK, KeyEvent.KEYCODE_ESCAPE -> if (event.action == KeyEvent.ACTION_UP) onBack()
        KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_NUMPAD_ENTER, KeyEvent.KEYCODE_SPACE,
        KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE -> if (pressed) film.pauseOrGoOn()
        KeyEvent.KEYCODE_MEDIA_PAUSE -> if (pressed && !film.paused) film.pauseOrGoOn()
        KeyEvent.KEYCODE_MEDIA_PLAY -> if (pressed && film.paused) film.pauseOrGoOn()
        KeyEvent.KEYCODE_VOLUME_UP, KeyEvent.KEYCODE_VOLUME_DOWN, KeyEvent.KEYCODE_VOLUME_MUTE -> return false
    }
    return true
}

/** Over the preview that goes on: what the person waits for, and the picture that covers the change. */
@Composable
internal fun BoxScope.FilmOnItsWay(film: FilmAhead, onBack: () -> Unit) {
    BackHandler(enabled = film.continuing) { onBack() }
    val now = film.still
    var last by remember { mutableStateOf<Still?>(null) }
    LaunchedEffect(now) { if (now != null) last = now else { delay(FADE_AWAY_MS + 100L); last = null } }
    AnimatedVisibility(now != null, enter = fadeIn(tween(0)), exit = fadeOut(tween(FADE_AWAY_MS))) {
        val shown = now ?: last
        val picture = remember(shown) { shown?.picture?.asImageBitmap() }
        Box(
            Modifier.fillMaxSize().drawBehind {
                if (shown == null || picture == null) return@drawBehind
                drawImage(
                    picture,
                    dstOffset = IntOffset(((size.width - shown.width) / 2f).toInt(), ((size.height - shown.height) / 2f).toInt()),
                    dstSize = IntSize(shown.width, shown.height)
                )
            }
        )
    }
    val goesOn = film.continuing && film.previewSeen
    // From the loading screen to the player the words stay.
    var said by remember { mutableStateOf(goesOn) }
    LaunchedEffect(goesOn) { if (!goesOn) said = false else if (!said) { delay(500); said = true } }
    AnimatedVisibility(
        film.continuing && said, Modifier.align(Alignment.BottomStart).padding(start = 48.dp, bottom = 36.dp),
        enter = fadeIn(tween(300)), exit = fadeOut(tween(300))
    ) {
        Row(
            Modifier.background(Color.Black.copy(alpha = .55f), RoundedCornerShape(50)).padding(horizontal = 16.dp, vertical = 9.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically
        ) {
            if (film.paused) Icon(Icons.Default.Pause, null, Modifier.size(16.dp), tint = Color.White)
            else LoadingIndicator(Modifier.size(16.dp), Color.White)
            Text(stringResource(R.string.smx_film_coming), color = Color.White.copy(alpha = .92f), fontSize = 14.sp)
        }
    }
}

private const val FADE_AWAY_MS = 300
