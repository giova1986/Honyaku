package eu.kanade.tachiyomi.ui.reader.translation

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class LetteringMaskTest {

    private val width = 120
    private val height = 60
    private val page = rgb(180, 210, 230)
    private val white = rgb(255, 255, 255)
    private val black = rgb(0, 0, 0)
    private val everywhere = BooleanArray(width * height) { true }

    private fun rgb(red: Int, green: Int, blue: Int) = (0xFF shl 24) or (red shl 16) or (green shl 8) or blue

    private fun pixels(draw: (x: Int, y: Int) -> Int?) = IntArray(width * height) {
        draw(it % width, it / width) ?: page
    }

    /** Two letters 10 px tall at x 20 and 40, with a white halo 3 px wide around them when [halo]. */
    private fun letters(halo: Boolean) = pixels { x, y ->
        val letter = y in 20..29 && (x in 20..23 || x in 40..47)
        val around = y in 17..32 && (x in 17..26 || x in 37..50)
        when {
            letter -> black
            halo && around -> white
            else -> null
        }
    }

    @Test
    fun `letters in the ink are found`() {
        val found = inkLetters(letters(halo = true), width, everywhere, black, maxSide = 14, minSide = 3)
        assertTrue(found[25 * width + 21])
        assertTrue(found[25 * width + 44])
        assertFalse(found[18 * width + 18])
    }

    @Test
    fun `a line of the art in the ink is not a letter`() {
        val art = pixels { x, y -> if (y in 40..41 || (y in 20..29 && x in 20..23)) black else null }
        val found = inkLetters(art, width, everywhere, black, maxSide = 14, minSide = 3)
        assertFalse(found[40 * width + 60])
        assertTrue(found[25 * width + 21])
    }

    @Test
    fun `a letter running out of the lines is not taken`() {
        val lines = BooleanArray(width * height) { it % width < 42 }
        val found = inkLetters(letters(halo = false), width, lines, black, maxSide = 14, minSide = 3)
        assertTrue(found[25 * width + 21])
        assertFalse(found[25 * width + 41])
    }

    @Test
    fun `dots smaller than a letter are not taken`() {
        val dots = pixels { x, y -> if (x % 6 < 2 && y % 6 < 2) black else null }
        val found = inkLetters(dots, width, everywhere, black, maxSide = 14, minSide = 3)
        assertTrue(found.none { it })
    }

    @Test
    fun `a halo is told from the page`() {
        val pixels = letters(halo = true)
        val found = inkLetters(pixels, width, everywhere, black, maxSide = 14, minSide = 3)
        assertEquals(white, haloColor(pixels, width, found, everywhere, page))
    }

    @Test
    fun `letters without a halo have none`() {
        val pixels = letters(halo = false)
        val found = inkLetters(pixels, width, everywhere, black, maxSide = 14, minSide = 3)
        assertNull(haloColor(pixels, width, found, everywhere, page))
    }

    @Test
    fun `the colour around a hole is the page's`() {
        val pixels = letters(halo = true)
        val hole = BooleanArray(pixels.size) { pixels[it] != page }
        assertEquals(page, colorAround(pixels, width, hole))
    }
}
