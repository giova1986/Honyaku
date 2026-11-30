package eu.kanade.tachiyomi.ui.library

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.PrimaryTabRow
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import eu.kanade.tachiyomi.ui.history.HistoryTab
import eu.kanade.tachiyomi.ui.updates.UpdatesTab
import tachiyomi.i18n.MR
import tachiyomi.presentation.core.i18n.stringResource

const val LIBRARY_PAGE = 0
const val UPDATES_PAGE = 1
const val HISTORY_PAGE = 2

/** The Library tab, with the new chapters and History as its other pages. */
@Composable
fun LibraryAndHistory(
    page: Int,
    onPageChange: (Int) -> Unit,
) {
    Column(modifier = Modifier.fillMaxSize()) {
        PrimaryTabRow(
            selectedTabIndex = page,
            containerColor = MaterialTheme.colorScheme.surface,
            modifier = Modifier
                .background(MaterialTheme.colorScheme.surface)
                .statusBarsPadding(),
        ) {
            Tab(
                selected = page == LIBRARY_PAGE,
                onClick = { onPageChange(LIBRARY_PAGE) },
                text = { Text(text = stringResource(MR.strings.label_library)) },
            )
            Tab(
                selected = page == UPDATES_PAGE,
                onClick = { onPageChange(UPDATES_PAGE) },
                text = { Text(text = stringResource(MR.strings.label_recent_updates)) },
            )
            Tab(
                selected = page == HISTORY_PAGE,
                onClick = { onPageChange(HISTORY_PAGE) },
                text = { Text(text = stringResource(MR.strings.label_recent_manga)) },
            )
        }
        // The tabs already sit below the status bar, so the toolbars underneath must not pad for it again
        Box(
            modifier = Modifier
                .weight(1f)
                .consumeWindowInsets(WindowInsets.statusBars),
        ) {
            when (page) {
                UPDATES_PAGE -> UpdatesTab()
                HISTORY_PAGE -> HistoryTab()
                else -> LibraryTab()
            }
        }
    }
}
