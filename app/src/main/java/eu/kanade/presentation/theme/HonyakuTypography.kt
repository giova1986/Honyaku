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
// weight and optical size axes kept; the rounded cut has its roundness axis fixed at the softest.
private fun googleSansFlex(resId: Int) = FontFamily(
    listOf(300, 400, 500, 600, 700, 800).map { weight ->
        Font(
            resId = resId,
            weight = FontWeight(weight),
            variationSettings = FontVariation.Settings(FontVariation.weight(weight)),
        )
    },
)

private val GoogleSansFlex = googleSansFlex(R.font.google_sans_flex)

/** For headings, with the soft corners Google's own apps give them. */
private val GoogleSansFlexRounded = googleSansFlex(R.font.google_sans_flex_rounded)

private fun TextStyle.sans(weight: FontWeight? = null, tracking: Double? = null) = copy(
    fontFamily = GoogleSansFlex,
    fontWeight = weight ?: fontWeight,
    letterSpacing = tracking?.em ?: letterSpacing,
)

private fun TextStyle.rounded(weight: FontWeight, tracking: Double) =
    sans(weight, tracking).copy(fontFamily = GoogleSansFlexRounded)

/** Bolder, tighter titles over a lighter body, so screens read in three levels. */
internal val HonyakuTypography: Typography = Typography().run {
    copy(
        displayLarge = displayLarge.rounded(FontWeight.Bold, -0.02),
        displayMedium = displayMedium.rounded(FontWeight.Bold, -0.02),
        displaySmall = displaySmall.rounded(FontWeight.Bold, -0.02),
        headlineLarge = headlineLarge.rounded(FontWeight.Bold, -0.02),
        headlineMedium = headlineMedium.rounded(FontWeight.Bold, -0.015),
        headlineSmall = headlineSmall.rounded(FontWeight.SemiBold, -0.01),
        titleLarge = titleLarge.sans(FontWeight.SemiBold, -0.01),
        titleMedium = titleMedium.sans(FontWeight.SemiBold),
        titleSmall = titleSmall.sans(FontWeight.SemiBold),
        bodyLarge = bodyLarge.sans(),
        bodyMedium = bodyMedium.sans(),
        bodySmall = bodySmall.sans(),
        labelLarge = labelLarge.sans(FontWeight.SemiBold),
        labelMedium = labelMedium.sans(FontWeight.SemiBold),
        labelSmall = labelSmall.sans(FontWeight.SemiBold),
        displayLargeEmphasized = displayLargeEmphasized.rounded(FontWeight.ExtraBold, -0.02),
        displayMediumEmphasized = displayMediumEmphasized.rounded(FontWeight.ExtraBold, -0.02),
        displaySmallEmphasized = displaySmallEmphasized.rounded(FontWeight.ExtraBold, -0.02),
        headlineLargeEmphasized = headlineLargeEmphasized.rounded(FontWeight.ExtraBold, -0.02),
        headlineMediumEmphasized = headlineMediumEmphasized.rounded(FontWeight.ExtraBold, -0.015),
        headlineSmallEmphasized = headlineSmallEmphasized.rounded(FontWeight.Bold, -0.01),
        titleLargeEmphasized = titleLargeEmphasized.rounded(FontWeight.Bold, -0.01),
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
