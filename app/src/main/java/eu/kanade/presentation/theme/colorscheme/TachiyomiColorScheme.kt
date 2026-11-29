package eu.kanade.presentation.theme.colorscheme

import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.ui.graphics.Color

/**
 * Honyaku "Inchiostro e Indaco" colours: ink black and paper backgrounds, the indigo of the app icon,
 * and a gold tertiary for the downloaded badge.
 */
internal object TachiyomiColorScheme : BaseColorScheme() {

    override val darkScheme = darkColorScheme(
        primary = Color(0xFFBFC1FF),
        onPrimary = Color(0xFF1F1C77),
        primaryContainer = Color(0xFF3F3D9E),
        onPrimaryContainer = Color(0xFFE1E0FF),
        inversePrimary = Color(0xFF3F3D9E),
        secondary = Color(0xFFBFC1FF), // Unread badge
        onSecondary = Color(0xFF1F1C77), // Unread badge text
        secondaryContainer = Color(0xFF2E2C73), // Navigation bar selector pill & pro
        onSecondaryContainer = Color(0xFFE1E0FF), // Navigation bar selector icon
        tertiary = Color(0xFFE9C46A), // Downloaded badge
        onTertiary = Color(0xFF3F2E00), // Downloaded badge text
        tertiaryContainer = Color(0xFF5B4300),
        onTertiaryContainer = Color(0xFFFFDEA0),
        background = Color(0xFF0E0E14),
        onBackground = Color(0xFFE5E3EE),
        surface = Color(0xFF0E0E14),
        onSurface = Color(0xFFE5E3EE),
        surfaceVariant = Color(0xFF17172A), // Navigation bar background (ThemePrefWidget)
        onSurfaceVariant = Color(0xFFC7C5D6),
        surfaceTint = Color(0xFFBFC1FF),
        inverseSurface = Color(0xFFE5E3EE),
        inverseOnSurface = Color(0xFF1B1B24),
        error = Color(0xFFFFB4AB),
        onError = Color(0xFF690005),
        errorContainer = Color(0xFF93000A),
        onErrorContainer = Color(0xFFFFDAD6),
        outline = Color(0xFF918FA3),
        outlineVariant = Color(0xFF3A3950),
        surfaceContainerLowest = Color(0xFF0A0A0F),
        surfaceContainerLow = Color(0xFF131320),
        surfaceContainer = Color(0xFF17172A), // Navigation bar background
        surfaceContainerHigh = Color(0xFF1E1E33),
        surfaceContainerHighest = Color(0xFF26263D),
    )

    override val lightScheme = lightColorScheme(
        primary = Color(0xFF3F3D9E),
        onPrimary = Color(0xFFFFFFFF),
        primaryContainer = Color(0xFFE1E0FF),
        onPrimaryContainer = Color(0xFF12105E),
        inversePrimary = Color(0xFFBFC1FF),
        secondary = Color(0xFF3F3D9E), // Unread badge
        onSecondary = Color(0xFFFFFFFF), // Unread badge text
        secondaryContainer = Color(0xFFE1E0FF), // Navigation bar selector pill & progress indicator (remaining)
        onSecondaryContainer = Color(0xFF12105E), // Navigation bar selector icon
        tertiary = Color(0xFF7A5900), // Downloaded badge
        onTertiary = Color(0xFFFFFFFF), // Downloaded badge text
        tertiaryContainer = Color(0xFFFFDEA0),
        onTertiaryContainer = Color(0xFF261900),
        background = Color(0xFFF6F3EC),
        onBackground = Color(0xFF1B1B24),
        surface = Color(0xFFF6F3EC),
        onSurface = Color(0xFF1B1B24),
        surfaceVariant = Color(0xFFEEE9E0), // Navigation bar background (ThemePrefWidget)
        onSurfaceVariant = Color(0xFF47464F),
        surfaceTint = Color(0xFF3F3D9E),
        inverseSurface = Color(0xFF303038),
        inverseOnSurface = Color(0xFFF3F0F7),
        error = Color(0xFFBA1A1A),
        onError = Color(0xFFFFFFFF),
        errorContainer = Color(0xFFFFDAD6),
        onErrorContainer = Color(0xFF410002),
        outline = Color(0xFF787680),
        outlineVariant = Color(0xFFC8C5D0),
        surfaceContainerLowest = Color(0xFFF1EDE4),
        surfaceContainerLow = Color(0xFFF3EFE7),
        surfaceContainer = Color(0xFFEEE9E0), // Navigation bar background
        surfaceContainerHigh = Color(0xFFF9F6F0),
        surfaceContainerHighest = Color(0xFFFBF9F4),
    )
}
