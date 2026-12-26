package eu.kanade.tachiyomi.ui.reader.translation

import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import kotlin.math.abs
import kotlin.random.Random

class PatternFillTest {

    private val width = 200
    private val height = 100

    /** Letter-like strokes: bars across the middle and one down through them. */
    private val hole = BooleanArray(width * height) { index ->
        val x = index % width
        val y = index / width
        (y in 40..60 && x / 9 % 2 == 0 && x in 30..170) || (x in 95..103 && y in 20..80)
    }

    private fun rgb(red: Int, green: Int, blue: Int) =
        (0xFF shl 24) or (red.coerceIn(0, 255) shl 16) or (green.coerceIn(0, 255) shl 8) or blue.coerceIn(0, 255)

    /** How far off the filled hole is from [original], on average per channel. */
    private fun fill(original: IntArray): Int? {
        val pixels = original.copyOf()
        hole.indices.filter { hole[it] }.forEach { pixels[it] = rgb(0, 0, 0) }
        if (!fillFromPattern(pixels, width, hole)) return null
        val errors = hole.indices.filter {
            hole[it]
        }.map { abs((pixels[it] shr 8 and 0xFF) - (original[it] shr 8 and 0xFF)) }
        return errors.average().toInt()
    }

    private fun page(noise: Int, color: (Int, Int) -> Int): IntArray {
        val random = Random(1)
        return IntArray(width * height) { index ->
            val c = color(index % width, index / width)
            val n = random.nextInt(-noise, noise + 1)
            rgb((c shr 16 and 0xFF) + n, (c shr 8 and 0xFF) + n, (c and 0xFF) + n)
        }
    }

    @Test
    fun `flat colour`() {
        assertTrue(fill(page(3) { _, _ -> rgb(230, 240, 250) })!! <= 4)
    }

    @Test
    fun `smooth shade`() {
        assertTrue(fill(page(2) { x, y -> rgb(255 - y, 255 - x / 2, 200) })!! <= 4)
    }

    @Test
    fun `screentone dots`() {
        val tone = page(4) { x, y ->
            val dx = x % 7 - 3
            val dy = y % 7 - 3
            if (dx * dx + dy * dy <= 2) rgb(60, 60, 60) else rgb(255, 255, 255)
        }
        assertTrue(fill(tone)!! <= 4)
    }

    @Test
    fun `slanted screentone`() {
        val tone = page(4) { x, y ->
            val u = (x + y) % 10 - 5
            val v = (x - y + 1000) % 10 - 5
            if (u * u + v * v <= 4) rgb(80, 80, 80) else rgb(250, 250, 250)
        }
        assertTrue(fill(tone)!! <= 4)
    }

    @Test
    fun `leaves drawn art to the model`() {
        val random = Random(5)
        assertFalse(
            fill(
                IntArray(width * height) {
                    rgb(random.nextInt(256), random.nextInt(256), random.nextInt(256))
                },
            ) !=
                null,
        )
    }
}
