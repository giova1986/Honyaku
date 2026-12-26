package eu.kanade.tachiyomi.ui.reader.viewer

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class PanelsTest {

    private val width = 300
    private val height = 450

    private fun page(background: Int, vararg panels: Panel): IntArray {
        val grey = IntArray(width * height) { background }
        for (panel in panels) {
            for (y in panel.top..<panel.bottom) {
                for (x in panel.left..<panel.right) {
                    val border =
                        x - panel.left < 3 || panel.right - x <= 3 || y - panel.top < 3 || panel.bottom - y <= 3
                    grey[y * width + x] = if (border) 255 - background else 128
                }
            }
        }
        return grey
    }

    private val topLeft = Panel(10, 10, 145, 220)
    private val topRight = Panel(155, 10, 290, 220)
    private val bottomLeft = Panel(10, 230, 145, 440)
    private val bottomRight = Panel(155, 230, 290, 440)

    @Test
    fun `reads a grid left to right then down`() {
        val grey = page(255, topLeft, topRight, bottomLeft, bottomRight)
        assertEquals(
            listOf(topLeft, topRight, bottomLeft, bottomRight),
            Panels.find(grey, width, height, rightToLeft = false),
        )
    }

    @Test
    fun `reads a manga grid right to left`() {
        val grey = page(255, topLeft, topRight, bottomLeft, bottomRight)
        assertEquals(
            listOf(topRight, topLeft, bottomRight, bottomLeft),
            Panels.find(grey, width, height, rightToLeft = true),
        )
    }

    @Test
    fun `finds panels on black gutters`() {
        val wide = Panel(10, 10, 290, 220)
        val grey = page(0, wide, bottomLeft, bottomRight)
        assertEquals(listOf(wide, bottomLeft, bottomRight), Panels.find(grey, width, height, rightToLeft = false))
    }

    @Test
    fun `leaves a page of one panel alone`() {
        val grey = page(255, Panel(10, 10, 290, 440))
        assertTrue(Panels.find(grey, width, height, rightToLeft = false).isEmpty())
    }

    @Test
    fun `keeps a page number with the panel above it`() {
        val grey = page(255, topLeft, topRight, Panel(10, 230, 290, 425), Panel(145, 432, 155, 440))
        val panels = Panels.find(grey, width, height, rightToLeft = false)
        assertEquals(3, panels.size)
        assertEquals(440, panels.last().bottom)
    }
}
