package eu.kanade.tachiyomi.ui.foryou

import androidx.compose.runtime.Immutable
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesIntoMap
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.binding
import dev.zacsweers.metrox.viewmodel.ViewModelKey
import eu.kanade.domain.manga.AdultContent
import eu.kanade.tachiyomi.data.download.DownloadCache
import eu.kanade.tachiyomi.data.download.DownloadManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import tachiyomi.domain.chapter.model.Chapter
import tachiyomi.domain.history.interactor.GetHistory
import tachiyomi.domain.history.interactor.GetNextChapters
import tachiyomi.domain.history.model.HistoryWithRelations
import tachiyomi.domain.manga.interactor.GetLibraryManga
import tachiyomi.domain.manga.interactor.GetManga
import tachiyomi.domain.manga.model.Manga
import tachiyomi.domain.updates.interactor.GetUpdates
import tachiyomi.domain.updates.model.UpdatesWithRelations
import kotlin.time.Clock
import kotlin.time.Duration.Companion.days

@Inject
@ViewModelKey
@ContributesIntoMap(AppScope::class, binding = binding<ViewModel>())
class ForYouViewModel(
    getHistory: GetHistory,
    getUpdates: GetUpdates,
    getLibraryManga: GetLibraryManga,
    downloadCache: DownloadCache,
    private val downloadManager: DownloadManager,
    private val getManga: GetManga,
    private val getNextChapters: GetNextChapters,
    private val adultContent: AdultContent,
) : ViewModel() {

    val isAdultContentShown: StateFlow<Boolean> = adultContent.isShown
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), true)

    val state: StateFlow<State> = combine(
        adultContent.hideFromMangaId(getHistory.subscribe("").map { it.distinctBy { recent -> recent.mangaId } }) {
            it.mangaId
        }
            .map { it.take(RAIL_SIZE) },
        adultContent.hideFromMangaId(
            getUpdates.subscribe(read = false, after = Clock.System.now() - NEW_CHAPTERS_WINDOW),
        ) { it.mangaId },
        adultContent.hideFromManga(getLibraryManga.subscribe()) { it.manga },
        downloadCache.changes,
    ) { recent, updates, library, _ ->
        val heroes = recent.take(HERO_SIZE)
        val downloadCounts = downloadManager.getDownloadCounts(library.map { it.manga })
        State(
            isLoading = false,
            heroes = heroes,
            heroGenres = heroes.associate { it.mangaId to getManga.await(it.mangaId)?.genre.orEmpty().take(3) },
            continueReading = recent.drop(1),
            newChapters = updates
                .groupBy { it.mangaId }
                .map { (_, chapters) -> NewChapters(chapters.last(), chapters.size) }
                .take(RAIL_SIZE),
            readyOffline = library
                .filter { (downloadCounts[it.id] ?: 0) > 0 }
                .sortedByDescending { it.lastRead }
                .map { it.manga }
                .take(RAIL_SIZE),
            notStarted = library
                .filter { !it.hasStarted && it.totalChapters > 0 }
                .sortedByDescending { it.manga.favoriteAt }
                .map { it.manga }
                .take(RAIL_SIZE),
        )
    }
        .flowOn(Dispatchers.IO)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), State())

    fun toggleAdultContent() {
        adultContent.toggle()
    }

    suspend fun getResumeChapter(recent: HistoryWithRelations): Chapter? {
        return getNextChapters.await(recent.mangaId, recent.chapterId, onlyUnread = false).firstOrNull()
    }

    /** One rail entry per series, pointing at its oldest unread new chapter. */
    @Immutable
    data class NewChapters(
        val oldest: UpdatesWithRelations,
        val count: Int,
    )

    @Immutable
    data class State(
        val isLoading: Boolean = true,
        val heroes: List<HistoryWithRelations> = emptyList(),
        val heroGenres: Map<Long, List<String>> = emptyMap(),
        val continueReading: List<HistoryWithRelations> = emptyList(),
        val newChapters: List<NewChapters> = emptyList(),
        val readyOffline: List<Manga> = emptyList(),
        val notStarted: List<Manga> = emptyList(),
    ) {
        val isEmpty: Boolean
            get() = heroes.isEmpty() && newChapters.isEmpty() && readyOffline.isEmpty() && notStarted.isEmpty()
    }

    companion object {
        private const val RAIL_SIZE = 20
        private const val HERO_SIZE = 5
        private val NEW_CHAPTERS_WINDOW = 30.days
    }
}
