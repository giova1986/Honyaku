package eu.kanade.presentation.theme

import androidx.compose.material3.Typography
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontVariation
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.em
import eu.kanade.tachiyomi.R

// Google Sans Flex (SIL OFL 1.1, https://github.com/googlefonts/googlesans-flex), cut to Latin with only the
// weight and optical size axes kept.
private val GoogleSansFlex = FontFamily(
    listOf(300, 400, 500, 600, 700, 800).map { weight ->
        Font(
            resId = R.font.google_sans_flex,
            weight = FontWeight(weight),
            variationSettings = FontVariation.Settings(FontVariation.weight(weight)),
        )
    },
)

private fun TextStyle.sans(weight: FontWeight? = null, tracking: Double? = null) = copy(
    fontFamily = GoogleSansFlex,
    fontWeight = weight ?: fontWeight,
    letterSpacing = tracking?.em ?: letterSpacing,
)

/** Bolder, tighter titles over a lighter body, so screens read in three levels. */
internal val HonyakuTypography: Typography = Typography().run {
    copy(
        displayLarge = displayLarge.sans(FontWeight.Bold, -0.02),
        displayMedium = displayMedium.sans(FontWeight.Bold, -0.02),
        displaySmall = displaySmall.sans(FontWeight.Bold, -0.02),
        headlineLarge = headlineLarge.sans(FontWeight.Bold, -0.02),
        headlineMedium = headlineMedium.sans(FontWeight.Bold, -0.015),
        headlineSmall = headlineSmall.sans(FontWeight.SemiBold, -0.01),
        titleLarge = titleLarge.sans(FontWeight.SemiBold, -0.01),
        titleMedium = titleMedium.sans(FontWeight.SemiBold),
        titleSmall = titleSmall.sans(FontWeight.SemiBold),
        bodyLarge = bodyLarge.sans(),
        bodyMedium = bodyMedium.sans(),
        bodySmall = bodySmall.sans(),
        labelLarge = labelLarge.sans(FontWeight.SemiBold),
        labelMedium = labelMedium.sans(FontWeight.SemiBold),
        labelSmall = labelSmall.sans(FontWeight.SemiBold),
        displayLargeEmphasized = displayLargeEmphasized.sans(FontWeight.ExtraBold, -0.02),
        displayMediumEmphasized = displayMediumEmphasized.sans(FontWeight.ExtraBold, -0.02),
        displaySmallEmphasized = displaySmallEmphasized.sans(FontWeight.ExtraBold, -0.02),
        headlineLargeEmphasized = headlineLargeEmphasized.sans(FontWeight.ExtraBold, -0.02),
        headlineMediumEmphasized = headlineMediumEmphasized.sans(FontWeight.ExtraBold, -0.015),
        headlineSmallEmphasized = headlineSmallEmphasized.sans(FontWeight.Bold, -0.01),
        titleLargeEmphasized = titleLargeEmphasized.sans(FontWeight.Bold, -0.01),
        titleMediumEmphasized = titleMediumEmphasized.sans(FontWeight.Bold),
        titleSmallEmphasized = titleSmallEmphasized.sans(FontWeight.Bold),
        bodyLargeEmphasized = bodyLargeEmphasized.sans(FontWeight.SemiBold),
        bodyMediumEmphasized = bodyMediumEmphasized.sans(FontWeight.SemiBold),
        bodySmallEmphasized = bodySmallEmphasized.sans(FontWeight.SemiBold),
        labelLargeEmphasized = labelLargeEmphasized.sans(FontWeight.Bold),
        labelMediumEmphasized = labelMediumEmphasized.sans(FontWeight.Bold),
        labelSmallEmphasized = labelSmallEmphasized.sans(FontWeight.Bold),
    )
}
