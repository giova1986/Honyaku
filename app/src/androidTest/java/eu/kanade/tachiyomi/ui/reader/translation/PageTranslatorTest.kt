package eu.kanade.tachiyomi.ui.reader.translation

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import eu.kanade.tachiyomi.ui.reader.setting.ReaderPreferences
import okhttp3.OkHttpClient
import okio.Buffer
import org.junit.After
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import tachiyomi.core.common.preference.AndroidPreferenceStore
import java.util.concurrent.TimeUnit

/**
 * Translates drawn pages on a device with each on-device reader, so a model that fails to download, load or run
 * shows in CI rather than on the user's phone. The pages are drawn here, as real manga pages can't be shared.
 */
@RunWith(AndroidJUnit4::class)
class PageTranslatorTest {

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
    fun englishWithMlKit() = assertTranslated(ENGLISH, settings(TranslationSource.ENGLISH, detectBubbles = false))

    @Test
    fun englishInDetectedBubbles() = assertTranslated(ENGLISH, settings(TranslationSource.ENGLISH))

    @Test
    fun japaneseWithMangaOcr() = assertTranslated(JAPANESE, settings(TranslationSource.JAPANESE, mangaOcr = true))

    @Test
    fun koreanWithPaddleOcr() = assertTranslated(KOREAN, settings(TranslationSource.KOREAN, paddleOcr = true))

    private fun assertTranslated(lines: List<String>, settings: TranslationSettings) {
        val page = Buffer().also { page(lines).compress(Bitmap.CompressFormat.PNG, 100, it.outputStream()) }
        val original = page.snapshot()
        val translated = translator.translatePage(page, settings, null).readByteString()
        val errors = translator.recentErrors
        assertTrue("Errors while translating:\n${errors.joinToString("\n\n")}", errors.isEmpty())
        assertNotEquals("The page came back untranslated", original, translated)
    }

    /** A white page with a speech bubble for each of [lines], lettered large in the system's font. */
    private fun page(lines: List<String>): Bitmap {
        val bitmap = Bitmap.createBitmap(WIDTH, HEIGHT, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        canvas.drawColor(Color.WHITE)
        val outline = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = 6f
            color = Color.BLACK
        }
        val text = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            textSize = 44f
            color = Color.BLACK
            textAlign = Paint.Align.CENTER
        }
        lines.forEachIndexed { index, line ->
            val top = 80f + index * 380f
            canvas.drawOval(RectF(60f, top, WIDTH - 60f, top + 300f), outline)
            canvas.drawText(line, WIDTH / 2f, top + 165f, text)
        }
        return bitmap
    }

    private fun settings(
        from: TranslationSource,
        detectBubbles: Boolean = true,
        mangaOcr: Boolean = false,
        paddleOcr: Boolean = false,
    ) = TranslationSettings(
        enabled = true,
        engine = TranslationEngine.ML_KIT,
        from = from,
        to = "it",
        detectBubbles = detectBubbles,
        mangaOcr = mangaOcr,
        paddleOcr = paddleOcr,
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
        const val WIDTH = 900
        const val HEIGHT = 1300
        val ENGLISH = listOf("WHERE ARE YOU GOING?", "I TOLD YOU TO WAIT!", "THIS IS NOT OVER.")
        val JAPANESE = listOf("どこへ行くの？", "待てと言ったはずだ！", "まだ終わってない。")
        val KOREAN = listOf("어디 가는 거야?", "기다리라고 했잖아!", "아직 끝나지 않았어.")
    }
}
