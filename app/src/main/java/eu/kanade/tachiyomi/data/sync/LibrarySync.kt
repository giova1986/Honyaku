package eu.kanade.tachiyomi.data.sync

import android.content.Context
import android.net.Uri
import dev.zacsweers.metro.Inject
import eu.kanade.tachiyomi.data.backup.BackupDecoder
import eu.kanade.tachiyomi.data.backup.create.BackupCreator
import eu.kanade.tachiyomi.data.backup.create.BackupOptions
import eu.kanade.tachiyomi.data.backup.models.BackupManga
import eu.kanade.tachiyomi.data.backup.restore.restorers.CategoriesRestorer
import eu.kanade.tachiyomi.data.backup.restore.restorers.MangaRestorer
import kotlinx.coroutines.flow.chunked
import kotlinx.coroutines.flow.map
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import logcat.LogPriority
import tachiyomi.core.common.util.system.logcat
import tachiyomi.domain.manga.interactor.GetFavorites
import tachiyomi.domain.manga.model.MangaUpdate
import tachiyomi.domain.manga.repository.MangaRepository
import java.io.File
import kotlin.time.Clock
import kotlin.time.Duration.Companion.days

/**
 * Keeps the library and reading state the same on every phone linked to one Google Drive.
 *
 * Drive holds an ordinary backup of the library plus the entries removed from it. Restoring a backup only ever
 * adds (a chapter read on either phone stays read, the furthest page and the latest history win), so each sync
 * restores what Drive has, applies the removals, then backs up the result and puts it back on Drive.
 */
@Inject
class LibrarySync(
    private val context: Context,
    private val drive: GoogleDrive,
    private val preferences: SyncPreferences,
    private val json: Json,
    private val backupCreatorFactory: BackupCreator.Factory,
    private val backupDecoder: BackupDecoder,
    private val categoriesRestorer: CategoriesRestorer,
    private val mangaRestorer: MangaRestorer,
    private val getFavorites: GetFavorites,
    private val mangaRepository: MangaRepository,
) {

    @Serializable
    data class Removal(val source: Long, val url: String, val at: Long)

    @Serializable
    private data class Removals(val removals: List<Removal> = emptyList())

    suspend fun sync() {
        val dir = File(context.cacheDir, "drive_sync").apply { mkdirs() }
        val now = Clock.System.now().toEpochMilliseconds()

        val remoteLibrary = drive.find(LIBRARY_FILE)
        val remoteRemovalsFile = drive.find(REMOVALS_FILE)
        val remoteRemovals = remoteRemovalsFile
            ?.let { json.decodeFromString<Removals>(drive.downloadText(it)).removals }
            .orEmpty()

        val removedHere = (preferences.syncedLibrary.get() - getFavorites.await().map { key(it.source, it.url) })
            .mapNotNull { parseKey(it)?.let { (source, url) -> Removal(source, url, now) } }
        val removals = (remoteRemovals + removedHere)
            .groupBy { key(it.source, it.url) }
            .mapValues { (_, copies) -> copies.maxBy { it.at } }
            .filterValues { now - it.at < REMOVAL_LIFETIME.inWholeMilliseconds }

        if (remoteLibrary != null && remoteLibrary.modifiedTime != preferences.lastRemoteModified.get()) {
            val file = File(dir, "remote.tachibk")
            drive.download(remoteLibrary, file)
            restore(Uri.fromFile(file), removals)
            file.delete()
        }

        val removedFromLibrary = getFavorites.await().filter { manga ->
            val removal = removals[key(manga.source, manga.url)] ?: return@filter false
            (manga.favoriteAt?.toEpochMilliseconds() ?: 0L) < removal.at
        }
        if (removedFromLibrary.isNotEmpty()) {
            mangaRepository.updateAll(removedFromLibrary.map { MangaUpdate(it.id) { favoriteAt = null } })
        }

        val favorites = getFavorites.await()
        val addedSince = favorites.associate { key(it.source, it.url) to (it.favoriteAt?.toEpochMilliseconds() ?: 0L) }
        val keptRemovals = removals.filter { (key, removal) -> (addedSince[key] ?: 0L) < removal.at }.values

        val hasEntries = favorites.isNotEmpty() || mangaRepository.getReadMangaNotInLibrary().isNotEmpty()
        if (hasEntries) {
            val file = File(dir, "local.tachibk").apply {
                delete()
                createNewFile()
            }
            backupCreatorFactory.create(isAutoBackup = false).backup(Uri.fromFile(file), BACKUP_OPTIONS)
            val uploaded = drive.upload(LIBRARY_FILE, remoteLibrary, drive.fileBody(file))
            preferences.lastRemoteModified.set(uploaded.modifiedTime)
            file.delete()
        }
        drive.upload(
            REMOVALS_FILE,
            remoteRemovalsFile,
            drive.textBody(json.encodeToString(Removals(keptRemovals.toList()))),
        )

        preferences.syncedLibrary.set(addedSince.keys)
        preferences.lastSync.set(now)
        preferences.lastError.set("")
    }

    private suspend fun restore(uri: Uri, removals: Map<String, Removal>) {
        val categories = backupDecoder.decodeMetadata(uri).backup.backupCategories
        categoriesRestorer(categories)

        backupDecoder.decodeEntries(uri)
            .map { manga -> manga.apply { if (isRemovedSince(removals)) favorite = false } }
            .chunked(100)
            .collect { chunk ->
                try {
                    mangaRestorer.restore(chunk, categories)
                } catch (e: Exception) {
                    logcat(LogPriority.WARN, e) { "Sync batch failed, retrying entry by entry" }
                    chunk.forEach {
                        try {
                            mangaRestorer.restore(listOf(it), categories)
                        } catch (e: Exception) {
                            logcat(LogPriority.ERROR, e) { "Sync could not restore ${it.title}" }
                        }
                    }
                }
            }
    }

    private fun BackupManga.isRemovedSince(removals: Map<String, Removal>): Boolean {
        val removal = removals[key(source, url)] ?: return false
        return favorite && dateAdded < removal.at
    }

    private fun key(source: Long, url: String) = "$source|$url"

    private fun parseKey(key: String): Pair<Long, String>? {
        val source = key.substringBefore('|').toLongOrNull() ?: return null
        return source to key.substringAfter('|')
    }

    companion object {
        private const val LIBRARY_FILE = "honyaku_library.tachibk"
        private const val REMOVALS_FILE = "honyaku_removals.json"

        // Long enough for a phone left in a drawer to catch up, short enough for the file to stay small
        private val REMOVAL_LIFETIME = 90.days

        private val BACKUP_OPTIONS = BackupOptions(
            libraryEntries = true,
            categories = true,
            chapters = true,
            tracking = true,
            history = true,
            readEntries = true,
            appSettings = false,
            extensionStores = false,
            sourceSettings = false,
            privateSettings = false,
        )
    }
}
