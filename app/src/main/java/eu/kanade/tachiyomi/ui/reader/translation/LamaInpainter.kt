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
import java.util.concurrent.TimeUnit
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * Draws the art back where text was taken off a page with LaMa (https://github.com/advimman/lama, Apache-2.0),
 * which rebuilds drawn art, screentone and speed lines better than MI-GAN at about ten times its size, in the ONNX
 * export of https://huggingface.co/Carve/LaMa-ONNX (Apache-2.0). Its input is fixed at 512
 * pixels square, so a square around the hole is scaled to it and back. The model is downloaded once into
 * [directory]. Blocking.
 */
class LamaInpainter(client: OkHttpClient, private val directory: File) : Closeable {

    private val environment by lazy { OrtEnvironment.getEnvironment() }

    // The app's client gives a whole call 2 minutes, too little for 200 MB on a slow connection
    private val downloadClient = client.newBuilder().callTimeout(0, TimeUnit.SECONDS).build()
    private var session: OrtSession? = null

    /** Fills the pixels of [region] of [bitmap] that [hole] marks, row by row, leaving the rest as it is. */
    @Synchronized
    fun inpaint(bitmap: Bitmap, region: Rect, hole: BooleanArray) {
        val regionWidth = region.width()
        var holeLeft = Int.MAX_VALUE
        var holeTop = Int.MAX_VALUE
        var holeRight = Int.MIN_VALUE
        var holeBottom = Int.MIN_VALUE
        hole.forEachIndexed { index, inHole ->
            if (!inHole) return@forEachIndexed
            val x = region.left + index % regionWidth
            val y = region.top + index / regionWidth
            holeLeft = minOf(holeLeft, x)
            holeTop = minOf(holeTop, y)
            holeRight = max(holeRight, x + 1)
            holeBottom = max(holeBottom, y + 1)
        }
        if (holeRight < 0) return
        val current = session
            ?: environment.createFastSession(downloadOnce(downloadClient, directory, MODEL_NAME, MODEL_URL).path)
                .also { session = it }

        // A square with as much of the picture around the hole as the hole is wide, for the model to draw from
        val side = (max(holeRight - holeLeft, holeBottom - holeTop) * CONTEXT).roundToInt() + MIN_CONTEXT
        val crop = Rect(
            (holeLeft + holeRight - side) / 2,
            (holeTop + holeBottom - side) / 2,
            (holeLeft + holeRight + side) / 2,
            (holeTop + holeBottom + side) / 2,
        )
        crop.intersect(0, 0, bitmap.width, bitmap.height)
        val cropWidth = crop.width()
        val cropHeight = crop.height()
        val cut = Bitmap.createBitmap(bitmap, crop.left, crop.top, cropWidth, cropHeight)
        val scaled = cut.scale(SIZE, SIZE)
        val pixels = IntArray(SIZE * SIZE)
        scaled.getPixels(pixels, 0, SIZE, 0, 0, SIZE, SIZE)
        if (scaled !== cut) scaled.recycle()
        if (cut !== bitmap) cut.recycle()

        val plane = SIZE * SIZE
        val image = floatBuffer(plane * 3)
        val mask = floatBuffer(plane)
        for (index in 0 until plane) {
            val pixel = pixels[index]
            image.put(index, Color.red(pixel) / 255f)
            image.put(plane + index, Color.green(pixel) / 255f)
            image.put(plane * 2 + index, Color.blue(pixel) / 255f)
            // The hole scaled to the model, grown a pixel so scaling leaves none of its edge out
            val x = crop.left + (index % SIZE + 0.5f) * cropWidth / SIZE
            val y = crop.top + (index / SIZE + 0.5f) * cropHeight / SIZE
            mask.put(index, if (inHole(hole, region, x, y, cropWidth.toFloat() / SIZE)) 1f else 0f)
        }
        val painted = IntArray(plane)
        OnnxTensor.createTensor(environment, image, longArrayOf(1, 3, SIZE.toLong(), SIZE.toLong())).use { imageIn ->
            OnnxTensor.createTensor(environment, mask, longArrayOf(1, 1, SIZE.toLong(), SIZE.toLong())).use { maskIn ->
                current.run(mapOf(IMAGE_INPUT to imageIn, MASK_INPUT to maskIn)).use { result ->
                    // 0 to 255
                    val output = (result.get(0) as OnnxTensor).floatBuffer
                    for (index in 0 until plane) {
                        painted[index] = Color.rgb(
                            output.get(index).roundToInt().coerceIn(0, 255),
                            output.get(plane + index).roundToInt().coerceIn(0, 255),
                            output.get(plane * 2 + index).roundToInt().coerceIn(0, 255),
                        )
                    }
                }
            }
        }

        val back = Bitmap.createBitmap(painted, SIZE, SIZE, Bitmap.Config.ARGB_8888).scale(cropWidth, cropHeight)
        val drawn = IntArray(cropWidth * cropHeight)
        back.getPixels(drawn, 0, cropWidth, 0, 0, cropWidth, cropHeight)
        back.recycle()
        val kept = IntArray(regionWidth * region.height())
        bitmap.getPixels(kept, 0, regionWidth, region.left, region.top, regionWidth, region.height())
        hole.forEachIndexed { index, inHole ->
            if (!inHole) return@forEachIndexed
            val x = region.left + index % regionWidth - crop.left
            val y = region.top + index / regionWidth - crop.top
            if (x in 0 until cropWidth && y in 0 until cropHeight) kept[index] = drawn[y * cropWidth + x]
        }
        bitmap.setPixels(kept, 0, regionWidth, region.left, region.top, regionWidth, region.height())
    }

    /** Whether [hole] of [region] marks a pixel within [reach] of page point [x], [y]. */
    private fun inHole(hole: BooleanArray, region: Rect, x: Float, y: Float, reach: Float): Boolean {
        val left = (x - reach).toInt() - region.left
        val right = (x + reach).toInt() - region.left
        val top = (y - reach).toInt() - region.top
        val bottom = (y + reach).toInt() - region.top
        for (row in max(0, top)..minOf(bottom, region.height() - 1)) {
            for (column in max(0, left)..minOf(right, region.width() - 1)) {
                if (hole[row * region.width() + column]) return true
            }
        }
        return false
    }

    private fun floatBuffer(size: Int) =
        ByteBuffer.allocateDirect(size * Float.SIZE_BYTES).order(ByteOrder.nativeOrder()).asFloatBuffer()

    @Synchronized
    override fun close() {
        session?.close()
        session = null
    }

    private companion object {
        const val MODEL_NAME = "lama-fp32.onnx"
        const val MODEL_URL = "https://huggingface.co/Carve/LaMa-ONNX/resolve/main/lama_fp32.onnx"
        const val IMAGE_INPUT = "image"
        const val MASK_INPUT = "mask"
        const val SIZE = 512
        const val CONTEXT = 1.6f
        const val MIN_CONTEXT = 64
    }
}
