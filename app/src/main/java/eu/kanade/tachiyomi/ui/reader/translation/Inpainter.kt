package eu.kanade.tachiyomi.ui.reader.translation

import ai.onnxruntime.OnnxJavaType
import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Rect
import okhttp3.OkHttpClient
import java.io.Closeable
import java.io.File
import java.nio.ByteBuffer

/**
 * Draws the art back where text was taken off a page with Picsart's MI-GAN, an inpainting model under MIT made for
 * phones. Its pipeline export crops around the hole, scales it to the model and blends the result in itself. The
 * model is downloaded once into [directory]. Blocking.
 */
class Inpainter(private val client: OkHttpClient, private val directory: File) : Closeable {

    private val environment by lazy { OrtEnvironment.getEnvironment() }
    private var session: OrtSession? = null

    /**
     * Fills the pixels of [region] of [bitmap] that [hole] marks, row by row, from the picture around them, leaving
     * the rest as it is.
     */
    @Synchronized
    fun inpaint(bitmap: Bitmap, region: Rect, hole: BooleanArray) {
        val current = session
            ?: environment.createFastSession(downloadOnce(client, directory, MODEL_NAME, MODEL_URL).path)
                .also { session = it }

        val width = region.width()
        val height = region.height()
        val plane = width * height
        val pixels = IntArray(plane)
        bitmap.getPixels(pixels, 0, width, region.left, region.top, width, height)
        val image = ByteBuffer.allocateDirect(plane * 3)
        val mask = ByteBuffer.allocateDirect(plane)
        for (index in 0 until plane) {
            val pixel = pixels[index]
            image.put(index, Color.red(pixel).toByte())
            image.put(plane + index, Color.green(pixel).toByte())
            image.put(plane * 2 + index, Color.blue(pixel).toByte())
            // The pipeline takes 255 for what is kept and 0 for the hole
            mask.put(index, if (hole[index]) HOLE else KEPT)
        }
        val imageShape = longArrayOf(1, 3, height.toLong(), width.toLong())
        val maskShape = longArrayOf(1, 1, height.toLong(), width.toLong())
        OnnxTensor.createTensor(environment, image, imageShape, OnnxJavaType.UINT8).use { imageTensor ->
            OnnxTensor.createTensor(environment, mask, maskShape, OnnxJavaType.UINT8).use { maskTensor ->
                current.run(mapOf(IMAGE_INPUT to imageTensor, MASK_INPUT to maskTensor)).use { result ->
                    val painted = (result.get(0) as OnnxTensor).byteBuffer
                    // The pipeline scales its crop to the model and back, which blurs fine art such as screentone
                    // everywhere in it, so only the hole is taken from it
                    for (index in 0 until plane) {
                        if (!hole[index]) continue
                        pixels[index] = Color.rgb(
                            painted.get(index).toInt() and 0xFF,
                            painted.get(plane + index).toInt() and 0xFF,
                            painted.get(plane * 2 + index).toInt() and 0xFF,
                        )
                    }
                }
            }
        }
        bitmap.setPixels(pixels, 0, width, region.left, region.top, width, height)
    }

    @Synchronized
    override fun close() {
        session?.close()
        session = null
    }

    private companion object {
        const val MODEL_NAME = "migan-pipeline-v2.onnx"
        const val MODEL_URL = "https://huggingface.co/andraniksargsyan/migan/resolve/main/migan_pipeline_v2.onnx"
        const val IMAGE_INPUT = "image"
        const val MASK_INPUT = "mask"
        val HOLE: Byte = 0
        val KEPT: Byte = 255.toByte()
    }
}
