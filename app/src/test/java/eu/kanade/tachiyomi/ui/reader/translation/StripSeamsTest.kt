package eu.kanade.tachiyomi.ui.reader.translation

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

class StripSeamsTest {

    @Test
    fun `takes the bubble cut at the top`() {
        assertEquals(310, seamDepth(listOf(2..300, 600..700), touch = 10, margin = 10, limit = 1000))
    }

    @Test
    fun `takes a bubble that starts before the cut bubble ends`() {
        assertEquals(510, seamDepth(listOf(0..300, 250..500, 800..900), touch = 10, margin = 10, limit = 1000))
    }

    @Test
    fun `leaves an image whose top has no text`() {
        assertEquals(0, seamDepth(listOf(40..300), touch = 10, margin = 10, limit = 1000))
    }

    @Test
    fun `leaves text running down too far`() {
        assertEquals(0, seamDepth(listOf(0..300, 290..995), touch = 10, margin = 10, limit = 1000))
    }
}
