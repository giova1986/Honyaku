package eu.kanade.tachiyomi.ui.reader.translation

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Rect
import okhttp3.OkHttpClient
import java.io.Closeable
import java.io.File
import java.nio.FloatBuffer
import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.min

/**
 * Reads lines of Korean or Chinese text with the PP-OCRv5 mobile recognition models of PaddleOCR, under Apache 2.0
 * and converted to ONNX by RapidOCR, which read these scripts better than ML Kit. The line boxes come from ML Kit.
 * Runs on the device; the models are downloaded once into [directory]. Blocking.
 */
class PaddleOcr(private val client: OkHttpClient, private val directory: File) : Closeable {

    private val environment by lazy { OrtEnvironment.getEnvironment() }
    private val models = mutableMapOf<TranslationSource, Model>()

    /** The text of the line of [bitmap] within [bounds], or null when nothing was read. */
    @Synchronized
    fun readLine(bitmap: Bitmap, bounds: Rect, source: TranslationSource): String? {
        val model = models[source] ?: load(source).also { models[source] = it }
        val crop = Rect(bounds).apply {
            inset(-PADDING, -PADDING)
            intersect(0, 0, bitmap.width, bitmap.height)
        }
        if (crop.width() < MIN_SIZE || crop.height() < MIN_SIZE) return null
        var line = Bitmap.createBitmap(bitmap, crop.left, crop.top, crop.width(), crop.height())
        // A vertical line is turned to read left to right, as the model only reads horizontal ones
        if (line.height >= line.width * VERTICAL_RATIO) {
            val turn = Matrix().apply { postRotate(-90f) }
            val turned = Bitmap.createBitmap(line, 0, 0, line.width, line.height, turn, true)
            line.recycle()
            line = turned
        }
        return try {
            recognize(model, line).takeIf { it.isNotBlank() }
        } finally {
            line.recycle()
        }
    }

    @Synchronized
    override fun close() {
        models.values.forEach { it.session.close() }
        models.clear()
    }

    private fun load(source: TranslationSource): Model {
        val (name, dictionary) = MODELS[source] ?: error("PaddleOCR doesn't read $source")
        val session = environment.createFastSession(
            downloadOnce(client, directory, "paddleocr-$name.onnx", "$REPOSITORY/onnx/PP-OCRv5/rec/$name.onnx").path,
        )
        val characters = downloadOnce(
            client,
            directory,
            "paddleocr-$name.txt",
            "$REPOSITORY/paddle/PP-OCRv5/rec/$name/$dictionary",
        ).readLines()
        // Index 0 is CTC's blank, and the models also read spaces, after the dictionary's characters
        return Model(session, listOf("") + characters + " ")
    }

    /**
     * [line] scaled to the model's height and normalised as PaddleOCR does, in BGR order, then decoded greedily.
     */
    private fun recognize(model: Model, line: Bitmap): String {
        val width = min(MAX_WIDTH, max(MIN_WIDTH, ceil(HEIGHT * line.width / line.height.toFloat()).toInt()))
        val scaled = Bitmap.createScaledBitmap(line, width, HEIGHT, true)
        val colors = IntArray(width * HEIGHT)
        scaled.getPixels(colors, 0, width, 0, 0, width, HEIGHT)
        if (scaled !== line) scaled.recycle()
        val plane = width * HEIGHT
        val pixels = FloatBuffer.allocate(plane * 3)
        colors.forEachIndexed { index, color ->
            pixels.put(index, normalise(Color.blue(color)))
            pixels.put(plane + index, normalise(Color.green(color)))
            pixels.put(plane * 2 + index, normalise(Color.red(color)))
        }
        val shape = longArrayOf(1, 3, HEIGHT.toLong(), width.toLong())
        OnnxTensor.createTensor(environment, pixels, shape).use { input ->
            model.session.run(mapOf(model.session.inputNames.first() to input)).use { result ->
                val output = result.get(0) as OnnxTensor
                val (_, steps, classes) = output.info.shape.map(Long::toInt)
                val scores = output.floatBuffer
                return buildString {
                    var previous = -1
                    for (step in 0 until steps) {
                        val best = (0 until classes).maxBy { scores[step * classes + it] }
                        if (best != 0 && best != previous) append(model.characters.getOrElse(best) { "" })
                        previous = best
                    }
                }.trim()
            }
        }
    }

    private fun normalise(channel: Int): Float = (channel / 255f - 0.5f) / 0.5f

    private class Model(val session: OrtSession, val characters: List<String>)

    companion object {
        /** The languages PaddleOCR reads here. */
        val SOURCES = setOf(TranslationSource.KOREAN, TranslationSource.CHINESE)

        private const val REPOSITORY = "https://www.modelscope.cn/models/RapidAI/RapidOCR/resolve/v3.10.0"
        private val MODELS = mapOf(
            TranslationSource.KOREAN to ("korean_PP-OCRv5_rec_mobile" to "ppocrv5_korean_dict.txt"),
            TranslationSource.CHINESE to ("ch_PP-OCRv5_rec_mobile" to "ppocrv5_dict.txt"),
        )

        private const val HEIGHT = 48
        private const val MIN_WIDTH = 16
        private const val MAX_WIDTH = 1280
        private const val MIN_SIZE = 6
        private const val PADDING = 3
        private const val VERTICAL_RATIO = 1.5f
    }
}
