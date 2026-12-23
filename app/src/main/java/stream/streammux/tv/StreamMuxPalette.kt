package stream.streammux.tv

import androidx.compose.ui.graphics.Color
import com.nuvio.tv.ui.theme.ThemeColorPalette

/** One neutral set, in the place of upstream's Violet: the pictures bring the colour, and white is the focus. */
internal val StreamMuxPalette = ThemeColorPalette(
    secondary = Color(0xFFEBEBED),
    secondaryVariant = Color(0xFFD1D1D6),
    onSecondary = Color(0xFF161618),
    onSecondaryVariant = Color(0xFF161618),
    focusRing = Color(0xE8FFFFFF),
    focusBackground = Color(0xFF2C2C2E),
    background = Color(0xFF0B0B0C),
    backgroundElevated = Color(0xFF1C1C1E),
    backgroundCard = Color(0xFF1E1E20),
    surface = Color(0xFF1C1C1E),
    surfaceVariant = Color(0xFF2C2C2E),
    panel = Color(0xFF1C1C1E),
    field = Color(0xFF2A2A2C),
    menu = Color(0xFF1F1F21),
    modal = Color(0xFF1F1F21)
)
