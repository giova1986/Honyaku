package eu.kanade.presentation.manga

enum class DownloadAction {
    NEXT_1_CHAPTER,
    NEXT_5_CHAPTERS,
    NEXT_10_CHAPTERS,
    NEXT_25_CHAPTERS,
    UNREAD_CHAPTERS,
    BOOKMARKED_CHAPTERS,
}

enum class EditCoverAction {
    EDIT,
    DELETE,
    ADD_TO_LIBRARY,
}

enum class MangaScreenItem {
    INFO_BOX,
    TRANSLATION,
    ACTION_ROW,
    OVERVIEW,
    DESCRIPTION_WITH_TAG,
    CHAPTER_HEADER,
    CHAPTER,
}

/** How many chapters the series FAB menu downloads or translates at once. */
const val NEXT_CHAPTERS_COUNT = 5
