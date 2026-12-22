package stream.streammux.tv

import androidx.compose.ui.graphics.Color
import com.nuvio.tv.ui.theme.ThemeColorPalette

/** The colors of StreamMux's DESIGN.md, in the place of upstream's Violet. */
internal val StreamMuxPalette = ThemeColorPalette(
    secondary = Color(0xFF7867FF),
    secondaryVariant = Color(0xFF5B43FF),
    focusRing = Color(0xFF7867FF),
    focusBackground = Color(0xFF1B1640),
    background = Color(0xFF050506),
    backgroundElevated = Color(0xFF0A0A0D),
    backgroundCard = Color(0xFF111116)
)

/** Upstream's glass looks sit on navy; StreamMux's sit on its black, one step lighter per layer. */
internal fun onStreamMuxBlack(palette: ThemeColorPalette) = palette.copy(
    background = Color(0xFF050506), backgroundElevated = Color(0xFF111116),
    backgroundCard = Color(0xFF16161C), surface = Color(0xFF111116),
    surfaceVariant = Color(0xFF24242C), panel = Color(0xFF0D0D11),
    field = Color(0xFF1B1B22), menu = Color(0xFF131318), modal = Color(0xFF16161C)
)
