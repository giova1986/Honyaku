package eu.kanade.tachiyomi.ui.reader.translation

import android.content.Context
import java.io.File

/**
 * Ids of the series with translated pages kept by [PageTranslator], which names each page "<mangaId>-…".
 * Blocking, so never call it on the main thread.
 */
fun translatedMangaIds(context: Context): Set<Long> {
    return File(context.filesDir, "translation/pages").list().orEmpty()
        .mapNotNullTo(HashSet()) { it.substringBefore('-').toLongOrNull() }
}
