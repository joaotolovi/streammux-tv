package stream.streammux.tv

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.stringResource
import androidx.hilt.navigation.compose.hiltViewModel
import com.nuvio.tv.BuildConfig
import com.nuvio.tv.R
import com.nuvio.tv.domain.model.Meta
import com.nuvio.tv.domain.model.Stream
import com.nuvio.tv.domain.model.Video
import java.util.Locale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** The badges of the stream Play would open, the language it is spoken in first; none while it is still being looked for. */
@Composable
internal fun picturePromised(meta: Meta, video: Video?, searching: Boolean): List<String> {
    if (!BuildConfig.STREAMMUX) return emptyList()
    val search: TitleSearch = hiltViewModel()
    var badges by remember(video?.id ?: meta.id) { mutableStateOf(emptyList<String>()) }
    val dubbed = stringResource(R.string.smx_dubbed)
    val original = stringResource(R.string.smx_original_audio)
    val reader = LocalConfiguration.current.locales[0]
    LaunchedEffect(video?.id ?: meta.id, searching, meta.language, meta.country, reader) {
        if (searching) return@LaunchedEffect
        val stream = search.first(meta, video) ?: return@LaunchedEffect
        badges = withContext(Dispatchers.Default) {
            listOfNotNull(spokenIn(stream, reader, meta.language, meta.country, dubbed, original)) + badgesOf(stream)
        }
    }
    return badges
}

/** StreamMux names a language the way it names itself, with the number of further ones: "Português (+1)", "한국어". */
internal fun spokenIn(stream: Stream, reader: Locale, language: String?, country: String?, dubbed: String, original: String): String? {
    val said = linesOf(stream).firstOrNull { it.startsWith("Áudio:") }?.removePrefix("Áudio:")?.substringBefore(" • ")
        ?.replace(Regex("\\(\\+\\d+\\)"), "")?.trim()?.takeIf(String::isNotEmpty) ?: return null
    if (said == "Original") return original
    val spoken = languageNamed(said) ?: return said
    if (spoken.language == reader.language && isForeign(spoken.language, language, country)) return dubbed
    return spoken.getDisplayName(reader).replaceFirstChar { it.titlecase(reader) }
}

/** Only when it is known where the title comes from; "dubbed" is never a guess. */
private fun isForeign(spoken: String, language: String?, country: String?): Boolean {
    language?.trim()?.takeIf(String::isNotEmpty)?.let { return (languageNamed(it)?.language ?: it.lowercase().take(2)) != spoken }
    val from = country?.split(',', '/', '|')?.map(String::trim)?.filter(String::isNotEmpty).orEmpty()
    if (from.isEmpty()) return false
    val home = Locale.getAvailableLocales().filter { it.language == spoken && it.country.length == 2 }
        .flatMap { listOf(it.country, it.getDisplayCountry(Locale.ENGLISH), it.getDisplayCountry(it)) }
    return from.none { name -> home.any { it.equals(name, ignoreCase = true) } }
}

private fun languageNamed(name: String): Locale? = when (name) {
    "Español Latino" -> Locale.forLanguageTag("es-419")
    "繁體中文" -> Locale.forLanguageTag("zh")
    else -> name.substringBefore(" (").trim().let { bare ->
        Locale.getISOLanguages().firstOrNull { code ->
            val locale = Locale.forLanguageTag(code)
            code.equals(bare, true) || locale.getDisplayLanguage(Locale.ENGLISH).equals(bare, true) || locale.getDisplayLanguage(locale).equals(bare, true)
        }?.let(Locale::forLanguageTag)
    }
}

private fun linesOf(stream: Stream) = listOfNotNull(stream.description, stream.title).flatMap(String::lines)

/** Reads them from the "Vídeo:" and "Áudio:" lines StreamMux writes about the files it chose. */
internal fun badgesOf(stream: Stream): List<String> {
    val lines = linesOf(stream)
    fun said(label: String) = lines.firstOrNull { it.startsWith(label) }?.removePrefix(label)?.split(" • ")?.map(String::trim).orEmpty()
    val picture = said("Vídeo:")
    val sound = said("Áudio:")
    return listOfNotNull(
        when {
            "2160p" in picture -> "4K"
            "1080p" in picture || "720p" in picture -> "HD"
            else -> null
        },
        when {
            "DV" in picture -> "Dolby Vision"
            "HDR10+" in picture -> "HDR10+"
            picture.any { it.startsWith("HDR") || it == "HLG" } -> "HDR"
            else -> null
        },
        if ("Atmos" in sound) "Dolby Atmos" else sound.firstOrNull { it == "7.1" || it == "5.1" }
    )
}
