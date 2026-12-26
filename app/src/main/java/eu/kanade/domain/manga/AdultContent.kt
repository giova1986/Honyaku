package eu.kanade.domain.manga

import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import eu.kanade.tachiyomi.core.security.SecurityPreferences
import eu.kanade.tachiyomi.extension.ExtensionManager
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onStart
import mihon.domain.extension.model.ContentWarning
import tachiyomi.core.common.preference.toggle
import tachiyomi.domain.manga.interactor.GetManga
import tachiyomi.domain.manga.model.Manga

/**
 * Hides 18+ series from the lists people glance at, when the user turns them off. A series counts as 18+ when its
 * extension is marked NSFW or one of its genres is an adult one.
 */
@Inject
@SingleIn(AppScope::class)
class AdultContent(
    private val securityPreferences: SecurityPreferences,
    extensionManager: ExtensionManager,
    private val getManga: GetManga,
) {

    private val nsfwSourceIds: Flow<Set<Long>> = extensionManager.loadedExtensionsFlow
        .map { extensions ->
            extensions
                .filter { it.contentWarning == ContentWarning.NSFW }
                .flatMapTo(HashSet()) { extension -> extension.sources.map { it.id } }
        }
        // Extensions load after the lists open; the genres alone already hide most series until then
        .onStart { emit(HashSet()) }

    /** Null while 18+ series are shown, else the test for one. */
    private val hiddenTest: Flow<((Manga) -> Boolean)?> = combine(
        securityPreferences.showAdultContent.changes(),
        nsfwSourceIds,
    ) { show, nsfwSources ->
        if (show) {
            null
        } else {
            { manga: Manga ->
                manga.source in nsfwSources || manga.genre.orEmpty().any { it.trim().lowercase() in ADULT_GENRES }
            }
        }
    }

    val isShown: Flow<Boolean> = securityPreferences.showAdultContent.changes()

    /** Whether [manga] is kept out of sight now, for what isn't a list, such as an app shortcut. */
    suspend fun isHidden(manga: Manga): Boolean = hiddenTest.first()?.invoke(manga) == true

    fun toggle() {
        securityPreferences.showAdultContent.toggle()
    }

    fun <T> hideFromManga(items: Flow<List<T>>, manga: (T) -> Manga): Flow<List<T>> {
        return combine(items, hiddenTest) { list, test ->
            if (test == null) list else list.filterNot { test(manga(it)) }
        }
    }

    /** For lists that carry only the series id; each series is read once per change. */
    fun <T> hideFromMangaId(items: Flow<List<T>>, mangaId: (T) -> Long): Flow<List<T>> {
        return combine(items, hiddenTest) { list, test ->
            if (test == null) return@combine list
            val hidden = list.mapTo(HashSet(), mangaId)
                .filterTo(HashSet()) { id -> getManga.await(id)?.let(test) == true }
            list.filterNot { mangaId(it) in hidden }
        }
    }

    companion object {
        private val ADULT_GENRES = setOf(
            "adult",
            "hentai",
            "smut",
            "ecchi",
            "mature",
            "erotica",
            "pornographic",
            "nsfw",
            "18+",
            "+18",
            "r18",
            "r-18",
            "adulto",
            "adulti",
        )
    }
}
