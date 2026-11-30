package eu.kanade.presentation.more.settings.screen

import android.app.Activity
import androidx.compose.runtime.Composable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import androidx.core.app.ActivityCompat
import eu.kanade.domain.ui.EReaderMode
import eu.kanade.presentation.more.settings.Preference
import eu.kanade.tachiyomi.ui.reader.setting.ReaderPreferences
import kotlinx.serialization.Serializable
import mihon.app.di.appGraph
import tachiyomi.i18n.MR
import tachiyomi.presentation.core.i18n.pluralStringResource
import tachiyomi.presentation.core.i18n.stringResource
import tachiyomi.presentation.core.util.collectAsState

@Serializable
data object SettingsEReaderScreen : SearchableSettings {

    @ReadOnlyComposable
    @Composable
    override fun getTitleRes() = MR.strings.pref_category_ereader

    @Composable
    override fun getPreferences(): List<Preference> {
        val context = LocalContext.current
        val graph = remember { context.appGraph }
        val uiPref = graph.uiPreferences
        val readerPref = graph.readerPreferences
        val flashPage by readerPref.flashOnPageChange.collectAsState()

        return listOf(
            Preference.PreferenceItem.SwitchPreference(
                preference = uiPref.eReaderMode,
                title = stringResource(MR.strings.pref_ereader_mode),
                subtitle = if (EReaderMode.isEInkDevice) {
                    stringResource(MR.strings.pref_ereader_mode_detected)
                } else {
                    stringResource(MR.strings.pref_ereader_mode_summary)
                },
                onValueChanged = { enabled ->
                    EReaderMode.set(
                        enabled = enabled,
                        ui = uiPref,
                        reader = readerPref,
                        library = graph.libraryPreferences,
                        download = graph.downloadPreferences,
                    )
                    // The theme is read when an activity starts
                    (context as? Activity)?.let { ActivityCompat.recreate(it) }
                    true
                },
            ),
            Preference.PreferenceGroup(
                title = stringResource(MR.strings.pref_ereader_screen),
                preferenceItems = listOf(
                    Preference.PreferenceItem.SwitchPreference(
                        preference = readerPref.grayscale,
                        title = stringResource(MR.strings.pref_grayscale),
                    ),
                    Preference.PreferenceItem.SwitchPreference(
                        preference = readerPref.pageTransitions,
                        title = stringResource(MR.strings.pref_page_transitions),
                    ),
                    Preference.PreferenceItem.SwitchPreference(
                        preference = readerPref.flashOnPageChange,
                        title = stringResource(MR.strings.pref_flash_page),
                        subtitle = stringResource(MR.strings.pref_flash_page_summ),
                    ),
                    Preference.PreferenceItem.SliderPreference(
                        preference = readerPref.flashPageInterval,
                        valueRange = 1..10,
                        title = stringResource(MR.strings.pref_flash_page_interval),
                        valueText = { pluralStringResource(MR.plurals.pref_pages, it, it) },
                        visible = flashPage,
                    ),
                    Preference.PreferenceItem.SliderPreference(
                        preference = readerPref.flashDurationMillis,
                        valueRange = ReaderPreferences.MILLI_CONVERSION.let { it..it * 15 step it },
                        title = stringResource(MR.strings.pref_flash_duration),
                        valueText = { stringResource(MR.strings.pref_flash_duration_summary, it) },
                        visible = flashPage,
                    ),
                    Preference.PreferenceItem.ListPreference(
                        preference = readerPref.flashColor,
                        entries = mapOf(
                            ReaderPreferences.FlashColor.BLACK to stringResource(MR.strings.pref_flash_style_black),
                            ReaderPreferences.FlashColor.WHITE to stringResource(MR.strings.pref_flash_style_white),
                            ReaderPreferences.FlashColor.WHITE_BLACK
                                to stringResource(MR.strings.pref_flash_style_white_black),
                        ),
                        title = stringResource(MR.strings.pref_flash_with),
                        visible = flashPage,
                    ),
                ),
            ),
            Preference.PreferenceGroup(
                title = stringResource(MR.strings.pref_ereader_turning),
                preferenceItems = listOf(
                    Preference.PreferenceItem.SwitchPreference(
                        preference = readerPref.readWithVolumeKeys,
                        title = stringResource(MR.strings.pref_read_with_volume_keys),
                        subtitle = stringResource(MR.strings.pref_ereader_keys_summary),
                    ),
                ),
            ),
        )
    }
}
