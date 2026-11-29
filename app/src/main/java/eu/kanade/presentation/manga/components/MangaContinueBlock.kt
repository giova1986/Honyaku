package eu.kanade.presentation.manga.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import eu.kanade.presentation.util.formatChapterNumber
import mihon.icons.materialsymbols.MaterialSymbols
import mihon.icons.materialsymbols.rounded.Download
import mihon.icons.materialsymbols.roundedfilled.PlayArrow
import tachiyomi.domain.chapter.model.Chapter
import tachiyomi.i18n.MR
import tachiyomi.presentation.core.i18n.stringResource

/** Full-width buttons under the cover to resume the series and fetch what comes next. */
@Composable
fun MangaContinueBlock(
    nextChapter: Chapter,
    hasReadChapters: Boolean,
    onContinueReading: () -> Unit,
    onDownloadNext: (() -> Unit)?,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Button(
            onClick = onContinueReading,
            shape = RoundedCornerShape(6.dp),
            colors = ButtonDefaults.buttonColors(
                containerColor = MaterialTheme.colorScheme.onBackground,
                contentColor = MaterialTheme.colorScheme.background,
            ),
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 48.dp),
        ) {
            Icon(imageVector = MaterialSymbols.RoundedFilled.PlayArrow, contentDescription = null)
            Spacer(modifier = Modifier.width(6.dp))
            Text(
                text = when {
                    nextChapter.chapterNumber < 0 -> {
                        stringResource(if (hasReadChapters) MR.strings.action_resume else MR.strings.action_start)
                    }
                    hasReadChapters -> {
                        stringResource(
                            MR.strings.action_continue_chapter,
                            formatChapterNumber(nextChapter.chapterNumber),
                        )
                    }
                    else -> {
                        stringResource(MR.strings.action_start) + " · " +
                            stringResource(
                                MR.strings.display_mode_chapter,
                                formatChapterNumber(nextChapter.chapterNumber),
                            )
                    }
                },
                fontWeight = FontWeight.Bold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        if (onDownloadNext != null) {
            Button(
                onClick = onDownloadNext,
                shape = RoundedCornerShape(6.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = MaterialTheme.colorScheme.surfaceContainerHighest,
                    contentColor = MaterialTheme.colorScheme.onSurface,
                ),
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 48.dp),
            ) {
                Icon(imageVector = MaterialSymbols.Rounded.Download, contentDescription = null)
                Spacer(modifier = Modifier.width(6.dp))
                Text(text = stringResource(MR.strings.action_download_next_chapters, NEXT_CHAPTERS_TO_DOWNLOAD))
            }
        }
    }
}

/** Matches [eu.kanade.presentation.manga.DownloadAction.NEXT_5_CHAPTERS]. */
const val NEXT_CHAPTERS_TO_DOWNLOAD = 5
