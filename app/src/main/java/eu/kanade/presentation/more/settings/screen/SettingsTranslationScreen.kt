package eu.kanade.presentation.more.settings.screen

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import com.google.mlkit.nl.translate.TranslateLanguage
import eu.kanade.presentation.more.settings.Preference
import eu.kanade.presentation.reader.settings.GeminiModelList
import eu.kanade.presentation.reader.settings.ONLINE_ENGINES
import eu.kanade.presentation.reader.settings.description
import eu.kanade.presentation.reader.settings.languageName
import eu.kanade.presentation.reader.settings.localModelStatus
import eu.kanade.presentation.reader.settings.rememberGeminiModels
import eu.kanade.presentation.reader.settings.rememberGroqModels
import eu.kanade.presentation.reader.settings.rememberOpenRouterModels
import eu.kanade.tachiyomi.ui.reader.translation.LocalLanguageModel
import eu.kanade.tachiyomi.ui.reader.translation.TranslationEngine
import eu.kanade.tachiyomi.ui.reader.translation.TranslationSource
import kotlinx.serialization.Serializable
import mihon.app.di.appGraph
import tachiyomi.i18n.MR
import tachiyomi.presentation.core.i18n.stringResource
import tachiyomi.presentation.core.util.collectAsState

@Serializable
data object SettingsTranslationScreen : SearchableSettings {

    @ReadOnlyComposable
    @Composable
    override fun getTitleRes() = MR.strings.pref_category_translation

    @Composable
    override fun getPreferences(): List<Preference> {
        val context = LocalContext.current
        val readerPref = remember { context.appGraph.readerPreferences }
        val engine by readerPref.translationEngine.collectAsState()
        val apiKey by readerPref.geminiApiKey.collectAsState()
        val model by readerPref.geminiModel.collectAsState()
        val models = rememberGeminiModels(apiKey)
        val openRouterKey by readerPref.openRouterApiKey.collectAsState()
        val openRouterModel by readerPref.openRouterModel.collectAsState()
        val openRouterModels = rememberOpenRouterModels()
        val groqKey by readerPref.groqApiKey.collectAsState()
        val groqModel by readerPref.groqModel.collectAsState()
        val groqModels = rememberGroqModels(groqKey)
        val deeplKey by readerPref.deeplApiKey.collectAsState()
        val fallback by readerPref.translationFallback.collectAsState()
        // With the switch on, the keys of the other online engines are set here too
        val shown = { e: TranslationEngine -> engine == e || (fallback && engine in ONLINE_ENGINES) }
        LaunchedEffect(Unit) { LocalLanguageModel.refresh(context) }
        val localModel by LocalLanguageModel.state.collectAsState()
        val ids = (models as? GeminiModelList.Loaded)?.ids.orEmpty()
        val targets = remember {
            TranslateLanguage.getAllLanguages().sortedBy(::languageName).associateWith(::languageName)
        }

        return listOf(
            Preference.PreferenceItem.SwitchPreference(
                preference = readerPref.translatePages,
                title = stringResource(MR.strings.pref_translate_pages),
                subtitle = stringResource(MR.strings.pref_translate_pages_summary),
            ),
            Preference.PreferenceItem.ListPreference(
                preference = readerPref.translateFrom,
                entries = TranslationSource.entries.associateWith { languageName(it.language) },
                title = stringResource(MR.strings.pref_translate_from),
            ),
            Preference.PreferenceItem.ListPreference(
                preference = readerPref.translateTo,
                entries = targets,
                title = stringResource(MR.strings.pref_translate_to),
            ),
            Preference.PreferenceItem.SwitchPreference(
                preference = readerPref.translateDownloads,
                title = stringResource(MR.strings.pref_translate_downloads),
                subtitle = stringResource(MR.strings.pref_translate_downloads_summary),
            ),
            Preference.PreferenceItem.SwitchPreference(
                preference = readerPref.detectBubbles,
                title = stringResource(MR.strings.pref_detect_bubbles),
                subtitle = stringResource(MR.strings.pref_detect_bubbles_summary),
            ),
            Preference.PreferenceItem.SwitchPreference(
                preference = readerPref.mangaOcr,
                title = stringResource(MR.strings.pref_manga_ocr),
                subtitle = stringResource(MR.strings.pref_manga_ocr_summary),
            ),
            Preference.PreferenceItem.ListPreference(
                preference = readerPref.translationEngine,
                entries = TranslationEngine.entries.associateWith { stringResource(it.titleRes) },
                title = stringResource(MR.strings.pref_translation_engine),
            ),
            Preference.PreferenceItem.SwitchPreference(
                preference = readerPref.translationFallback,
                title = stringResource(MR.strings.pref_translation_fallback),
                subtitle = stringResource(MR.strings.pref_translation_fallback_summary),
                visible = engine in ONLINE_ENGINES,
            ),
            Preference.PreferenceGroup(
                title = stringResource(MR.strings.translation_engine_gemini),
                visible = shown(TranslationEngine.GEMINI),
                preferenceItems = listOf(
                    Preference.PreferenceItem.InfoPreference(stringResource(MR.strings.pref_gemini_summary)),
                    Preference.PreferenceItem.EditTextPreference(
                        preference = readerPref.geminiApiKey,
                        title = stringResource(MR.strings.pref_gemini_api_key),
                        subtitle = masked(apiKey),
                    ),
                    if (ids.isEmpty()) {
                        Preference.PreferenceItem.EditTextPreference(
                            preference = readerPref.geminiModel,
                            title = stringResource(MR.strings.pref_gemini_model),
                        )
                    } else {
                        Preference.PreferenceItem.ListPreference(
                            preference = readerPref.geminiModel,
                            entries = (listOf(model) + ids).distinct().associateWith { it },
                            title = stringResource(MR.strings.pref_gemini_model),
                        )
                    },
                    Preference.PreferenceItem.InfoPreference(models.description()),
                ),
            ),
            Preference.PreferenceGroup(
                title = stringResource(MR.strings.translation_engine_openrouter),
                visible = shown(TranslationEngine.OPENROUTER),
                preferenceItems = listOf(
                    Preference.PreferenceItem.InfoPreference(stringResource(MR.strings.pref_openrouter_summary)),
                    Preference.PreferenceItem.EditTextPreference(
                        preference = readerPref.openRouterApiKey,
                        title = stringResource(MR.strings.pref_openrouter_api_key),
                        subtitle = masked(openRouterKey),
                    ),
                    if (openRouterModels.isEmpty()) {
                        Preference.PreferenceItem.EditTextPreference(
                            preference = readerPref.openRouterModel,
                            title = stringResource(MR.strings.pref_openrouter_model),
                        )
                    } else {
                        Preference.PreferenceItem.ListPreference(
                            preference = readerPref.openRouterModel,
                            entries = (listOf(openRouterModel) + openRouterModels).distinct().associateWith { it },
                            title = stringResource(MR.strings.pref_openrouter_model),
                        )
                    },
                ),
            ),
            Preference.PreferenceGroup(
                title = stringResource(MR.strings.translation_engine_groq),
                visible = shown(TranslationEngine.GROQ),
                preferenceItems = listOf(
                    Preference.PreferenceItem.InfoPreference(stringResource(MR.strings.pref_groq_summary)),
                    Preference.PreferenceItem.EditTextPreference(
                        preference = readerPref.groqApiKey,
                        title = stringResource(MR.strings.pref_groq_api_key),
                        subtitle = masked(groqKey),
                    ),
                    if (groqModels.isEmpty()) {
                        Preference.PreferenceItem.EditTextPreference(
                            preference = readerPref.groqModel,
                            title = stringResource(MR.strings.pref_groq_model),
                        )
                    } else {
                        Preference.PreferenceItem.ListPreference(
                            preference = readerPref.groqModel,
                            entries = (listOf(groqModel) + groqModels).distinct().associateWith { it },
                            title = stringResource(MR.strings.pref_groq_model),
                        )
                    },
                ),
            ),
            Preference.PreferenceGroup(
                title = stringResource(MR.strings.translation_engine_google),
                visible = engine == TranslationEngine.GOOGLE,
                preferenceItems = listOf(
                    Preference.PreferenceItem.InfoPreference(stringResource(MR.strings.pref_google_summary)),
                ),
            ),
            Preference.PreferenceGroup(
                title = stringResource(MR.strings.translation_engine_offline_plus),
                visible = engine == TranslationEngine.OFFLINE_PLUS,
                preferenceItems = listOf(
                    Preference.PreferenceItem.InfoPreference(stringResource(MR.strings.pref_offline_plus_summary)),
                ),
            ),
            Preference.PreferenceGroup(
                title = stringResource(MR.strings.translation_engine_local_llm),
                visible = engine == TranslationEngine.LOCAL_LLM,
                preferenceItems = listOf(
                    Preference.PreferenceItem.InfoPreference(stringResource(MR.strings.pref_local_llm_summary)),
                    Preference.PreferenceItem.TextPreference(
                        title = stringResource(MR.strings.pref_local_llm_model),
                        subtitle = localModelStatus(localModel),
                        onClick = { LocalLanguageModel.download(context) },
                    ),
                ),
            ),
            Preference.PreferenceGroup(
                title = stringResource(MR.strings.translation_engine_deepl),
                visible = shown(TranslationEngine.DEEPL),
                preferenceItems = listOf(
                    Preference.PreferenceItem.InfoPreference(stringResource(MR.strings.pref_deepl_summary)),
                    Preference.PreferenceItem.EditTextPreference(
                        preference = readerPref.deeplApiKey,
                        title = stringResource(MR.strings.pref_deepl_api_key),
                        subtitle = masked(deeplKey),
                    ),
                ),
            ),
        )
    }

    /** Keeps a key off the screen. */
    private fun masked(key: String): String? = if (key.isEmpty()) null else "•".repeat(12) + key.takeLast(4)
}
