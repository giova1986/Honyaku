package tachiyomi.presentation.core.components

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/** Shape of an item in a group drawn as rounded blocks: large corners at the group's ends, small ones in between. */
fun segmentedShape(index: Int, count: Int, outer: Dp = 24.dp, inner: Dp = 6.dp): Shape {
    val top = if (index == 0) outer else inner
    val bottom = if (index == count - 1) outer else inner
    return RoundedCornerShape(topStart = top, topEnd = top, bottomStart = bottom, bottomEnd = bottom)
}

/** Places an item of a [count]-long group as one block of an expressive segmented list. */
fun Modifier.segmentedItem(
    index: Int,
    count: Int,
    color: Color,
    horizontalPadding: Dp = 16.dp,
): Modifier = this
    .padding(horizontal = horizontalPadding)
    .padding(top = if (index == 0) 0.dp else 2.dp)
    .clip(segmentedShape(index, count))
    .background(color)
