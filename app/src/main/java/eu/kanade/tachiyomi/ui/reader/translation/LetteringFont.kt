package eu.kanade.tachiyomi.ui.reader.translation

import androidx.annotation.FontRes
import eu.kanade.tachiyomi.R

/**
 * The fonts translations can be lettered in, all under the SIL Open Font License, by the names they go by.
 */
enum class LetteringFont(@FontRes val font: Int, val title: String) {
    COMIC_NEUE(R.font.comic_neue_bold, "Comic Neue"),
    MALI(R.font.mali_bold, "Mali"),
    KALAM(R.font.kalam_bold, "Kalam"),
}
