package eu.kanade.tachiyomi.util.chapter

import tachiyomi.domain.chapter.model.Chapter

/**
 * Returns a copy of the list with duplicate chapters removed, keeping [currentChapter], then the
 * [preferredScanlator]'s chapters, then those of [currentChapter]'s scanlator.
 */
fun List<Chapter>.removeDuplicates(currentChapter: Chapter, preferredScanlator: String = ""): List<Chapter> {
    return groupBy { it.chapterNumber }
        .map { (_, chapters) ->
            chapters.find { it.id == currentChapter.id }
                ?: chapters.find { preferredScanlator.isNotEmpty() && it.scanlator == preferredScanlator }
                ?: chapters.find { it.scanlator == currentChapter.scanlator }
                ?: chapters.first()
        }
}
