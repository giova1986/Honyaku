package eu.kanade.presentation.reader.appbars

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import eu.kanade.tachiyomi.ui.reader.setting.ReaderOrientation
import eu.kanade.tachiyomi.ui.reader.setting.ReadingMode
import mihon.icons.custommaterialsymbols.CustomMaterialSymbols
import mihon.icons.custommaterialsymbols.rounded.CropOff
import mihon.icons.materialsymbols.MaterialSymbols
import mihon.icons.materialsymbols.rounded.Crop
import mihon.icons.materialsymbols.rounded.Public
import mihon.icons.materialsymbols.rounded.Settings
import tachiyomi.i18n.MR
import tachiyomi.presentation.core.i18n.stringResource

@Composable
fun ReaderBottomBar(
    readingMode: ReadingMode,
    onClickReadingMode: () -> Unit,
    orientation: ReaderOrientation,
    onClickOrientation: () -> Unit,
    cropEnabled: Boolean,
    onClickCropBorder: () -> Unit,
    translationEnabled: Boolean,
    onClickTranslation: () -> Unit,
    onLongClickTranslation: () -> Unit,
    onClickSettings: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier
            .pointerInput(Unit) {}
            .padding(top = 8.dp, bottom = 2.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        TranslationToggle(
            translationEnabled = translationEnabled,
            onClickTranslation = onClickTranslation,
            onLongClickTranslation = onLongClickTranslation,
        )
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceEvenly,
        ) {
            LabelledAction(
                icon = readingMode.icon,
                label = stringResource(MR.strings.reader_action_mode),
                onClick = onClickReadingMode,
            )
            LabelledAction(
                icon = orientation.icon,
                label = stringResource(MR.strings.reader_action_rotation),
                onClick = onClickOrientation,
            )
            LabelledAction(
                icon = if (cropEnabled) MaterialSymbols.Rounded.Crop else CustomMaterialSymbols.Rounded.CropOff,
                label = stringResource(MR.strings.reader_action_crop),
                onClick = onClickCropBorder,
            )
            LabelledAction(
                icon = MaterialSymbols.Rounded.Settings,
                label = stringResource(MR.strings.reader_action_appearance),
                onClick = onClickSettings,
            )
        }
    }
}

/** An icon with its name under it, so the action is clear without a long press. */
@Composable
private fun LabelledAction(
    icon: ImageVector,
    label: String,
    onClick: () -> Unit,
) {
    Column(
        modifier = Modifier
            .clip(MaterialTheme.shapes.medium)
            .clickable(onClick = onClick)
            .widthIn(min = 64.dp)
            .padding(horizontal = 8.dp, vertical = 6.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        Icon(imageVector = icon, contentDescription = null)
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
        )
    }
}

/** Translated / original switch; a long press on either side opens the translation settings. */
@Composable
private fun TranslationToggle(
    translationEnabled: Boolean,
    onClickTranslation: () -> Unit,
    onLongClickTranslation: () -> Unit,
) {
    Row(
        modifier = Modifier
            .clip(CircleShape)
            .background(MaterialTheme.colorScheme.surfaceContainerHighest)
            .padding(3.dp),
    ) {
        ToggleSegment(
            label = stringResource(MR.strings.label_translated),
            isSelected = translationEnabled,
            icon = MaterialSymbols.Rounded.Public,
            onClick = { if (!translationEnabled) onClickTranslation() },
            onLongClick = onLongClickTranslation,
        )
        ToggleSegment(
            label = stringResource(MR.strings.label_original),
            isSelected = !translationEnabled,
            icon = null,
            onClick = { if (translationEnabled) onClickTranslation() },
            onLongClick = onLongClickTranslation,
        )
    }
}

@Composable
private fun ToggleSegment(
    label: String,
    isSelected: Boolean,
    icon: ImageVector?,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
) {
    val container = if (isSelected) MaterialTheme.colorScheme.primary else Color.Transparent
    val content = if (isSelected) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurfaceVariant
    Row(
        modifier = Modifier
            .heightIn(min = 40.dp)
            .clip(CircleShape)
            .background(container)
            .combinedClickable(onClick = onClick, onLongClick = onLongClick)
            .semantics { selected = isSelected }
            .padding(horizontal = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        if (icon != null) {
            Icon(imageVector = icon, contentDescription = null, tint = content, modifier = Modifier.size(16.dp))
        }
        Text(text = label, style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Bold, color = content)
    }
}
