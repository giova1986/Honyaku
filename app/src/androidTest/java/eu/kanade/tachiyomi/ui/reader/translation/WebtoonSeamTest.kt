package eu.kanade.tachiyomi.ui.reader.translation

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import eu.kanade.tachiyomi.ui.reader.setting.ReaderPreferences
import okhttp3.OkHttpClient
import okio.Buffer
import okio.BufferedSource
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import tachiyomi.core.common.preference.AndroidPreferenceStore
import java.util.concurrent.TimeUnit

/**
 * Cuts a drawn strip in two images through a bubble's middle line, as webtoon sources do, and checks that
 * [PageTranslator.joinSeams] moves the bubble whole into the upper image, so none of its English is left.
 */
@RunWith(AndroidJUnit4::class)
class WebtoonSeamTest {

    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val preferences = ReaderPreferences(AndroidPreferenceStore(context))
    private val translator = PageTranslator(
        context,
        OkHttpClient.Builder().readTimeout(2, TimeUnit.MINUTES).build(),
        SeriesGlossaries(preferences),
        GeminiUsage(preferences),
    )
    private val mlKit = MlKitTextTranslator()

    @After
    fun close() {
        translator.close()
        mlKit.close()
    }

    @Test
    fun bubbleCutBetweenImagesIsTranslatedWhole() {
        val strip = strip()
        val upper = jpeg(Bitmap.createBitmap(strip, 0, 0, WIDTH, CUT))
        val lower = jpeg(Bitmap.createBitmap(strip, 0, CUT, WIDTH, HEIGHT - CUT))

        val joined = translator.joinSeams(upper, lower, 1, SETTINGS).bitmap()
        val trimmed = translator.joinSeams(lower, null, 1, SETTINGS).bitmap()
        val errors = translator.recentErrors
        assertTrue("Errors while joining:\n${errors.joinToString("\n\n")}", errors.isEmpty())
        assertEquals("the images lost or doubled rows", HEIGHT, joined.height + trimmed.height)
        assertTrue("the bubble's lower half stayed below", joined.height >= BUBBLE_BOTTOM)

        val translated = translator.translatePage(jpeg(joined), SETTINGS, null).bitmap()
        val left = mlKit.read(translated, TranslationSource.ENGLISH).map { it.original }
            .filter { text -> ENGLISH.any { it in text } }
        assertTrue("English left on the joined image: $left", left.isEmpty())
    }

    /** A white strip with a panel and, over its top edge, a bubble of three lines. */
    private fun strip(): Bitmap {
        val bitmap = Bitmap.createBitmap(WIDTH, HEIGHT, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        canvas.drawColor(Color.WHITE)
        val ink = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = 5f
            color = Color.BLACK
        }
        canvas.drawRect(RectF(0f, 1100f, WIDTH.toFloat(), 1900f), Paint().apply { color = Color.rgb(230, 220, 190) })
        canvas.drawRect(RectF(0f, 1100f, WIDTH.toFloat(), 1900f), ink)
        val bubble = RectF(80f, BUBBLE_TOP.toFloat(), WIDTH - 80f, BUBBLE_BOTTOM.toFloat())
        canvas.drawOval(bubble, Paint().apply { color = Color.WHITE })
        canvas.drawOval(bubble, ink)
        val text = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            textSize = 40f
            color = Color.BLACK
            typeface = Typeface.DEFAULT_BOLD
            textAlign = Paint.Align.CENTER
        }
        LINES.forEachIndexed { index, line ->
            canvas.drawText(line, WIDTH / 2f, (FIRST_LINE + index * LINE_HEIGHT).toFloat(), text)
        }
        return bitmap
    }

    private fun jpeg(bitmap: Bitmap): BufferedSource =
        Buffer().also { bitmap.compress(Bitmap.CompressFormat.JPEG, 95, it.outputStream()) }

    private fun BufferedSource.bitmap(): Bitmap = BitmapFactory.decodeStream(peek().inputStream())

    private companion object {
        const val WIDTH = 720
        const val HEIGHT = 2400
        const val BUBBLE_TOP = 900
        const val BUBBLE_BOTTOM = 1300
        const val FIRST_LINE = 1040
        const val LINE_HEIGHT = 60

        /** Through the middle line's letters. */
        const val CUT = FIRST_LINE + LINE_HEIGHT - 15
        val LINES = listOf("WAIT A MOMENT. SINCE", "YOU'RE HERE, TAKE YOUR", "CLASS REPORTS TOO.")
        val ENGLISH = listOf("SINCE", "YOU'RE", "TAKE", "REPORTS")

        val SETTINGS = TranslationSettings(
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
    }
}
