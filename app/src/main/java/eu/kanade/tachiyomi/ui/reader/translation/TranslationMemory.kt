package eu.kanade.tachiyomi.ui.reader.translation

import kotlinx.serialization.json.Json
import logcat.LogPriority
import tachiyomi.core.common.util.system.logcat
import java.io.File

/**
 * The lines translated in each series, kept in [directory] so a line that comes back, such as a catchphrase or a
 * greeting, reads the same in every chapter and isn't sent to an engine again.
 */
class TranslationMemory private constructor(private val directory: File) {

    private val series = HashMap<String, LinkedHashMap<String, String>>()

    /** How [mangaId]'s earlier chapters translated [original] into [to], or null when no line like it came up. */
    @Synchronized
    fun recall(mangaId: Long, to: String, original: String): String? {
        val key = keyOf(original) ?: return null
        return lines(mangaId, to)[key]
    }

    /**
     * Keeps the [translations] of [mangaId]'s lines into [to], as original to translation, over the ones kept
     * before only when [replace], as for the user's corrections, which an engine mustn't undo.
     */
    @Synchronized
    fun remember(mangaId: Long, to: String, translations: List<Pair<String, String>>, replace: Boolean = false) {
        val lines = lines(mangaId, to)
        var changed = false
        translations.forEach { (original, translation) ->
            val key = keyOf(original) ?: return@forEach
            val text = translation.trim()
            if (text.isEmpty() || text == original.trim() || (!replace && key in lines)) return@forEach
            // Removed first so a line seen again counts as the newest and is the last to be dropped
            if (lines.remove(key) != text) changed = true
            lines[key] = text
        }
        while (lines.size > MAX_LINES) {
            lines.remove(lines.keys.first())
            changed = true
        }
        if (changed) save(mangaId, to, lines)
    }

    /** Forgets [mangaId]'s lines, or every series' when null. */
    @Synchronized
    fun forget(mangaId: Long?) {
        if (mangaId == null) {
            series.clear()
            directory.deleteRecursively()
        } else {
            series.keys.removeAll { it.startsWith("$mangaId-") }
            directory.listFiles().orEmpty().filter { it.name.startsWith("$mangaId-") }.forEach(File::delete)
        }
    }

    private fun lines(mangaId: Long, to: String): LinkedHashMap<String, String> {
        return series.getOrPut("$mangaId-$to") {
            val file = fileOf(mangaId, to)
            val saved = try {
                if (file.exists()) Json.decodeFromString<Map<String, String>>(file.readText()) else emptyMap()
            } catch (e: Exception) {
                logcat(LogPriority.WARN, e) { "Could not read the translation memory of $mangaId" }
                emptyMap()
            }
            LinkedHashMap(saved)
        }
    }

    private fun save(mangaId: Long, to: String, lines: Map<String, String>) {
        try {
            directory.mkdirs()
            val file = fileOf(mangaId, to)
            val partial = File(directory, "${file.name}.tmp")
            partial.writeText(Json.encodeToString(lines))
            partial.renameTo(file)
        } catch (e: Exception) {
            logcat(LogPriority.WARN, e) { "Could not save the translation memory of $mangaId" }
        }
    }

    private fun fileOf(mangaId: Long, to: String) = File(directory, "$mangaId-$to.json")

    /**
     * [original] as OCR and engines vary it least, or null for a line too short to mean the same everywhere, such
     * as "Eh?" or a lone name.
     */
    private fun keyOf(original: String): String? {
        val key = original.lowercase().replace(SPACES, " ").trim()
        return key.takeIf { it.count(Char::isLetterOrDigit) >= MIN_LETTERS }
    }

    companion object {
        private val SPACES = Regex("\\s+")

        /** Keeps each series' file small enough to read at once. */
        private const val MAX_LINES = 3000
        private const val MIN_LETTERS = 8

        private val instances = HashMap<String, TranslationMemory>()

        /** The memory kept in [directory], one for every translator so their saves don't undo each other's. */
        @Synchronized
        fun of(directory: File): TranslationMemory {
            return instances.getOrPut(directory.path) { TranslationMemory(directory) }
        }
    }
}
