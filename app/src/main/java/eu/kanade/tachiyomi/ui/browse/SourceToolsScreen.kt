package eu.kanade.tachiyomi.ui.browse

import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.zacsweers.metrox.viewmodel.metroViewModel
import eu.kanade.presentation.components.TabbedScreen
import eu.kanade.tachiyomi.ui.browse.extension.ExtensionsViewModel
import eu.kanade.tachiyomi.ui.browse.extension.extensionsTab
import eu.kanade.tachiyomi.ui.browse.migration.sources.migrateSourceTab
import mihon.core.navigation.LocalNavigator
import tachiyomi.i18n.MR

/** Extensions and source migration, kept out of the Explore tab as they manage the app rather than find manga. */
@Composable
fun SourceToolsScreen() {
    val navigator = LocalNavigator.current
    // Hoisted for extensions tab's search bar
    val extensionsViewModel = metroViewModel<ExtensionsViewModel>()
    val extensionsSearchQuery by extensionsViewModel.searchQuery.collectAsStateWithLifecycle()

    val tabs = listOf(
        extensionsTab(extensionsViewModel),
        migrateSourceTab(),
    )

    TabbedScreen(
        titleRes = MR.strings.label_source_tools,
        tabs = tabs,
        state = rememberPagerState { tabs.size },
        searchQuery = extensionsSearchQuery,
        onChangeSearchQuery = extensionsViewModel::search,
        navigateUp = navigator::pop,
    )
}
