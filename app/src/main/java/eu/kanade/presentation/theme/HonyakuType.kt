package eu.kanade.presentation.theme

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import eu.kanade.tachiyomi.R

/** Red of a hanko seal: marks everything that is a translation. */
val HankoRed = Color(0xFFE5484D)

private val MPlusRounded = FontFamily(
    Font(R.font.mplus_rounded_medium, FontWeight.Normal),
    Font(R.font.mplus_rounded_medium, FontWeight.Medium),
    Font(R.font.mplus_rounded_extrabold, FontWeight.SemiBold),
    Font(R.font.mplus_rounded_extrabold, FontWeight.Bold),
    Font(R.font.mplus_rounded_extrabold, FontWeight.ExtraBold),
)

private fun TextStyle.rounded() = copy(fontFamily = MPlusRounded)

internal val HonyakuTypography = Typography().run {
    copy(
        displayLarge = displayLarge.rounded(),
        displayMedium = displayMedium.rounded(),
        displaySmall = displaySmall.rounded(),
        headlineLarge = headlineLarge.rounded(),
        headlineMedium = headlineMedium.rounded(),
        headlineSmall = headlineSmall.rounded(),
        titleLarge = titleLarge.rounded(),
        titleMedium = titleMedium.rounded(),
        titleSmall = titleSmall.rounded(),
        bodyLarge = bodyLarge.rounded(),
        bodyMedium = bodyMedium.rounded(),
        bodySmall = bodySmall.rounded(),
        labelLarge = labelLarge.rounded(),
        labelMedium = labelMedium.rounded(),
        labelSmall = labelSmall.rounded(),
    )
}

internal val HonyakuShapes = Shapes(
    small = RoundedCornerShape(12.dp),
    medium = RoundedCornerShape(20.dp),
    large = RoundedCornerShape(24.dp),
    extraLarge = RoundedCornerShape(32.dp),
)
