package eu.kanade.tachiyomi.ui.reader.translation

import android.graphics.BitmapFactory
import android.graphics.Rect
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Gives the generated pages' texts boxes as rough as Gemini's, around the first line alone and off to one side, and
 * checks that [onReadLines] puts each back on all the lines ML Kit reads for it, so none is left on the page.
 */
@RunWith(AndroidJUnit4::class)
class ReadLinesTest {

    private val mlKit = MlKitTextTranslator()

    @After
    fun close() = mlKit.close()

    @Test
    fun roughBoxesTakeAllTheirLines() {
        var blocks = 0
        val wrong = mutableListOf<String>()
        for (seed in 1..PAGES) {
            val jpeg = SyntheticPages.page(seed).jpeg()
            val read = mlKit.read(BitmapFactory.decodeByteArray(jpeg, 0, jpeg.size), TranslationSource.ENGLISH)
                .filter { it.lines.size >= 2 }
            val rough = read.map { text ->
                val first = text.lines.first()
                val shift = first.height() / 3
                TranslatedText(bounds = Rect(first).apply { offset(shift, shift) }, text = text.original)
            }
            onReadLines(rough, read).zip(read).forEach { (placed, text) ->
                blocks++
                if (placed.lines.toSet() != text.lines.toSet()) {
                    wrong += "page $seed: ${text.original.replace("\n", " / ")}: ${placed.lines.size} of " +
                        "${text.lines.size} lines"
                }
            }
        }
        assertTrue("no blocks of two lines or more were read", blocks > 0)
        assertTrue(
            "${wrong.size} of $blocks texts kept lines off or took others':\n${wrong.joinToString("\n")}",
            wrong.size <= blocks * MAX_WRONG_SHARE,
        )
    }

    @Test
    fun textRunningIntoTheNextBubbleIsSplit() {
        val upper = Rect(400, 100, 700, 400)
        val lower = Rect(100, 350, 450, 600)
        val lines = listOf(Rect(450, 150, 650, 180), Rect(450, 190, 650, 220), Rect(450, 230, 650, 260)) +
            Rect(150, 450, 400, 480)
        val translation = TranslatedText(
            bounds = Rect(150, 150, 650, 480),
            text = "In realtà era una mia compagna di classe al liceo! Eravamo molto amici!",
            original = "ACTUALLY, SHE WAS MY CLASSMATE BACK IN HIGH SCHOOL! WE WERE GOOD FRIENDS!",
            lines = lines,
        )
        val parts = acrossBubbles(translation, listOf(upper, lower))
        assertEquals(listOf(lines.take(3), lines.drop(3)), parts.map { it.lines })
        assertEquals(
            listOf("In realtà era una mia compagna di classe al liceo!", "Eravamo molto amici!"),
            parts.map {
                it.text
            },
        )
    }

    private companion object {
        const val PAGES = 30

        /** ML Kit's own blocks sometimes run two bubbles together, where a line rightly goes to the other text. */
        const val MAX_WRONG_SHARE = 0.1f
    }
}
