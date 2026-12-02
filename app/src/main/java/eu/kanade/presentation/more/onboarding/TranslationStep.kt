package eu.kanade.presentation.more.onboarding

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.unit.dp
import com.google.mlkit.nl.translate.TranslateLanguage
import eu.kanade.presentation.reader.settings.languageName
import eu.kanade.tachiyomi.ui.reader.translation.TranslationEngine
import eu.kanade.tachiyomi.ui.reader.translation.TranslationSource
import mihon.app.di.appGraph
import tachiyomi.i18n.MR
import tachiyomi.presentation.core.components.SelectItem
import tachiyomi.presentation.core.components.SettingsChip
import tachiyomi.presentation.core.components.SettingsChipRow
import tachiyomi.presentation.core.components.SwitchItem
import tachiyomi.presentation.core.components.TextItem
import tachiyomi.presentation.core.i18n.stringResource
import tachiyomi.presentation.core.util.collectAsState

/**
 * Sets up translation on the first launch: the languages, an engine, and a Gemini key, which the reader's
 * settings would otherwise leave the user to find.
 */
internal class TranslationStep : OnboardingStep {

    override val isComplete: Boolean = true

    @Composable
    override fun Content() {
        val context = LocalContext.current
        val uriHandler = LocalUriHandler.current
        val preferences = remember { context.appGraph.readerPreferences }
        val from by preferences.translateFrom.collectAsState()
        val to by preferences.translateTo.collectAsState()
        val engine by preferences.translationEngine.collectAsState()
        val geminiKey by preferences.geminiApiKey.collectAsState()

        Column {
            Text(
                text = stringResource(MR.strings.onboarding_translation_description),
                modifier = Modifier.padding(16.dp),
            )
            SwitchItem(label = stringResource(MR.strings.pref_translate_pages), pref = preferences.translatePages)

            SettingsChipRow(MR.strings.pref_translate_from) {
                TranslationSource.entries.forEach { source ->
                    SettingsChip(
                        selected = from == source,
                        onClick = { preferences.translateFrom.set(source) },
                        label = { Text(languageName(source.language)) },
                    )
                }
            }
            val targets = remember { TranslateLanguage.getAllLanguages().sortedBy(::languageName) }
            SelectItem(
                label = stringResource(MR.strings.pref_translate_to),
                options = targets.map(::languageName).toTypedArray(),
                selectedIndex = targets.indexOf(to),
                onSelect = { preferences.translateTo.set(targets[it]) },
            )

            SettingsChipRow(MR.strings.pref_translation_engine) {
                WIZARD_ENGINES.forEach {
                    SettingsChip(
                        selected = engine == it,
                        onClick = { preferences.translationEngine.set(it) },
                        label = { Text(stringResource(it.titleRes)) },
                    )
                }
            }
            if (engine == TranslationEngine.GEMINI) {
                Text(
                    text = stringResource(MR.strings.onboarding_translation_gemini),
                    style = MaterialTheme.typography.bodySmall,
                    modifier = Modifier.padding(horizontal = 16.dp),
                )
                FilledTonalButton(
                    onClick = { uriHandler.openUri(GEMINI_KEY_URL) },
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 8.dp),
                ) {
                    Text(stringResource(MR.strings.onboarding_translation_get_key))
                }
                TextItem(
                    label = stringResource(MR.strings.pref_gemini_api_key),
                    value = geminiKey,
                    onChange = { preferences.geminiApiKey.set(it.trim()) },
                )
            }
        }
    }
}

/** The engines a new user picks from; the others need a choice of model or a second key. */
private val WIZARD_ENGINES = listOf(TranslationEngine.ML_KIT, TranslationEngine.GEMINI, TranslationEngine.GOOGLE)

private const val GEMINI_KEY_URL = "https://aistudio.google.com/apikey"
