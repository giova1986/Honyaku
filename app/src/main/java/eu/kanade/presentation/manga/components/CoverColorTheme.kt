package eu.kanade.presentation.manga.components

import android.app.WallpaperColors
import android.os.Build
import androidx.compose.animation.animateColorAsState
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.core.graphics.ColorUtils
import androidx.core.graphics.drawable.toBitmap
import coil3.asDrawable
import coil3.imageLoader
import coil3.request.ImageRequest
import coil3.request.SuccessResult
import coil3.request.allowHardware
import eu.kanade.presentation.theme.colorscheme.MonetCompatColorScheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Tints the accents of [content] with a colour scheme seeded from the cover in [coverData], keeping the app's own scheme until the
 * cover is read and on Android versions without [WallpaperColors.fromBitmap].
 */
@Composable
fun CoverColorTheme(
    coverData: Any?,
    content: @Composable () -> Unit,
) {
    val context = LocalContext.current
    val base = MaterialTheme.colorScheme
    var seed by remember(coverData) { mutableStateOf<Color?>(null) }

    LaunchedEffect(coverData) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O_MR1 || coverData == null) return@LaunchedEffect
        val request = ImageRequest.Builder(context)
            .data(coverData)
            .size(96)
            .allowHardware(false)
            .build()
        val result = context.imageLoader.execute(request) as? SuccessResult ?: return@LaunchedEffect
        seed = withContext(Dispatchers.Default) {
            val bitmap = result.image.asDrawable(context.resources).toBitmap()
            Color(WallpaperColors.fromBitmap(bitmap).primaryColor.toArgb())
        }
    }

    val isDark = base.background.luminance() < 0.5f
    val target = remember(seed, base, isDark) {
        seed?.let { coverScheme(it, base, isDark) } ?: base
    }
    MaterialTheme(colorScheme = target.animated(), content = content)
}

/**
 * Only the accents follow the cover, from a muted seed, so blacks, whites and surfaces stay the app's own and the
 * page doesn't turn the cover's colour.
 */
private fun coverScheme(seed: Color, base: ColorScheme, isDark: Boolean): ColorScheme {
    val hsl = FloatArray(3)
    ColorUtils.colorToHSL(seed.toArgb(), hsl)
    hsl[1] = hsl[1].coerceAtMost(MAX_SEED_SATURATION)
    val muted = Color(ColorUtils.HSLToColor(hsl))
    val scheme = MonetCompatColorScheme.generateColorSchemeFromSeed(seed = muted, dark = isDark)
    return base.copy(
        primary = scheme.primary,
        onPrimary = scheme.onPrimary,
        primaryContainer = scheme.primaryContainer,
        onPrimaryContainer = scheme.onPrimaryContainer,
        secondary = scheme.secondary,
        onSecondary = scheme.onSecondary,
        secondaryContainer = scheme.secondaryContainer,
        onSecondaryContainer = scheme.onSecondaryContainer,
        tertiary = scheme.tertiary,
        tertiaryContainer = scheme.tertiaryContainer,
    )
}

private const val MAX_SEED_SATURATION = 0.35f

@Composable
private fun ColorScheme.animated(): ColorScheme {
    @Composable
    fun Color.anim(label: String) = animateColorAsState(this, MaterialTheme.motionScheme.slowEffectsSpec(), label).value
    return copy(
        primary = primary.anim("primary"),
        onPrimary = onPrimary.anim("onPrimary"),
        primaryContainer = primaryContainer.anim("primaryContainer"),
        onPrimaryContainer = onPrimaryContainer.anim("onPrimaryContainer"),
        secondary = secondary.anim("secondary"),
        onSecondary = onSecondary.anim("onSecondary"),
        secondaryContainer = secondaryContainer.anim("secondaryContainer"),
        onSecondaryContainer = onSecondaryContainer.anim("onSecondaryContainer"),
        tertiary = tertiary.anim("tertiary"),
        tertiaryContainer = tertiaryContainer.anim("tertiaryContainer"),
        background = background.anim("background"),
        onBackground = onBackground.anim("onBackground"),
        surface = surface.anim("surface"),
        onSurface = onSurface.anim("onSurface"),
        onSurfaceVariant = onSurfaceVariant.anim("onSurfaceVariant"),
        surfaceContainerLow = surfaceContainerLow.anim("surfaceContainerLow"),
        surfaceContainer = surfaceContainer.anim("surfaceContainer"),
        surfaceContainerHigh = surfaceContainerHigh.anim("surfaceContainerHigh"),
        surfaceContainerHighest = surfaceContainerHighest.anim("surfaceContainerHighest"),
    )
}
