package eu.kanade.tachiyomi.data.download

import android.content.Context
import android.os.BatteryManager
import com.hippo.unifile.UniFile
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import eu.kanade.tachiyomi.data.download.model.Download
import eu.kanade.tachiyomi.network.NetworkHelper
import eu.kanade.tachiyomi.source.Source
import eu.kanade.tachiyomi.ui.reader.setting.ReaderPreferences
import eu.kanade.tachiyomi.ui.reader.translation.PageTranslator
import eu.kanade.tachiyomi.ui.reader.translation.SeriesGlossaries
import eu.kanade.tachiyomi.ui.reader.translation.forSourceLanguage
import eu.kanade.tachiyomi.util.system.isConnectedToWifi
import eu.kanade.tachiyomi.util.lang.compareToCaseInsensitiveNaturalOrder
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import logcat.LogPriority
import mihon.core.archive.archiveReader
import mihon.core.metro.AppCoroutineScope
import okio.Buffer
import okio.source
import tachiyomi.core.common.preference.getAndSet
import tachiyomi.core.common.util.system.ImageUtil
import tachiyomi.core.common.util.system.logcat
import tachiyomi.domain.chapter.model.Chapter
import tachiyomi.domain.manga.model.Manga
import tachiyomi.domain.source.service.SourceManager
import java.io.InputStream

/**
 * Translates downloaded chapters ahead of reading, one at a time, once they're saved in place or when the user asks
 * for it. A translation can take minutes with an online engine's request limits, so it doesn't hold the download
 * back: the chapter is readable offline as soon as its pages are saved, and the reader translates whatever pages are
 * left.
 */
@Inject
@SingleIn(AppScope::class)
class DownloadTranslator(
    @AppCoroutineScope private val scope: CoroutineScope,
    private val context: Context,
    private val provider: DownloadProvider,
    private val sourceManager: SourceManager,
    private val readerPreferences: ReaderPreferences,
    private val networkHelper: NetworkHelper,
) {

    private val queue = Channel<Request>(Channel.UNLIMITED)

    private val running = MutableStateFlow<Map<Long, ChapterTranslation>>(emptyMap())

    /** How far the translation of each chapter is, by chapter id, for the chapters translated or being translated. */
    val states: Flow<Map<Long, ChapterTranslation>> = combine(
        readerPreferences.translatedChapters.changes(),
        running,
    ) { translated, live ->
        translated.mapNotNull { it.toLongOrNull() }.associateWith { ChapterTranslation.Translated } + live
    }

    init {
        scope.launch(Dispatchers.IO) {
            for (first in queue) {
                var next: Request? = first
                while (next != null) {
                    // Waited for without the translator, whose models would hold the memory meanwhile
                    if (next?.automatic == true) awaitAllowed()
                    // One translator for a run of chapters, as it loads its models once
                    val glossaries = SeriesGlossaries(readerPreferences)
                    PageTranslator(context, networkHelper.client, glossaries).use { translator ->
                        while (true) {
                            val request = next ?: break
                            if (request.automatic && !allowed()) break
                            try {
                                translate(request, translator)
                            } catch (e: Throwable) {
                                if (e is CancellationException) throw e
                                logcat(LogPriority.ERROR, e) { "Failed to translate a downloaded chapter" }
                                running.update { it - request.chapter.id }
                            }
                            next = queue.tryReceive().getOrNull()
                        }
                    }
                }
            }
        }
    }

    /**
     * Has the pages of the downloaded [download] translated when the user reads translated and wants downloads
     * translated.
     */
    fun enqueue(download: Download) {
        if (!readerPreferences.translatePages.get() || !readerPreferences.translateDownloads.get()) return
        add(Request(download.manga, download.source, download.chapter, automatic = true))
    }

    /**
     * Has the pages of the downloaded [chapters] of [manga] translated, as the user asked, even when reading isn't
     * set to translate.
     */
    fun translate(manga: Manga, chapters: List<Chapter>) {
        scope.launch {
            val source = sourceManager.getOrStub(manga.source)
            chapters.forEach { add(Request(manga, source, it)) }
        }
    }

    private fun add(request: Request) {
        val id = request.chapter.id
        var added = false
        running.update { states ->
            when (states[id]) {
                ChapterTranslation.Queued, is ChapterTranslation.Translating -> states
                else -> states.plus(id to ChapterTranslation.Queued).also { added = true }
            }
        }
        if (added) queue.trySend(request)
    }

    private suspend fun translate(request: Request, translator: PageTranslator) {
        val (manga, source, chapter) = request
        val settings = readerPreferences.translationSettings(manga.id).copy(enabled = true)
            .forSourceLanguage(source.lang)
        // A source already in the language pages are translated to has nothing to translate
        if (!settings.enabled) {
            running.update { it - chapter.id }
            return
        }
        val chapterFile = provider.findChapterDir(chapter.name, chapter.scanlator, chapter.url, manga.title, source)
        if (chapterFile == null) {
            running.update { it - chapter.id }
            return
        }

        var ready = 0
        var total = 0
        // In order, so Gemini has the chapter so far as context
        forEachPage(chapterFile) { index, count, open ->
            currentCoroutineContext().ensureActive()
            total = count
            running.update { it + (chapter.id to ChapterTranslation.Translating(index, count)) }
            val image = Buffer().apply { open().source().use { writeAll(it) } }
            if (translator.translateAhead(image, settings, chapter)) ready++
        }

        val id = chapter.id.toString()
        if (total > 0 && ready == total) {
            readerPreferences.translatedChapters.getAndSet { it + id }
            running.update { it - chapter.id }
        } else {
            readerPreferences.translatedChapters.getAndSet { it - id }
            running.update { it + (chapter.id to ChapterTranslation.Incomplete(ready, total)) }
        }
    }

    private suspend fun forEachPage(
        chapterFile: UniFile,
        action: suspend (index: Int, count: Int, open: () -> InputStream) -> Unit,
    ) {
        if (chapterFile.isFile) {
            chapterFile.archiveReader(context).use { reader ->
                val names = reader.useEntries { entries ->
                    entries
                        .filter { it.isFile && ImageUtil.isImage(it.name) { reader.getInputStream(it.name)!! } }
                        .map { it.name }
                        .toList()
                }
                names.sortedWith { a, b -> a.compareToCaseInsensitiveNaturalOrder(b) }
                    .forEachIndexed { i, name -> action(i, names.size) { reader.getInputStream(name)!! } }
            }
        } else {
            val files = chapterFile.listFiles().orEmpty()
                .filter { it.isFile && ImageUtil.isImage(it.name) { it.openInputStream() } }
                .sortedBy { it.name }
            files.forEachIndexed { i, file -> action(i, files.size) { file.openInputStream() } }
        }
    }

    /** Whether the translation of downloads may start now, on Wi-Fi or while charging when the user wants it. */
    private fun allowed(): Boolean {
        if (readerPreferences.translateDownloadsOnWifi.get() && !context.isConnectedToWifi()) return false
        val battery = context.getSystemService(BatteryManager::class.java)
        if (readerPreferences.translateDownloadsWhileCharging.get() && battery?.isCharging == false) return false
        return true
    }

    private suspend fun awaitAllowed() {
        while (!allowed()) delay(CONDITIONS_CHECK_MILLIS)
    }

    /** A chapter to translate, [automatic] when it's because it was downloaded rather than the user asking. */
    private data class Request(
        val manga: Manga,
        val source: Source,
        val chapter: Chapter,
        val automatic: Boolean = false,
    )

    private companion object {
        const val CONDITIONS_CHECK_MILLIS = 60_000L
    }
}

/** Where the translation ahead of a downloaded chapter is. */
sealed interface ChapterTranslation {
    data object Queued : ChapterTranslation
    data class Translating(val page: Int, val pages: Int) : ChapterTranslation
    data object Translated : ChapterTranslation

    /** Done, with some pages left for the reader, such as when the online engine's limit was reached. */
    data class Incomplete(val translated: Int, val pages: Int) : ChapterTranslation
}
