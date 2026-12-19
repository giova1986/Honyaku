package eu.kanade.tachiyomi.ui.reader.translation

import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Rect
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/**
 * The translation of the [original] text found within [bounds] of a page, as [lines] there, in the speech [bubble]
 * holding it when one was found.
 *
 * @property soundEffect whether it is a sound effect drawn into the art, lettered over the art instead of covering it.
 * @property note what the translation can't carry, such as a pun or a cultural reference, for the reader to look up.
 * @property tone how the bubble speaks, which its lettering follows.
 * @property angle how far the lines are turned clockwise, in degrees, as on a sign drawn at a slant.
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
    val angle: Float = 0f,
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
 * A part of a page that [forEachTile] hands on, starting at [top] of the page. Parts cut where the strip has no gap
 * between panels overlap, so text on the cut is whole in one of them; each keeps only the text it [owns].
 */
internal class Tile(val top: Int, private val ownTop: Int, private val ownBottom: Int) {

    /** Whether [bounds], in page coordinates, are this part's rather than the one it overlaps. */
    fun owns(bounds: Rect): Boolean = bounds.centerY() in ownTop..<ownBottom
}

/**
 * Runs [action] on parts of [bitmap] from the top. Long strips are split, as both engines scale an image down to
 * their input size and would lose the text of a strip, and cut in the gaps between panels where there are any, as a
 * bubble cut in two is read as two halves.
 */
internal inline fun forEachTile(bitmap: Bitmap, action: (tile: Tile, image: Bitmap) -> Unit) {
    val cuts = tileCuts(bitmap)
    val overlap = bitmap.width / 2
    for (index in 0..<cuts.size - 1) {
        val (start, clean) = cuts[index]
        val (end, cleanEnd) = cuts[index + 1]
        val top = if (clean) start else max(start - overlap, 0)
        val bottom = if (cleanEnd) end else min(end + overlap, bitmap.height)
        val tile = Tile(
            top = top,
            ownTop = if (index == 0) Int.MIN_VALUE else start,
            ownBottom = if (index == cuts.size - 2) Int.MAX_VALUE else end,
        )
        if (top == 0 && bottom == bitmap.height) {
            action(tile, bitmap)
        } else {
            val image = Bitmap.createBitmap(bitmap, 0, top, bitmap.width, bottom - top)
            try {
                action(tile, image)
            } finally {
                image.recycle()
            }
        }
    }
}

/**
 * Where [forEachTile] cuts [bitmap], from 0 to its height, each with whether it falls in a gap between panels.
 */
internal fun tileCuts(bitmap: Bitmap): List<Pair<Int, Boolean>> {
    val tileHeight = max(bitmap.width * 2, MIN_TILE_HEIGHT)
    val cuts = mutableListOf(0 to true)
    var top = 0
    // A sliver left at the bottom of a long strip goes with the part above, as ML Kit refuses an image under
    // 32 pixels and the models read nothing in one
    while (bitmap.height - top - tileHeight >= MIN_LAST_TILE_HEIGHT) {
        val target = top + tileHeight
        val gap = gapAbove(bitmap, target, top + tileHeight / 2)
        cuts += (gap ?: target) to (gap != null)
        top = gap ?: target
    }
    cuts += bitmap.height to true
    return cuts
}

/**
 * The middle of the gap between panels nearest above [from], down to [to]: rows of one colour, as webtoons leave
 * between their panels.
 */
private fun gapAbove(bitmap: Bitmap, from: Int, to: Int): Int? {
    val row = IntArray(bitmap.width)
    var flat = 0
    for (y in from downTo to) {
        bitmap.getPixels(row, 0, bitmap.width, 0, y, bitmap.width, 1)
        flat = if (isFlat(row)) flat + 1 else 0
        if (flat == GAP_ROWS) return y + GAP_ROWS / 2
    }
    return null
}

private fun isFlat(row: IntArray): Boolean {
    val first = row[0]
    var off = 0
    for (pixel in row) {
        val distance = abs(Color.red(pixel) - Color.red(first)) +
            abs(Color.green(pixel) - Color.green(first)) +
            abs(Color.blue(pixel) - Color.blue(first))
        // A few stray pixels are JPEG noise, not a line of text or art
        if (distance > GAP_TOLERANCE && ++off > row.size / GAP_STRAY_SHARE) return false
    }
    return true
}

private const val MIN_TILE_HEIGHT = 2048
private const val MIN_LAST_TILE_HEIGHT = 256
private const val GAP_ROWS = 12
private const val GAP_TOLERANCE = 36
private const val GAP_STRAY_SHARE = 200
