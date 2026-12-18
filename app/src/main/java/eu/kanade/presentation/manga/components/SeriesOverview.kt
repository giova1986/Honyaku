package eu.kanade.presentation.manga.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import eu.kanade.presentation.manga.NEXT_CHAPTERS_COUNT
import mihon.icons.materialsymbols.MaterialSymbols
import mihon.icons.materialsymbols.rounded.Download
import mihon.icons.materialsymbols.rounded.KeyboardArrowDown
import mihon.icons.materialsymbols.rounded.Translate
import tachiyomi.domain.chapter.model.Chapter
import tachiyomi.i18n.MR
import tachiyomi.presentation.core.i18n.pluralStringResource
import tachiyomi.presentation.core.i18n.stringResource

/**
 * The series at a glance, as counts in pills, over a split button that continues with [nextChapter] and opens the
 * actions on the next chapters.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SeriesOverview(
    chapterCount: Int,
    translatedCount: Int,
    downloadedCount: Int,
    nextChapter: Chapter?,
    hasReadChapters: Boolean,
    onContinueReading: () -> Unit,
    onDownloadNext: (() -> Unit)?,
    onTranslateNext: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier.padding(horizontal = 16.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            CountPill(pluralStringResource(MR.plurals.series_chapters, chapterCount, chapterCount))
            if (translatedCount > 0) {
                CountPill(
                    text = pluralStringResource(MR.plurals.series_translated, translatedCount, translatedCount),
                    color = MaterialTheme.colorScheme.tertiary,
                    seal = true,
                )
            }
            if (downloadedCount > 0) {
                CountPill(pluralStringResource(MR.plurals.series_downloaded, downloadedCount, downloadedCount))
            }
        }
        if (nextChapter != null) {
            ContinueSplitButton(
                nextChapter = nextChapter,
                hasReadChapters = hasReadChapters,
                onContinueReading = onContinueReading,
                onDownloadNext = onDownloadNext,
                onTranslateNext = onTranslateNext,
            )
        }
    }
}

@Composable
private fun CountPill(text: String, color: Color = MaterialTheme.colorScheme.primary, seal: Boolean = false) {
    Surface(shape = CircleShape, color = color.copy(alpha = 0.14f), contentColor = color) {
        Row(
            modifier = Modifier.height(30.dp).padding(horizontal = 12.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (seal) TranslatedSeal()
            Text(text = text, style = MaterialTheme.typography.labelLarge)
        }
    }
}

@Composable
private fun ContinueSplitButton(
    nextChapter: Chapter,
    hasReadChapters: Boolean,
    onContinueReading: () -> Unit,
    onDownloadNext: (() -> Unit)?,
    onTranslateNext: () -> Unit,
) {
    var menuOpen by remember { mutableStateOf(false) }
    Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        Button(
            onClick = onContinueReading,
            modifier = Modifier.weight(1f).height(58.dp),
            shape = RoundedCornerShape(topStart = 29.dp, bottomStart = 29.dp, topEnd = 8.dp, bottomEnd = 8.dp),
            contentPadding = PaddingValues(horizontal = 20.dp),
        ) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Text(
                    text = stringResource(
                        if (hasReadChapters) MR.strings.action_continue_reading else MR.strings.action_start,
                    ),
                    style = MaterialTheme.typography.titleMediumEmphasized,
                )
                Text(
                    text = if (nextChapter.lastPageRead > 0) {
                        stringResource(
                            MR.strings.series_continue_page,
                            nextChapter.name,
                            nextChapter.lastPageRead + 1,
                        )
                    } else {
                        nextChapter.name
                    },
                    style = MaterialTheme.typography.labelMedium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        Box {
            val moreActions = stringResource(MR.strings.series_more_actions)
            Button(
                onClick = { menuOpen = true },
                modifier = Modifier
                    .width(58.dp)
                    .height(58.dp)
                    .semantics { contentDescription = moreActions },
                shape = RoundedCornerShape(topStart = 8.dp, bottomStart = 8.dp, topEnd = 29.dp, bottomEnd = 29.dp),
                contentPadding = PaddingValues(0.dp),
            ) {
                Icon(MaterialSymbols.Rounded.KeyboardArrowDown, contentDescription = null)
            }
            DropdownMenu(
                expanded = menuOpen,
                onDismissRequest = { menuOpen = false },
            ) {
                if (onDownloadNext != null) {
                    DropdownMenuItem(
                        text = {
                            Text(
                                pluralStringResource(
                                    MR.plurals.download_amount,
                                    NEXT_CHAPTERS_COUNT,
                                    NEXT_CHAPTERS_COUNT,
                                ),
                            )
                        },
                        leadingIcon = { Icon(MaterialSymbols.Rounded.Download, contentDescription = null) },
                        onClick = {
                            menuOpen = false
                            onDownloadNext()
                        },
                    )
                }
                DropdownMenuItem(
                    text = { Text(stringResource(MR.strings.action_translate_next_chapters, NEXT_CHAPTERS_COUNT)) },
                    leadingIcon = { Icon(MaterialSymbols.Rounded.Translate, contentDescription = null) },
                    onClick = {
                        menuOpen = false
                        onTranslateNext()
                    },
                )
            }
        }
    }
}
