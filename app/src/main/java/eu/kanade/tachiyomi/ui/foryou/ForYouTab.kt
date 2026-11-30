package eu.kanade.tachiyomi.ui.foryou

import android.widget.Toast
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation3.runtime.result.LocalResultEventBus
import dev.zacsweers.metrox.viewmodel.metroViewModel
import eu.kanade.presentation.foryou.ForYouScreen
import eu.kanade.tachiyomi.ui.home.TabEvent
import eu.kanade.tachiyomi.ui.reader.ReaderActivity
import eu.kanade.tachiyomi.ui.reader.translation.translatedMangaIds
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import mihon.core.navigation.DownloadQueueRoute
import mihon.core.navigation.GlobalSearchRoute
import mihon.core.navigation.LocalNavigator
import mihon.core.navigation.MangaRoute
import tachiyomi.core.common.i18n.stringResource
import tachiyomi.i18n.MR

@Composable
fun ForYouTab() {
    val navigator = LocalNavigator.current
    val resultEventBus = LocalResultEventBus.current
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    val viewModel = metroViewModel<ForYouViewModel>()
    val state by viewModel.state.collectAsStateWithLifecycle()
    val isAdultContentShown by viewModel.isAdultContentShown.collectAsStateWithLifecycle()
    val translatedIds by produceState(emptySet<Long>(), state) {
        value = withContext(Dispatchers.IO) { translatedMangaIds(context) }
    }

    ForYouScreen(
        state = state,
        translatedMangaIds = translatedIds,
        isAdultContentShown = isAdultContentShown,
        onToggleAdultContent = viewModel::toggleAdultContent,
        onContinue = { recent ->
            scope.launch {
                val chapter = viewModel.getResumeChapter(recent)
                if (chapter != null) {
                    context.startActivity(ReaderActivity.newIntent(context, chapter.mangaId, chapter.id))
                } else {
                    Toast.makeText(context, context.stringResource(MR.strings.no_next_chapter), Toast.LENGTH_SHORT)
                        .show()
                }
            }
        },
        onOpenManga = { navigator.push(MangaRoute(it)) },
        onOpenChapter = { mangaId, chapterId ->
            context.startActivity(ReaderActivity.newIntent(context, mangaId, chapterId))
        },
        onSearch = { navigator.push(GlobalSearchRoute()) },
        onDownloads = { navigator.push(DownloadQueueRoute) },
        onSeeHistory = { resultEventBus.sendResult<TabEvent>(TabEvent.History) },
        onSeeUpdates = { resultEventBus.sendResult<TabEvent>(TabEvent.Updates) },
        onBrowse = { resultEventBus.sendResult<TabEvent>(TabEvent.Browse()) },
    )
}
