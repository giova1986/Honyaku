package eu.kanade.tachiyomi.ui.reader.translation

import android.graphics.Bitmap
import android.graphics.Rect
import kotlin.math.max

/**
 * The translation of the [original] text found within [bounds] of a page, as [lines] there, in the speech [bubble]
 * holding it when one was found.
 *
 * @property soundEffect whether it is a sound effect drawn into the art, lettered over the art instead of covering it.
 * @property note what the translation can't carry, such as a pun or a cultural reference, for the reader to look up.
 * @property tone how the bubble speaks, which its lettering follows.
 */
data class TranslatedText(
    val bounds: Rect,
    val text: String,
    val original: String = "",
    val lines: List<Rect> = listOf(bounds),
    val bubble: Rect? = null,
    val soundEffect: Boolean = false,
    val note: String = "",
    val tone: Tone = Tone.SPEECH,
)

/** How a bubble speaks: shouting is lettered bigger and bolder, a whisper smaller and fainter, a caption flush left. */
enum class Tone { SPEECH, SHOUT, WHISPER, THOUGHT, CAPTION }

/**
 * The share of [inner] that lies within [outer].
 */
internal fun overlap(inner: Rect, outer: Rect): Float {
    val intersection = Rect()
    if (!intersection.setIntersect(inner, outer)) return 0f
    val area = inner.width().toFloat() * inner.height()
    return if (area == 0f) 0f else intersection.width().toFloat() * intersection.height() / area
}

/**
 * Runs [action] on parts of [bitmap] from the top, each with the y it starts at. Long strips are split, as both
 * engines scale an image down to their input size and would lose the text of a strip.
 */
internal inline fun forEachTile(bitmap: Bitmap, action: (top: Int, tile: Bitmap) -> Unit) {
    val tileHeight = max(bitmap.width * 2, MIN_TILE_HEIGHT)
    var top = 0
    while (top < bitmap.height) {
        // A sliver left at the bottom of a long strip goes with the tile above, as ML Kit refuses an image under
        // 32 pixels and the models read nothing in one
        val left = bitmap.height - top
        val height = if (left - tileHeight < MIN_LAST_TILE_HEIGHT) left else tileHeight
        if (height == bitmap.height) {
            action(top, bitmap)
        } else {
            val tile = Bitmap.createBitmap(bitmap, 0, top, bitmap.width, height)
            try {
                action(top, tile)
            } finally {
                tile.recycle()
            }
        }
        top += height
    }
}

private const val MIN_TILE_HEIGHT = 2048
private const val MIN_LAST_TILE_HEIGHT = 256
