package stream.streammux.tv.look

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.dp
import androidx.tv.material3.Border
import androidx.tv.material3.Glow
import androidx.tv.material3.Typography
import com.nuvio.tv.ui.components.PosterCardStyle

/**
 * Text is always white, and only how much of the picture shows through it changes. That is what keeps a
 * description calm and readable over any colour, where a fixed grey turns muddy on one picture and glares on the next.
 */
internal object Tone {
    val Title = Color.White
    val Info = Color.White.copy(alpha = .92f)
    val Badge = Color.White.copy(alpha = .80f)
    val Synopsis = Color.White.copy(alpha = .80f)
    val Control = Color.White.copy(alpha = .77f)
    val Body = Color.White.copy(alpha = .58f)
    val Row = Color.White.copy(alpha = .50f)
    val Label = Color.White.copy(alpha = .36f)
    val Hairline = Color.White.copy(alpha = .12f)

    /** The focus: paper white with near-black ink. */
    val Focus = Color.White.copy(alpha = .91f)
    val Ink = Color(0xFF161618)

    /** Glass darkens what is behind it by four tenths and lifts it a touch, so it still shows on a black picture. */
    val Glass = Color.White.copy(alpha = .05f).compositeOver(Color.Black.copy(alpha = .38f))
    val Page = Color(0xFF0B0B0C)
}

/** The measures the whole app shares, on the 960 dp wide screen. */
internal object Gauge {
    val Margin = 40.dp
    val CardGap = 20.dp
    val PosterWidth = 130.dp
    val StillWidth = 160.dp
    val StillHeight = 90.dp
    val CardRadius = 10.dp
    val Control = 34.dp
    const val FocusScale = 1.07f

    fun poster(style: PosterCardStyle) = style.copy(width = PosterWidth, height = PosterWidth * 1.5f, cornerRadius = CardRadius)
}

/** A card under the focus: it comes forward, casts a soft shadow and catches a little light on its edge. No ring, no colour. */
internal object Raised {
    private val light = BorderStroke(1.dp, Brush.verticalGradient(listOf(Color.White.copy(alpha = .42f), Color.White.copy(alpha = .14f))))
    val shadow = Glow(Color.Black.copy(alpha = .62f), 20.dp)
    fun edge(shape: Shape) = Border(light, shape = shape)
}

/** The app's font set a little closer, as it is much wider than the lettering these sizes were drawn for. */
internal fun tightened(type: Typography): Typography {
    // Some of the styles are left to the system's font upstream; one page has one font.
    fun TextStyle.closer() = copy(letterSpacing = fontSize * -.012f, fontFamily = type.bodyMedium.fontFamily)
    return type.copy(
        displayLarge = type.displayLarge.closer(), displayMedium = type.displayMedium.closer(), displaySmall = type.displaySmall.closer(),
        headlineLarge = type.headlineLarge.closer(), headlineMedium = type.headlineMedium.closer(), headlineSmall = type.headlineSmall.closer(),
        titleLarge = type.titleLarge.closer(), titleMedium = type.titleMedium.closer(), titleSmall = type.titleSmall.closer(),
        bodyLarge = type.bodyLarge.closer(), bodyMedium = type.bodyMedium.closer(), bodySmall = type.bodySmall.closer(),
        labelLarge = type.labelLarge.closer(), labelMedium = type.labelMedium.closer(), labelSmall = type.labelSmall.closer()
    )
}

/** The rim is barely there: it only shows where the picture behind is black. */
internal fun Modifier.glass(shape: Shape): Modifier = background(Tone.Glass, shape).border(.6.dp, Color.White.copy(alpha = .07f), shape)
