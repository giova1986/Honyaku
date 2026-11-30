package eu.kanade.presentation.more

import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.unit.dp
import eu.kanade.presentation.more.settings.widget.SwitchPreferenceWidget
import eu.kanade.presentation.more.settings.widget.TextPreferenceWidget
import eu.kanade.tachiyomi.ui.more.DownloadQueueState
import mihon.icons.materialsymbols.MaterialSymbols
import mihon.icons.materialsymbols.automirroredrounded.Help
import mihon.icons.materialsymbols.automirroredrounded.Label
import mihon.icons.materialsymbols.rounded.CloudOff
import mihon.icons.materialsymbols.rounded.Download
import mihon.icons.materialsymbols.rounded.Eyeglasses2
import mihon.icons.materialsymbols.rounded.Info
import mihon.icons.materialsymbols.rounded.LocalLibrary
import mihon.icons.materialsymbols.rounded.QueryStats
import mihon.icons.materialsymbols.rounded.Settings
import mihon.icons.materialsymbols.rounded.Storage
import mihon.icons.materialsymbols.rounded.VisibilityOff
import mihon.icons.materialsymbols.roundedfilled.VolunteerActivism
import tachiyomi.core.common.Constants
import tachiyomi.i18n.MR
import tachiyomi.presentation.core.components.ScrollbarLazyColumn
import tachiyomi.presentation.core.components.material.Scaffold
import tachiyomi.presentation.core.components.segmentedItem
import tachiyomi.presentation.core.i18n.pluralStringResource
import tachiyomi.presentation.core.i18n.stringResource

@Composable
fun MoreScreen(
    downloadQueueStateProvider: () -> DownloadQueueState,
    downloadedOnly: Boolean,
    onDownloadedOnlyChange: (Boolean) -> Unit,
    incognitoMode: Boolean,
    onIncognitoModeChange: (Boolean) -> Unit,
    showAdultContent: Boolean,
    onShowAdultContentChange: (Boolean) -> Unit,
    eReaderMode: Boolean,
    onEReaderModeChange: (Boolean) -> Unit,
    onClickDownloadQueue: () -> Unit,
    onClickCategories: () -> Unit,
    onClickStats: () -> Unit,
    onClickDataAndStorage: () -> Unit,
    onClickSettings: () -> Unit,
    onClickSupport: () -> Unit,
    onClickAbout: () -> Unit,
) {
    val uriHandler = LocalUriHandler.current

    Scaffold { contentPadding ->
        val toggleOn = MaterialTheme.colorScheme.primary
        val toggleOff = MaterialTheme.colorScheme.primaryContainer
        val blockColor = MaterialTheme.colorScheme.surfaceContainer
        val toggleOnTint = MaterialTheme.colorScheme.onPrimary
        val toggleOffTint = MaterialTheme.colorScheme.onPrimaryContainer

        ScrollbarLazyColumn(contentPadding = contentPadding) {
            item {
                LogoHeader(
                    iconPadding = PaddingValues(top = 32.dp, bottom = 24.dp),
                )
            }
            item {
                SwitchPreferenceWidget(
                    modifier = Modifier.segmentedItem(0, 4, blockColor),
                    title = stringResource(MR.strings.label_downloaded_only),
                    subtitle = stringResource(MR.strings.downloaded_only_summary),
                    icon = MaterialSymbols.Rounded.CloudOff,
                    iconContainerColor = if (downloadedOnly) toggleOn else toggleOff,
                    iconTint = if (downloadedOnly) toggleOnTint else toggleOffTint,
                    checked = downloadedOnly,
                    onCheckedChanged = onDownloadedOnlyChange,
                )
            }
            item {
                SwitchPreferenceWidget(
                    modifier = Modifier.segmentedItem(1, 4, blockColor),
                    title = stringResource(MR.strings.pref_incognito_mode),
                    subtitle = stringResource(MR.strings.pref_incognito_mode_summary),
                    icon = MaterialSymbols.Rounded.Eyeglasses2,
                    iconContainerColor = if (incognitoMode) toggleOn else toggleOff,
                    iconTint = if (incognitoMode) toggleOnTint else toggleOffTint,
                    checked = incognitoMode,
                    onCheckedChanged = onIncognitoModeChange,
                )
            }
            item {
                SwitchPreferenceWidget(
                    modifier = Modifier.segmentedItem(2, 4, blockColor),
                    title = stringResource(MR.strings.pref_show_adult_content),
                    subtitle = stringResource(MR.strings.pref_show_adult_content_summary),
                    icon = MaterialSymbols.Rounded.VisibilityOff,
                    iconContainerColor = if (showAdultContent) toggleOn else toggleOff,
                    iconTint = if (showAdultContent) toggleOnTint else toggleOffTint,
                    checked = showAdultContent,
                    onCheckedChanged = onShowAdultContentChange,
                )
            }
            item {
                SwitchPreferenceWidget(
                    modifier = Modifier.segmentedItem(3, 4, blockColor),
                    title = stringResource(MR.strings.pref_ereader_mode),
                    subtitle = stringResource(MR.strings.pref_ereader_summary),
                    icon = MaterialSymbols.Rounded.LocalLibrary,
                    iconContainerColor = if (eReaderMode) toggleOn else toggleOff,
                    iconTint = if (eReaderMode) toggleOnTint else toggleOffTint,
                    checked = eReaderMode,
                    onCheckedChanged = onEReaderModeChange,
                )
            }

            item { Spacer(Modifier.height(16.dp)) }

            item {
                val downloadQueueState = downloadQueueStateProvider()
                MoreLink(
                    index = 0,
                    count = 4,
                    title = stringResource(MR.strings.label_download_queue),
                    subtitle = when (downloadQueueState) {
                        DownloadQueueState.Stopped -> null
                        is DownloadQueueState.Paused -> {
                            val pending = downloadQueueState.pending
                            if (pending == 0) {
                                stringResource(MR.strings.paused)
                            } else {
                                "${stringResource(MR.strings.paused)} • ${
                                    pluralStringResource(
                                        MR.plurals.download_queue_summary,
                                        count = pending,
                                        pending,
                                    )
                                }"
                            }
                        }
                        is DownloadQueueState.Downloading -> {
                            val pending = downloadQueueState.pending
                            pluralStringResource(MR.plurals.download_queue_summary, count = pending, pending)
                        }
                    },
                    icon = MaterialSymbols.Rounded.Download,
                    onClick = onClickDownloadQueue,
                )
            }
            item {
                MoreLink(
                    index = 1,
                    count = 4,
                    title = stringResource(MR.strings.categories),
                    icon = MaterialSymbols.AutoMirroredRounded.Label,
                    onClick = onClickCategories,
                )
            }
            item {
                MoreLink(
                    index = 2,
                    count = 4,
                    title = stringResource(MR.strings.label_stats),
                    icon = MaterialSymbols.Rounded.QueryStats,
                    onClick = onClickStats,
                )
            }
            item {
                MoreLink(
                    index = 3,
                    count = 4,
                    title = stringResource(MR.strings.label_data_storage),
                    icon = MaterialSymbols.Rounded.Storage,
                    onClick = onClickDataAndStorage,
                )
            }

            item { Spacer(Modifier.height(16.dp)) }

            item {
                MoreLink(
                    index = 0,
                    count = 4,
                    title = stringResource(MR.strings.label_settings),
                    icon = MaterialSymbols.Rounded.Settings,
                    onClick = onClickSettings,
                )
            }
            item {
                MoreLink(
                    index = 1,
                    count = 4,
                    title = stringResource(MR.strings.label_support_us),
                    icon = MaterialSymbols.RoundedFilled.VolunteerActivism,
                    onClick = onClickSupport,
                )
            }
            item {
                MoreLink(
                    index = 2,
                    count = 4,
                    title = stringResource(MR.strings.pref_category_about),
                    icon = MaterialSymbols.Rounded.Info,
                    onClick = onClickAbout,
                )
            }
            item {
                MoreLink(
                    index = 3,
                    count = 4,
                    title = stringResource(MR.strings.label_help),
                    icon = MaterialSymbols.AutoMirroredRounded.Help,
                    onClick = { uriHandler.openUri(Constants.URL_HELP) },
                )
            }
            item { Spacer(Modifier.height(16.dp)) }
        }
    }
}

@Composable
private fun MoreLink(
    index: Int,
    count: Int,
    title: String,
    icon: ImageVector,
    onClick: () -> Unit,
    subtitle: String? = null,
) {
    TextPreferenceWidget(
        modifier = Modifier.segmentedItem(index, count, MaterialTheme.colorScheme.surfaceContainer),
        title = title,
        subtitle = subtitle,
        icon = icon,
        iconContainerColor = MaterialTheme.colorScheme.primaryContainer,
        iconTint = MaterialTheme.colorScheme.onPrimaryContainer,
        onPreferenceClick = onClick,
    )
}
