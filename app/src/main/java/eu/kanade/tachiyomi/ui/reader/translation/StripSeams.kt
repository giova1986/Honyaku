package eu.kanade.tachiyomi.ui.reader.translation

/**
 * How many rows at the top of a webtoon's image hold text that runs on from the image above, given the rows each
 * text found there [spans]: those starting within [touch] rows of the top, and those starting before where they end,
 * each ending [margin] rows lower. 0 when none starts there, or when they run on to [limit], as a cut there would
 * cut text again.
 */
internal fun seamDepth(spans: List<IntRange>, touch: Int, margin: Int, limit: Int): Int {
    var depth = 0
    var reach = touch
    while (true) {
        val bottom = spans.filter { it.first < reach }.maxOfOrNull { it.last + margin } ?: break
        if (bottom <= depth) break
        depth = bottom
        reach = bottom
    }
    return if (depth >= limit) 0 else depth
}
