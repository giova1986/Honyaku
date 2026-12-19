package eu.kanade.tachiyomi.ui.reader.translation

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Typeface
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import eu.kanade.tachiyomi.ui.reader.setting.ReaderPreferences
import okhttp3.OkHttpClient
import okhttp3.Request
import okio.Buffer
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import tachiyomi.core.common.preference.AndroidPreferenceStore
import tachiyomi.domain.chapter.model.Chapter
import java.io.File
import java.util.concurrent.TimeUnit
import kotlin.math.min

/**
 * Translates real comic pages and saves each beside its translation, with what was found marked on the original,
 * for a person to look over. Runs only when asked with the instrumentation argument `gallery=true`, and writes to
 * the app's `files/gallery`.
 *
 * The pages are Pepper&Carrot by David Revoy (CC BY 4.0, peppercarrot.com), which has free translations into the
 * languages pages are read in.
 */
@RunWith(AndroidJUnit4::class)
class TranslationGallery {

    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val client = OkHttpClient.Builder().readTimeout(2, TimeUnit.MINUTES).build()

    @Test
    fun translatePages() {
        assumeTrue(InstrumentationRegistry.getArguments().getString("gallery") == "true")
        val out = File(context.filesDir, "gallery").apply {
            deleteRecursively()
            mkdirs()
        }
        val report = StringBuilder()
        val translator = PageTranslator(
            context,
            client,
            SeriesGlossaries(ReaderPreferences(AndroidPreferenceStore(context))),
            GeminiUsage(ReaderPreferences(AndroidPreferenceStore(context))),
        )
        try {
            var chapterId = 1L
            for ((code, source) in LANGUAGES) {
                for ((episode, pages) in EPISODES) {
                    val chapter = Chapter.create().copy(id = chapterId++, mangaId = 1)
                    for (page in 1..pages) {
                        val name = "${code}_${episode.substring(0, 4)}_p$page"
                        val bytes = download(episode, code, page)
                        if (bytes == null) {
                            report.appendLine("## $name\nNot found\n")
                            continue
                        }
                        val started = System.currentTimeMillis()
                        val translated = translator.translatePage(
                            Buffer().write(bytes),
                            settings(source),
                            chapter,
                            page,
                        ).readByteArray()
                        val seconds = (System.currentTimeMillis() - started) / 1000
                        val texts = translator.translationsOf(chapter.id, page).orEmpty()
                        File(out, "$name.jpg").writeBytes(sideBySide(bytes, translated, texts))
                        report.appendLine("## $name (${texts.size} texts, ${seconds}s)")
                        texts.forEachIndexed { index, text ->
                            val kind = when {
                                text.soundEffect -> "sfx"
                                text.bubble != null -> "bubble"
                                else -> "loose"
                            }
                            report.appendLine("${index + 1}. [$kind ${text.tone}] ${text.original.oneLine()}")
                            report.appendLine("   -> ${text.text.oneLine()}")
                        }
                        report.appendLine()
                    }
                }
            }
            val drawn = Chapter.create().copy(id = chapterId, mangaId = 1)
            BubblePainter.debug = { report.appendLine(it) }
            DRAWN_PAGES.forEachIndexed { page, (name, draw) ->
                val bytes = drawnPage(draw)
                val translated = translator.translatePage(
                    Buffer().write(bytes),
                    settings(TranslationSource.ENGLISH),
                    drawn,
                    page,
                ).readByteArray()
                val texts = translator.translationsOf(drawn.id, page).orEmpty()
                File(out, "drawn_$name.jpg").writeBytes(sideBySide(bytes, translated, texts))
                report.appendLine("## drawn_$name (${texts.size} texts)")
                texts.forEachIndexed { index, text ->
                    report.appendLine(
                        "${index + 1}. [${if (text.bubble != null) "bubble" else "loose"}] ${text.original.oneLine()}",
                    )
                    report.appendLine("   -> ${text.text.oneLine()}")
                }
                report.appendLine()
            }
            report.appendLine("## Errors")
            translator.recentErrors.forEach { report.appendLine(it).appendLine() }
        } finally {
            translator.close()
            File(out, "report.md").writeText(report.toString())
        }
    }

    private fun download(episode: String, code: String, page: Int): ByteArray? {
        val file = "${code}_Pepper-and-Carrot_by-David-Revoy_E${episode.substring(2, 4)}P%02d.jpg".format(page)
        for (size in listOf("low-res", "hi-res")) {
            val request = Request.Builder().url("$SITE/$episode/$size/$file").build()
            client.newCall(request).execute().use { response ->
                if (response.isSuccessful) return shrink(response.body.bytes())
            }
        }
        return null
    }

    /** [bytes] at most [MAX_WIDTH] wide, about what a source serves a phone. */
    private fun shrink(bytes: ByteArray): ByteArray {
        val bitmap = BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
        if (bitmap.width <= MAX_WIDTH) return bytes
        val scaled = Bitmap.createScaledBitmap(bitmap, MAX_WIDTH, bitmap.height * MAX_WIDTH / bitmap.width, true)
        return Buffer().also { scaled.compress(Bitmap.CompressFormat.JPEG, 92, it.outputStream()) }.readByteArray()
    }

    /** The original with the found texts boxed and numbered as in the report, beside the translated page. */
    private fun sideBySide(original: ByteArray, translated: ByteArray, texts: List<TranslatedText>): ByteArray {
        val left = BitmapFactory.decodeByteArray(original, 0, original.size)
        val right = BitmapFactory.decodeByteArray(translated, 0, translated.size)
        val gap = 24
        val joined = Bitmap.createBitmap(
            left.width + gap + right.width,
            maxOf(left.height, right.height),
            Bitmap.Config.ARGB_8888,
        )
        val canvas = Canvas(joined)
        canvas.drawColor(Color.DKGRAY)
        canvas.drawBitmap(left, 0f, 0f, null)
        canvas.drawBitmap(right, (left.width + gap).toFloat(), 0f, null)
        val box = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = 3f
        }
        val label = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            textSize = 26f
            isFakeBoldText = true
            color = Color.WHITE
        }
        val tag = Paint()
        texts.forEachIndexed { index, text ->
            text.bubble?.let {
                box.color = Color.rgb(0, 170, 0)
                canvas.drawRect(it, box)
            }
            box.color = if (text.soundEffect) Color.MAGENTA else Color.RED
            canvas.drawRect(text.bounds, box)
            val corner = text.bubble ?: text.bounds
            tag.color = box.color
            canvas.drawRect(Rect(corner.left, corner.top, corner.left + 40, corner.top + 30), tag)
            canvas.drawText("${index + 1}", corner.left + 4f, corner.top + 25f, label)
        }
        val scale = min(1f, OUTPUT_WIDTH.toFloat() / joined.width)
        val output = Bitmap.createScaledBitmap(
            joined,
            (joined.width * scale).toInt(),
            (joined.height * scale).toInt(),
            true,
        )
        return Buffer().also { output.compress(Bitmap.CompressFormat.JPEG, 85, it.outputStream()) }.readByteArray()
    }

    private fun String.oneLine() = replace('\n', ' ')

    /** A page [draw] draws, as a JPEG like a source serves. */
    private fun drawnPage(draw: (Canvas) -> Unit): ByteArray {
        val bitmap = Bitmap.createBitmap(DRAWN_WIDTH, DRAWN_HEIGHT, Bitmap.Config.ARGB_8888)
        draw(Canvas(bitmap))
        return Buffer().also { bitmap.compress(Bitmap.CompressFormat.JPEG, 92, it.outputStream()) }.readByteArray()
    }

    private fun settings(from: TranslationSource) = TranslationSettings(
        enabled = true,
        engine = TranslationEngine.ML_KIT,
        from = from,
        to = "it",
        detectBubbles = true,
        mangaOcr = from == TranslationSource.JAPANESE,
        paddleOcr = from == TranslationSource.KOREAN,
        keepHonorifics = true,
        soundEffects = true,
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
        const val DRAWN_WIDTH = 800
        const val DRAWN_HEIGHT = 1200

        private val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE }
        private val ink = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.BLACK
            style = Paint.Style.STROKE
            strokeWidth = 4f
        }
        private val letters = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.BLACK
            textSize = 30f
            typeface = Typeface.DEFAULT_BOLD
            textAlign = Paint.Align.CENTER
        }

        private fun Canvas.bubble(path: Path) {
            drawPath(path, fill)
            drawPath(path, ink)
        }

        private fun Canvas.lines(x: Float, y: Float, vararg lines: String) {
            lines.forEachIndexed { index, line -> drawText(line, x, y + index * 36f, letters) }
        }

        private fun oval(left: Float, top: Float, right: Float, bottom: Float) =
            Path().apply { addOval(RectF(left, top, right, bottom), Path.Direction.CW) }

        private fun cloud(centreX: Float, centreY: Float, width: Float, height: Float): Path {
            val path = oval(centreX - width / 2, centreY - height / 2, centreX + width / 2, centreY + height / 2)
            val puffs = 14
            val radius = min(width, height) / 6
            for (i in 0 until puffs) {
                val angle = 2 * Math.PI * i / puffs
                val x = centreX + (width / 2 - radius / 2) * kotlin.math.cos(angle).toFloat()
                val y = centreY + (height / 2 - radius / 2) * kotlin.math.sin(angle).toFloat()
                path.op(Path().apply { addCircle(x, y, radius, Path.Direction.CW) }, Path.Op.UNION)
            }
            return path
        }

        /** Pages drawn like those readers sent where bubbles were painted badly, as no free page has them. */
        val DRAWN_PAGES: List<Pair<String, (Canvas) -> Unit>> = listOf(
            "joined" to { canvas ->
                canvas.drawColor(Color.rgb(58, 58, 66))
                val joined = oval(430f, 30f, 790f, 300f).apply { op(oval(300f, 230f, 700f, 560f), Path.Op.UNION) }
                canvas.bubble(joined)
                canvas.lines(610f, 130f, "WHERE IS THE SINK?", "AND THE SOAP?")
                canvas.lines(500f, 360f, "HOW DO THEY", "EXPECT US TO WASH", "OUR HANDS?")
            },
            "round" to { canvas ->
                canvas.drawColor(Color.WHITE)
                canvas.bubble(oval(40f, -120f, 700f, 520f))
                canvas.lines(370f, 180f, "WAIT, THAT'S NOT THE", "PART THAT REALLY", "MATTERS HERE, IS IT?")
                canvas.drawRect(0f, 600f, 800f, 1200f, Paint().apply { color = Color.rgb(214, 186, 140) })
                canvas.drawRect(0f, 600f, 800f, 1200f, ink)
                canvas.bubble(oval(180f, 760f, 740f, 1180f))
                canvas.lines(460f, 900f, "WHY DID IT CHANGE?", "IS IT BECAUSE I", "OPENED THE DOOR", "JUST NOW?")
            },
            "clouds" to { canvas ->
                canvas.drawColor(Color.WHITE)
                canvas.drawRect(0f, 520f, 800f, 1200f, Paint().apply { color = Color.rgb(240, 222, 170) })
                canvas.drawRect(0f, 520f, 800f, 1200f, ink)
                canvas.bubble(cloud(330f, 400f, 560f, 280f))
                canvas.bubble(cloud(470f, 200f, 440f, 260f))
                canvas.lines(470f, 160f, "IT'S BIGGER! WHY", "WOULD THEY MAKE", "THE BUGS BIGGER?")
                canvas.lines(300f, 420f, "THAT'S GROSS.", "THAT'S SO GROSS.")
            },
        )

        const val SITE = "https://www.peppercarrot.com/0_sources"
        const val MAX_WIDTH = 1200
        const val OUTPUT_WIDTH = 2000

        /** Pepper&Carrot's language codes, Korean being "kr". */
        val LANGUAGES = listOf(
            "en" to TranslationSource.ENGLISH,
            "ja" to TranslationSource.JAPANESE,
            "kr" to TranslationSource.KOREAN,
        )

        /** Episode folders and how many pages to try of each. */
        val EPISODES = listOf(
            "ep01_Potion-of-Flight" to 4,
            "ep03_The-secret-ingredients" to 6,
        )
    }
}
