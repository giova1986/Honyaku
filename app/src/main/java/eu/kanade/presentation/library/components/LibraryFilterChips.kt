package eu.kanade.presentation.library.components

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import dev.icerock.moko.resources.StringResource
import mihon.app.di.appGraph
import tachiyomi.core.common.preference.Preference
import tachiyomi.core.common.preference.TriState
import tachiyomi.i18n.MR
import tachiyomi.presentation.core.i18n.stringResource
import tachiyomi.presentation.core.util.collectAsState

/** One-tap shortcuts for the library filters people use most, kept in sync with the filter sheet. */
@Composable
fun LibraryFilterChips(modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val preferences = remember { context.appGraph.libraryPreferences }

    Row(
        modifier = modifier
            .horizontalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        FilterShortcut(MR.strings.library_chip_started, preferences.filterStarted)
        FilterShortcut(MR.strings.library_chip_unread, preferences.filterUnread)
        FilterShortcut(MR.strings.library_chip_downloaded, preferences.filterDownloaded)
    }
}

@Composable
private fun FilterShortcut(label: StringResource, preference: Preference<TriState>) {
    val state by preference.collectAsState()
    FilterChip(
        selected = state == TriState.ENABLED_IS,
        onClick = {
            preference.set(if (state == TriState.ENABLED_IS) TriState.DISABLED else TriState.ENABLED_IS)
        },
        label = { Text(text = stringResource(label)) },
    )
}
