package eu.kanade.tachiyomi.ui.reader.translation

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Typeface
import okio.Buffer
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.sin

/**
 * A page drawn like those readers sent where bubbles were painted badly, as no free page has them. Its [bubbles] are
 * drawn in order over [background], white with an ink outline, and [blocks] of lines lettered over them; so the
 * outlines, the lettering and where nothing may change are known exactly.
 */
class DrawnPage(
    val name: String,
    val background: (Canvas) -> Unit,
    val bubbles: List<Path>,
    val blocks: List<Block>,
) {
    /** Lines lettered centred on [x], the first at [y]. */
    class Block(val x: Float, val y: Float, vararg val lines: String)

    fun draw(canvas: Canvas) {
        background(canvas)
        bubbles.forEach {
            canvas.drawPath(it, fill)
            canvas.drawPath(it, ink)
        }
        blocks.forEach { block ->
            block.lines.forEachIndexed { index, line -> canvas.drawText(line, block.x, block.y + index * 36f, letters) }
        }
    }

    /** The page as a JPEG, like a source serves. */
    fun jpeg(): ByteArray {
        val bitmap = Bitmap.createBitmap(WIDTH, HEIGHT, Bitmap.Config.ARGB_8888)
        draw(Canvas(bitmap))
        return Buffer().also { bitmap.compress(Bitmap.CompressFormat.JPEG, 92, it.outputStream()) }.readByteArray()
    }

    companion object {
        const val WIDTH = 800
        const val HEIGHT = 1200
        const val OUTLINE_WIDTH = 4f

        private val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE }
        val ink = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.BLACK
            style = Paint.Style.STROKE
            strokeWidth = OUTLINE_WIDTH
        }
        private val letters = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.BLACK
            textSize = 30f
            typeface = Typeface.DEFAULT_BOLD
            textAlign = Paint.Align.CENTER
        }

        private fun oval(left: Float, top: Float, right: Float, bottom: Float) =
            Path().apply { addOval(RectF(left, top, right, bottom), Path.Direction.CW) }

        private fun cloud(centreX: Float, centreY: Float, width: Float, height: Float): Path {
            val path = oval(centreX - width / 2, centreY - height / 2, centreX + width / 2, centreY + height / 2)
            val puffs = 14
            val radius = min(width, height) / 6
            for (i in 0 until puffs) {
                val angle = 2 * PI * i / puffs
                val x = centreX + (width / 2 - radius / 2) * cos(angle).toFloat()
                val y = centreY + (height / 2 - radius / 2) * sin(angle).toFloat()
                path.op(Path().apply { addCircle(x, y, radius, Path.Direction.CW) }, Path.Op.UNION)
            }
            return path
        }

        /** A shouting bubble, its outline zigzagging between an inner and an outer oval. */
        private fun spiky(centreX: Float, centreY: Float, width: Float, height: Float): Path {
            val spikes = 18
            return Path().apply {
                for (i in 0 until spikes * 2) {
                    val angle = PI * i / spikes
                    val reach = if (i % 2 == 0) 1f else 0.78f
                    val x = centreX + width / 2 * reach * cos(angle).toFloat()
                    val y = centreY + height / 2 * reach * sin(angle).toFloat()
                    if (i == 0) moveTo(x, y) else lineTo(x, y)
                }
                close()
            }
        }

        private fun filled(color: Int, top: Float = 0f): (Canvas) -> Unit = { canvas ->
            canvas.drawColor(Color.WHITE)
            canvas.drawRect(0f, top, WIDTH.toFloat(), HEIGHT.toFloat(), Paint().apply { this.color = color })
            if (top > 0f) canvas.drawRect(0f, top, WIDTH.toFloat(), HEIGHT.toFloat(), ink)
        }

        val PAGES = listOf(
            DrawnPage(
                "joined",
                filled(Color.rgb(58, 58, 66)),
                listOf(oval(430f, 30f, 790f, 300f).apply { op(oval(300f, 230f, 700f, 560f), Path.Op.UNION) }),
                listOf(
                    Block(610f, 130f, "WHERE IS THE SINK?", "AND THE SOAP?"),
                    Block(500f, 360f, "HOW DO THEY", "EXPECT US TO WASH", "OUR HANDS?"),
                ),
            ),
            DrawnPage(
                "round",
                { canvas ->
                    canvas.drawColor(Color.WHITE)
                    canvas.drawRect(0f, 600f, 800f, 1200f, Paint().apply { color = Color.rgb(214, 186, 140) })
                    canvas.drawRect(0f, 600f, 800f, 1200f, ink)
                },
                listOf(oval(40f, -120f, 700f, 520f), oval(180f, 760f, 740f, 1180f)),
                listOf(
                    Block(370f, 180f, "WAIT, THAT'S NOT THE", "PART THAT REALLY", "MATTERS HERE, IS IT?"),
                    Block(460f, 900f, "WHY DID IT CHANGE?", "IS IT BECAUSE I", "OPENED THE DOOR", "JUST NOW?"),
                ),
            ),
            DrawnPage(
                "clouds",
                filled(Color.rgb(240, 222, 170), top = 520f),
                listOf(cloud(330f, 400f, 560f, 280f), cloud(470f, 200f, 440f, 260f)),
                listOf(
                    Block(470f, 160f, "IT'S BIGGER! WHY", "WOULD THEY MAKE", "THE BUGS BIGGER?"),
                    Block(300f, 420f, "THAT'S GROSS.", "THAT'S SO GROSS."),
                ),
            ),
            DrawnPage(
                "spiky",
                filled(Color.rgb(120, 160, 200)),
                listOf(spiky(400f, 600f, 700f, 520f)),
                listOf(Block(400f, 570f, "GET OUT OF", "MY HOUSE!")),
            ),
        )
    }
}
