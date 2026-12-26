package eu.kanade.tachiyomi.ui.reader.translation

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Rect
import androidx.core.graphics.scale
import okhttp3.OkHttpClient
import java.io.Closeable
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.max

/**
 * Finds the pixels of lettering on a page with the model of https://github.com/juvian/Manga-Text-Segmentation
 * (Copyright (c) 2020 julian, MIT licence), trained on masks of Manga109 pages and converted to ONNX by
 * scripts/text-segmentation. The model is downloaded once into [directory]. Blocking.
 */
class TextSegmenter(private val client: OkHttpClient, private val directory: File) : Closeable {

    private val environment by lazy { OrtEnvironment.getEnvironment() }
    private var session: OrtSession? = null

    /** The pixels of [region] of [bitmap] that are lettering, row by row. */
    @Synchronized
    fun textIn(bitmap: Bitmap, region: Rect): BooleanArray {
        val current = session
            ?: environment.createFastSession(downloadOnce(client, directory, MODEL_NAME, MODEL_URL).path)
                .also { session = it }

        val width = region.width()
        val height = region.height()
        // A whole strip's worth would take seconds and the memory of several pages
        val factor = minOf(1f, MAX_SIDE.toFloat() / max(width, height))
        val scaledWidth = max(1, (width * factor).toInt())
        val scaledHeight = max(1, (height * factor).toInt())
        val crop = Bitmap.createBitmap(bitmap, region.left, region.top, width, height)
        val scaled = if (factor < 1f) crop.scale(scaledWidth, scaledHeight) else crop
        val pixels = IntArray(scaledWidth * scaledHeight)
        scaled.getPixels(pixels, 0, scaledWidth, 0, 0, scaledWidth, scaledHeight)
        if (scaled !== crop) scaled.recycle()
        if (crop !== bitmap) crop.recycle()

        val inputWidth = (scaledWidth + STRIDE - 1) / STRIDE * STRIDE
        val inputHeight = (scaledHeight + STRIDE - 1) / STRIDE * STRIDE
        val plane = inputWidth * inputHeight
        val image = ByteBuffer.allocateDirect(plane * 3 * Float.SIZE_BYTES).order(ByteOrder.nativeOrder())
            .asFloatBuffer()
        for (y in 0 until inputHeight) {
            // The padding repeats the edge, as a dark band would read as a border
            val row = minOf(y, scaledHeight - 1) * scaledWidth
            for (x in 0 until inputWidth) {
                val pixel = pixels[row + minOf(x, scaledWidth - 1)]
                val index = y * inputWidth + x
                image.put(index, Color.red(pixel) / 255f)
                image.put(plane + index, Color.green(pixel) / 255f)
                image.put(plane * 2 + index, Color.blue(pixel) / 255f)
            }
        }
        val shape = longArrayOf(1, 3, inputHeight.toLong(), inputWidth.toLong())
        val found = BooleanArray(scaledWidth * scaledHeight)
        OnnxTensor.createTensor(environment, image, shape).use { tensor ->
            current.run(mapOf(INPUT to tensor)).use { result ->
                val text = (result.get(0) as OnnxTensor).floatBuffer
                for (y in 0 until scaledHeight) {
                    for (x in 0 until scaledWidth) {
                        found[y * scaledWidth + x] = text.get(y * inputWidth + x) > THRESHOLD
                    }
                }
            }
        }
        if (factor >= 1f) return found
        return BooleanArray(width * height) { index ->
            val x = minOf((index % width * factor).toInt(), scaledWidth - 1)
            val y = minOf((index / width * factor).toInt(), scaledHeight - 1)
            found[y * scaledWidth + x]
        }
    }

    @Synchronized
    override fun close() {
        session?.close()
        session = null
    }

    private companion object {
        const val MODEL_NAME = "manga-text-segmentation.onnx"
        const val MODEL_URL =
            "https://github.com/giova1986/Honyaku/releases/download/text-segmentation-1/manga-text-segmentation.onnx"
        const val INPUT = "image"
        const val STRIDE = 32
        const val MAX_SIDE = 1024
        const val THRESHOLD = 0.5f
    }
}
