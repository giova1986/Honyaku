package eu.kanade.tachiyomi.ui.reader.translation

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Rect
import android.graphics.Typeface
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import eu.kanade.tachiyomi.ui.reader.setting.ReaderPreferences
import okhttp3.OkHttpClient
import okio.Buffer
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import tachiyomi.core.common.preference.AndroidPreferenceStore
import tachiyomi.domain.chapter.model.Chapter
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.Locale
import java.util.concurrent.TimeUnit
import kotlin.random.Random

/**
 * Scores how cleanly the text comes off generated pages, so a change that cleans better or worse shows as a number:
 * how much of the original lettering is left, how many pixels changed outside the bubbles and how much of their
 * outlines was lost. Each page is translated as in the reader, then its texts are painted again with nothing to
 * letter, leaving only what cleaning did. Runs only when asked with the instrumentation argument `synthetic=true`,
 * and writes the scores and the worst pages to the app's `files/synthetic`.
 */
@RunWith(AndroidJUnit4::class)
class SyntheticPageScore {

    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val client = OkHttpClient.Builder().readTimeout(2, TimeUnit.MINUTES).build()

    private class Score(
        val page: DrawnPage,
        val leftover: Float,
        val changedOutside: Int,
        val outlineLost: Float,
        val insideDamaged: Float,
        val letteredOutside: Int,
        val missed: Int,
        val cleaning: List<String>,
        val image: ByteArray,
    ) {
        val problems
            get() = listOfNotNull(
                "leftover".takeIf { leftover > MAX_LEFTOVER },
                "outside".takeIf { changedOutside > MAX_CHANGED_OUTSIDE },
                "outline".takeIf { outlineLost > MAX_OUTLINE_LOST },
                "inside".takeIf { insideDamaged > MAX_INSIDE_DAMAGED },
                "lettering".takeIf { letteredOutside > MAX_CHANGED_OUTSIDE },
                "missed".takeIf { missed > 0 },
            )

        /** How bad the page came out, for the worst to be saved. */
        val badness get() = leftover / MAX_LEFTOVER + changedOutside.toFloat() / MAX_CHANGED_OUTSIDE +
            outlineLost / MAX_OUTLINE_LOST + insideDamaged / MAX_INSIDE_DAMAGED +
            letteredOutside.toFloat() / MAX_CHANGED_OUTSIDE + missed * 2
    }

    @Test
    fun scorePages() {
        assumeTrue(InstrumentationRegistry.getArguments().getString("synthetic") == "true")
        val count = InstrumentationRegistry.getArguments().getString("pages")?.toInt() ?: PAGES
        // The high quality cleaning, LaMa, scored on its own
        val withLama = InstrumentationRegistry.getArguments().getString("lama") == "true"
        // Gemini's boxes, rough as they come, put on the page as the reader does
        rough = InstrumentationRegistry.getArguments().getString("rough") == "true"
        val name = when {
            rough -> "synthetic-rough"
            withLama -> "synthetic-lama"
            else -> "synthetic"
        }
        val out = File(context.filesDir, name).apply {
            deleteRecursively()
            mkdirs()
        }
        val preferences = ReaderPreferences(AndroidPreferenceStore(context))
        val translator = PageTranslator(context, client, SeriesGlossaries(preferences), GeminiUsage(preferences))
        val models = File(context.filesDir, "translation")
        val inpainter = Inpainter(client, models)
        val lama = LamaInpainter(client, models)
        val segmenter = TextSegmenter(client, models)
        // The same painter as the reader's, which cleaning alone is measured with
        val painter = BubblePainter(
            Typeface.DEFAULT_BOLD,
            Typeface.SERIF,
            inpaint = { bitmap, region, hole ->
                runCatching {
                    if (withLama) lama.inpaint(bitmap, region, hole) else inpainter.inpaint(bitmap, region, hole)
                }.onFailure { cleaning += "inpainting failed: $it" }.isSuccess
            },
            textMask = { bitmap, region -> runCatching { segmenter.textIn(bitmap, region) }.getOrNull() },
            explain = { cleaning += it },
        )
        val scores = try {
            (1..count).map { seed -> score(SyntheticPages.page(seed), seed, translator, painter) }
        } finally {
            translator.close()
            inpainter.close()
            lama.close()
            segmenter.close()
        }

        val worst = scores.filter { it.problems.isNotEmpty() }.sortedByDescending { it.badness }.take(WORST_SAVED)
        worst.forEach { File(out, "${it.page.name}.jpg").writeBytes(it.image) }
        File(
            out,
            "score.md",
        ).writeText(
            report(
                when {
                    rough -> "Synthetic pages with rough boxes"
                    withLama -> "Synthetic pages with LaMa"
                    else -> "Synthetic pages"
                },
                scores,
                worst,
            ),
        )
    }

    /** Whether the texts are given boxes as rough as Gemini's before they are put on the page. */
    private var rough = false

    /**
     * [texts] as Gemini gives them: one box per text, off to a side by up to a third of a line, that sometimes stops
     * short of the last line or reaches past the text, with no lines nor bubble of their own. Like Gemini, the texts
     * of two joined bubbles are sometimes given as one.
     */
    private fun roughened(
        texts: List<TranslatedText>,
        random: Random,
    ): List<TranslatedText> = joined(texts, random).map { text ->
        val lines = text.lines.sortedBy { it.top }
        val height = lines.map { it.height() }.sorted()[lines.size / 2]
        val kept = if (lines.size >= 2 && random.nextFloat() < SHORT_SHARE) lines.dropLast(1) else lines
        val box = Rect(kept.first()).apply { kept.forEach { union(it) } }
        if (random.nextFloat() < WIDE_SHARE) box.inset(-height / 3, -height / 3)
        val reach = height / 3
        box.offset(random.nextInt(-reach, reach + 1), random.nextInt(-reach, reach + 1))
        TranslatedText(bounds = box, text = text.text, original = text.original, tone = text.tone)
    }

    private fun joined(texts: List<TranslatedText>, random: Random): List<TranslatedText> {
        val result = mutableListOf<TranslatedText>()
        for (text in texts.sortedBy { it.bounds.top }) {
            val last = result.lastOrNull()
            val above = last?.bubble
            val below = text.bubble
            val touching = above != null && below != null && above != below && Rect.intersects(above, below)
            if (last != null && touching && random.nextFloat() < JOINED_SHARE) {
                result[result.lastIndex] = last.copy(
                    bounds = Rect(last.bounds).apply { union(text.bounds) },
                    text = "${last.text} ${text.text}",
                    original = "${last.original} ${text.original}",
                    lines = last.lines + text.lines,
                    bubble = null,
                )
            } else {
                result += text
            }
        }
        return result
    }

    /** How the painter took each text of the page being scored off it. */
    private val cleaning = mutableListOf<String>()

    private fun score(page: DrawnPage, seed: Int, translator: PageTranslator, painter: BubblePainter): Score {
        val original = page.jpeg()
        val chapter = Chapter.create().copy(id = CHAPTER_ID, mangaId = 1)
        val translated = translator.translatePage(Buffer().write(original), DRAWN_PAGE_SETTINGS, chapter, seed)
            .readByteArray()
        val read = translator.translationsOf(chapter.id, seed).orEmpty()
        val texts = if (rough) {
            val page = BitmapFactory.decodeByteArray(original, 0, original.size)
            translator.placeOnPage(roughened(read, Random(seed)), page, DRAWN_PAGE_SETTINGS)
        } else {
            read
        }
        val lettering = BubblePainter.LetteringStyle(
            Typeface.DEFAULT_BOLD,
            uppercase = false,
            soundEffectsBeside = false,
        )
        cleaning.clear()
        val letteredPage = if (rough) {
            BitmapFactory.decodeByteArray(original, 0, original.size).copy(Bitmap.Config.ARGB_8888, true)
                .also { painter.paint(it, texts, DRAWN_PAGE_SETTINGS.to, lettering, null) }
        } else {
            BitmapFactory.decodeByteArray(translated, 0, translated.size)
        }
        val cleaned = BitmapFactory.decodeByteArray(original, 0, original.size).copy(Bitmap.Config.ARGB_8888, true)
        val letteringLog = cleaning.toList()
        cleaning.clear()
        if (texts.isEmpty()) {
            val error = translator.recentErrors.firstOrNull()?.lines()?.take(ERROR_LINES)?.joinToString(" ")
            cleaning += "nothing read" + error?.let { ", last error: ${it.replace('|', '/')}" }.orEmpty()
        }
        painter.paint(
            cleaned,
            texts.map { it.copy(text = "") },
            DRAWN_PAGE_SETTINGS.to,
            lettering,
            null,
        )

        val before = pixelsOf(BitmapFactory.decodeByteArray(original, 0, original.size))
        val after = pixelsOf(cleaned)
        val lettered = pixelsOf(letteredPage)
        val letterColors = page.letterColors()
        val unlettered = page.unlettered()
        val nearLetters = page.letterMask(grow = page.textSize * NEAR_LETTERS)
        val loose = page.looseMask()
        val inside = page.bubbleMask(DrawnPage.OUTLINE_WIDTH + 2 * MARGIN, fill = true)
        val filled = page.bubbleMask(0f, fill = true)
        val outline = page.bubbleMask(DrawnPage.OUTLINE_WIDTH + 2, fill = false)
        val outlineBand = page.bubbleMask(DrawnPage.OUTLINE_WIDTH + 2 * MARGIN, fill = false)
        var letterInk = 0
        var letterLeft = 0
        var changedOutside = 0
        var letteredOutside = 0
        var outlineInk = 0
        var outlineKept = 0
        var interior = 0
        var interiorChanged = 0
        for (i in before.indices) {
            val letterColor = letterColors[i]
            // Only where the letters stand out from what is behind them, and still do
            if (letterColor != 0 && difference(before[i], letterColor) < CHANGED &&
                difference(unlettered[i], letterColor) > CHANGED
            ) {
                letterInk++
                if (difference(after[i], letterColor) < CHANGED && difference(after[i], unlettered[i]) > CHANGED) {
                    letterLeft++
                }
            }
            val allowed = inside[i] || loose[i]
            if (!allowed && difference(before[i], after[i]) > CHANGED) changedOutside++
            if (!allowed && difference(before[i], lettered[i]) > CHANGED) letteredOutside++
            if (outline[i] && letterColor == 0 && grey(before[i]) < INK) {
                outlineInk++
                if (grey(after[i]) < KEPT_INK) outlineKept++
            }
            // A bubble's own fill, screentone or art behind a see-through one, away from the letters
            if (filled[i] && !outlineBand[i] && !nearLetters[i]) {
                interior++
                if (difference(before[i], after[i]) > CHANGED) interiorChanged++
            }
        }
        val missed = page.blocks.count { block ->
            val y = block.y - page.textSize / 3
            texts.none { (it.bubble ?: it.bounds).contains(block.x.toInt(), y.toInt()) }
        }
        return Score(
            page = page,
            leftover = if (letterInk == 0) 0f else letterLeft.toFloat() / letterInk,
            changedOutside = changedOutside,
            outlineLost = if (outlineInk == 0) 0f else 1f - outlineKept.toFloat() / outlineInk,
            insideDamaged = if (interior == 0) 0f else interiorChanged.toFloat() / interior,
            letteredOutside = letteredOutside,
            missed = missed,
            cleaning = cleaning.toList() + letteringLog,
            image = sideBySide(
                BitmapFactory.decodeByteArray(original, 0, original.size),
                cleaned,
                letteredPage,
            ),
        )
    }

    private fun report(title: String, scores: List<Score>, worst: List<Score>): String = buildString {
        appendLine(
            "# Synthetic pages: ${scores.size} pages, ${scores.count {
                it.problems.isNotEmpty()
            }} with a problem",
        )
        appendLine()
        fun line(what: String, mean: String, over: Int, limit: String) =
            appendLine("- $what: mean $mean, $over pages over $limit")
        line(
            "Leftover lettering",
            percent(scores.map { it.leftover.toDouble() }.average()),
            scores.count { it.leftover > MAX_LEFTOVER },
            percent(MAX_LEFTOVER.toDouble()),
        )
        line(
            "Changed outside bubbles by cleaning",
            scores.map { it.changedOutside }.average().toInt().toString(),
            scores.count { it.changedOutside > MAX_CHANGED_OUTSIDE },
            "$MAX_CHANGED_OUTSIDE px",
        )
        line(
            "Outline lost",
            percent(scores.map { it.outlineLost.toDouble() }.average()),
            scores.count { it.outlineLost > MAX_OUTLINE_LOST },
            percent(MAX_OUTLINE_LOST.toDouble()),
        )
        line(
            "Bubble fill changed away from the letters",
            percent(scores.map { it.insideDamaged.toDouble() }.average()),
            scores.count { it.insideDamaged > MAX_INSIDE_DAMAGED },
            percent(MAX_INSIDE_DAMAGED.toDouble()),
        )
        line(
            "Changed outside bubbles by the lettered page",
            scores.map { it.letteredOutside }.average().toInt().toString(),
            scores.count { it.letteredOutside > MAX_CHANGED_OUTSIDE },
            "$MAX_CHANGED_OUTSIDE px",
        )
        appendLine("- Blocks not found: ${scores.sumOf { it.missed }} of ${scores.sumOf { it.page.blocks.size }}")
        appendLine()
        appendLine("| Kind | Pages | With a problem |")
        appendLine("| --- | --- | --- |")
        scores.flatMap { it.page.tags }.distinct().sorted().forEach { tag ->
            val tagged = scores.filter { tag in it.page.tags }
            appendLine("| $tag | ${tagged.size} | ${tagged.count { it.problems.isNotEmpty() }} |")
        }
        appendLine()
        appendLine("Worst pages, saved as original, cleaned and lettered: ${worst.joinToString { it.page.name }}")
        appendLine()
        appendLine(
            "| Page | Problems | Leftover | Outside | Outline lost | Fill changed | Lettered outside | Missed | Kinds | Cleaning |",
        )
        appendLine("| --- | --- | --- | --- | --- | --- | --- | --- | --- | --- |")
        scores.forEach {
            appendLine(
                "| ${it.page.name} | ${it.problems.joinToString(" ")} | ${percent(it.leftover.toDouble())} | " +
                    "${it.changedOutside} | ${percent(it.outlineLost.toDouble())} | " +
                    "${percent(it.insideDamaged.toDouble())} | ${it.letteredOutside} | ${it.missed} | " +
                    "${it.page.tags.sorted().joinToString(", ")} | ${it.cleaning.joinToString("; ")} |",
            )
        }
    }

    private fun percent(share: Double) = String.format(Locale.ROOT, "%.1f%%", share * 100)

    private fun sideBySide(vararg pages: Bitmap): ByteArray {
        val width = pages.first().width
        val joined = Bitmap.createBitmap(
            width * pages.size + GAP * (pages.size - 1),
            pages.first().height,
            Bitmap.Config.ARGB_8888,
        )
        val canvas = Canvas(joined)
        canvas.drawColor(Color.DKGRAY)
        pages.forEachIndexed { index, page -> canvas.drawBitmap(page, (index * (width + GAP)).toFloat(), 0f, null) }
        return ByteArrayOutputStream().also { joined.compress(Bitmap.CompressFormat.JPEG, 85, it) }.toByteArray()
    }

    private companion object {
        const val PAGES = 150
        const val CHAPTER_ID = 901L
        const val WORST_SAVED = 12
        const val GAP = 16
        const val ERROR_LINES = 4

        /** Room around a bubble's outline where antialiasing and JPEG blur may differ. */
        const val MARGIN = 6f
        const val CHANGED = 60
        const val INK = 100
        const val KEPT_INK = 150

        const val MAX_LEFTOVER = 0.05f
        const val MAX_CHANGED_OUTSIDE = 150
        const val MAX_OUTLINE_LOST = 0.03f
        const val MAX_INSIDE_DAMAGED = 0.02f

        /** How far from the letters, as a share of the text size, cleaning may change a bubble's fill. */
        const val NEAR_LETTERS = 0.3f

        const val SHORT_SHARE = 0.4f
        const val WIDE_SHARE = 0.3f
        const val JOINED_SHARE = 0.5f
    }
}
