package eu.kanade.tachiyomi.ui.reader.translation

import eu.kanade.tachiyomi.ui.reader.setting.ReaderPreferences
import java.time.LocalDate
import java.time.ZoneId

/**
 * How many requests Gemini was sent today with each model, and the free tier's daily limit of a model once Gemini
 * named it in a refusal, for the user to see how much of the free quota is left. Gemini's days end at midnight
 * Pacific time.
 */
class GeminiUsage(private val preferences: ReaderPreferences) {

    /** [count] requests sent today with a model, out of [limit] a day when known. */
    data class Today(val count: Int, val limit: Int?) {
        val nearlyUsed: Boolean get() = limit != null && count >= limit * NEARLY_USED_SHARE
    }

    private val warned = mutableSetOf<String>()

    fun today(model: String): Today = todayOf(preferences.geminiUsage.get(), preferences.geminiDailyLimits.get(), model)

    /** Counts a request Gemini answered for [model]. */
    @Synchronized
    fun record(model: String) {
        val counts = countsOf(preferences.geminiUsage.get()).toMutableMap()
        counts[model.trim()] = (counts[model.trim()] ?: 0) + 1
        preferences.geminiUsage.set(formatCounts(counts))
    }

    /** Keeps the [dailyLimit] Gemini refused [model]'s requests for, which today's are then all used up. */
    @Synchronized
    fun refused(model: String, dailyLimit: Int) {
        val limits = pairsOf(preferences.geminiDailyLimits.get()).toMutableMap()
        limits[model.trim()] = dailyLimit
        preferences.geminiDailyLimits.set(limits.entries.joinToString("\n") { "${it.key}=${it.value}" })
        val counts = countsOf(preferences.geminiUsage.get()).toMutableMap()
        counts[model.trim()] = maxOf(counts[model.trim()] ?: 0, dailyLimit)
        preferences.geminiUsage.set(formatCounts(counts))
    }

    /** [model]'s use today the first time it nears its limit each day, for the user to be told once. */
    @Synchronized
    fun warning(model: String): Today? {
        val today = today(model).takeIf { it.nearlyUsed } ?: return null
        return today.takeIf { warned.add("${day()}-${model.trim()}") }
    }

    companion object {
        /** A share of the daily limit past which the user is told the quota is nearly used up. */
        private const val NEARLY_USED_SHARE = 0.9

        /** [model]'s use today from the [usage] and [limits] the preferences hold. */
        fun todayOf(usage: String, limits: String, model: String): Today {
            return Today(countsOf(usage)[model.trim()] ?: 0, pairsOf(limits)[model.trim()])
        }

        private fun day(): String = LocalDate.now(ZoneId.of("America/Los_Angeles")).toString()

        /** Today's counts in [usage], stored as the day on the first line and `model=count` after it. */
        private fun countsOf(usage: String): Map<String, Int> {
            val lines = usage.lines()
            if (lines.firstOrNull() != day()) return emptyMap()
            return pairsOf(lines.drop(1).joinToString("\n"))
        }

        private fun formatCounts(counts: Map<String, Int>): String {
            return (listOf(day()) + counts.entries.map { "${it.key}=${it.value}" }).joinToString("\n")
        }

        private fun pairsOf(text: String): Map<String, Int> {
            return text.lines().mapNotNull { line ->
                val value = line.substringAfterLast('=', "").toIntOrNull() ?: return@mapNotNull null
                line.substringBeforeLast('=') to value
            }.toMap()
        }
    }
}
