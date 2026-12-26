package eu.kanade.tachiyomi.data.download

import android.content.Context
import android.os.BatteryManager
import com.hippo.unifile.UniFile
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import eu.kanade.domain.manga.model.readingMode
import eu.kanade.tachiyomi.data.download.model.Download
import eu.kanade.tachiyomi.network.NetworkHelper
import eu.kanade.tachiyomi.source.Source
import eu.kanade.tachiyomi.ui.reader.setting.ReaderPreferences
import eu.kanade.tachiyomi.ui.reader.setting.ReadingMode
import eu.kanade.tachiyomi.ui.reader.translation.GeminiUsage
import eu.kanade.tachiyomi.ui.reader.translation.PageTranslator
import eu.kanade.tachiyomi.ui.reader.translation.SeriesGlossaries
import eu.kanade.tachiyomi.ui.reader.translation.TranslationEngine
import eu.kanade.tachiyomi.ui.reader.translation.TranslationSettings
import eu.kanade.tachiyomi.ui.reader.translation.forSourceLanguage
import eu.kanade.tachiyomi.util.lang.compareToCaseInsensitiveNaturalOrder
import eu.kanade.tachiyomi.util.system.isConnectedToWifi
import eu.kanade.tachiyomi.util.system.toast
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.getAndUpdate
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import logcat.LogPriority
import mihon.core.archive.ZipWriter
import mihon.core.archive.archiveReader
import mihon.core.metro.AppCoroutineScope
import okio.Buffer
import okio.BufferedSource
import okio.buffer
import okio.sink
import okio.source
import tachiyomi.core.common.i18n.pluralStringResource
import tachiyomi.core.common.preference.getAndSet
import tachiyomi.core.common.util.system.ImageUtil
import tachiyomi.core.common.util.system.logcat
import tachiyomi.domain.chapter.model.Chapter
import tachiyomi.domain.manga.model.Manga
import tachiyomi.domain.source.service.SourceManager
import tachiyomi.domain.storage.service.StorageManager
import tachiyomi.i18n.MR
import java.io.File
import java.io.InputStream
import java.util.concurrent.ConcurrentLinkedQueue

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
    private val storageManager: StorageManager,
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

    /** How many chapters are queued or being translated, for [DownloadTranslationWorker] to keep the app running. */
    private val pending = MutableStateFlow(0)

    /** Whether chapters are queued or being translated, not counting those waiting for Wi-Fi or charging. */
    val busy: Flow<Boolean> = pending.map { it > 0 }

    /** Chapters translated because they were downloaded, waiting for Wi-Fi or charging as the user wants. */
    private val deferred = ConcurrentLinkedQueue<Request>()

    init {
        scope.launch(Dispatchers.IO) {
            for (first in queue) {
                var next: Request? = nextAllowed(first) ?: continue
                // One translator for a run of chapters, as it loads its models once
                val glossaries = SeriesGlossaries(readerPreferences)
                val usage = GeminiUsage(readerPreferences)
                PageTranslator(context, networkHelper.client, glossaries, usage).use { translator ->
                    while (true) {
                        val request = next ?: break
                        try {
                            translate(request, translator)
                        } catch (e: Throwable) {
                            if (e is CancellationException) throw e
                            logcat(LogPriority.ERROR, e) { "Failed to translate a downloaded chapter" }
                            running.update { it - request.chapter.id }
                        } finally {
                            pending.update { it - 1 }
                        }
                        next = queue.tryReceive().getOrNull()?.let(::nextAllowed)
                    }
                }
            }
        }
        scope.launch {
            while (true) {
                delay(CONDITIONS_CHECK_MILLIS)
                if (deferred.isNotEmpty() && allowed()) {
                    generateSequence { deferred.poll() }.forEach(::send)
                }
            }
        }
    }

    /**
     * [request], or the first request after it that can be translated now, setting aside those that wait for Wi-Fi
     * or charging, so a chapter the user asked for doesn't wait behind them.
     */
    private fun nextAllowed(request: Request): Request? {
        var next: Request? = request
        while (next != null && next.automatic && !allowed()) {
            deferred += next
            pending.update { it - 1 }
            next = queue.tryReceive().getOrNull()
        }
        return next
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

    /**
     * Saves the downloaded [chapters] of [manga] with their pages translated, each as a CBZ in the storage folder's
     * translated folder for other apps to read, translating first the pages that aren't yet.
     */
    fun export(manga: Manga, chapters: List<Chapter>) {
        scope.launch(Dispatchers.IO) {
            val saved = try {
                exportNow(manga, chapters)
            } catch (e: Throwable) {
                if (e is CancellationException) throw e
                logcat(LogPriority.ERROR, e) { "Failed to export translated chapters" }
                0
            }
            withContext(Dispatchers.Main) {
                context.toast(context.pluralStringResource(MR.plurals.translation_exported, saved, saved))
            }
        }
    }

    private suspend fun exportNow(manga: Manga, chapters: List<Chapter>): Int {
        val source = sourceManager.getOrStub(manga.source)
        val settings = readerPreferences.translationSettings(manga.id).copy(enabled = true)
            .forSourceLanguage(source.lang)
        val mangaDirName = provider.getMangaDirName(manga.title)
        val directory = storageManager.getTranslatedDirectory()
            ?.let { it.findFile(mangaDirName) ?: it.createDirectory(mangaDirName) }
            ?: return 0
        val pages = File(context.cacheDir, EXPORT_CACHE)
        return PageTranslator(
            context,
            networkHelper.client,
            SeriesGlossaries(readerPreferences),
            GeminiUsage(readerPreferences),
        ).use { translator ->
            chapters.count { chapter ->
                val chapterFile = provider.findChapterDir(
                    chapter.name,
                    chapter.scanlator,
                    chapter.url,
                    manga.title,
                    source,
                ) ?: return@count false
                pages.deleteRecursively()
                pages.mkdirs()
                try {
                    forEachImage(chapterFile, translator, settings, isStrip(manga)) { index, total, image ->
                        currentCoroutineContext().ensureActive()
                        val translated = translator.translatePage(image, settings, chapter)
                        val type = ImageUtil.findImageType { translated.peek().inputStream() }
                        val name = "%0${total.toString().length}d.${type?.extension ?: "jpg"}".format(index + 1)
                        File(pages, name).sink().buffer().use { it.writeAll(translated) }
                    }
                    val name = provider.getChapterDirName(chapter.name, chapter.scanlator, chapter.url)
                    directory.findFile("$name.cbz")?.delete()
                    val zip = directory.createFile("$name.cbz.tmp") ?: return@count false
                    ZipWriter(context, zip).use { writer ->
                        pages.listFiles().orEmpty().sortedBy { it.name }.forEach { page ->
                            writer.write(UniFile.fromFile(page)!!)
                        }
                    }
                    zip.renameTo("$name.cbz")
                } finally {
                    pages.deleteRecursively()
                }
            }
        }
    }

    private fun add(request: Request) {
        val id = request.chapter.id
        // Asked for by the user, so it no longer waits for Wi-Fi or charging
        if (!request.automatic && deferred.removeIf { it.chapter.id == id }) {
            send(request)
            return
        }
        var added = false
        running.update { states ->
            when (states[id]) {
                ChapterTranslation.Queued, is ChapterTranslation.Translating -> states
                else -> states.plus(id to ChapterTranslation.Queued).also { added = true }
            }
        }
        if (added) send(request)
    }

    private fun send(request: Request) {
        if (pending.getAndUpdate { it + 1 } == 0) DownloadTranslationWorker.start(context)
        queue.trySend(request)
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
        // Asked for together, Gemini reads them in one request of the few a minute its free tier allows, in order
        // so it has the chapter so far as context
        val together = if (settings.engine == TranslationEngine.GEMINI) PAGES_TOGETHER else 1
        val window = mutableListOf<BufferedSource>()
        val strip = isStrip(manga)
        forEachImage(chapterFile, translator, settings, strip) { index, count, image ->
            currentCoroutineContext().ensureActive()
            total = count
            running.update { it + (chapter.id to ChapterTranslation.Translating(index, count)) }
            window += image
            if (window.size == together || index == count - 1) {
                ready += coroutineScope {
                    val first = index - window.size + 1
                    window.mapIndexed { offset, image ->
                        async { translator.translateAhead(image, settings, chapter, first + offset) }
                    }.awaitAll()
                }.count { it }
                window.clear()
            }
        }

        if (total > 0 && ready == total && settings.engine == TranslationEngine.GEMINI &&
            readerPreferences.translationReview.get() && translator.review(chapter, total, settings)
        ) {
            // The pages whose lines changed are painted again from their saved texts, without asking Gemini
            forEachImage(chapterFile, translator, settings, strip) { index, _, image ->
                currentCoroutineContext().ensureActive()
                translator.translateAhead(image, settings, chapter, index)
            }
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

    /** Whether [manga] is read as a strip without gaps between its images, as the reader then joins them. */
    private fun isStrip(manga: Manga): Boolean {
        val mode = ReadingMode.fromPreference(manga.readingMode.toInt()).takeUnless { it == ReadingMode.DEFAULT }
            ?: ReadingMode.fromPreference(readerPreferences.defaultReadingMode.get())
        return mode == ReadingMode.WEBTOON
    }

    /**
     * [forEachPage] with each page's image, joined to the next by [PageTranslator.joinSeams] in a [strip] as the
     * reader shows it, so the pages translated here are the ones it shows.
     */
    private suspend fun forEachImage(
        chapterFile: UniFile,
        translator: PageTranslator,
        settings: TranslationSettings,
        strip: Boolean,
        action: suspend (index: Int, count: Int, image: BufferedSource) -> Unit,
    ) {
        var held: Buffer? = null
        var total = 0
        forEachPage(chapterFile) { index, count, open ->
            total = count
            val image = Buffer().apply { open().source().use { writeAll(it) } }
            if (!strip) {
                action(index, count, image)
                return@forEachPage
            }
            held?.let { action(index - 1, count, translator.joinSeams(it, image, index - 1, settings)) }
            held = image
        }
        held?.let { action(total - 1, total, translator.joinSeams(it, null, total - 1, settings)) }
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

    /** A chapter to translate, [automatic] when it's because it was downloaded rather than the user asking. */
    private data class Request(
        val manga: Manga,
        val source: Source,
        val chapter: Chapter,
        val automatic: Boolean = false,
    )

    private companion object {
        const val CONDITIONS_CHECK_MILLIS = 60_000L
        const val PAGES_TOGETHER = 4
        const val EXPORT_CACHE = "translated-export"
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
