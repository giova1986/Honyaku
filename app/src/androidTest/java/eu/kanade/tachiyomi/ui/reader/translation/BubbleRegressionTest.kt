package eu.kanade.tachiyomi.ui.reader.translation

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Rect
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import eu.kanade.tachiyomi.ui.reader.setting.ReaderPreferences
import okhttp3.OkHttpClient
import okio.Buffer
import org.junit.After
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import tachiyomi.core.common.preference.AndroidPreferenceStore
import tachiyomi.domain.chapter.model.Chapter
import java.util.concurrent.TimeUnit
import kotlin.math.abs
import kotlin.math.max

/**
 * Translates the drawn pages that once came out badly and checks what any good translation of them keeps: nothing
 * changes outside the bubbles (no patches poking out, no boxes over the background), their outlines stay whole, and
 * each block of lines is translated in a bubble of its own. So a fixed bubble bug can't come back unseen.
 */
@RunWith(AndroidJUnit4::class)
class BubbleRegressionTest {

    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val client = OkHttpClient.Builder().readTimeout(2, TimeUnit.MINUTES).build()
    private val translator = PageTranslator(
        context,
        client,
        SeriesGlossaries(ReaderPreferences(AndroidPreferenceStore(context))),
        GeminiUsage(ReaderPreferences(AndroidPreferenceStore(context))),
    )

    @After
    fun close() = translator.close()

    @Test
    fun joined() = check(DrawnPage.PAGES[0], 0)

    @Test
    fun round() = check(DrawnPage.PAGES[1], 1)

    @Test
    fun clouds() = check(DrawnPage.PAGES[2], 2)

    @Test
    fun spiky() = check(DrawnPage.PAGES[3], 3)

    private fun check(page: DrawnPage, index: Int) {
        val original = page.jpeg()
        val chapter = Chapter.create().copy(id = CHAPTER_ID, mangaId = 1)
        val translated = translator.translatePage(Buffer().write(original), settings, chapter, index).readByteArray()
        val errors = translator.recentErrors
        assertTrue("${page.name}: errors while translating:\n${errors.joinToString("\n\n")}", errors.isEmpty())

        val texts = translator.translationsOf(chapter.id, index).orEmpty()
        assertTrue(
            "${page.name}: ${page.blocks.size} blocks of lines were drawn, ${texts.size} found: " +
                texts.joinToString { it.original.replace('\n', ' ') },
            texts.size >= page.blocks.size,
        )
        val loose = texts.filter { it.bubble == null }
        assertTrue("${page.name}: lines taken for loose text: ${loose.map { it.original }}", loose.isEmpty())

        val before = pixels(BitmapFactory.decodeByteArray(original, 0, original.size))
        val after = pixels(BitmapFactory.decodeByteArray(translated, 0, translated.size))
        val inside = mask(page, DrawnPage.OUTLINE_WIDTH + 2 * MARGIN, fill = true)
        val outline = mask(page, DrawnPage.OUTLINE_WIDTH + 2, fill = false)

        var changedOutside = 0
        val changedArea = Rect()
        var outlinePixels = 0
        var outlineKept = 0
        for (i in before.indices) {
            if (!inside[i] && difference(before[i], after[i]) > CHANGED) {
                changedOutside++
                changedArea.union(i % DrawnPage.WIDTH, i / DrawnPage.WIDTH)
            }
            // Only where the original shows ink, as a bubble drawn over another hides part of its outline
            if (outline[i] && grey(before[i]) < INK) {
                outlinePixels++
                if (grey(after[i]) < KEPT_INK) outlineKept++
            }
        }
        assertTrue(
            "${page.name}: $changedOutside pixels changed outside the bubbles, within $changedArea",
            changedOutside <= MAX_CHANGED_OUTSIDE,
        )
        assertTrue(
            "${page.name}: only $outlineKept of $outlinePixels outline pixels are still ink",
            outlineKept >= outlinePixels * MIN_OUTLINE_KEPT,
        )
    }

    /** Where the page's bubbles are, filled or only their outlines [width] wide. */
    private fun mask(page: DrawnPage, width: Float, fill: Boolean): BooleanArray {
        val bitmap = Bitmap.createBitmap(DrawnPage.WIDTH, DrawnPage.HEIGHT, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        canvas.drawColor(Color.BLACK)
        val paint = Paint().apply {
            color = Color.WHITE
            style = if (fill) Paint.Style.FILL_AND_STROKE else Paint.Style.STROKE
            strokeWidth = width
        }
        page.bubbles.forEach { canvas.drawPath(it, paint) }
        return pixels(bitmap).map { Color.red(it) > 127 }.toBooleanArray()
    }

    private fun pixels(bitmap: Bitmap): IntArray {
        assertTrue(bitmap.width == DrawnPage.WIDTH && bitmap.height == DrawnPage.HEIGHT)
        return IntArray(bitmap.width * bitmap.height).also {
            bitmap.getPixels(it, 0, bitmap.width, 0, 0, bitmap.width, bitmap.height)
        }
    }

    private fun difference(a: Int, b: Int) = max(
        abs(Color.red(a) - Color.red(b)),
        max(abs(Color.green(a) - Color.green(b)), abs(Color.blue(a) - Color.blue(b))),
    )

    private fun grey(pixel: Int) = (Color.red(pixel) * 299 + Color.green(pixel) * 587 + Color.blue(pixel) * 114) / 1000

    private val settings = TranslationSettings(
        enabled = true,
        engine = TranslationEngine.ML_KIT,
        from = TranslationSource.ENGLISH,
        to = "it",
        detectBubbles = true,
        mangaOcr = false,
        paddleOcr = false,
        keepHonorifics = true,
        soundEffects = false,
        geminiApiKey = "",
        geminiModel = "",
        openRouterApiKey = "",
        openRouterModel = "",
        groqApiKey = "",
        groqModel = "",
        deeplApiKey = "",
        fallback = false,
        letteringFont = LetteringFont.COMIC_NEUE,
        uppercase = false,
        soundEffectsBeside = false,
        memory = false,
        nnapi = false,
    )

    private companion object {
        const val CHAPTER_ID = 900L

        /** Room around a bubble's outline where antialiasing and JPEG blur may differ. */
        const val MARGIN = 6f

        /** A channel moving more than this is a change, above JPEG's noise. */
        const val CHANGED = 60

        /** About a 12-pixel square: a patch or a box shows well over it. */
        const val MAX_CHANGED_OUTSIDE = 150

        const val INK = 100
        const val KEPT_INK = 150
        const val MIN_OUTLINE_KEPT = 0.97
    }
}
