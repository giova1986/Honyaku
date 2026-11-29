package eu.kanade.presentation.components

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import eu.kanade.presentation.theme.HankoRed
import tachiyomi.i18n.MR
import tachiyomi.presentation.core.i18n.stringResource

/** Round red seal with 訳 ("translation"): marks what Honyaku has translated. */
@Composable
fun HankoSeal(
    modifier: Modifier = Modifier,
    size: Dp = 22.dp,
    color: Color = HankoRed,
) {
    val description = stringResource(MR.strings.label_translated)
    Box(
        modifier = modifier
            .size(size)
            .background(color, CircleShape)
            .semantics { contentDescription = description },
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = "訳",
            color = Color.White,
            fontSize = (size.value * 0.55f).sp,
            fontWeight = FontWeight.Bold,
        )
    }
}
