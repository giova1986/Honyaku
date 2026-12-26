package eu.kanade.tachiyomi.ui.reader.translation

import android.graphics.Bitmap
import android.graphics.Rect
import com.google.android.gms.tasks.Tasks
import com.google.mlkit.nl.translate.Translation
import com.google.mlkit.nl.translate.Translator
import com.google.mlkit.nl.translate.TranslatorOptions
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.Text
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.TextRecognizer
import java.io.Closeable
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException
import kotlin.math.atan2
import kotlin.math.ceil
import kotlin.math.min

/**
 * Reads the text of a page and translates it a speech bubble at a time, all on the device. Nothing leaves it but the
 * one time download of each language's translation model. Blocking.
 */
class MlKitTextTranslator : Closeable {

    private val recognizers = ConcurrentHashMap<TranslationSource, TextRecognizer>()
    private val translators = ConcurrentHashMap<Pair<String, String>, Translator>()
    private val readyModels = ConcurrentHashMap.newKeySet<Pair<String, String>>()

    @Volatile
    private var retryModelsAt = 0L

    /**
     * The text of [bitmap], untranslated: lines within one of [regions] are read together, while other lines are
     * grouped as ML Kit sees blocks of text.
     */
    fun read(
        bitmap: Bitmap,
        source: TranslationSource,
        regions: List<TextRegion> = emptyList(),
        reread: ((Rect) -> String?)? = null,
    ): List<TranslatedText> {
        val found = recognize(bitmap, source)
        // Another model may read the text better, from the lines ML Kit found
        val lines = found.map { line ->
            reread?.invoke(line.bounds)?.let { line.copy(text = it) } ?: line
        } + secondLook(bitmap, source, regions, found, reread)
        if (lines.isEmpty()) return emptyList()
        // A bubble's text box would split its lines from the bubble they're grouped by
        val groups = regions.filter { it.kind != TextRegion.Kind.BUBBLE_TEXT }
        return group(lines, groups, source).map { it.copy(original = it.text) }
    }

    /**
     * The lines of the bubbles and free text of [regions] that none of the lines [found] on the whole page fall in,
     * read again from the region alone and enlarged, as on the whole page ML Kit misses small or handwritten text
     * that would stay untranslated. A one line text box [reread] can read stands in when ML Kit still finds nothing.
     */
    private fun secondLook(
        bitmap: Bitmap,
        source: TranslationSource,
        regions: List<TextRegion>,
        found: List<Line>,
        reread: ((Rect) -> String?)?,
    ): List<Line> {
        val empty = regions
            .filter { it.kind != TextRegion.Kind.BUBBLE_TEXT }
            .filter { region -> found.none { overlap(it.bounds, region.bounds) >= MIN_OVERLAP } }
            .take(MAX_SECOND_LOOKS)
        var blockId = found.maxOfOrNull { it.blockId } ?: 0
        return empty.flatMap { region ->
            blockId++
            val lines = recognizeAlone(bitmap, source, region.bounds).map { line ->
                reread?.invoke(line.bounds)?.let { line.copy(text = it, blockId = blockId) }
                    ?: line.copy(blockId = blockId)
            }
            if (lines.isNotEmpty() || reread == null) return@flatMap lines
            regions
                .filter { it.kind == TextRegion.Kind.BUBBLE_TEXT && overlap(it.bounds, region.bounds) >= MIN_OVERLAP }
                .filter { it.bounds.width() >= it.bounds.height() * ONE_LINE_RATIO }
                .mapNotNull { box ->
                    reread(box.bounds)
                        ?.takeIf { read -> read.any(Char::isLetter) }
                        ?.let { Line(Rect(box.bounds), it, blockId) }
                }
        }
    }

    /** The lines in [bounds] of [bitmap], read on their own, enlarged when small, in page coordinates. */
    private fun recognizeAlone(bitmap: Bitmap, source: TranslationSource, bounds: Rect): List<Line> {
        val crop = Rect(bounds).apply { intersect(0, 0, bitmap.width, bitmap.height) }
        if (crop.width() < MIN_CROP_SIDE || crop.height() < MIN_CROP_SIDE) return emptyList()
        val scale = (SECOND_LOOK_SIDE.toFloat() / min(crop.width(), crop.height())).coerceIn(1f, MAX_SECOND_LOOK_SCALE)
        val part = Bitmap.createBitmap(bitmap, crop.left, crop.top, crop.width(), crop.height())
        val image = if (scale > 1f) {
            Bitmap.createScaledBitmap(part, (crop.width() * scale).toInt(), (crop.height() * scale).toInt(), true)
        } else {
            part
        }
        return try {
            process(image, source).textBlocks.flatMap { it.lines }.mapNotNull { line ->
                val box = line.boundingBox ?: return@mapNotNull null
                if (line.text.none(Char::isLetter)) return@mapNotNull null
                val bounds = Rect(
                    crop.left + (box.left / scale).toInt(),
                    crop.top + (box.top / scale).toInt(),
                    crop.left + ceil(box.right / scale).toInt(),
                    crop.top + ceil(box.bottom / scale).toInt(),
                )
                Line(bounds, line.text, 0, angleOf(line))
            }
        } finally {
            if (image !== part) image.recycle()
            // A crop of the whole page is the page itself
            if (part !== bitmap) part.recycle()
        }
    }

    /**
     * The language of the text on [bitmap], told by its script, or null when there's too little text to tell. Kana
     * among the kanji tell Japanese from Chinese, which share them, and Hangul is read by the Korean model only.
     */
    fun detectSource(bitmap: Bitmap): TranslationSource? {
        val text = recognize(bitmap, TranslationSource.JAPANESE).joinToString("") { it.text }
        val kana = text.count { it in KANA }
        val han = text.count { Character.UnicodeScript.of(it.code) == Character.UnicodeScript.HAN }
        if (kana >= MIN_SCRIPT_LETTERS && kana * KANA_SHARE >= han) return TranslationSource.JAPANESE
        // The Japanese model reads Hangul as stray kanji
        val hangul = recognize(bitmap, TranslationSource.KOREAN).sumOf { line ->
            line.text.count { Character.UnicodeScript.of(it.code) == Character.UnicodeScript.HANGUL }
        }
        if (hangul >= MIN_SCRIPT_LETTERS && hangul >= han) return TranslationSource.KOREAN
        if (han >= MIN_SCRIPT_LETTERS) return TranslationSource.CHINESE
        val latin = text.count { it in 'A'..'Z' || it in 'a'..'z' }
        return TranslationSource.ENGLISH.takeIf { latin >= MIN_LATIN_LETTERS }
    }

    /**
     * [blocks] of text read from a page translated, with the terms of [glossary] put in before.
     */
    fun translate(
        blocks: List<TranslatedText>,
        settings: TranslationSettings,
        glossary: Glossary,
    ): List<TranslatedText> {
        if (blocks.isEmpty()) return emptyList()
        // Names put in already translated mostly pass through ML Kit as the glossary has them
        val translations = translate(blocks.map { glossary.applyTo(it.text) }, settings.from.language, settings.to)
        return blocks.zip(translations).mapNotNull { (block, translated) ->
            if (translated.isEmpty()) null else block.copy(text = translated)
        }
    }

    /**
     * [texts] translated from the ML Kit language [from] to [to], in their order.
     */
    fun translate(texts: List<String>, from: String, to: String): List<String> {
        if (from == to) return texts
        val translator = translators.getOrPut(from to to) {
            Translation.getClient(
                TranslatorOptions.Builder()
                    .setSourceLanguage(from)
                    .setTargetLanguage(to)
                    .build(),
            )
        }
        awaitModel(from to to, translator)
        return texts.map { Tasks.await(translator.translate(it)).trim() }
    }

    /**
     * Waits for the language model of [languages] to be on the device. ML Kit waits for a connection to download
     * it rather than failing, which offline would leave the page loading forever, so the wait is cut short and
     * isn't tried again for a while.
     */
    private fun awaitModel(languages: Pair<String, String>, translator: Translator) {
        if (languages in readyModels) return
        if (System.currentTimeMillis() < retryModelsAt) throw IOException(MODEL_MISSING)
        try {
            Tasks.await(translator.downloadModelIfNeeded(), MODEL_WAIT_SECONDS, TimeUnit.SECONDS)
        } catch (e: TimeoutException) {
            retryModelsAt = System.currentTimeMillis() + MODEL_RETRY_MILLIS
            throw IOException(MODEL_MISSING, e)
        }
        readyModels += languages
    }

    override fun close() {
        recognizers.values.forEach(TextRecognizer::close)
        translators.values.forEach(Translator::close)
    }

    private fun recognize(bitmap: Bitmap, source: TranslationSource): List<Line> {
        val lines = mutableListOf<Line>()
        var blockId = 0
        forEachTile(bitmap) { tile, image ->
            // Such as a page only a few pixels wide, which ML Kit refuses
            if (image.width < MIN_IMAGE_SIZE || image.height < MIN_IMAGE_SIZE) return@forEachTile
            val text = process(image, source)
            text.textBlocks.forEach { block ->
                val blockBounds = block.boundingBox?.let { Rect(it).apply { offset(0, tile.top) } }
                if (blockBounds != null && !tile.owns(blockBounds)) return@forEach
                blockId++
                block.lines.mapNotNullTo(lines) { line ->
                    val bounds = line.boundingBox ?: return@mapNotNullTo null
                    if (line.text.none(Char::isLetter)) return@mapNotNullTo null
                    Line(Rect(bounds).apply { offset(0, tile.top) }, line.text, blockId, angleOf(line))
                }
            }
        }
        return lines
    }

    /**
     * The text ML Kit reads in [tile]. A recognizer that failed is made again for the next try, as one that broke,
     * such as when its native part failed to start, would otherwise fail every page after.
     */
    private fun process(tile: Bitmap, source: TranslationSource): Text {
        // ML Kit only reads 8 bits per channel, and newer Android versions decode some pages with more
        val image = if (tile.config == Bitmap.Config.ARGB_8888) tile else tile.copy(Bitmap.Config.ARGB_8888, false)
        try {
            val recognizer = recognizers.getOrPut(source) { TextRecognition.getClient(source.recognizerOptions()) }
            return try {
                Tasks.await(recognizer.process(InputImage.fromBitmap(image, 0)))
            } catch (e: Exception) {
                recognizers.remove(source, recognizer)
                recognizer.close()
                throw e
            }
        } finally {
            if (image !== tile) image.recycle()
        }
    }

    private fun group(lines: List<Line>, regions: List<TextRegion>, source: TranslationSource): List<TranslatedText> {
        val byRegion = lines.groupBy { line -> regions.maxByOrNull { overlap(line.bounds, it.bounds) } }
        return byRegion.flatMap { (region, members) ->
            // A bubble's box often stops short of its outline, as where a bubble runs over a panel's border, and a
            // line it cuts left out would be translated twice, once more as loose text covered over the art,
            // unless its middle lies out of the box too, as a line of another bubble beside it does
            val inRegion = members.filter { line ->
                val share = if (region == null) 0f else overlap(line.bounds, region.bounds)
                val centred = region?.bounds?.contains(line.bounds.centerX(), line.bounds.centerY()) == true
                share >= MIN_OVERLAP || (region?.isBubble == true && centred && share >= MIN_BUBBLE_OVERLAP)
            }
            val outside = members - inRegion.toSet()
            val grouped = if (region != null && inRegion.isNotEmpty()) {
                val bounds = Rect(inRegion.first().bounds).apply { inRegion.forEach { union(it.bounds) } }
                val text = readingOrder(inRegion).joinToString(source.lineSeparator) { it.text }
                listOf(
                    TranslatedText(
                        bounds = bounds,
                        text = text,
                        lines = inRegion.map { it.bounds },
                        bubble = region.bounds.takeIf { region.isBubble },
                        angle = inRegion.map { it.angle }.sorted()[inRegion.size / 2],
                    ),
                )
            } else {
                emptyList()
            }
            // A lone Latin letter out of any bubble is mostly a ring of the art read as an O, which would be painted out
            val loose = outside.groupBy { it.blockId }.values.filter { block ->
                val letters = block.joinToString("") { it.text }.filter(Char::isLetter)
                letters.length >= MIN_LOOSE_LETTERS || letters.any { it.code > LATIN_END }
            }
            grouped + loose.map { block ->
                val bounds = Rect(block.first().bounds).apply { block.forEach { union(it.bounds) } }
                TranslatedText(
                    bounds = bounds,
                    text = block.joinToString(source.lineSeparator) { it.text },
                    lines = block.map { it.bounds },
                    angle = block.map { it.angle }.sorted()[block.size / 2],
                )
            }
        }
    }

    /**
     * [lines] in the order they're read: right to left for vertical columns, top to bottom otherwise.
     */
    private fun readingOrder(lines: List<Line>): List<Line> {
        val vertical = lines.count { it.bounds.height() > it.bounds.width() } * 2 > lines.size
        return if (vertical) lines.sortedByDescending { it.bounds.right } else lines.sortedBy { it.bounds.top }
    }

    /** How far [line] is turned clockwise, in degrees, from the top edge of its corners. */
    private fun angleOf(line: Text.Line): Float {
        val corners = line.cornerPoints ?: return 0f
        if (corners.size < 2) return 0f
        val dx = (corners[1].x - corners[0].x).toDouble()
        val dy = (corners[1].y - corners[0].y).toDouble()
        return Math.toDegrees(atan2(dy, dx)).toFloat()
    }

    private data class Line(val bounds: Rect, val text: String, val blockId: Int, val angle: Float = 0f)

    private companion object {
        const val MIN_OVERLAP = 0.5f
        const val MIN_BUBBLE_OVERLAP = 0.25f

        /** Past these, a page holds more empty bubbles than missed text, and reading each costs time. */
        const val MAX_SECOND_LOOKS = 12
        const val MIN_CROP_SIDE = 12
        const val MIN_LOOSE_LETTERS = 2

        /** The last of the Latin letters, past which a single one is a word, as a kanji is. */
        const val LATIN_END = 0x24F
        const val SECOND_LOOK_SIDE = 160
        const val MAX_SECOND_LOOK_SCALE = 3f
        const val ONE_LINE_RATIO = 1.5f

        /** The smallest side ML Kit reads an image with. */
        const val MIN_IMAGE_SIZE = 32
        const val MODEL_WAIT_SECONDS = 30L
        const val MODEL_RETRY_MILLIS = 60_000L
        const val MODEL_MISSING = "ML Kit language model not downloaded, it needs a connection once"

        /** Hiragana and katakana. */
        val KANA = '\u3040'..'\u30FF'
        const val MIN_SCRIPT_LETTERS = 8
        const val MIN_LATIN_LETTERS = 20

        /** Japanese has a kana for every few kanji, while the kana the model misreads in Chinese are rare. */
        const val KANA_SHARE = 4
    }
}
