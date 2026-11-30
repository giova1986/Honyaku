package eu.kanade.presentation.theme.colorscheme

import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.ui.graphics.Color

/**
 * Colors for Default theme (Honyaku): indigo from the app icon, apricot for translated and offline content
 *
 * Key colors:
 * Primary #4F4DA8
 * Tertiary #8B4A26
 */
internal object TachiyomiColorScheme : BaseColorScheme() {

    override val darkScheme = darkColorScheme(
        primary = Color(0xFFC3C0FF),
        onPrimary = Color(0xFF1B1764),
        primaryContainer = Color(0xFF37348F),
        onPrimaryContainer = Color(0xFFE2DFFF),
        inversePrimary = Color(0xFF4F4DA8),
        secondary = Color(0xFFC3C0FF), // Unread badge
        onSecondary = Color(0xFF1B1764), // Unread badge text
        secondaryContainer = Color(0xFF37348F), // Navigation bar selector pill & pro
        onSecondaryContainer = Color(0xFFE2DFFF), // Navigation bar selector icon
        tertiary = Color(0xFFFFB68D), // Downloaded badge
        onTertiary = Color(0xFF532200), // Downloaded badge text
        tertiaryContainer = Color(0xFF6F3410),
        onTertiaryContainer = Color(0xFFFFDBC9),
        background = Color(0xFF131318),
        onBackground = Color(0xFFE4E1EC),
        surface = Color(0xFF131318),
        onSurface = Color(0xFFE4E1EC),
        surfaceVariant = Color(0xFF1F1F25), // Navigation bar background (ThemePrefWidget)
        onSurfaceVariant = Color(0xFFC7C5D0),
        surfaceTint = Color(0xFFC3C0FF),
        inverseSurface = Color(0xFFE4E1EC),
        inverseOnSurface = Color(0xFF303036),
        error = Color(0xFFFFB4AB),
        onError = Color(0xFF690005),
        errorContainer = Color(0xFF93000A),
        onErrorContainer = Color(0xFFFFDAD6),
        outline = Color(0xFF918F9A),
        outlineVariant = Color(0xFF46464F),
        surfaceContainerLowest = Color(0xFF0E0E13),
        surfaceContainerLow = Color(0xFF1B1B21),
        surfaceContainer = Color(0xFF1F1F25), // Navigation bar background
        surfaceContainerHigh = Color(0xFF292930),
        surfaceContainerHighest = Color(0xFF34343B),
    )

    override val lightScheme = lightColorScheme(
        primary = Color(0xFF4F4DA8),
        onPrimary = Color(0xFFFFFFFF),
        primaryContainer = Color(0xFFE2DFFF),
        onPrimaryContainer = Color(0xFF2E2B85),
        inversePrimary = Color(0xFFC3C0FF),
        secondary = Color(0xFF4F4DA8), // Unread badge
        onSecondary = Color(0xFFFFFFFF), // Unread badge text
        secondaryContainer = Color(0xFFE2DFFF), // Navigation bar selector pill & progress indicator (remaining)
        onSecondaryContainer = Color(0xFF2E2B85), // Navigation bar selector icon
        tertiary = Color(0xFF8B4A26), // Downloaded badge
        onTertiary = Color(0xFFFFFFFF), // Downloaded badge text
        tertiaryContainer = Color(0xFFFFDBC9),
        onTertiaryContainer = Color(0xFF5A2A0B),
        background = Color(0xFFFBF8FF),
        onBackground = Color(0xFF1B1B21),
        surface = Color(0xFFFBF8FF),
        onSurface = Color(0xFF1B1B21),
        surfaceVariant = Color(0xFFEFECF7), // Navigation bar background (ThemePrefWidget)
        onSurfaceVariant = Color(0xFF46464F),
        surfaceTint = Color(0xFF4F4DA8),
        inverseSurface = Color(0xFF303036),
        inverseOnSurface = Color(0xFFF3EFF7),
        error = Color(0xFFBA1A1A),
        onError = Color(0xFFFFFFFF),
        errorContainer = Color(0xFFFFDAD6),
        onErrorContainer = Color(0xFF93000A),
        outline = Color(0xFF777680),
        outlineVariant = Color(0xFFC7C5D0),
        surfaceContainerLowest = Color(0xFFFFFFFF),
        surfaceContainerLow = Color(0xFFF5F2FC),
        surfaceContainer = Color(0xFFEFECF7), // Navigation bar background
        surfaceContainerHigh = Color(0xFFE9E6F1),
        surfaceContainerHighest = Color(0xFFE3E1EC),
    )
}
