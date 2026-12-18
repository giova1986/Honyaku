package eu.kanade.tachiyomi.ui.reader.translation

import eu.kanade.tachiyomi.ui.reader.setting.ReaderPreferences

/**
 * How the names and terms of one series are translated, so they read the same on every page. Kept as lines of
 * `original = translation` the user can edit, each with an optional `| note` on a character, such as their gender,
 * which language models follow and isn't put into the text, and lines of `speaker > listener = form` for how one
 * character addresses another, such as with tu or Lei in Italian, so it doesn't change from chapter to chapter.
 *
 * @property addresses the form of address, [INFORMAL] or [FORMAL] as models give it, by `speaker > listener`.
 */
data class Glossary(
    val terms: Map<String, String>,
    val notes: Map<String, String> = emptyMap(),
    val addresses: Map<String, String> = emptyMap(),
) {

    fun isEmpty(): Boolean = terms.isEmpty() && addresses.isEmpty()

    /**
     * [text] with each original term replaced by its translation, longest first so a name isn't split by a shorter
     * one inside it.
     */
    fun applyTo(text: String): String {
        return terms.keys.sortedByDescending { it.length }.fold(text) { result, original ->
            result.replace(original, terms.getValue(original))
        }
    }

    fun format(): String {
        val termLines = terms.entries.map { (original, translation) ->
            notes[original]?.let { "$original = $translation | $it" } ?: "$original = $translation"
        }
        val addressLines = addresses.entries.map { (pair, form) -> "$pair = $form" }
        return (termLines + addressLines).joinToString("\n")
    }

    /** At most [count] of the terms and of the forms of address, for a prompt with little room. */
    fun take(count: Int): Glossary {
        val kept = terms.entries.take(count).associate { it.toPair() }
        return Glossary(kept, notes.filterKeys { it in kept }, addresses.entries.take(count).associate { it.toPair() })
    }

    /** How a prompt introduces [format]'s lines. */
    fun promptIntro(): String = buildString {
        append("Always translate these names and terms as given, as original = translation")
        if (notes.isNotEmpty()) {
            append(", with a note on the character after | where known, such as $MALE for male or $FEMALE for ")
            append("female, which their lines and the lines about them must follow")
        }
        if (addresses.isNotEmpty()) {
            append(". Lines of speaker > listener = $INFORMAL or $FORMAL give the form of address a character uses ")
            append("with another, set earlier in this series, such as tu or Lei in Italian and du or Sie in German: ")
            append("keep it unless the story plainly changes how they stand with each other")
        }
        append(":\n")
    }

    companion object {
        val EMPTY = Glossary(emptyMap())

        /** The forms of address models give, for a language that tells a familiar you from a polite one. */
        const val INFORMAL = "informal"
        const val FORMAL = "formal"

        /** The notes for a character's gender, as models give it and the glossary shows it. */
        const val MALE = "♂"
        const val FEMALE = "♀"

        fun parse(text: String): Glossary {
            val terms = mutableMapOf<String, String>()
            val notes = mutableMapOf<String, String>()
            val addresses = mutableMapOf<String, String>()
            text.lineSequence().forEach { line ->
                val original = line.substringBefore('=', "").trim()
                val rest = line.substringAfter('=', "")
                val translation = rest.substringBefore('|').trim()
                if (original.isEmpty() || translation.isEmpty()) return@forEach
                if ('>' in original) {
                    addressKey(original.substringBefore('>'), original.substringAfter('>'))
                        ?.let { addresses[it] = translation }
                    return@forEach
                }
                terms[original] = translation
                rest.substringAfter('|', "").trim().takeIf { it.isNotEmpty() }?.let { notes[original] = it }
            }
            return Glossary(terms, notes, addresses)
        }

        /** How the glossary writes the pair of a [speaker] addressing a [listener], or null without both. */
        fun addressKey(speaker: String, listener: String): String? {
            if (speaker.isBlank() || listener.isBlank()) return null
            return "${speaker.trim()} > ${listener.trim()}"
        }

        /** The form of address a model answered, or null for none it should give. */
        fun addressForm(form: String): String? = form.trim().lowercase().takeIf { it == INFORMAL || it == FORMAL }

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
     * Adds the terms and forms of address of [found] [mangaId]'s glossary doesn't have yet, and the notes of the
     * terms it has without one, leaving the user's own translations, notes and forms as they are.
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
        val addresses = found.addresses
            .filterKeys { it !in glossary.addresses }
            .entries.take((MAX_ADDRESSES - glossary.addresses.size).coerceAtLeast(0))
            .associate { it.toPair() }
        if (added.isEmpty() && notes.isEmpty() && addresses.isEmpty()) return
        val learned = Glossary(terms, glossary.notes + notes, glossary.addresses + addresses)
        preferences.translationGlossary(mangaId).set(learned.format())
    }

    private companion object {
        /** Keeps the glossary readable and the Gemini prompt short. */
        const val MAX_TERMS = 200
        const val MAX_ADDRESSES = 100
    }
}
