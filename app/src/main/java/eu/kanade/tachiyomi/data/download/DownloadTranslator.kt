package eu.kanade.tachiyomi.data.download

import android.content.Context
import com.hippo.unifile.UniFile
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import eu.kanade.tachiyomi.data.download.model.Download
import eu.kanade.tachiyomi.network.NetworkHelper
import eu.kanade.tachiyomi.ui.reader.setting.ReaderPreferences
import eu.kanade.tachiyomi.ui.reader.translation.PageTranslator
import eu.kanade.tachiyomi.ui.reader.translation.SeriesGlossaries
import eu.kanade.tachiyomi.util.lang.compareToCaseInsensitiveNaturalOrder
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import logcat.LogPriority
import mihon.core.archive.archiveReader
import mihon.core.metro.AppCoroutineScope
import okio.Buffer
import okio.source
import tachiyomi.core.common.util.system.ImageUtil
import tachiyomi.core.common.util.system.logcat
import java.io.InputStream

/**
 * Translates downloaded chapters ahead of reading, one at a time, once they're saved in place. A translation can take
 * minutes with an online engine's request limits, so it doesn't hold the download back: the chapter is readable
 * offline as soon as its pages are saved, and the reader translates whatever pages are left.
 */
@Inject
@SingleIn(AppScope::class)
class DownloadTranslator(
    @AppCoroutineScope scope: CoroutineScope,
    private val context: Context,
    private val provider: DownloadProvider,
    private val readerPreferences: ReaderPreferences,
    private val networkHelper: NetworkHelper,
) {

    private val queue = Channel<Download>(Channel.UNLIMITED)

    init {
        scope.launch(Dispatchers.IO) {
            for (download in queue) {
                try {
                    translate(download)
                } catch (e: Throwable) {
                    if (e is CancellationException) throw e
                    logcat(LogPriority.ERROR, e) { "Failed to translate a downloaded chapter" }
                }
            }
        }
    }

    /**
     * Has the pages of the downloaded [download] translated when the user reads translated and wants downloads
     * translated.
     */
    fun enqueue(download: Download) {
        queue.trySend(download)
    }

    private suspend fun translate(download: Download) {
        val settings = readerPreferences.translationSettings(download.manga.id)
        if (!settings.enabled || !readerPreferences.translateDownloads.get()) return
        val chapter = download.chapter
        val chapterFile = provider.findChapterDir(
            chapter.name,
            chapter.scanlator,
            chapter.url,
            download.manga.title,
            download.source,
        ) ?: return

        PageTranslator(context, networkHelper.client, SeriesGlossaries(readerPreferences)).use { translator ->
            // In order, so Gemini has the chapter so far as context
            forEachPage(chapterFile) { open ->
                currentCoroutineContext().ensureActive()
                val image = Buffer().apply { open().source().use { writeAll(it) } }
                translator.translatePage(image, settings, chapter)
            }
        }
    }

    private suspend fun forEachPage(chapterFile: UniFile, action: suspend (open: () -> InputStream) -> Unit) {
        if (chapterFile.isFile) {
            chapterFile.archiveReader(context).use { reader ->
                val names = reader.useEntries { entries ->
                    entries
                        .filter { it.isFile && ImageUtil.isImage(it.name) { reader.getInputStream(it.name)!! } }
                        .map { it.name }
                        .toList()
                }
                names.sortedWith { a, b -> a.compareToCaseInsensitiveNaturalOrder(b) }
                    .forEach { name -> action { reader.getInputStream(name)!! } }
            }
        } else {
            chapterFile.listFiles().orEmpty()
                .filter { it.isFile && ImageUtil.isImage(it.name) { it.openInputStream() } }
                .sortedBy { it.name }
                .forEach { file -> action { file.openInputStream() } }
        }
    }
}
