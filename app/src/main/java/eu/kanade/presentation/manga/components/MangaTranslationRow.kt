package eu.kanade.presentation.manga.components

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import eu.kanade.presentation.components.DropdownMenu
import eu.kanade.tachiyomi.ui.reader.translation.Glossary
import eu.kanade.tachiyomi.ui.reader.translation.TranslationEngine
import mihon.app.di.appGraph
import mihon.icons.materialsymbols.MaterialSymbols
import mihon.icons.materialsymbols.rounded.Translate
import tachiyomi.i18n.MR
import tachiyomi.presentation.core.i18n.pluralStringResource
import tachiyomi.presentation.core.i18n.stringResource
import tachiyomi.presentation.core.util.collectAsState
import java.util.Locale

/** What a series is translated from and to, and with which engine, which can be changed here. */
@Composable
fun MangaTranslationRow(
    mangaId: Long,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val preferences = remember { context.appGraph.readerPreferences }
    val enabled by preferences.translatePages.collectAsState()
    if (!enabled) return

    val from by preferences.translateFrom.collectAsState()
    val to by preferences.translateTo.collectAsState()
    val defaultEngine by preferences.translationEngine.collectAsState()
    val seriesEnginePreference = remember(mangaId) { preferences.seriesTranslationEngine(mangaId) }
    val seriesEngine by seriesEnginePreference.collectAsState()
    val glossaryText by remember(mangaId) { preferences.translationGlossary(mangaId) }.collectAsState()
    val engine = TranslationEngine.entries.find { it.name == seriesEngine } ?: defaultEngine
    val glossarySize = remember(glossaryText) { Glossary.parse(glossaryText).terms.size }
    var showEngines by remember { mutableStateOf(false) }

    Row(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 8.dp)
            .background(MaterialTheme.colorScheme.tertiaryContainer, RoundedCornerShape(24.dp))
            .padding(start = 14.dp, top = 12.dp, bottom = 12.dp, end = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Box(
            modifier = Modifier
                .size(36.dp)
                .background(MaterialTheme.colorScheme.tertiary, CircleShape),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = MaterialSymbols.Rounded.Translate,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onTertiary,
                modifier = Modifier.size(18.dp),
            )
        }
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = "${languageName(from.language)} → ${languageName(to)}",
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.onTertiaryContainer,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = buildList {
                    add(stringResource(engine.titleRes))
                    if (glossarySize > 0) {
                        add(pluralStringResource(MR.plurals.translation_glossary_size, glossarySize, glossarySize))
                    }
                }
                    .joinToString(" · "),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onTertiaryContainer,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Box {
            Button(
                onClick = { showEngines = true },
                colors = ButtonDefaults.buttonColors(
                    containerColor = MaterialTheme.colorScheme.tertiary,
                    contentColor = MaterialTheme.colorScheme.onTertiary,
                ),
            ) {
                Text(text = stringResource(MR.strings.action_change))
            }
            DropdownMenu(expanded = showEngines, onDismissRequest = { showEngines = false }) {
                DropdownMenuItem(
                    text = { Text(stringResource(MR.strings.pref_series_engine_default)) },
                    onClick = {
                        seriesEnginePreference.set("")
                        showEngines = false
                    },
                )
                TranslationEngine.entries.forEach {
                    DropdownMenuItem(
                        text = { Text(stringResource(it.titleRes)) },
                        onClick = {
                            seriesEnginePreference.set(it.name)
                            showEngines = false
                        },
                    )
                }
            }
        }
    }
}

private fun languageName(code: String): String {
    return Locale.forLanguageTag(code).getDisplayLanguage(Locale.getDefault())
        .replaceFirstChar { it.titlecase(Locale.getDefault()) }
}
