package eu.kanade.presentation.download

import android.text.format.Formatter
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.LinearWavyProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import eu.kanade.tachiyomi.util.storage.DiskUtil
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import mihon.app.di.appGraph
import tachiyomi.i18n.MR
import tachiyomi.presentation.core.i18n.pluralStringResource
import tachiyomi.presentation.core.i18n.stringResource
import tachiyomi.presentation.core.util.collectAsState

/** Phone storage, downloaded chapters and the switches that translate downloads and keep the next chapters ready. */
@Composable
fun DownloadOverview(
    downloadedChapters: Int,
    downloadAheadChapters: Int,
    isDownloadAheadEnabled: Boolean,
    onDownloadAheadChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val space by produceState(0L to 0L) {
        value = withContext(Dispatchers.IO) {
            val storage = DiskUtil.getExternalStorages(context).firstOrNull() ?: return@withContext 0L to 0L
            DiskUtil.getAvailableStorageSpace(storage) to DiskUtil.getTotalStorageSpace(storage)
        }
    }
    val (available, total) = space
    val translateDownloadsPreference = remember { context.appGraph.readerPreferences.translateDownloads }
    val translateDownloads by translateDownloadsPreference.collectAsState()

    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .background(MaterialTheme.colorScheme.surfaceContainer, RoundedCornerShape(28.dp))
                .padding(horizontal = 20.dp, vertical = 18.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = stringResource(MR.strings.download_storage_title),
                    modifier = Modifier.weight(1f),
                    style = MaterialTheme.typography.titleMediumEmphasized,
                )
                Text(
                    text = pluralStringResource(
                        MR.plurals.download_chapter_count,
                        downloadedChapters,
                        downloadedChapters,
                    ),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            LinearWavyProgressIndicator(
                progress = { if (total > 0) 1 - available / total.toFloat() else 0f },
                modifier = Modifier.fillMaxWidth(),
            )
            if (total > 0) {
                Text(
                    text = stringResource(
                        MR.strings.download_free_space,
                        Formatter.formatFileSize(context, available),
                        Formatter.formatFileSize(context, total),
                    ),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }

        OverviewSwitch(
            title = stringResource(MR.strings.pref_translate_downloads),
            summary = stringResource(MR.strings.download_translate_summary),
            checked = translateDownloads,
            onCheckedChange = { translateDownloadsPreference.set(it) },
            containerColor = MaterialTheme.colorScheme.tertiaryContainer,
            contentColor = MaterialTheme.colorScheme.onTertiaryContainer,
        )
        OverviewSwitch(
            title = stringResource(MR.strings.download_ahead_title),
            summary = stringResource(MR.strings.download_ahead_summary, downloadAheadChapters),
            checked = isDownloadAheadEnabled,
            onCheckedChange = onDownloadAheadChange,
            containerColor = MaterialTheme.colorScheme.surfaceContainer,
            contentColor = MaterialTheme.colorScheme.onSurface,
        )
    }
}

@Composable
private fun OverviewSwitch(
    title: String,
    summary: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    containerColor: Color,
    contentColor: Color,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .background(containerColor, RoundedCornerShape(28.dp))
            .padding(horizontal = 20.dp, vertical = 16.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.Bold,
                color = contentColor,
            )
            Text(
                text = summary,
                style = MaterialTheme.typography.bodySmall,
                color = contentColor,
            )
        }
        Switch(checked = checked, onCheckedChange = onCheckedChange)
    }
}
