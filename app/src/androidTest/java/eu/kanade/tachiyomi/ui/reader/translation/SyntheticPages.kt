package eu.kanade.tachiyomi.ui.reader.translation

import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import kotlin.random.Random

/**
 * Draws pages that each mix at random, from [seed], what bubbles come in: shapes, sizes, how many to a page, text
 * size and the art behind them. The same seed always draws the same page, so a score that moves comes from the code.
 */
object SyntheticPages {

    fun page(seed: Int): DrawnPage {
        val random = Random(seed)
        val textSize = random.nextInt(22, 36).toFloat()
        val letters = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            this.textSize = textSize
            typeface = Typeface.DEFAULT_BOLD
        }
        val spacing = textSize * DrawnPage.LINE_SPACING
        val taken = mutableListOf<RectF>()
        val bubbles = mutableListOf<Path>()
        val blocks = mutableListOf<DrawnPage.Block>()
        val wanted = random.nextInt(1, 5)
        var tries = 0
        while (bubbles.size < wanted && tries++ < MAX_TRIES) {
            val lines = List(random.nextInt(1, 5)) { LINES.random(random) }
            val textWidth = lines.maxOf { letters.measureText(it) }
            val textHeight = lines.size * spacing
            val kind = Kind.entries.random(random)
            val width = textWidth * random.nextFloat(kind.minRoom, kind.minRoom + 0.4f) + textSize
            val height = textHeight * random.nextFloat(kind.minRoom, kind.minRoom + 0.5f) + textSize
            if (width > DrawnPage.WIDTH - 2 * MARGIN || height > DrawnPage.HEIGHT - 2 * MARGIN) continue
            val left = random.nextFloat(MARGIN, DrawnPage.WIDTH - MARGIN - width)
            val top = random.nextFloat(MARGIN, DrawnPage.HEIGHT - MARGIN - height)
            val bounds = RectF(left, top, left + width, top + height)
            if (taken.any { RectF.intersects(it, RectF(bounds).apply { inset(-GAP, -GAP) }) }) continue
            taken += bounds
            bubbles += kind.draw(bounds)
            val firstBaseline = bounds.centerY() - (lines.size - 1) * spacing / 2 + textSize * BASELINE_DROP
            blocks += DrawnPage.Block(bounds.centerX(), firstBaseline, *lines.toTypedArray())
        }
        return DrawnPage("synthetic_$seed", background(random), bubbles, blocks, textSize)
    }

    private enum class Kind(val minRoom: Float) {
        OVAL(1.5f) {
            override fun draw(bounds: RectF) = DrawnPage.oval(bounds.left, bounds.top, bounds.right, bounds.bottom)
        },
        BOX(1.15f) {
            override fun draw(bounds: RectF) = Path().apply {
                val radius = minOf(bounds.width(), bounds.height()) * 0.12f
                addRoundRect(bounds, radius, radius, Path.Direction.CW)
            }
        },
        CLOUD(1.6f) {
            override fun draw(bounds: RectF) =
                DrawnPage.cloud(bounds.centerX(), bounds.centerY(), bounds.width(), bounds.height())
        },
        SPIKY(1.8f) {
            override fun draw(bounds: RectF) =
                DrawnPage.spiky(bounds.centerX(), bounds.centerY(), bounds.width(), bounds.height())
        },
        ;

        abstract fun draw(bounds: RectF): Path
    }

    private fun background(random: Random): (Canvas) -> Unit {
        val seed = random.nextInt()
        return when (random.nextInt(5)) {
            0 -> { canvas -> canvas.drawColor(Color.WHITE) }
            1 -> { canvas -> canvas.drawColor(Color.rgb(40 + Math.floorMod(seed, 40), 40, 50)) }
            2 -> { canvas -> gradient(canvas, Random(seed)) }
            3 -> { canvas -> screentone(canvas, Random(seed)) }
            else -> { canvas -> scribbles(canvas, Random(seed)) }
        }
    }

    private fun gradient(canvas: Canvas, random: Random) {
        val paint = Paint().apply {
            shader = LinearGradient(
                0f,
                0f,
                DrawnPage.WIDTH.toFloat(),
                DrawnPage.HEIGHT.toFloat(),
                randomColor(random),
                randomColor(random),
                Shader.TileMode.CLAMP,
            )
        }
        canvas.drawPaint(paint)
    }

    /** Printed dots, as manga shades with. */
    private fun screentone(canvas: Canvas, random: Random) {
        canvas.drawColor(Color.WHITE)
        val step = random.nextInt(6, 12).toFloat()
        val dot = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.rgb(60, 60, 60) }
        val radius = step * random.nextFloat(0.15f, 0.35f)
        var y = 0f
        while (y < DrawnPage.HEIGHT) {
            var x = 0f
            while (x < DrawnPage.WIDTH) {
                canvas.drawCircle(x, y, radius, dot)
                x += step
            }
            y += step
        }
    }

    /** Ink strokes and shapes standing in for drawn art, with panel borders. */
    private fun scribbles(canvas: Canvas, random: Random) {
        canvas.drawColor(randomColor(random, light = true))
        val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
        repeat(random.nextInt(20, 60)) {
            stroke.color = randomColor(random)
            stroke.strokeWidth = random.nextFloat(1f, 8f)
            val x = random.nextFloat(0f, DrawnPage.WIDTH.toFloat())
            val y = random.nextFloat(0f, DrawnPage.HEIGHT.toFloat())
            if (random.nextBoolean()) {
                canvas.drawLine(x, y, x + random.nextFloat(-300f, 300f), y + random.nextFloat(-300f, 300f), stroke)
            } else {
                canvas.drawCircle(x, y, random.nextFloat(10f, 120f), stroke)
            }
        }
        val border = Paint().apply {
            style = Paint.Style.STROKE
            strokeWidth = 6f
        }
        val split = random.nextFloat(0.3f, 0.7f) * DrawnPage.HEIGHT
        canvas.drawRect(10f, 10f, DrawnPage.WIDTH - 10f, split - 10f, border)
        canvas.drawRect(10f, split + 10f, DrawnPage.WIDTH - 10f, DrawnPage.HEIGHT - 10f, border)
    }

    private fun randomColor(random: Random, light: Boolean = false): Int {
        val low = if (light) 170 else 0
        return Color.rgb(random.nextInt(low, 256), random.nextInt(low, 256), random.nextInt(low, 256))
    }

    private fun Random.nextFloat(from: Float, until: Float) = from + nextFloat() * (until - from)

    private const val MAX_TRIES = 40
    private const val MARGIN = 20f
    private const val GAP = 16f
    private const val BASELINE_DROP = 0.35f

    private val LINES = listOf(
        "WHERE ARE YOU GOING?", "WAIT FOR ME!", "I TOLD YOU SO.", "THAT'S NOT FAIR!", "DID YOU HEAR THAT?",
        "WE HAVE TO RUN", "IT'S TOO LATE", "LOOK OUT!", "WHO ARE YOU?", "I DON'T KNOW", "COME BACK HERE",
        "THIS IS BAD", "KEEP MOVING", "HOLD ON A SECOND", "WHAT HAPPENED?", "I CAN'T SEE", "OVER THERE!",
        "TRUST ME", "NOT AGAIN...", "LET'S GO HOME", "YOU'RE KIDDING", "HOW DID IT GET IN?", "STOP IT!",
        "SOMEONE HELP!", "IT WAS HIM", "MAYBE TOMORROW", "I'M SO HUNGRY", "THE DOOR IS OPEN",
    )
}
