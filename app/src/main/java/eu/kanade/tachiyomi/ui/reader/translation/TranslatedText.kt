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
 * [translations] on the lines of the texts [read] on the device, as Gemini's boxes are rough: they stop short of
 * a line, such as a block's last, which then stays on the page, or sit beside the text, where the translation
 * would be lettered over the art. Each line goes to the translation whose box covers most of it, and a line of a
 * text none covers to the one that has that text's other lines next to it.
 */
internal fun onReadLines(translations: List<TranslatedText>, read: List<TranslatedText>): List<TranslatedText> {
    val lines = read.flatMap { text -> text.lines.map { it to text } }
    if (lines.isEmpty()) return translations
    val dialogue = translations.indices.filter { !translations[it].soundEffect }
    val owners = lines.map { (line, _) ->
        dialogue.maxByOrNull { overlap(line, translations[it].bounds) }
            ?.takeIf { overlap(line, translations[it].bounds) >= MIN_LINE_COVER }
    }.toMutableList()
    lines.forEachIndexed { index, (line, text) ->
        if (owners[index] != null) return@forEachIndexed
        val claimed = lines.indices.filter { lines[it].second === text && owners[it] != null }
        val owner = claimed.map { owners[it] }.distinct().singleOrNull() ?: return@forEachIndexed
        val reach = line.height() * MISSED_LINE_REACH
        val near = claimed.any { other ->
            val bounds = lines[other].first
            line.top - bounds.bottom <= reach && bounds.top - line.bottom <= reach
        }
        if (near) owners[index] = owner
    }
    return translations.mapIndexed { index, translation ->
        val own = lines.indices.filter { owners[it] == index }.map { lines[it].first }
        if (own.isEmpty()) return@mapIndexed translation
        translation.copy(bounds = Rect(own.first()).apply { own.forEach { union(it) } }, lines = own)
    }
}

/**
 * [translation] split into one for each of [bubbles] its lines are in, as Gemini gives a sentence running on into
 * the next bubble as one text, which would be lettered in one of them with the other's original left. The
 * translation is split where its sentences, or else its words, share out as the lines do.
 */
internal fun acrossBubbles(translation: TranslatedText, bubbles: List<Rect>): List<TranslatedText> {
    if (translation.soundEffect || translation.lines.size < 2) return listOf(translation)
    val byBubble = translation.lines.groupBy { line ->
        bubbles.filter { it.contains(line.centerX(), line.centerY()) }.minByOrNull { it.width() * it.height() }
    }
    if (byBubble.keys.size < 2 || null in byBubble.keys) return listOf(translation)
    val groups = byBubble.values.sortedBy { lines -> lines.minOf { it.top } }
    val shares = groups.map { lines -> lines.sumOf { it.width() }.toFloat() }
    val texts = splitText(translation.text, shares)
    val originals = splitText(translation.original, shares)
    return groups.mapIndexed { index, lines ->
        translation.copy(
            bounds = Rect(lines.first()).apply { lines.forEach { union(it) } },
            text = texts[index],
            original = originals[index],
            lines = lines,
            note = if (index == 0) translation.note else "",
        )
    }
}

/**
 * [text] in as many parts as [shares], each about its share of the whole: split between sentences where there are
 * enough, or else between words, and never empty while there are words to give.
 */
internal fun splitText(text: String, shares: List<Float>): List<String> {
    val sentences = SENTENCE_END.findAll(text).map { it.range.last + 1 }.filter { it < text.length }.toList()
    val words = Regex(" +").findAll(text).map { it.range.first }.toList()
    val cuts = if (sentences.size >= shares.size - 1) sentences else words
    val total = shares.sum()
    val parts = mutableListOf<String>()
    var start = 0
    var share = 0f
    var available = cuts
    for (index in 0 until shares.size - 1) {
        share += shares[index] / total
        val wanted = text.length * share
        // Room left after this cut for one per part still to come
        val left = shares.size - 2 - index
        val choices = available.filter { it > start }.dropLast(left)
        val cut = choices.minByOrNull { abs(it - wanted) } ?: text.length
        parts += text.substring(start, cut).trim()
        start = cut
        available = available.filter { it > cut }
    }
    parts += text.substring(start.coerceAtMost(text.length)).trim()
    return parts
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

private const val MIN_LINE_COVER = 0.3f

/** How far, as a share of a line's height, the next line of the same text is. */
private const val MISSED_LINE_REACH = 1.5f

/** The end of a sentence, as where a text running across bubbles is split. */
private val SENTENCE_END = Regex("[.!?…]+[\"»”’)]*(?= )")
