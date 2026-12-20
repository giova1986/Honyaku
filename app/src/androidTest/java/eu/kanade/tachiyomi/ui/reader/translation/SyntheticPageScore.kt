package eu.kanade.tachiyomi.ui.reader.translation

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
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
        val missed: Int,
        val image: ByteArray,
    ) {
        val bad get() = leftover > MAX_LEFTOVER || changedOutside > MAX_CHANGED_OUTSIDE ||
            outlineLost > MAX_OUTLINE_LOST || missed > 0
    }

    @Test
    fun scorePages() {
        assumeTrue(InstrumentationRegistry.getArguments().getString("synthetic") == "true")
        val count = InstrumentationRegistry.getArguments().getString("pages")?.toInt() ?: PAGES
        val out = File(context.filesDir, "synthetic").apply {
            deleteRecursively()
            mkdirs()
        }
        val preferences = ReaderPreferences(AndroidPreferenceStore(context))
        val translator = PageTranslator(context, client, SeriesGlossaries(preferences), GeminiUsage(preferences))
        val models = File(context.filesDir, "translation")
        val inpainter = Inpainter(client, models)
        val segmenter = TextSegmenter(client, models)
        // The same painter as the reader's, which cleaning alone is measured with
        val painter = BubblePainter(
            Typeface.DEFAULT_BOLD,
            Typeface.SERIF,
            inpaint = { bitmap, region, hole -> runCatching { inpainter.inpaint(bitmap, region, hole) }.isSuccess },
            textMask = { bitmap, region -> runCatching { segmenter.textIn(bitmap, region) }.getOrNull() },
        )
        val scores = try {
            (1..count).map { seed -> score(SyntheticPages.page(seed), seed, translator, painter) }
        } finally {
            translator.close()
            inpainter.close()
            segmenter.close()
        }

        val worst = scores.sortedByDescending { it.leftover + it.outlineLost + it.changedOutside / 1000f + it.missed }
            .take(WORST_SAVED)
        worst.forEach { File(out, "${it.page.name}.jpg").writeBytes(it.image) }
        File(out, "score.md").writeText(report(scores, worst))
    }

    private fun score(page: DrawnPage, seed: Int, translator: PageTranslator, painter: BubblePainter): Score {
        val original = page.jpeg()
        val chapter = Chapter.create().copy(id = CHAPTER_ID, mangaId = 1)
        translator.translatePage(Buffer().write(original), DRAWN_PAGE_SETTINGS, chapter, seed)
        val texts = translator.translationsOf(chapter.id, seed).orEmpty()
        val cleaned = BitmapFactory.decodeByteArray(original, 0, original.size).copy(Bitmap.Config.ARGB_8888, true)
        painter.paint(
            cleaned,
            texts.map { it.copy(text = "") },
            DRAWN_PAGE_SETTINGS.to,
            BubblePainter.LetteringStyle(Typeface.DEFAULT_BOLD, uppercase = false, soundEffectsBeside = false),
            null,
        )

        val before = pixelsOf(BitmapFactory.decodeByteArray(original, 0, original.size))
        val after = pixelsOf(cleaned)
        val letters = page.letterMask()
        val inside = page.bubbleMask(DrawnPage.OUTLINE_WIDTH + 2 * MARGIN, fill = true)
        val outline = page.bubbleMask(DrawnPage.OUTLINE_WIDTH + 2, fill = false)
        var letterInk = 0
        var letterLeft = 0
        var changedOutside = 0
        var outlineInk = 0
        var outlineKept = 0
        for (i in before.indices) {
            if (letters[i] && grey(before[i]) < INK) {
                letterInk++
                if (grey(after[i]) < INK) letterLeft++
            }
            if (!inside[i] && difference(before[i], after[i]) > CHANGED) changedOutside++
            if (outline[i] && !letters[i] && grey(before[i]) < INK) {
                outlineInk++
                if (grey(after[i]) < KEPT_INK) outlineKept++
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
            missed = missed,
            image = sideBySide(BitmapFactory.decodeByteArray(original, 0, original.size), cleaned),
        )
    }

    private fun report(scores: List<Score>, worst: List<Score>): String = buildString {
        val bad = scores.count { it.bad }
        appendLine("# Synthetic pages: ${scores.size} pages, $bad with a problem")
        appendLine()
        val leftover = scores.count { it.leftover > MAX_LEFTOVER }
        appendLine(
            "- Leftover lettering: mean ${percent(
                scores.map {
                    it.leftover
                }.average(),
            )}, $leftover pages over 5%",
        )
        val changed = scores.count { it.changedOutside > MAX_CHANGED_OUTSIDE }
        appendLine(
            "- Pixels changed outside bubbles: mean ${scores.map { it.changedOutside }.average().toInt()}, " +
                "$changed pages over $MAX_CHANGED_OUTSIDE",
        )
        val lost = scores.count { it.outlineLost > MAX_OUTLINE_LOST }
        appendLine("- Outline lost: mean ${percent(scores.map { it.outlineLost }.average())}, $lost pages over 3%")
        appendLine("- Blocks not found: ${scores.sumOf { it.missed }} of ${scores.sumOf { it.page.blocks.size }}")
        appendLine()
        appendLine("Worst pages, saved original beside cleaned: ${worst.joinToString { it.page.name }}")
        appendLine()
        appendLine("| Page | Leftover | Changed outside | Outline lost | Missed |")
        appendLine("| --- | --- | --- | --- | --- |")
        scores.forEach {
            appendLine(
                "| ${it.page.name} | ${percent(it.leftover.toDouble())} | ${it.changedOutside} | " +
                    "${percent(it.outlineLost.toDouble())} | ${it.missed} |",
            )
        }
    }

    private fun percent(share: Double) = String.format(Locale.ROOT, "%.1f%%", share * 100)

    private fun sideBySide(left: Bitmap, right: Bitmap): ByteArray {
        val joined = Bitmap.createBitmap(left.width * 2 + GAP, left.height, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(joined)
        canvas.drawColor(Color.DKGRAY)
        canvas.drawBitmap(left, 0f, 0f, null)
        canvas.drawBitmap(right, (left.width + GAP).toFloat(), 0f, null)
        return ByteArrayOutputStream().also { joined.compress(Bitmap.CompressFormat.JPEG, 85, it) }.toByteArray()
    }

    private companion object {
        const val PAGES = 120
        const val CHAPTER_ID = 901L
        const val WORST_SAVED = 12
        const val GAP = 16

        /** Room around a bubble's outline where antialiasing and JPEG blur may differ. */
        const val MARGIN = 6f
        const val CHANGED = 60
        const val INK = 100
        const val KEPT_INK = 150

        const val MAX_LEFTOVER = 0.05f
        const val MAX_CHANGED_OUTSIDE = 150
        const val MAX_OUTLINE_LOST = 0.03f
    }
}
