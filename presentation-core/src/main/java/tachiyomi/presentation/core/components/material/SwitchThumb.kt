package tachiyomi.presentation.core.components.material

import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.SwitchDefaults
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import mihon.icons.materialsymbols.MaterialSymbols
import mihon.icons.materialsymbols.rounded.Check

/** Check mark inside the thumb of a switch that is on, as Material You switches show. */
fun switchThumbIcon(checked: Boolean): (@Composable () -> Unit)? = if (checked) {
    {
        Icon(
            imageVector = MaterialSymbols.Rounded.Check,
            contentDescription = null,
            modifier = Modifier.size(SwitchDefaults.IconSize),
        )
    }
} else {
    null
}
