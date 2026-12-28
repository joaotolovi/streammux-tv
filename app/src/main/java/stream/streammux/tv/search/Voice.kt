package stream.streammux.tv.search

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Bundle
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.ContextCompat
import com.nuvio.tv.R

/** The microphone beside the field. */
@Stable
internal class Voice(val offered: Boolean) {
    var listening by mutableStateOf(false)
    var listen: () -> Unit = {}
}

/** What is said is written as it is understood. */
@Composable
internal fun rememberVoice(onHeard: (String) -> Unit): Voice {
    val context = LocalContext.current
    val heard by rememberUpdatedState(onHeard)
    val voice = remember { Voice(SpeechRecognizer.isRecognitionAvailable(context)) }
    val recognizer = remember { if (voice.offered) runCatching { SpeechRecognizer.createSpeechRecognizer(context) }.getOrNull() else null }
    fun say(text: Int) = Toast.makeText(context, text, Toast.LENGTH_SHORT).show()
    fun begin() {
        voice.listening = true
        runCatching {
            recognizer?.cancel()
            recognizer?.startListening(
                Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                    .putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true).putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1)
                    .putExtra(RecognizerIntent.EXTRA_CALLING_PACKAGE, context.packageName)
            )
        }.onFailure { voice.listening = false; say(R.string.search_voice_unavailable) }
    }
    val allow = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { if (it) begin() else say(R.string.search_voice_mic_permission) }
    voice.listen = {
        when {
            recognizer == null -> say(R.string.search_voice_unavailable)
            voice.listening -> { recognizer.stopListening(); voice.listening = false }
            ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED -> allow.launch(Manifest.permission.RECORD_AUDIO)
            else -> begin()
        }
    }
    DisposableEffect(recognizer) {
        recognizer?.setRecognitionListener(object : RecognitionListener {
            private fun write(results: Bundle?): Boolean {
                val text = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull().orEmpty().filterNot { it == '\u200E' || it == '\u200F' }.trim()
                if (text.isNotEmpty()) heard(text)
                return text.isNotEmpty()
            }
            override fun onPartialResults(partialResults: Bundle?) { write(partialResults) }
            override fun onResults(results: Bundle?) { voice.listening = false; if (!write(results)) say(R.string.search_voice_no_speech) }
            override fun onError(error: Int) {
                voice.listening = false
                when (error) {
                    SpeechRecognizer.ERROR_NO_MATCH, SpeechRecognizer.ERROR_SPEECH_TIMEOUT -> say(R.string.search_voice_no_speech)
                    SpeechRecognizer.ERROR_RECOGNIZER_BUSY, SpeechRecognizer.ERROR_CLIENT -> Unit
                    SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS -> say(R.string.search_voice_mic_permission)
                    else -> say(R.string.search_voice_failed)
                }
            }
            override fun onReadyForSpeech(params: Bundle?) = Unit
            override fun onBeginningOfSpeech() = Unit
            override fun onRmsChanged(rmsdB: Float) = Unit
            override fun onBufferReceived(buffer: ByteArray?) = Unit
            override fun onEndOfSpeech() = Unit
            override fun onEvent(eventType: Int, params: Bundle?) = Unit
        })
        onDispose { recognizer?.setRecognitionListener(null); recognizer?.destroy() }
    }
    return voice
}
