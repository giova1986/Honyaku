package eu.kanade.tachiyomi.ui.reader.translation

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.BitmapRegionDecoder
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.Rect
import android.graphics.Typeface
import android.os.Build
import androidx.core.content.res.ResourcesCompat
import com.google.mlkit.nl.translate.TranslateLanguage
import eu.kanade.tachiyomi.BuildConfig
import eu.kanade.tachiyomi.R
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import logcat.LogPriority
import okhttp3.OkHttpClient
import okio.Buffer
import okio.BufferedSource
import okio.buffer
import okio.sink
import okio.source
import tachiyomi.core.common.util.system.ImageUtil
import tachiyomi.core.common.util.system.logcat
import tachiyomi.domain.chapter.model.Chapter
import java.io.Closeable
import java.io.File
import java.io.IOException
import java.io.InterruptedIOException
import java.io.OutputStream
import java.time.LocalTime
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import java.util.concurrent.RejectedExecutionException
import java.util.concurrent.Semaphore
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/**
 * Translates the text of pages with the engine the settings pick, painting each translation over its text on a
 * copy of the image, and keeps translated pages in [directory] so a page is translated once, ahead of reading for
 * downloaded chapters. Blocking, so never call it on the main thread.
 */
class PageTranslator(
    private val context: Context,
    private val client: OkHttpClient,
    private val glossaries: SeriesGlossaries,
    private val usage: GeminiUsage,
) : Closeable {

    private val directory = translationDirectory(context)

    // A language model reading a whole page often takes longer than the 30 seconds sources get to answer
    private val onlineClient = client.newBuilder()
        .readTimeout(ONLINE_READ_TIMEOUT_SECONDS, TimeUnit.SECONDS)
        .callTimeout(ONLINE_CALL_TIMEOUT_SECONDS, TimeUnit.SECONDS)
        .build()
    private val mlKit = MlKitTextTranslator()
    private val gemini = GeminiTextTranslator(onlineClient, usage)
    private val openRouter = ChatTextTranslator(
        onlineClient,
        TranslationEngine.OPENROUTER,
        ChatTextTranslator.OPENROUTER_URL,
    )
    private val groq = ChatTextTranslator(onlineClient, TranslationEngine.GROQ, ChatTextTranslator.GROQ_URL)

    // A translation service answers in seconds, so one that doesn't is given up on before the page stalls
    private val textClient = client.newBuilder()
        .callTimeout(TEXT_CALL_TIMEOUT_SECONDS, TimeUnit.SECONDS)
        .build()
    private val deepL = DeepLTextTranslator(textClient)
    private val google = GoogleTextTranslator(textClient)
    private val detector = BubbleDetector(client, directory)
    private val mangaOcr = MangaOcr(client, directory)
    private val paddleOcr = PaddleOcr(client, directory)
    private val opusMt = OpusMtTranslator(client, directory)
    private val inpainter = Inpainter(client, directory)
    private val lama = LamaInpainter(client, directory)
    private val segmenter = TextSegmenter(client, directory)
    private val fonts = LetteringFont.entries.associateWith {
        ResourcesCompat.getFont(context, it.font) ?: Typeface.DEFAULT_BOLD
    }

    /** The language each chapter's pages were found to be in, for settings that tell it from the pages. */
    private val detectedSources = ConcurrentHashMap<Long, TranslationSource>()

    /** The text size of each chapter's translated pages, as a share of their width, for the next to keep to it. */
    private val chapterSizes = ConcurrentHashMap<Long, MutableList<Float>>()
    private val painter = BubblePainter(
        ResourcesCompat.getFont(context, R.font.bangers) ?: Typeface.DEFAULT_BOLD,
        // PT Serif by ParaType (SIL OFL 1.1, https://github.com/google/fonts/tree/main/ofl/ptserif)
        ResourcesCompat.getFont(context, R.font.pt_serif_bold) ?: Typeface.SERIF,
        inpaint = { bitmap, region, hole ->
            // Without the model, such as before its first download while offline, the text is covered instead
            try {
                if (useLama) {
                    try {
                        lama.inpaint(bitmap, region, hole)
                    } catch (e: Exception) {
                        logcat(LogPriority.WARN, e) { "LaMa failed" }
                        record("LaMa", e)
                        inpainter.inpaint(bitmap, region, hole)
                    }
                } else {
                    inpainter.inpaint(bitmap, region, hole)
                }
                true
            } catch (e: Exception) {
                logcat(LogPriority.WARN, e) { "Inpainting failed" }
                record("Inpainting", e)
                false
            }
        },
        textMask = { bitmap, region ->
            try {
                segmenter.textIn(bitmap, region)
            } catch (e: Exception) {
                logcat(LogPriority.WARN, e) { "Text segmentation failed" }
                record("Text segmentation", e)
                null
            }
        },
    )
    private val pages = File(directory, PAGES)
    private val memory = TranslationMemory.of(File(directory, MEMORY))

    private val mutableProblems = MutableSharedFlow<TranslationProblem>(
        extraBufferCapacity = 4,
        onBufferOverflow = BufferOverflow.DROP_OLDEST,
    )
    val problems: SharedFlow<TranslationProblem> = mutableProblems

    private val errors = ArrayDeque<String>()

    /**
     * The latest errors in full, newest first, for the user to copy into a report, as a toast is short and gone.
     */
    val recentErrors: List<String>
        get() = synchronized(errors) { errors.toList() }

    private fun record(what: String, error: Throwable) {
        val causes = generateSequence(error) { it.cause }.take(MAX_CAUSES)
            .joinToString(" <- ") { "${it.javaClass.simpleName}: ${it.message}" }
        // Where the deepest cause was thrown, as an error such as a NullPointerException says little on its own
        val origin = generateSequence(error) { it.cause }.take(MAX_CAUSES).last().stackTrace
            .take(MAX_FRAMES).joinToString("\n") { "  at $it" }
        synchronized(errors) {
            errors.addFirst("${LocalTime.now().withNano(0)} $what: $causes\n$origin")
            while (errors.size > MAX_ERRORS) errors.removeLast()
        }
    }

    /**
     * What a report of a translation problem needs: how pages are translated, without the keys, and the latest
     * errors.
     */
    fun report(settings: TranslationSettings): String = buildString {
        appendLine("Translation")
        appendLine("  Engine: ${settings.engine}, fallback ${settings.fallback}")
        appendLine("  From ${settings.from} to ${settings.to}")
        appendLine("  Gemini: ${settings.geminiModel.ifBlank { "-" }}, key ${settings.geminiApiKey.isNotBlank()}")
        appendLine(
            "  OpenRouter: ${settings.openRouterModel.ifBlank { "-" }}, key ${settings.openRouterApiKey.isNotBlank()}",
        )
        appendLine("  Groq: ${settings.groqModel.ifBlank { "-" }}, key ${settings.groqApiKey.isNotBlank()}")
        appendLine("  DeepL key: ${settings.deeplApiKey.isNotBlank()}")
        appendLine(
            "  Bubbles ${settings.detectBubbles}, manga-ocr ${settings.mangaOcr}, PaddleOCR ${settings.paddleOcr}, " +
                "sound effects ${settings.soundEffects}, font ${settings.letteringFont}",
        )
        appendLine()
        appendLine("Recent translation errors")
        recentErrors.ifEmpty { listOf("None") }.forEach { appendLine(it.prependIndent("  ")) }
    }

    private val mutableTranslating = MutableStateFlow(0)

    /** How many pages are being translated right now, rather than read back from earlier translations. */
    val translating: StateFlow<Int> = mutableTranslating.asStateFlow()

    /** Bumped when translated pages change without the settings changing, so the viewers show them again. */
    val revision = MutableStateFlow(0)

    private val onLocalModelReady: () -> Unit = { revision.update { it + 1 } }

    init {
        LocalLanguageModel.acquire(onLocalModelReady)
    }

    private val closed = AtomicBoolean(false)

    /**
     * Bounds the pages translated at once, each holding its decoded image, as the viewers ask for every page
     * again when the settings change while the earlier ones are still being translated.
     */
    private val working = Semaphore(MAX_PAGES_AT_ONCE, true)

    private val retries = Executors.newSingleThreadScheduledExecutor()
    private val retryScheduled = AtomicBoolean(false)

    /** The saved translation of each page of a chapter that was last shown, for it to be corrected. */
    private val shown = ConcurrentHashMap<Pair<Long, Int>, String>()

    /** [seamDepth] of the images seen lately, by their hash. */
    private val seams = LinkedHashMap<String, Int>()

    /**
     * [image] translated when [settings] enable it, or [image] itself when it can't be: an animated image, or a
     * failure such as the language model not downloading while offline, so the page still shows. A page of
     * [chapter] gets the chapter's earlier pages as context where the engine uses it, and its series' glossary.
     * Giving the [pageIndex] lets its translation be corrected. A page no longer [wanted] once its turn comes, such
     * as one of a viewer that was closed or remade, is given back untranslated.
     */
    fun translatePage(
        image: BufferedSource,
        settings: TranslationSettings,
        chapter: Chapter?,
        pageIndex: Int? = null,
        wanted: () -> Boolean = { true },
    ): BufferedSource = render(image, settings, chapter, pageIndex, wanted).first

    /**
     * Translates [image] of [chapter] ahead of reading, and returns whether it's now saved, so it shows translated
     * later without asking an engine, even offline.
     */
    fun translateAhead(
        image: BufferedSource,
        settings: TranslationSettings,
        chapter: Chapter,
        pageIndex: Int,
    ): Boolean {
        return render(image, settings, chapter, pageIndex).second
    }

    /**
     * [image], the image at [pageIndex] of a webtoon's chapter, with the top of [next], the image below it, that
     * holds text cut by the edge between them, and without its own top that the image above takes the same way, so
     * a bubble cut between two images is translated and shown whole in one. [image] itself when no text crosses its
     * edges, or [settings] don't find bubbles. Blocking.
     */
    fun joinSeams(
        image: BufferedSource,
        next: BufferedSource?,
        pageIndex: Int,
        settings: TranslationSettings,
    ): BufferedSource {
        if (!settings.enabled || !settings.detectBubbles || closed.get()) return image
        return try {
            val head = if (pageIndex > 0) seamOf(image) else 0
            val tail = next?.let(::seamOf) ?: 0
            if (head == 0 && tail == 0) return image
            joined(image, head, next.takeIf { tail > 0 }, tail)
        } catch (e: Exception) {
            logcat(LogPriority.WARN, e) { "Could not join a page to the next" }
            record("Joining pages", e)
            image
        }
    }

    /** [seamDepth] of the top of [image], remembered as both images beside an edge ask for it. */
    private fun seamOf(image: BufferedSource): Int {
        if (ImageUtil.isAnimatedAndSupported(image)) return 0
        val hash = image.peek().readByteString().sha256().hex()
        synchronized(seams) { seams[hash] }?.let { return it }
        val decoder = regionDecoder(image)
        val depth = try {
            val width = decoder.width
            val span = minOf(decoder.height, width * SEAM_SPAN_WIDTHS)
            val top = decoder.decodeRegion(Rect(0, 0, width, span), null)
            try {
                val spans = detector.detect(top).map { it.bounds.top..it.bounds.bottom }
                seamDepth(spans, width / SEAM_TOUCH_SHARE, width / SEAM_MARGIN_SHARE, span * SEAM_LIMIT / 10)
            } finally {
                top.recycle()
            }
        } finally {
            decoder.recycle()
        }
        synchronized(seams) {
            if (seams.size >= MAX_SEAMS) seams.remove(seams.keys.first())
            seams[hash] = depth
        }
        return depth
    }

    /** [image] without its top [head] rows, and with the top [tail] rows of [next] below, scaled to its width. */
    private fun joined(image: BufferedSource, head: Int, next: BufferedSource?, tail: Int): BufferedSource {
        val upper = BitmapFactory.decodeStream(image.peek().inputStream()) ?: return image
        try {
            val lower = next?.let { source ->
                val decoder = regionDecoder(source)
                try {
                    decoder.decodeRegion(Rect(0, 0, decoder.width, tail), null)
                } finally {
                    decoder.recycle()
                }
            }
            try {
                val lowerHeight = lower?.let { it.height * upper.width / it.width } ?: 0
                val kept = upper.height - head
                val bitmap = Bitmap.createBitmap(upper.width, kept + lowerHeight, Bitmap.Config.ARGB_8888)
                try {
                    val canvas = Canvas(bitmap)
                    canvas.drawColor(Color.WHITE)
                    canvas.drawBitmap(
                        upper,
                        Rect(0, head, upper.width, upper.height),
                        Rect(0, 0, upper.width, kept),
                        null,
                    )
                    if (lower != null) {
                        canvas.drawBitmap(
                            lower,
                            null,
                            Rect(0, kept, upper.width, kept + lowerHeight),
                            Paint(Paint.FILTER_BITMAP_FLAG),
                        )
                    }
                    return Buffer().also {
                        bitmap.compress(Bitmap.CompressFormat.JPEG, JPEG_QUALITY, it.outputStream())
                    }
                } finally {
                    bitmap.recycle()
                }
            } finally {
                lower?.recycle()
            }
        } finally {
            upper.recycle()
        }
    }

    private fun regionDecoder(image: BufferedSource): BitmapRegionDecoder {
        val stream = image.peek().inputStream()
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            BitmapRegionDecoder.newInstance(stream)
        } else {
            @Suppress("DEPRECATION")
            BitmapRegionDecoder.newInstance(stream, false)
        } ?: throw IOException("Could not read the image")
    }

    /** [translatePage]'s page, and whether it's saved or needs no translating. */
    private fun render(
        image: BufferedSource,
        settings: TranslationSettings,
        chapter: Chapter?,
        pageIndex: Int?,
        wanted: () -> Boolean = { true },
    ): Pair<BufferedSource, Boolean> {
        if (!settings.enabled || closed.get()) return image to false
        useNnapi = settings.nnapi
        useLama = settings.lama
        if (ImageUtil.isAnimatedAndSupported(image)) return image to true
        val hash = image.peek().readByteString().sha256().hex()
        val name = "${chapter?.mangaId ?: 0}-$hash-${settings.pageKey()}"
        if (chapter != null && pageIndex != null) shown[chapter.id to pageIndex] = name
        // The texts don't depend on how they're painted, so changing that paints pages again without an engine
        val saved = File(pages, "$name-${settings.paintingKey()}.jpg")
        val texts = File(pages, "$name.json")
        readSaved(saved, texts)?.let { return it to true }
        working.acquire()
        try {
            if (closed.get() || !wanted()) return image to false
            // The reader and the translation of downloads each have a translator, and would otherwise both ask an
            // engine for a downloaded page being read
            synchronized(pageLocks[Math.floorMod(name.hashCode(), pageLocks.size)]) {
                // Another viewer may have translated it meanwhile
                readSaved(saved, texts)?.let { return it to true }
                mutableTranslating.update { it + 1 }
                try {
                    return paintPage(image, settings, chapter, name, saved, texts)
                } finally {
                    mutableTranslating.update { it - 1 }
                }
            }
        } finally {
            working.release()
        }
    }

    /**
     * [settings] reading the language of [bitmap]'s text when they ask to tell it from the pages, told once for each
     * chapter, as a chapter's first pages may have too little text.
     */
    private fun withSource(bitmap: Bitmap, settings: TranslationSettings, chapter: Chapter?): TranslationSettings {
        if (!settings.detectSource) return settings
        val source = chapter?.let { detectedSources[it.id] }
            ?: try {
                mlKit.detectSource(bitmap)?.also { found -> chapter?.let { detectedSources[it.id] = found } }
            } catch (e: Exception) {
                logcat(LogPriority.WARN, e) { "Could not tell the page's language" }
                record("Language detection", e)
                null
            }
        return settings.copy(from = source ?: settings.from)
    }

    /** The page painted in [saved], or null when it isn't, such as after it was evicted to free space. */
    private fun readSaved(saved: File, texts: File): BufferedSource? {
        if (!saved.exists()) return null
        return try {
            saved.setLastModified(System.currentTimeMillis())
            texts.setLastModified(System.currentTimeMillis())
            Buffer().apply { saved.source().use { writeAll(it) } }
        } catch (e: IOException) {
            logcat(LogPriority.WARN, e) { "Could not read a saved page" }
            null
        }
    }

    private fun paintPage(
        image: BufferedSource,
        settings: TranslationSettings,
        chapter: Chapter?,
        name: String,
        saved: File,
        texts: File,
    ): Pair<BufferedSource, Boolean> {
        return try {
            val options = BitmapFactory.Options().apply { inMutable = true }
            val bitmap = BitmapFactory.decodeStream(image.peek().inputStream(), null, options) ?: return image to false
            try {
                // A page translated before, or corrected since, is painted again without asking an engine
                val savedTexts = readTexts(texts)
                val pageSettings = if (savedTexts == null) withSource(bitmap, settings, chapter) else settings
                // Such as an English page of a multilingual source read in English
                if (pageSettings.from.language == pageSettings.to.substringBefore('-')) return image to true
                val (translations, complete) = savedTexts?.let { it to true }
                    ?: translate(bitmap, pageSettings, chapter)
                if (translations.isEmpty()) {
                    // Remembered, so a page without text isn't sent to an engine again, which offline can't answer
                    if (complete && savedTexts == null) writeTexts(texts, translations)
                    mutableProblems.tryEmit(TranslationProblem.NoText)
                    return image to complete
                }
                val style = BubblePainter.LetteringStyle(
                    fonts.getValue(settings.letteringFont),
                    settings.uppercase,
                    settings.soundEffectsBeside,
                )
                val sizes = chapter?.let { chapterSizes.getOrPut(it.id) { mutableListOf() } }
                val chapterSize = sizes?.let { synchronized(it) { it.sorted().getOrNull(it.size / 2) } }
                val pageSize = painter.paint(bitmap, translations, settings.to, style, chapterSize)
                if (sizes != null && pageSize != null) synchronized(sizes) { sizes += pageSize }
                // JPEG has no transparency, which it would otherwise turn black
                if (bitmap.hasAlpha()) Canvas(bitmap).drawColor(Color.WHITE, PorterDuff.Mode.DST_OVER)
                val translated = Buffer().also {
                    bitmap.compress(Bitmap.CompressFormat.JPEG, JPEG_QUALITY, it.outputStream())
                }
                if (complete) save(translated, saved, translations, texts)
                translated to complete
            } finally {
                bitmap.recycle()
            }
        } catch (e: Throwable) {
            // Also an Error such as a native library of ML Kit not loading, as the page must still show
            if (e is CancellationException) throw e
            logcat(LogPriority.ERROR, e) { "Failed to translate page" }
            record("Page", e)
            mutableProblems.tryEmit(TranslationProblem.Failed(e.message ?: e.javaClass.simpleName))
            image to false
        }
    }

    /**
     * The translations of the page at [pageIndex] of [chapterId] as last shown, or null when it wasn't translated.
     */
    fun translationsOf(chapterId: Long, pageIndex: Int): List<TranslatedText>? {
        val name = shown[chapterId to pageIndex] ?: return null
        return readTexts(File(pages, "$name.json"))
    }

    /**
     * Writes to [out], as a zip, what it takes to see why the page at [pageIndex] of [chapterId] came out wrong: the
     * [original] page, the page as translated, the texts found on it with their boxes, and how [settings] translate,
     * without the keys. Returns false, writing nothing, when the page wasn't translated. Blocking.
     */
    fun writePageReport(
        chapterId: Long,
        pageIndex: Int,
        settings: TranslationSettings,
        original: ByteArray,
        out: OutputStream,
    ): Boolean {
        val name = shown[chapterId to pageIndex] ?: return false
        val texts = File(pages, "$name.json").takeIf { it.exists() } ?: return false
        val painted = File(pages, "$name-${settings.paintingKey()}.jpg").takeIf { it.exists() }
            ?: paintedPages(name).maxByOrNull { it.lastModified() }
        val extension = ImageUtil.findImageType(original.inputStream())?.extension ?: "bin"
        ZipOutputStream(out).use { zip ->
            fun entry(entryName: String, bytes: ByteArray) {
                zip.putNextEntry(ZipEntry(entryName))
                zip.write(bytes)
                zip.closeEntry()
            }
            entry("original.$extension", original)
            painted?.let { entry("translated.jpg", it.readBytes()) }
            entry("texts.json", texts.readBytes())
            val about = buildString {
                appendLine("Honyaku ${BuildConfig.VERSION_CODE}, painting $PAINTING")
                appendLine("${Build.MANUFACTURER} ${Build.MODEL}, Android ${Build.VERSION.RELEASE}")
                appendLine("Page $name")
                appendLine()
                append(report(settings))
            }
            entry("report.txt", about.toByteArray())
        }
        return true
    }

    /**
     * The translated bubble of the page at [pageIndex] of [chapterId] that holds the image point [x], [y], cut
     * from the saved page with a margin, to be shown enlarged; or null when there's none there. Blocking.
     */
    fun bubbleAt(chapterId: Long, pageIndex: Int, x: Float, y: Float): Bitmap? {
        val name = shown[chapterId to pageIndex] ?: return null
        val image = File(pages, "$name.jpg").takeIf(File::exists) ?: return null
        val translation = readTexts(File(pages, "$name.json")).orEmpty()
            .filter { (it.bubble ?: it.bounds).contains(x.toInt(), y.toInt()) }
            // The smallest, for a caption drawn inside a bigger box
            .minByOrNull { (it.bubble ?: it.bounds).let { area -> area.width() * area.height() } }
            ?: return null
        val area = Rect(translation.bubble ?: translation.bounds)
        val decoder = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            BitmapRegionDecoder.newInstance(image.path)
        } else {
            @Suppress("DEPRECATION")
            BitmapRegionDecoder.newInstance(image.path, false)
        }
        return try {
            area.inset(-area.width() / ZOOM_MARGIN, -area.height() / ZOOM_MARGIN)
            if (!area.intersect(0, 0, decoder.width, decoder.height)) return null
            decoder.decodeRegion(area, null)
        } finally {
            decoder.recycle()
        }
    }

    /**
     * Shows the page at [pageIndex] of [chapterId] with [translations] the user corrected.
     */
    fun correct(chapterId: Long, pageIndex: Int, translations: List<TranslatedText>) {
        val name = shown[chapterId to pageIndex] ?: return
        writeTexts(File(pages, "$name.json"), translations)
        // So the series' other pages get the corrected lines too; the name is mangaId-hash-from-to-...
        val parts = name.split('-')
        val mangaId = parts[0].toLongOrNull()?.takeIf { it != 0L }
        val to = parts.getOrNull(3)
        if (mangaId != null && to != null) {
            memory.remember(mangaId, to, translations.map { it.original to it.text }, replace = true)
        }
        paintedPages(name).forEach(File::delete)
        revision.update { it + 1 }
    }

    /**
     * Has the page at [pageIndex] of [chapterId] translated again when shown, such as after a poor translation.
     */
    fun retranslate(chapterId: Long, pageIndex: Int) {
        val name = shown[chapterId to pageIndex] ?: return
        File(pages, "$name.json").delete()
        paintedPages(name).forEach(File::delete)
        revision.update { it + 1 }
    }

    /**
     * Has Gemini reread the lines of the first [pageCount] pages of [chapter], translated ahead, and corrects the
     * pages whose lines it changes so names and voices match across the chapter. Returns whether any page changed,
     * to be painted again. Blocking.
     */
    fun review(chapter: Chapter, pageCount: Int, settings: TranslationSettings): Boolean {
        val pageNames = (0..<pageCount).map { shown[chapter.id to it] ?: return false }
        val pageTexts = pageNames.map { readTexts(File(pages, "$it.json")) ?: return false }
        // Sound effects are words drawn into the art, not lines anyone speaks
        val lines = pageTexts.flatMapIndexed { page, texts ->
            texts.indices.filterNot { texts[it].soundEffect }.map { page to it }
        }
        if (lines.size < MIN_REVIEW_LINES) return false
        val revisions = try {
            gemini.review(
                lines.map { (page, index) -> pageTexts[page][index].let { it.original to it.text } },
                settings.copy(from = detectedSources[chapter.id] ?: settings.from),
                glossaries.of(chapter.mangaId),
            )
        } catch (e: Exception) {
            // The pages are already translated, so a review that fails leaves them as they are
            logcat(LogPriority.WARN, e) { "Could not review a chapter's translation" }
            return false
        }
        val changed = revisions.entries.groupBy({ lines[it.key].first }, { lines[it.key].second to it.value })
        changed.forEach { (page, fixes) ->
            val texts = pageTexts[page].toMutableList()
            fixes.forEach { (index, text) -> texts[index] = texts[index].copy(text = text) }
            writeTexts(File(pages, "${pageNames[page]}.json"), texts)
            paintedPages(pageNames[page]).forEach(File::delete)
            if (settings.memory) {
                memory.remember(
                    chapter.mangaId,
                    settings.to,
                    fixes.map { (index, text) ->
                        texts[index].original to text
                    },
                    replace = true,
                )
            }
        }
        if (changed.isNotEmpty()) revision.update { it + 1 }
        return changed.isNotEmpty()
    }

    /**
     * Drops the translated pages of [mangaId], so they're translated again with its changed glossary.
     */
    fun forget(mangaId: Long) {
        pages.listFiles().orEmpty().filter { it.name.startsWith("$mangaId-") }.forEach(File::delete)
        memory.forget(mangaId)
        revision.update { it + 1 }
    }

    /** Frees the models, after the page each is translating, so call it off the main thread. */
    override fun close() {
        if (!closed.compareAndSet(false, true)) return
        retries.shutdownNow()
        mlKit.close()
        detector.close()
        inpainter.close()
        lama.close()
        segmenter.close()
        mangaOcr.close()
        paddleOcr.close()
        opusMt.close()
        LocalLanguageModel.release(onLocalModelReady)
    }

    /**
     * The translations of [bitmap], and whether they were made as [settings] ask, rather than on the device after
     * Gemini failed, so a page is only kept when asking again wouldn't do better.
     */
    private fun translate(
        bitmap: Bitmap,
        settings: TranslationSettings,
        chapter: Chapter?,
    ): Pair<List<TranslatedText>, Boolean> {
        val glossary = chapter?.let { glossaries.of(it.mangaId) } ?: Glossary.EMPTY
        val regions by lazy { regions(bitmap, settings) }
        val texts by lazy { read(bitmap, settings, regions) }
        if (settings.engine == TranslationEngine.ML_KIT) {
            return onDevice(texts, settings, chapter, glossary) to true
        }
        return try {
            try {
                translateOnline(bitmap, settings, chapter, glossary, regions) { texts } to true
            } catch (e: Exception) {
                // A server error or a garbled answer usually goes away when asked again, while waiting out a timeout
                // once more would hold the page for minutes
                if (e is RateLimitedException || e is InterruptedIOException || !isTransient(e)) throw e
                logcat(LogPriority.WARN, e) { "${settings.engine} failed, asking again" }
                record("${settings.engine.name} (retried)", e)
                translateOnline(bitmap, settings, chapter, glossary, regions) { texts } to true
            }
        } catch (e: Exception) {
            logcat(LogPriority.WARN, e) { "${settings.engine} failed" }
            record(settings.engine.name, e)
            fallbackEngines(settings).firstNotNullOfOrNull { engine ->
                try {
                    translateOnline(bitmap, settings.copy(engine = engine), chapter, glossary, regions) { texts }
                        .also {
                            val reason = e.message ?: e.javaClass.simpleName
                            mutableProblems.tryEmit(
                                TranslationProblem.FellBack(settings.engine, engine, e is RateLimitedException, reason),
                            )
                        }
                } catch (f: Exception) {
                    logcat(LogPriority.WARN, f) { "$engine failed too" }
                    record("${engine.name} (fallback)", f)
                    null
                }
            }?.let { return it to true }
            // Out of free quota, offline or before a model's download, the page is still worth translating with ML Kit
            val problem = if (e is RateLimitedException) {
                TranslationProblem.RateLimited(settings.engine, (e.retryAfterMillis + 999) / 1000)
            } else {
                TranslationProblem.OnlineFailed(settings.engine, e.message ?: e.javaClass.simpleName)
            }
            mutableProblems.tryEmit(problem)
            if (e is RateLimitedException || isTransient(e)) {
                retryLater(if (e is RateLimitedException) e.retryAfterMillis else RETRY_AFTER_FAILURE_MILLIS)
            }
            onDevice(texts, settings, chapter, glossary) to false
        }
    }

    /**
     * The other online engines [settings] have a key for, and Google Translate, which needs none, in the order
     * they're asked when [settings]' engine fails.
     */
    private fun fallbackEngines(settings: TranslationSettings): List<TranslationEngine> {
        if (!settings.fallback) return emptyList()
        return listOfNotNull(
            TranslationEngine.GEMINI.takeIf { settings.geminiApiKey.isNotBlank() },
            TranslationEngine.GROQ.takeIf { settings.groqApiKey.isNotBlank() && settings.groqModel.isNotBlank() },
            TranslationEngine.OPENROUTER.takeIf {
                settings.openRouterApiKey.isNotBlank() && settings.openRouterModel.isNotBlank()
            },
            TranslationEngine.DEEPL.takeIf { settings.deeplApiKey.isNotBlank() },
            TranslationEngine.GOOGLE,
        ) - settings.engine
    }

    /**
     * Whether [e] is a timeout, a server error, a stop midway or an answer that isn't the JSON asked for, rather
     * than something asking again won't fix, such as a wrong key.
     */
    private fun isTransient(e: Exception): Boolean {
        return e is InterruptedIOException ||
            e is IllegalArgumentException ||
            e.message.orEmpty().let { it.startsWith("Stopped") || SERVER_ERROR.containsMatchIn(it) }
    }

    /**
     * Has the viewers load their pages again after [millis], so a page shown untranslated, or translated on the
     * device, because the online engine failed for a while is asked for again instead of staying that way.
     */
    private fun retryLater(millis: Long) {
        if (!retryScheduled.compareAndSet(false, true)) return
        try {
            retries.schedule(
                {
                    retryScheduled.set(false)
                    revision.update { it + 1 }
                },
                millis.coerceAtLeast(RETRY_AFTER_FAILURE_MILLIS),
                TimeUnit.MILLISECONDS,
            )
        } catch (_: RejectedExecutionException) {
            retryScheduled.set(false)
        }
    }

    private fun translateOnline(
        bitmap: Bitmap,
        settings: TranslationSettings,
        chapter: Chapter?,
        glossary: Glossary,
        regions: List<TextRegion>,
        readTexts: () -> List<TranslatedText>,
    ): List<TranslatedText> {
        return when (settings.engine) {
            TranslationEngine.ML_KIT -> error("ML Kit is not online")
            TranslationEngine.GEMINI -> {
                val (found, names) = gemini.translate(bitmap, settings, chapter?.id, glossary)
                usage.warning(settings.geminiModel)?.let { today ->
                    mutableProblems.tryEmit(TranslationProblem.QuotaNearlyUsed(today.count, today.limit ?: 0))
                }
                chapter?.let { glossaries.learn(it.mangaId, names) }
                chapter?.let { remember(it, settings, found) }
                val translations = placeOnPage(found, bitmap, settings, regions)
                if (!isIncomplete(translations, regions)) return translations
                // Asked once more, keeping whichever answer covers more of the page
                record("Gemini (page half translated, asked again)", IllegalStateException("${found.size} texts"))
                val (again, moreNames) = gemini.translate(bitmap, settings, chapter?.id, glossary)
                chapter?.let { glossaries.learn(it.mangaId, moreNames) }
                chapter?.let { remember(it, settings, again) }
                val second = placeOnPage(again, bitmap, settings, regions)
                if (covered(second, regions) > covered(translations, regions)) second else translations
            }
            TranslationEngine.OPENROUTER -> {
                remembered(readTexts(), settings, chapter) { originals ->
                    val (translations, names) = openRouter.translate(
                        originals,
                        settings.openRouterApiKey,
                        settings.openRouterModel,
                        settings,
                        chapter?.id,
                        glossary,
                    )
                    chapter?.let { glossaries.learn(it.mangaId, names) }
                    translations
                }
            }
            TranslationEngine.GROQ -> {
                remembered(readTexts(), settings, chapter) { originals ->
                    val (translations, names) = groq.translate(
                        originals,
                        settings.groqApiKey,
                        settings.groqModel,
                        settings,
                        chapter?.id,
                        glossary,
                    )
                    chapter?.let { glossaries.learn(it.mangaId, names) }
                    translations
                }
            }
            TranslationEngine.DEEPL -> {
                remembered(readTexts(), settings, chapter) { originals ->
                    deepL.translate(originals.map(glossary::applyTo), settings)
                }
            }
            TranslationEngine.GOOGLE -> {
                remembered(readTexts(), settings, chapter) { originals ->
                    google.translate(originals.map(glossary::applyTo), settings)
                }
            }
            TranslationEngine.OFFLINE_PLUS -> {
                remembered(readTexts(), settings, chapter) { originals ->
                    val english = opusMt.toEnglish(originals.map(glossary::applyTo), settings.from)
                    mlKit.translate(english, TranslateLanguage.ENGLISH, settings.to)
                }
            }
            TranslationEngine.LOCAL_LLM -> {
                remembered(readTexts(), settings, chapter) { originals ->
                    val translations = LocalLanguageModel.translate(context, client, originals, settings, glossary)
                    // A bubble the model left out is translated by ML Kit rather than left in the original
                    val missing = translations.indices.filter { translations[it] == null }
                    val filled = if (missing.isEmpty()) {
                        emptyMap()
                    } else {
                        val fallback = missing.map { glossary.applyTo(originals[it]) }
                        missing.zip(mlKit.translate(fallback, settings.from.language, settings.to)).toMap()
                    }
                    translations.mapIndexed { index, text -> text ?: filled.getValue(index) }
                }
            }
        }
    }

    /**
     * Whether Gemini left out much of the text the detector found on the page, or gave lines back untranslated,
     * which a second answer usually doesn't.
     */
    private fun isIncomplete(translations: List<TranslatedText>, regions: List<TextRegion>): Boolean {
        val untranslated = translations.count { it.original.isNotEmpty() && it.text == it.original }
        if (translations.isNotEmpty() && untranslated * 2 >= translations.size) return true
        val texts = regions.count { !it.isBubble }
        return texts >= MIN_TEXTS_TO_CHECK && covered(translations, regions) * 2 < texts
    }

    /** How many of the texts the detector found on the page [translations] cover. */
    private fun covered(translations: List<TranslatedText>, regions: List<TextRegion>): Int {
        return regions.filter { !it.isBubble }.count { region ->
            translations.any { translation ->
                val area = translation.bubble ?: translation.bounds
                overlap(region.bounds, area) >= MIN_TEXT_COVER
            }
        }
    }

    /**
     * [texts] translated, the lines [chapter]'s series translated before as they were then and the others with
     * [translate], which are kept for the next time.
     */
    private fun remembered(
        texts: List<TranslatedText>,
        settings: TranslationSettings,
        chapter: Chapter?,
        translate: (List<String>) -> List<String>,
    ): List<TranslatedText> {
        if (texts.isEmpty()) return emptyList()
        val recalled = recall(texts, settings, chapter)
        val missing = texts.indices.filter { recalled[it] == null }
        val fresh = if (missing.isEmpty()) emptyList() else translate(missing.map { texts[it].text })
        val translations = recalled.toMutableList()
        missing.forEachIndexed { i, index -> translations[index] = fresh.getOrNull(i).orEmpty() }
        if (chapter != null && settings.memory) {
            val learned = missing.mapIndexed { i, index -> texts[index].text to fresh.getOrNull(i).orEmpty() }
            memory.remember(chapter.mangaId, settings.to, learned)
        }
        return withTranslations(texts, translations.map { it.orEmpty() })
    }

    /**
     * [texts] translated on the device, with the lines [chapter]'s series translated before, online or by the
     * user, as they were then. ML Kit's own aren't kept, so they don't stand in for a better engine's later.
     */
    private fun onDevice(
        texts: List<TranslatedText>,
        settings: TranslationSettings,
        chapter: Chapter?,
        glossary: Glossary,
    ): List<TranslatedText> {
        val recalled = recall(texts, settings, chapter)
        val known = texts.zip(recalled).mapNotNull { (text, translation) -> translation?.let { text.copy(text = it) } }
        val unknown = texts.filterIndexed { index, _ -> recalled[index] == null }
        return known + mlKit.translate(unknown, settings, glossary)
    }

    /** How [chapter]'s series translated each of [texts] before, when [settings] use the memory and it did. */
    private fun recall(texts: List<TranslatedText>, settings: TranslationSettings, chapter: Chapter?): List<String?> {
        if (chapter == null || !settings.memory) return texts.map { null }
        return texts.map { memory.recall(chapter.mangaId, settings.to, it.text) }
    }

    /** Keeps the lines Gemini translated for [chapter]'s series, leaving out sound effects drawn into the art. */
    private fun remember(chapter: Chapter, settings: TranslationSettings, translations: List<TranslatedText>) {
        if (!settings.memory) return
        val lines = translations.filter { !it.soundEffect }.map { it.original to it.text }
        memory.remember(chapter.mangaId, settings.to, lines)
    }

    private fun withTranslations(texts: List<TranslatedText>, translations: List<String>): List<TranslatedText> {
        return texts.zip(translations).mapNotNull { (text, translation) ->
            translation.trim().takeIf { it.isNotEmpty() }?.let { text.copy(text = it) }
        }
    }

    /**
     * Keeps [page] as [file] and its [translations] as [texts], then drops the pages read longest ago once they
     * take more than [MAX_SAVED_BYTES].
     */
    private fun save(page: BufferedSource, file: File, translations: List<TranslatedText>, texts: File) {
        pages.mkdirs()
        writeTexts(texts, translations)
        // Its own, as the reader and the translation of downloads can save the same page at once
        val partial = File.createTempFile(file.name, ".part", pages)
        partial.sink().buffer().use { it.writeAll(page.peek()) }
        partial.renameTo(file)

        // Only painted pages go, as a page's texts are small and paint it again without an engine, even offline
        val saved = pages.listFiles().orEmpty().filter { it.extension == "jpg" }.sortedByDescending(File::lastModified)
        var total = 0L
        saved.forEach {
            total += it.length()
            if (total > MAX_SAVED_BYTES) it.delete()
        }
    }

    private fun readTexts(file: File): List<TranslatedText>? {
        if (!file.exists()) return null
        return try {
            json.decodeFromString<List<SavedText>>(file.readText()).map(SavedText::toTranslatedText)
        } catch (e: Exception) {
            logcat(LogPriority.WARN, e) { "Could not read a saved translation" }
            null
        }
    }

    private fun writeTexts(file: File, translations: List<TranslatedText>) {
        pages.mkdirs()
        file.writeText(json.encodeToString(translations.map(SavedText::of)))
    }

    @Serializable
    private data class SavedText(
        val bounds: List<Int>,
        val text: String,
        val original: String = "",
        val lines: List<List<Int>> = emptyList(),
        val bubble: List<Int>? = null,
        val soundEffect: Boolean = false,
        val note: String = "",
        val tone: Tone = Tone.SPEECH,
        val angle: Float = 0f,
    ) {
        fun toTranslatedText(): TranslatedText {
            val bounds = rectOf(bounds)
            return TranslatedText(
                bounds = bounds,
                text = text,
                original = original,
                lines = lines.map(::rectOf).ifEmpty { listOf(bounds) },
                bubble = bubble?.let(::rectOf),
                soundEffect = soundEffect,
                note = note,
                tone = tone,
                angle = angle,
            )
        }

        companion object {
            fun of(translation: TranslatedText) = SavedText(
                bounds = valuesOf(translation.bounds),
                text = translation.text,
                original = translation.original,
                lines = translation.lines.map(::valuesOf),
                bubble = translation.bubble?.let(::valuesOf),
                soundEffect = translation.soundEffect,
                note = translation.note,
                tone = translation.tone,
                angle = translation.angle,
            )

            private fun valuesOf(rect: Rect) = listOf(rect.left, rect.top, rect.right, rect.bottom)

            private fun rectOf(values: List<Int>) = Rect(values[0], values[1], values[2], values[3])
        }
    }

    /** The pages painted from the texts saved as [name], in any way they were painted. */
    private fun paintedPages(name: String): List<File> {
        return pages.listFiles().orEmpty().filter { it.extension == "jpg" && it.name.startsWith("$name-") }
    }

    /** How a page is painted, so changing it paints pages again from their saved texts. */
    private fun TranslationSettings.paintingKey(): String {
        // Only added when on, so pages painted before are still found
        val soundEffectsKey = if (soundEffectsBeside) "-sfxlabel" else ""
        val lamaKey = if (lama) "-lama" else ""
        return "$PAINTING-${letteringFont.name}-$uppercase$soundEffectsKey$lamaKey"
    }

    /**
     * What a translated page depends on besides the image and the glossary, so changing any of it translates pages
     * again.
     */
    private fun TranslationSettings.pageKey(): String {
        // PaddleOCR only adds to the key when on, so pages translated before it are still found
        val ocrKey = if (paddleOcr) "$mangaOcr-paddle" else "$mangaOcr"
        val engineKey = when (engine) {
            TranslationEngine.ML_KIT -> "mlkit-$ocrKey"
            TranslationEngine.GEMINI -> "gemini-${geminiModel.trim()}-$keepHonorifics-$soundEffects"
            TranslationEngine.OPENROUTER -> "openrouter-${openRouterModel.trim()}-$ocrKey-$keepHonorifics"
            TranslationEngine.GROQ -> "groq-${groqModel.trim()}-$ocrKey-$keepHonorifics"
            TranslationEngine.DEEPL -> "deepl-$ocrKey"
            TranslationEngine.GOOGLE -> "google-$ocrKey"
            TranslationEngine.OFFLINE_PLUS -> "opusmt-$ocrKey"
            TranslationEngine.LOCAL_LLM -> "qwen-$ocrKey-$keepHonorifics"
        }
        val fromKey = if (detectSource) "auto" else from.name
        return "$fromKey-$to-$engineKey-$detectBubbles".replace(Regex("[^A-Za-z0-9._-]"), "_")
    }

    /**
     * The bubbles of [bitmap] when [settings] detect them, or none when the detector can't run, such as before its
     * first download while offline, leaving ML Kit's own grouping of the text.
     */
    private fun regions(bitmap: Bitmap, settings: TranslationSettings): List<TextRegion> {
        if (!settings.detectBubbles) return emptyList()
        return try {
            detector.detect(bitmap)
        } catch (e: Exception) {
            logcat(LogPriority.WARN, e) { "Bubble detection failed" }
            record("Bubble detection", e)
            emptyList()
        }
    }

    /**
     * The untranslated text of [bitmap], read by manga-ocr when [settings] ask for it and the detector found where
     * the text is, or else by ML Kit, which is also used when manga-ocr can't run, such as before its download.
     */
    private fun read(bitmap: Bitmap, settings: TranslationSettings, regions: List<TextRegion>): List<TranslatedText> {
        if (settings.mangaOcr && settings.from == TranslationSource.JAPANESE && regions.isNotEmpty()) {
            try {
                return mangaOcr.read(bitmap, regions)
            } catch (e: Exception) {
                logcat(LogPriority.WARN, e) { "manga-ocr failed, reading with ML Kit" }
                record("manga-ocr", e)
            }
        }
        val paddle = settings.paddleOcr && settings.from in PaddleOcr.SOURCES
        val reread = if (paddle) paddleReader(bitmap, settings) else null
        return mlKit.read(bitmap, settings.from, regions, reread)
    }

    /**
     * Reads a line of [bitmap] with PaddleOCR, or gives null for ML Kit's reading to be kept, as for every line
     * after PaddleOCR failed, such as before its download while offline.
     */
    private fun paddleReader(bitmap: Bitmap, settings: TranslationSettings): (Rect) -> String? {
        var failed = false
        return { bounds ->
            if (failed) {
                null
            } else {
                try {
                    paddleOcr.readLine(bitmap, bounds, settings.from)
                } catch (e: Exception) {
                    logcat(LogPriority.WARN, e) { "PaddleOCR failed, reading with ML Kit" }
                    record("PaddleOCR", e)
                    failed = true
                    null
                }
            }
        }
    }

    /**
     * Where Gemini's [found] texts go on [bitmap]: on the lines read there, each in the bubble of [regions] it is in.
     */
    internal fun placeOnPage(
        found: List<TranslatedText>,
        bitmap: Bitmap,
        settings: TranslationSettings,
        regions: List<TextRegion> = regions(bitmap, settings),
    ): List<TranslatedText> = inBubbles(onReadLines(found, readLines(bitmap, settings, regions)), regions)

    /**
     * The texts ML Kit reads on [bitmap], for their lines' boxes alone, or none when it can't read, such as before its
     * model is downloaded.
     */
    private fun readLines(
        bitmap: Bitmap,
        settings: TranslationSettings,
        regions: List<TextRegion>,
    ): List<TranslatedText> {
        return try {
            mlKit.read(bitmap, settings.from, regions)
        } catch (e: Exception) {
            logcat(LogPriority.WARN, e) { "ML Kit failed, keeping Gemini's boxes" }
            emptyList()
        }
    }

    /**
     * [translations] each in the bubble of [regions] that holds it, as Gemini's boxes are only around the text, and
     * those of one bubble joined in reading order, as each lettered on its own would overlap the others.
     */
    private fun inBubbles(translations: List<TranslatedText>, regions: List<TextRegion>): List<TranslatedText> {
        val bubbles = regions.filter { it.isBubble }
        val placed = translations.flatMap { acrossBubbles(it, bubbles.map(TextRegion::bounds)) }.map { translation ->
            if (translation.soundEffect) return@map translation
            // Text mostly out of a bubble, its middle too, is another bubble's beside it, often one not found
            val bubble = bubbles
                .filter {
                    it.bounds.contains(translation.bounds.centerX(), translation.bounds.centerY()) ||
                        overlap(translation.bounds, it.bounds) >= MIN_OUTSIDE_OVERLAP
                }
                .maxByOrNull { overlap(translation.bounds, it.bounds) }
                ?.takeIf { overlap(translation.bounds, it.bounds) >= MIN_BUBBLE_OVERLAP }
            translation.copy(bubble = bubble?.bounds)
        }
        val byBubble = placed.filter { it.bubble != null }.groupBy { it.bubble }
        return placed.mapNotNull { translation ->
            val shared = byBubble[translation.bubble ?: return@mapNotNull translation].orEmpty()
            if (shared.size < 2) return@mapNotNull translation
            if (translation !== shared.first()) return@mapNotNull null
            val ordered = shared.sortedBy { it.bounds.top }
            ordered.first().copy(
                bounds = Rect(ordered.first().bounds).apply { ordered.forEach { union(it.bounds) } },
                text = ordered.joinToString(" ") { it.text },
                original = ordered.joinToString("\n") { it.original },
                lines = ordered.flatMap { it.lines },
                note = ordered.map { it.note }.filter { it.isNotBlank() }.joinToString(" "),
                tone = ordered.firstOrNull { it.tone != Tone.SPEECH }?.tone ?: Tone.SPEECH,
            )
        }
    }

    private companion object {
        val json = Json { ignoreUnknownKeys = true }
        const val JPEG_QUALITY = 95

        /** Fewer lines than this hold nothing to make consistent. */
        const val MIN_REVIEW_LINES = 4
        const val MAX_SAVED_BYTES = 500L * 1024 * 1024

        /** Gemini's box of a line cut by a panel's border or set big in a bubble's corner reaches out of it. */
        const val MIN_BUBBLE_OVERLAP = 0.3f
        const val MIN_OUTSIDE_OVERLAP = 0.6f
        const val MAX_ERRORS = 20
        const val MAX_CAUSES = 4
        const val MAX_FRAMES = 8

        /** A bubble shown enlarged gets a tenth of its size around it, so it's seen where it sits. */
        const val ZOOM_MARGIN = 10
        const val MIN_TEXTS_TO_CHECK = 3
        const val MIN_TEXT_COVER = 0.3f
        const val ONLINE_READ_TIMEOUT_SECONDS = 120L
        const val ONLINE_CALL_TIMEOUT_SECONDS = 180L
        const val TEXT_CALL_TIMEOUT_SECONDS = 30L
        const val RETRY_AFTER_FAILURE_MILLIS = 30_000L
        val SERVER_ERROR = Regex("^HTTP 5\\d\\d")

        /** Changed with how translations are painted, so pages painted before are painted again. */
        const val PAINTING = "p31"
        const val MAX_PAGES_AT_ONCE = 4

        /** Text cut between two images of a webtoon is looked for this many widths down the lower one. */
        const val SEAM_SPAN_WIDTHS = 2
        const val SEAM_TOUCH_SHARE = 50
        const val SEAM_MARGIN_SHARE = 100

        /** Tenths of that span text may run down to and still be moved up. */
        const val SEAM_LIMIT = 9
        const val MAX_SEAMS = 32
    }
}

private const val PAGES = "pages"

private val pageLocks = Array(64) { Any() }
private const val MEMORY = "memory"

private fun translationDirectory(context: Context) = File(context.filesDir, "translation")

/** The size of the translated pages and remembered lines kept on the phone. Blocking. */
fun savedTranslationsBytes(context: Context): Long {
    val directory = translationDirectory(context)
    return listOf(PAGES, MEMORY).sumOf { name ->
        File(directory, name).walkTopDown().filter(File::isFile).sumOf(File::length)
    }
}

/** Deletes the translated pages and remembered lines, so every page is translated again. Blocking. */
fun deleteSavedTranslations(context: Context) {
    val directory = translationDirectory(context)
    File(directory, PAGES).listFiles().orEmpty().forEach(File::delete)
    TranslationMemory.of(File(directory, MEMORY)).forget(null)
}
