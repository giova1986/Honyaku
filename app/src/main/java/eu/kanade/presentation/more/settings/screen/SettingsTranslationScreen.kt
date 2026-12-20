package eu.kanade.presentation.more.settings.screen

import android.text.format.Formatter
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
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
import eu.kanade.tachiyomi.ui.reader.translation.DownloadedModel
import eu.kanade.tachiyomi.ui.reader.translation.GeminiUsage
import eu.kanade.tachiyomi.ui.reader.translation.LetteringFont
import eu.kanade.tachiyomi.ui.reader.translation.LocalLanguageModel
import eu.kanade.tachiyomi.ui.reader.translation.TranslationEngine
import eu.kanade.tachiyomi.ui.reader.translation.TranslationSource
import eu.kanade.tachiyomi.ui.reader.translation.deleteSavedTranslations
import eu.kanade.tachiyomi.ui.reader.translation.downloadedModels
import eu.kanade.tachiyomi.ui.reader.translation.savedTranslationsBytes
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import logcat.LogPriority
import mihon.app.di.appGraph
import tachiyomi.core.common.util.system.logcat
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
        val geminiUsage by readerPref.geminiUsage.collectAsState()
        val geminiLimits by readerPref.geminiDailyLimits.collectAsState()
        val geminiToday = remember(geminiUsage, geminiLimits, model) {
            GeminiUsage.todayOf(geminiUsage, geminiLimits, model)
        }
        val openRouterKey by readerPref.openRouterApiKey.collectAsState()
        val openRouterModel by readerPref.openRouterModel.collectAsState()
        val openRouterModels = rememberOpenRouterModels()
        val groqKey by readerPref.groqApiKey.collectAsState()
        val groqModel by readerPref.groqModel.collectAsState()
        val groqModels = rememberGroqModels(groqKey)
        val deeplKey by readerPref.deeplApiKey.collectAsState()
        val fallback by readerPref.translationFallback.collectAsState()
        val translateDownloads by readerPref.translateDownloads.collectAsState()
        // With the switch on, the keys of the other online engines are set here too
        val shown = { e: TranslationEngine -> engine == e || (fallback && engine in ONLINE_ENGINES) }
        LaunchedEffect(Unit) { LocalLanguageModel.refresh(context) }
        val localModel by LocalLanguageModel.state.collectAsState()
        val ids = (models as? GeminiModelList.Loaded)?.ids.orEmpty()
        val targets = remember {
            TranslateLanguage.getAllLanguages().sortedBy(::languageName).associateWith(::languageName)
        }

        return listOf(
            Preference.PreferenceGroup(
                title = stringResource(MR.strings.pref_translation_group_general),
                preferenceItems = listOf(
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
                        preference = readerPref.translateDownloadsOnWifi,
                        title = stringResource(MR.strings.pref_translate_downloads_wifi),
                        visible = translateDownloads,
                    ),
                    Preference.PreferenceItem.SwitchPreference(
                        preference = readerPref.translateDownloadsWhileCharging,
                        title = stringResource(MR.strings.pref_translate_downloads_charging),
                        visible = translateDownloads,
                    ),
                ),
            ),
            Preference.PreferenceGroup(
                title = stringResource(MR.strings.pref_translation_engine),
                preferenceItems = listOf(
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
                    Preference.PreferenceItem.SwitchPreference(
                        preference = readerPref.translationMemory,
                        title = stringResource(MR.strings.pref_translation_memory),
                        subtitle = stringResource(MR.strings.pref_translation_memory_summary),
                    ),
                ),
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
                    Preference.PreferenceItem.TextPreference(
                        title = geminiToday.description(model),
                        subtitle = stringResource(MR.strings.pref_gemini_usage_summary),
                    ),
                    Preference.PreferenceItem.SwitchPreference(
                        preference = readerPref.translationReview,
                        title = stringResource(MR.strings.pref_translation_review),
                        subtitle = stringResource(MR.strings.pref_translation_review_summary),
                    ),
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
            Preference.PreferenceGroup(
                title = stringResource(MR.strings.pref_translation_group_reading),
                preferenceItems = listOf(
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
                    Preference.PreferenceItem.SwitchPreference(
                        preference = readerPref.paddleOcr,
                        title = stringResource(MR.strings.pref_paddle_ocr),
                        subtitle = stringResource(MR.strings.pref_paddle_ocr_summary),
                    ),
                    Preference.PreferenceItem.SwitchPreference(
                        preference = readerPref.lamaCleaning,
                        title = stringResource(MR.strings.pref_translate_lama),
                        subtitle = stringResource(MR.strings.pref_translate_lama_summary),
                    ),
                    Preference.PreferenceItem.SwitchPreference(
                        preference = readerPref.translationNnapi,
                        title = stringResource(MR.strings.pref_translation_nnapi),
                        subtitle = stringResource(MR.strings.pref_translation_nnapi_summary),
                    ),
                ),
            ),
            Preference.PreferenceGroup(
                title = stringResource(MR.strings.pref_translation_group_lettering),
                preferenceItems = listOf(
                    Preference.PreferenceItem.ListPreference(
                        preference = readerPref.letteringFont,
                        entries = LetteringFont.entries.associateWith { it.title },
                        title = stringResource(MR.strings.pref_lettering_font),
                    ),
                    Preference.PreferenceItem.SwitchPreference(
                        preference = readerPref.letteringUppercase,
                        title = stringResource(MR.strings.pref_lettering_uppercase),
                        subtitle = stringResource(MR.strings.pref_lettering_uppercase_summary),
                    ),
                    Preference.PreferenceItem.SwitchPreference(
                        preference = readerPref.soundEffectsBeside,
                        title = stringResource(MR.strings.pref_translate_sfx_beside),
                        subtitle = stringResource(MR.strings.pref_translate_sfx_beside_summary),
                    ),
                ),
            ),
            downloadedModelsGroup(),
            savedTranslationsGroup(),
        )
    }

    /**
     * The models translation downloaded onto the phone, each deleted with a tap to free space.
     */
    @Composable
    private fun downloadedModelsGroup(): Preference.PreferenceGroup {
        val context = LocalContext.current
        val scope = rememberCoroutineScope()
        val localModel by LocalLanguageModel.state.collectAsState()
        var revision by remember { mutableIntStateOf(0) }
        var models by remember { mutableStateOf(emptyList<DownloadedModel>()) }
        var deleting by remember { mutableStateOf<DownloadedModel?>(null) }
        LaunchedEffect(revision, localModel) {
            models = withContext(Dispatchers.IO) { downloadedModels(context) }
        }

        deleting?.let { model ->
            val dismiss = { deleting = null }
            AlertDialog(
                onDismissRequest = dismiss,
                title = { Text(modelName(model)) },
                text = { Text(stringResource(MR.strings.pref_downloaded_model_delete)) },
                confirmButton = {
                    TextButton(
                        onClick = {
                            dismiss()
                            scope.launch {
                                withContext(Dispatchers.IO) {
                                    try {
                                        model.delete(context)
                                    } catch (e: Exception) {
                                        logcat(LogPriority.WARN, e) { "Could not delete ${model.kind}" }
                                    }
                                }
                                revision++
                            }
                        },
                    ) {
                        Text(stringResource(MR.strings.action_delete))
                    }
                },
                dismissButton = {
                    TextButton(onClick = dismiss) {
                        Text(stringResource(MR.strings.action_cancel))
                    }
                },
            )
        }

        val items = models.map { model ->
            Preference.PreferenceItem.TextPreference(
                title = modelName(model),
                subtitle = model.bytes?.let { Formatter.formatFileSize(context, it) },
                onClick = { deleting = model },
            )
        }
        return Preference.PreferenceGroup(
            title = stringResource(MR.strings.pref_downloaded_models),
            preferenceItems = listOf(
                Preference.PreferenceItem.InfoPreference(
                    stringResource(
                        if (models.isEmpty()) {
                            MR.strings.pref_downloaded_models_none
                        } else {
                            MR.strings.pref_downloaded_models_summary
                        },
                    ),
                ),
            ) + items,
        )
    }

    /**
     * The translated pages and remembered lines, deleted with a tap so every page is translated again, such as
     * after an update that translates better.
     */
    @Composable
    private fun savedTranslationsGroup(): Preference.PreferenceGroup {
        val context = LocalContext.current
        val scope = rememberCoroutineScope()
        var revision by remember { mutableIntStateOf(0) }
        var bytes by remember { mutableStateOf<Long?>(null) }
        var deleting by remember { mutableStateOf(false) }
        LaunchedEffect(revision) {
            bytes = withContext(Dispatchers.IO) { savedTranslationsBytes(context) }
        }

        if (deleting) {
            val dismiss = { deleting = false }
            AlertDialog(
                onDismissRequest = dismiss,
                title = { Text(stringResource(MR.strings.pref_saved_translations_delete)) },
                text = { Text(stringResource(MR.strings.pref_saved_translations_delete_summary)) },
                confirmButton = {
                    TextButton(
                        onClick = {
                            dismiss()
                            scope.launch {
                                withContext(Dispatchers.IO) { deleteSavedTranslations(context) }
                                revision++
                            }
                        },
                    ) {
                        Text(stringResource(MR.strings.action_delete))
                    }
                },
                dismissButton = {
                    TextButton(onClick = dismiss) {
                        Text(stringResource(MR.strings.action_cancel))
                    }
                },
            )
        }

        return Preference.PreferenceGroup(
            title = stringResource(MR.strings.pref_saved_translations),
            preferenceItems = listOf(
                Preference.PreferenceItem.TextPreference(
                    title = stringResource(MR.strings.pref_saved_translations_delete),
                    subtitle = bytes?.let { Formatter.formatFileSize(context, it) },
                    onClick = { deleting = true },
                ),
            ),
        )
    }

    @Composable
    private fun modelName(model: DownloadedModel): String {
        val language = model.language?.let(::languageName).orEmpty()
        return when (model.kind) {
            DownloadedModel.Kind.QWEN -> stringResource(MR.strings.downloaded_model_qwen)
            DownloadedModel.Kind.BUBBLE_DETECTOR -> stringResource(MR.strings.downloaded_model_bubbles)
            DownloadedModel.Kind.INPAINTER -> stringResource(MR.strings.downloaded_model_inpainter)
            DownloadedModel.Kind.LAMA -> stringResource(MR.strings.downloaded_model_lama)
            DownloadedModel.Kind.TEXT_SEGMENTATION -> stringResource(MR.strings.downloaded_model_text_segmentation)
            DownloadedModel.Kind.MANGA_OCR -> stringResource(MR.strings.downloaded_model_manga_ocr)
            DownloadedModel.Kind.PADDLE_OCR -> stringResource(MR.strings.downloaded_model_paddle_ocr)
            DownloadedModel.Kind.OPUS_MT -> stringResource(MR.strings.downloaded_model_opus_mt, language)
            DownloadedModel.Kind.ML_KIT -> stringResource(MR.strings.downloaded_model_ml_kit, language)
        }
    }

    /** Keeps a key off the screen. */
    private fun masked(key: String): String? = if (key.isEmpty()) null else "•".repeat(12) + key.takeLast(4)
}
