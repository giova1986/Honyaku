package eu.kanade.tachiyomi.ui.reader.translation

import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import kotlin.math.abs
import kotlin.random.Random

/**
 * Draws pages that each mix at random, from [seed], what bubbles come in: shapes, tails, joined pairs, fills (white,
 * tinted, screentone, gradient, see-through, black), typefaces, text size, loose text over the art and the art
 * behind them. The same seed always draws the same page, so a score that moves comes from the code.
 */
object SyntheticPages {

    fun page(seed: Int): DrawnPage {
        val random = Random(seed)
        val textSize = random.nextInt(20, 36).toFloat()
        val typeface = TYPEFACES.random(random)
        val letters = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            this.textSize = textSize
            this.typeface = typeface
        }
        val spacing = textSize * DrawnPage.LINE_SPACING
        val taken = mutableListOf<RectF>()
        val bubbles = mutableListOf<DrawnPage.Bubble>()
        val blocks = mutableListOf<DrawnPage.Block>()
        val tags = mutableSetOf<String>()
        val wanted = random.nextInt(1, 5)
        var tries = 0

        fun lines() = List(random.nextInt(1, 5)) { line(random) }

        /** Where a box of [width] by [height] fits clear of the rest, or null. */
        fun place(width: Float, height: Float): RectF? {
            if (width > DrawnPage.WIDTH - 2 * MARGIN || height > DrawnPage.HEIGHT - 2 * MARGIN) return null
            val left = random.nextFloat(MARGIN, DrawnPage.WIDTH - MARGIN - width)
            val top = random.nextFloat(MARGIN, DrawnPage.HEIGHT - MARGIN - height)
            val bounds = RectF(left, top, left + width, top + height)
            if (taken.any { RectF.intersects(it, RectF(bounds).apply { inset(-GAP, -GAP) }) }) return null
            taken += bounds
            return bounds
        }

        fun block(lines: List<String>, centreX: Float, centreY: Float, color: Int, loose: Boolean = false) {
            val firstBaseline = centreY - (lines.size - 1) * spacing / 2 + textSize * BASELINE_DROP
            blocks += DrawnPage.Block(centreX, firstBaseline, *lines.toTypedArray(), color = color, loose = loose)
        }

        while (bubbles.size + blocks.count { it.loose } < wanted && tries++ < MAX_TRIES) {
            val lines = lines()
            val textWidth = lines.maxOf { letters.measureText(it) }
            val textHeight = lines.size * spacing
            if (random.nextFloat() < LOOSE_SHARE) {
                val bounds = place(textWidth + textSize * 2, textHeight + textSize * 2) ?: continue
                block(lines, bounds.centerX(), bounds.centerY(), Color.BLACK, loose = true)
                tags += "loose text"
                continue
            }
            val kind = Kind.entries.random(random)
            val width = textWidth * random.nextFloat(kind.minRoom, kind.minRoom + 0.4f) + textSize
            val height = textHeight * random.nextFloat(kind.minRoom, kind.minRoom + 0.5f) + textSize
            val (fill, ink) = fill(random)
            val fillTag = "fill " + when {
                fill == null -> "see-through"
                fill === DrawnPage.white -> "white"
                ink == Color.WHITE -> "black"
                fill.shader is BitmapShader -> "screentone"
                fill.shader != null -> "gradient"
                else -> "tinted"
            }
            if (kind == Kind.OVAL && random.nextFloat() < JOINED_SHARE) {
                // A second bubble overlapping the first, as one speaker's two breaths
                val second = lines()
                val secondWidth = second.maxOf { letters.measureText(it) } * 1.6f + textSize
                val secondHeight = second.size * spacing * 1.7f + textSize
                val shiftX = width * random.nextFloat(0.3f, 0.6f) * if (random.nextBoolean()) 1 else -1
                val shiftY = height * 0.75f
                val pairWidth = maxOf(width / 2 + secondWidth / 2 + abs(shiftX), width, secondWidth)
                val bounds = place(pairWidth, height / 2 + shiftY + secondHeight / 2) ?: continue
                val firstX = if (shiftX > 0) bounds.left + width / 2 else bounds.right - width / 2
                val first = RectF(firstX - width / 2, bounds.top, firstX + width / 2, bounds.top + height)
                val secondX = firstX + shiftX
                val secondY = first.centerY() + shiftY
                val other = RectF(
                    secondX - secondWidth / 2,
                    secondY - secondHeight / 2,
                    secondX + secondWidth / 2,
                    secondY + secondHeight / 2,
                )
                val path = Kind.OVAL.draw(first).apply { op(Kind.OVAL.draw(other), Path.Op.UNION) }
                bubbles += DrawnPage.Bubble(path, fill)
                block(lines, first.centerX(), first.centerY(), ink)
                block(second, other.centerX(), other.centerY(), ink)
                tags += listOf("joined", fillTag)
                continue
            }
            val tail = kind.tailed && random.nextBoolean()
            val bounds = place(width, height + if (tail) height * TAIL else 0f) ?: continue
            val body = RectF(bounds.left, bounds.top, bounds.right, bounds.top + height)
            val path = kind.draw(body)
            if (tail) path.op(tail(body, random), Path.Op.UNION)
            bubbles += DrawnPage.Bubble(path, fill)
            block(lines, body.centerX(), body.centerY(), ink)
            tags += listOf(kind.name.lowercase(), fillTag)
            if (tail) tags += "tail"
        }
        val (background, backgroundTag) = background(random)
        tags += backgroundTag
        return DrawnPage("synthetic_$seed", background, bubbles, blocks, textSize, typeface, tags)
    }

    private enum class Kind(val minRoom: Float, val tailed: Boolean) {
        OVAL(1.5f, true) {
            override fun draw(bounds: RectF) = DrawnPage.oval(bounds.left, bounds.top, bounds.right, bounds.bottom)
        },
        BOX(1.15f, false) {
            override fun draw(bounds: RectF) = Path().apply {
                val radius = minOf(bounds.width(), bounds.height()) * 0.12f
                addRoundRect(bounds, radius, radius, Path.Direction.CW)
            }
        },
        CLOUD(1.6f, false) {
            override fun draw(bounds: RectF) =
                DrawnPage.cloud(bounds.centerX(), bounds.centerY(), bounds.width(), bounds.height())
        },
        SPIKY(1.8f, false) {
            override fun draw(bounds: RectF) =
                DrawnPage.spiky(bounds.centerX(), bounds.centerY(), bounds.width(), bounds.height())
        },
        ;

        abstract fun draw(bounds: RectF): Path
    }

    /** A pointer from the bottom of [body] towards the speaker. */
    private fun tail(body: RectF, random: Random): Path {
        val baseX = body.centerX() + body.width() * random.nextFloat(-0.25f, 0.25f)
        val baseY = body.bottom - body.height() * 0.15f
        val half = body.width() * 0.06f
        val tipX = baseX + body.width() * random.nextFloat(-0.3f, 0.3f)
        val tipY = body.bottom + body.height() * TAIL
        return Path().apply {
            moveTo(baseX - half, baseY)
            lineTo(tipX, tipY)
            lineTo(baseX + half, baseY)
            close()
        }
    }

    /** How a bubble is filled, or null for a see-through one, and the colour its lines are lettered in. */
    private fun fill(random: Random): Pair<Paint?, Int> {
        val roll = random.nextFloat()
        val fill = when {
            roll < 0.4f -> DrawnPage.white
            roll < 0.55f -> Paint(Paint.ANTI_ALIAS_FLAG).apply { color = randomColor(random, light = true) }
            roll < 0.7f -> Paint(Paint.ANTI_ALIAS_FLAG).apply { shader = toneShader(random) }
            roll < 0.82f -> Paint(Paint.ANTI_ALIAS_FLAG).apply {
                shader = LinearGradient(
                    0f,
                    random.nextFloat(0f, DrawnPage.HEIGHT / 2f),
                    0f,
                    random.nextFloat(DrawnPage.HEIGHT / 2f, DrawnPage.HEIGHT.toFloat()),
                    Color.WHITE,
                    randomColor(random, light = true),
                    Shader.TileMode.CLAMP,
                )
            }
            roll < 0.92f -> null
            else -> return Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.rgb(20, 20, 24) } to Color.WHITE
        }
        return fill to Color.BLACK
    }

    /** Printed dots in a light grey, as manga shades bubbles with. */
    private fun toneShader(random: Random): Shader {
        val step = random.nextInt(5, 10)
        val tile = Bitmap.createBitmap(step, step, Bitmap.Config.ARGB_8888)
        Canvas(tile).apply {
            drawColor(Color.WHITE)
            drawCircle(
                step / 2f,
                step / 2f,
                step * random.nextFloat(0.15f, 0.3f),
                Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.rgb(150, 150, 150) },
            )
        }
        return BitmapShader(tile, Shader.TileMode.REPEAT, Shader.TileMode.REPEAT)
    }

    private fun background(random: Random): Pair<(Canvas) -> Unit, String> {
        val seed = random.nextInt()
        val kind = random.nextInt(BACKGROUNDS.size)
        val draw: (Canvas) -> Unit = when (kind) {
            0 -> { canvas -> canvas.drawColor(Color.WHITE) }
            1 -> { canvas -> canvas.drawColor(Color.rgb(40 + Math.floorMod(seed, 40), 40, 50)) }
            2 -> { canvas -> gradient(canvas, Random(seed)) }
            3 -> { canvas -> screentone(canvas, Random(seed)) }
            else -> { canvas -> scribbles(canvas, Random(seed)) }
        }
        return draw to "page ${BACKGROUNDS[kind]}"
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

    /** A line in capitals, as most comics letter, or now and then in sentence case. */
    private fun line(random: Random): String {
        val line = LINES.random(random)
        if (random.nextFloat() >= SENTENCE_CASE_SHARE) return line
        return line.lowercase().replaceFirstChar { it.uppercase() }.replace("i'm", "I'm").replace(" i ", " I ")
    }

    private fun Random.nextFloat(from: Float, until: Float) = from + nextFloat() * (until - from)

    private const val MAX_TRIES = 60
    private const val MARGIN = 20f
    private const val GAP = 16f
    private const val BASELINE_DROP = 0.35f
    private const val TAIL = 0.35f
    private const val LOOSE_SHARE = 0.12f
    private const val JOINED_SHARE = 0.3f
    private const val SENTENCE_CASE_SHARE = 0.2f

    private val BACKGROUNDS = listOf("white", "dark", "gradient", "screentone", "art")

    private val TYPEFACES = listOf(
        Typeface.DEFAULT_BOLD,
        Typeface.create(Typeface.SANS_SERIF, Typeface.NORMAL),
        Typeface.create(Typeface.SERIF, Typeface.BOLD),
        Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD_ITALIC),
        Typeface.create("sans-serif-condensed", Typeface.BOLD),
    )

    private val LINES = listOf(
        "WHERE ARE YOU GOING?", "WAIT FOR ME!", "I TOLD YOU SO.", "THAT'S NOT FAIR!", "DID YOU HEAR THAT?",
        "WE HAVE TO RUN", "IT'S TOO LATE", "LOOK OUT!", "WHO ARE YOU?", "I DON'T KNOW", "COME BACK HERE",
        "THIS IS BAD", "KEEP MOVING", "HOLD ON A SECOND", "WHAT HAPPENED?", "I CAN'T SEE", "OVER THERE!",
        "TRUST ME", "NOT AGAIN...", "LET'S GO HOME", "YOU'RE KIDDING", "HOW DID IT GET IN?", "STOP IT!",
        "SOMEONE HELP!", "IT WAS HIM", "MAYBE TOMORROW", "I'M SO HUNGRY", "THE DOOR IS OPEN",
    )
}
