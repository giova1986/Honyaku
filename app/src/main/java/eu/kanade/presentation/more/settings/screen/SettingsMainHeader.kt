package eu.kanade.presentation.more.settings.screen

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AssistChip
import androidx.compose.material3.AssistChipDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialShapes
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.toShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import eu.kanade.presentation.reader.settings.languageName
import eu.kanade.tachiyomi.ui.reader.translation.TranslationEngine
import mihon.app.di.appGraph
import mihon.icons.materialsymbols.MaterialSymbols
import mihon.icons.materialsymbols.rounded.KeyboardArrowDown
import mihon.icons.materialsymbols.rounded.Search
import mihon.icons.materialsymbols.rounded.Translate
import tachiyomi.i18n.MR
import tachiyomi.presentation.core.i18n.stringResource
import tachiyomi.presentation.core.util.collectAsState

/** Opens settings search: a pill that reads as a search field without taking input itself. */
@Composable
internal fun SettingsSearchPill(onClick: () -> Unit, modifier: Modifier = Modifier) {
    Surface(
        onClick = onClick,
        modifier = modifier.fillMaxWidth(),
        shape = CircleShape,
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 20.dp, vertical = 14.dp),
            horizontalArrangement = Arrangement.spacedBy(14.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(
                imageVector = MaterialSymbols.Rounded.Search,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Text(
                text = stringResource(MR.strings.action_search_settings),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                style = MaterialTheme.typography.bodyLarge,
            )
        }
    }
}

/**
 * Translation, the reason the app exists, on top of settings: whether pages are translated, by which engine and
 * between which languages, changeable without opening its screen.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun TranslationHeroCard(onOpen: () -> Unit, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val prefs = remember { context.appGraph.readerPreferences }
    val enabled by prefs.translatePages.collectAsState()
    val engine by prefs.translationEngine.collectAsState()
    val from by prefs.translateFrom.collectAsState()
    val to by prefs.translateTo.collectAsState()
    var engineMenu by remember { mutableStateOf(false) }

    Surface(
        onClick = onOpen,
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(28.dp),
        color = MaterialTheme.colorScheme.tertiaryContainer,
        contentColor = MaterialTheme.colorScheme.onTertiaryContainer,
    ) {
        Column(
            modifier = Modifier.padding(start = 20.dp, end = 16.dp, top = 18.dp, bottom = 14.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(
                horizontalArrangement = Arrangement.spacedBy(14.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Surface(
                    modifier = Modifier.size(44.dp),
                    shape = MaterialShapes.Cookie9Sided.toShape(),
                    color = MaterialTheme.colorScheme.tertiary,
                    contentColor = MaterialTheme.colorScheme.onTertiary,
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(imageVector = MaterialSymbols.Rounded.Translate, contentDescription = null)
                    }
                }
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = stringResource(MR.strings.pref_category_translation),
                        style = MaterialTheme.typography.titleLargeEmphasized,
                    )
                    Text(
                        text = stringResource(
                            if (enabled) MR.strings.settings_translation_on else MR.strings.settings_translation_off,
                        ),
                        style = MaterialTheme.typography.bodyMedium,
                    )
                }
                Switch(checked = enabled, onCheckedChange = { prefs.translatePages.set(it) })
            }
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                val chipColors = AssistChipDefaults.assistChipColors(
                    containerColor = MaterialTheme.colorScheme.surfaceContainerLowest.copy(alpha = 0.6f),
                    labelColor = MaterialTheme.colorScheme.onSurface,
                    trailingIconContentColor = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Box {
                    AssistChip(
                        onClick = { engineMenu = true },
                        label = { Text(stringResource(engine.titleRes), maxLines = 1) },
                        trailingIcon = {
                            Icon(
                                imageVector = MaterialSymbols.Rounded.KeyboardArrowDown,
                                contentDescription = null,
                                modifier = Modifier.size(AssistChipDefaults.IconSize),
                            )
                        },
                        shape = CircleShape,
                        colors = chipColors,
                        border = null,
                    )
                    DropdownMenu(expanded = engineMenu, onDismissRequest = { engineMenu = false }) {
                        TranslationEngine.entries.forEach {
                            DropdownMenuItem(
                                text = { Text(stringResource(it.titleRes)) },
                                onClick = {
                                    prefs.translationEngine.set(it)
                                    engineMenu = false
                                },
                            )
                        }
                    }
                }
                AssistChip(
                    onClick = onOpen,
                    label = {
                        Text(text = "${languageName(from.language)} → ${languageName(to)}", maxLines = 1)
                    },
                    shape = CircleShape,
                    colors = chipColors,
                    border = null,
                )
            }
        }
    }
}
