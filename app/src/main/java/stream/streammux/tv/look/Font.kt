package stream.streammux.tv.look

import androidx.compose.ui.text.ExperimentalTextApi
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontVariation
import androidx.compose.ui.text.font.FontWeight
import com.nuvio.tv.R
import com.nuvio.tv.domain.model.AppFont

/** Upstream names the weights of its variable fonts without asking the files for them, so all of them come out regular. */
@OptIn(ExperimentalTextApi::class)
private fun weighted(file: Int) = FontFamily(
    listOf(FontWeight.Normal, FontWeight.Medium, FontWeight.SemiBold, FontWeight.Bold).map {
        Font(file, it, variationSettings = FontVariation.Settings(FontVariation.weight(it.weight)))
    }
)

private val Inter = weighted(R.font.inter_variable)
private val OpenSans = weighted(R.font.opensans_variable)

internal fun familyOf(font: AppFont, other: FontFamily): FontFamily = when (font) {
    AppFont.INTER -> Inter
    AppFont.OPEN_SANS -> OpenSans
    else -> other
}
