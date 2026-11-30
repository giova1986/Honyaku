package eu.kanade.presentation.theme.colorscheme

import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.ui.graphics.Color

/**
 * Honyaku colours: near-black backgrounds like a streaming app, with the lilac of the app icon as the
 * only accent and mint for what is downloaded or ready.
 */
internal object TachiyomiColorScheme : BaseColorScheme() {

    override val darkScheme = darkColorScheme(
        primary = Color(0xFF8B89FF),
        onPrimary = Color(0xFF0B0B10),
        primaryContainer = Color(0xFF2A2960),
        onPrimaryContainer = Color(0xFFE2E1FF),
        inversePrimary = Color(0xFF4C4AB8),
        secondary = Color(0xFF8B89FF), // Unread badge
        onSecondary = Color(0xFF0B0B10), // Unread badge text
        secondaryContainer = Color(0xFF262632), // Navigation bar selector pill & pro
        onSecondaryContainer = Color(0xFFFFFFFF), // Navigation bar selector icon
        tertiary = Color(0xFF7FE0B0), // Downloaded badge
        onTertiary = Color(0xFF0B0B10), // Downloaded badge text
        tertiaryContainer = Color(0xFF1C4A36),
        onTertiaryContainer = Color(0xFFB7F5D6),
        background = Color(0xFF0B0B10),
        onBackground = Color(0xFFF4F4F6),
        surface = Color(0xFF0B0B10),
        onSurface = Color(0xFFF4F4F6),
        surfaceVariant = Color(0xFF17171F), // Navigation bar background (ThemePrefWidget)
        onSurfaceVariant = Color(0xFFB4B4BE),
        surfaceTint = Color(0xFF8B89FF),
        inverseSurface = Color(0xFFF4F4F6),
        inverseOnSurface = Color(0xFF1B1B22),
        error = Color(0xFFFFB4AB),
        onError = Color(0xFF690005),
        errorContainer = Color(0xFF93000A),
        onErrorContainer = Color(0xFFFFDAD6),
        outline = Color(0xFF6A6A78),
        outlineVariant = Color(0xFF2A2A36),
        surfaceContainerLowest = Color(0xFF08080C),
        surfaceContainerLow = Color(0xFF121218),
        surfaceContainer = Color(0xFF17171F), // Navigation bar background
        surfaceContainerHigh = Color(0xFF1E1E28),
        surfaceContainerHighest = Color(0xFF262632),
    )

    override val lightScheme = lightColorScheme(
        primary = Color(0xFF4C4AB8),
        onPrimary = Color(0xFFFFFFFF),
        primaryContainer = Color(0xFFE2E1FF),
        onPrimaryContainer = Color(0xFF14125E),
        inversePrimary = Color(0xFF8B89FF),
        secondary = Color(0xFF4C4AB8), // Unread badge
        onSecondary = Color(0xFFFFFFFF), // Unread badge text
        secondaryContainer = Color(0xFFE2E1FF), // Navigation bar selector pill & progress indicator (remaining)
        onSecondaryContainer = Color(0xFF14125E), // Navigation bar selector icon
        tertiary = Color(0xFF006C48), // Downloaded badge
        onTertiary = Color(0xFFFFFFFF), // Downloaded badge text
        tertiaryContainer = Color(0xFFB7F5D6),
        onTertiaryContainer = Color(0xFF002114),
        background = Color(0xFFFBFAFF),
        onBackground = Color(0xFF1B1B22),
        surface = Color(0xFFFBFAFF),
        onSurface = Color(0xFF1B1B22),
        surfaceVariant = Color(0xFFF0EFF7), // Navigation bar background (ThemePrefWidget)
        onSurfaceVariant = Color(0xFF474652),
        surfaceTint = Color(0xFF4C4AB8),
        inverseSurface = Color(0xFF303038),
        inverseOnSurface = Color(0xFFF3F2F9),
        error = Color(0xFFBA1A1A),
        onError = Color(0xFFFFFFFF),
        errorContainer = Color(0xFFFFDAD6),
        onErrorContainer = Color(0xFF410002),
        outline = Color(0xFF787683),
        outlineVariant = Color(0xFFC8C6D3),
        surfaceContainerLowest = Color(0xFFFFFFFF),
        surfaceContainerLow = Color(0xFFF6F5FC),
        surfaceContainer = Color(0xFFF0EFF7), // Navigation bar background
        surfaceContainerHigh = Color(0xFFEAE9F2),
        surfaceContainerHighest = Color(0xFFE4E3ED),
    )
}
