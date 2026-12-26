package eu.kanade.tachiyomi.ui.reader.translation

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

class SplitTextTest {

    @Test
    fun `splits between sentences as the lines share out`() {
        val text = "In realtà, Mizuki Haruka era una mia compagna di classe al liceo! Eravamo molto amici, davvero!"
        assertEquals(
            listOf(
                "In realtà, Mizuki Haruka era una mia compagna di classe al liceo!",
                "Eravamo molto amici, davvero!",
            ),
            splitText(text, listOf(3f, 1f)),
        )
    }

    @Test
    fun `splits one sentence between words`() {
        assertEquals(
            listOf("Ho sentito che", "sposerà un altro vip!"),
            splitText("Ho sentito che sposerà un altro vip!", listOf(1f, 1f)),
        )
    }

    @Test
    fun `gives every part some text`() {
        val parts = splitText("Eh? Sì. No!", listOf(10f, 1f, 1f))
        assertEquals(listOf("Eh?", "Sì.", "No!"), parts)
    }

    @Test
    fun `keeps every word`() {
        val text = "Uno due tre quattro cinque sei sette"
        assertEquals(text, splitText(text, listOf(2f, 5f, 1f)).joinToString(" "))
    }
}
