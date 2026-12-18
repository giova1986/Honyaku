package eu.kanade.presentation.theme.colorscheme

import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.ui.graphics.Color

/**
 * Colors for the Honyaku theme, taken from the app icon's indigo.
 *
 * Key colors:
 * Primary #3F3D9E
 * Tertiary #F2B36B
 * Neutral #121218
 */
internal object HonyakuColorScheme : BaseColorScheme() {

    override val darkScheme = darkColorScheme(
        primary = Color(0xFFBFC2FF),
        onPrimary = Color(0xFF1D1F5C),
        primaryContainer = Color(0xFF3F3D9E),
        onPrimaryContainer = Color(0xFFE6E6FF),
        inversePrimary = Color(0xFF4D4BB0),
        secondary = Color(0xFFBFC2FF), // Unread badge
        onSecondary = Color(0xFF1D1F5C), // Unread badge text
        secondaryContainer = Color(0xFF3F3D9E), // Navigation bar selector pill & progress indicator (remaining)
        onSecondaryContainer = Color(0xFFE6E6FF), // Navigation bar selected icon
        tertiary = Color(0xFFF2B36B), // Downloaded badge
        onTertiary = Color(0xFF2B1C05), // Downloaded badge text
        tertiaryContainer = Color(0xFF2C2A20),
        onTertiaryContainer = Color(0xFFF2B36B),
        error = Color(0xFFFFB4AB),
        onError = Color(0xFF690005),
        errorContainer = Color(0xFF93000A),
        onErrorContainer = Color(0xFFFFDAD6),
        background = Color(0xFF121218),
        onBackground = Color(0xFFE5E4ED),
        surface = Color(0xFF121218),
        onSurface = Color(0xFFE5E4ED),
        surfaceVariant = Color(0xFF23232D), // Navigation bar background (ThemePrefWidget)
        onSurfaceVariant = Color(0xFFB4B3C2),
        surfaceTint = Color(0xFFBFC2FF),
        inverseSurface = Color(0xFFE5E4ED),
        inverseOnSurface = Color(0xFF2F2F36),
        outline = Color(0xFF8F8EA0),
        outlineVariant = Color(0xFF34343F),
        scrim = Color(0xFF000000),
        surfaceBright = Color(0xFF383840),
        surfaceContainerLowest = Color(0xFF0D0D12),
        surfaceContainerLow = Color(0xFF1C1C24),
        surfaceContainer = Color(0xFF23232D), // Navigation bar background
        surfaceContainerHigh = Color(0xFF262630),
        surfaceContainerHighest = Color(0xFF30303C),
        surfaceDim = Color(0xFF121218),
    )

    override val lightScheme = lightColorScheme(
        primary = Color(0xFF4D4BB0),
        onPrimary = Color(0xFFFFFFFF),
        primaryContainer = Color(0xFFE1E0FF),
        onPrimaryContainer = Color(0xFF14126B),
        inversePrimary = Color(0xFFBFC2FF),
        secondary = Color(0xFF4D4BB0), // Unread badge
        onSecondary = Color(0xFFFFFFFF), // Unread badge text
        secondaryContainer = Color(0xFFE1E0FF), // Navigation bar selector pill & progress indicator (remaining)
        onSecondaryContainer = Color(0xFF14126B), // Navigation bar selected icon
        tertiary = Color(0xFF8A5100), // Downloaded badge
        onTertiary = Color(0xFFFFFFFF), // Downloaded badge text
        tertiaryContainer = Color(0xFFFFDCBC),
        onTertiaryContainer = Color(0xFF2C1600),
        error = Color(0xFFBA1A1A),
        onError = Color(0xFFFFFFFF),
        errorContainer = Color(0xFFFFDAD6),
        onErrorContainer = Color(0xFF410002),
        background = Color(0xFFFBF8FF),
        onBackground = Color(0xFF1B1B21),
        surface = Color(0xFFFBF8FF),
        onSurface = Color(0xFF1B1B21),
        surfaceVariant = Color(0xFFEFEDF8), // Navigation bar background (ThemePrefWidget)
        onSurfaceVariant = Color(0xFF47464F),
        surfaceTint = Color(0xFF4D4BB0),
        inverseSurface = Color(0xFF303036),
        inverseOnSurface = Color(0xFFF3EFF7),
        outline = Color(0xFF777680),
        outlineVariant = Color(0xFFC8C5D0),
        scrim = Color(0xFF000000),
        surfaceBright = Color(0xFFFBF8FF),
        surfaceContainerLowest = Color(0xFFFFFFFF),
        surfaceContainerLow = Color(0xFFF5F2FC),
        surfaceContainer = Color(0xFFEFEDF8), // Navigation bar background
        surfaceContainerHigh = Color(0xFFE9E7F2),
        surfaceContainerHighest = Color(0xFFE4E1EC),
        surfaceDim = Color(0xFFDBD9E3),
    )
}
