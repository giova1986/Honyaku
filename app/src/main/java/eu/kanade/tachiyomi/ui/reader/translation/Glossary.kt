package eu.kanade.tachiyomi.ui.reader.translation

import eu.kanade.tachiyomi.ui.reader.setting.ReaderPreferences

/**
 * How the names and terms of one series are translated, so they read the same on every page. Kept as lines of
 * `original = translation` the user can edit, each with an optional `| note` on a character, such as their gender,
 * which language models follow and isn't put into the text.
 */
data class Glossary(val terms: Map<String, String>, val notes: Map<String, String> = emptyMap()) {

    /**
     * [text] with each original term replaced by its translation, longest first so a name isn't split by a shorter
     * one inside it.
     */
    fun applyTo(text: String): String {
        return terms.keys.sortedByDescending { it.length }.fold(text) { result, original ->
            result.replace(original, terms.getValue(original))
        }
    }

    fun format(): String = terms.entries.joinToString("\n") { (original, translation) ->
        notes[original]?.let { "$original = $translation | $it" } ?: "$original = $translation"
    }

    /** At most [count] of the terms, for a prompt with little room. */
    fun take(count: Int): Glossary {
        val kept = terms.entries.take(count).associate { it.toPair() }
        return Glossary(kept, notes.filterKeys { it in kept })
    }

    /** How a prompt introduces [format]'s lines. */
    fun promptIntro(): String = buildString {
        append("Always translate these names and terms as given, as original = translation")
        if (notes.isNotEmpty()) {
            append(", with a note on the character after | where known, such as $MALE for male or $FEMALE for ")
            append("female, which their lines and the lines about them must follow")
        }
        append(":\n")
    }

    companion object {
        val EMPTY = Glossary(emptyMap())

        /** The notes for a character's gender, as models give it and the glossary shows it. */
        const val MALE = "♂"
        const val FEMALE = "♀"

        fun parse(text: String): Glossary {
            val terms = mutableMapOf<String, String>()
            val notes = mutableMapOf<String, String>()
            text.lineSequence().forEach { line ->
                val original = line.substringBefore('=', "").trim()
                val rest = line.substringAfter('=', "")
                val translation = rest.substringBefore('|').trim()
                if (original.isEmpty() || translation.isEmpty()) return@forEach
                terms[original] = translation
                rest.substringAfter('|', "").trim().takeIf { it.isNotEmpty() }?.let { notes[original] = it }
            }
            return Glossary(terms, notes)
        }

        /** The note for a gender a model answered, as "male" or "female". */
        fun genderNote(gender: String): String? = when (gender.trim().lowercase()) {
            "male" -> MALE
            "female" -> FEMALE
            else -> null
        }
    }
}

/**
 * The glossary of each series, which translation adds the names it finds to.
 */
class SeriesGlossaries(private val preferences: ReaderPreferences) {

    fun of(mangaId: Long): Glossary = Glossary.parse(preferences.translationGlossary(mangaId).get())

    /**
     * Adds the terms of [found] [mangaId]'s glossary doesn't have yet, and the notes of the terms it has without
     * one, leaving the user's own translations and notes as they are.
     */
    @Synchronized
    fun learn(mangaId: Long, found: Glossary) {
        val glossary = of(mangaId)
        val added = found.terms
            .filterKeys { it.isNotBlank() && it !in glossary.terms }
            .filterValues { it.isNotBlank() }
            .entries.take((MAX_TERMS - glossary.terms.size).coerceAtLeast(0))
            .associate { it.key.trim() to it.value.trim() }
        val terms = glossary.terms + added
        val notes = found.notes.filterKeys { it in terms && it !in glossary.notes }
        if (added.isEmpty() && notes.isEmpty()) return
        preferences.translationGlossary(mangaId).set(Glossary(terms, glossary.notes + notes).format())
    }

    private companion object {
        /** Keeps the glossary readable and the Gemini prompt short. */
        const val MAX_TERMS = 200
    }
}
