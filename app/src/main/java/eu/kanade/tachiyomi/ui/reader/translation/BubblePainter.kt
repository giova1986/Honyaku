package eu.kanade.tachiyomi.ui.reader.translation

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Typeface
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import androidx.core.graphics.ColorUtils
import java.util.Locale
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sqrt

/**
 * Paints translations over a page. Where the text sits on a flat colour, as in most speech bubbles, only the
 * original letters are painted out and the translation follows the bubble's own outline; over the art, the art under
 * the text is drawn again by [inpaint], or else the text is covered with the colour around it, shaped to the bubble
 * when one was found. Sound effects are lettered in [soundEffectTypeface] with an outline over the art, as scanlators do,
 * since covering them would cover the drawing, and narration boxes in the book face [captionTypeface], set apart from
 * the dialogue as letterers set them.
 *
 * @param inpaint fills the pixels of a region of the page that a mask marks, row by row, from the picture around
 * them, and returns whether it could.
 * @param textMask the pixels of a region of the page that are lettering, row by row, or null when it can't tell.
 * @param explain told how each text was taken off the page, for tests to see why a page came out as it did.
 */
class BubblePainter(
    private val soundEffectTypeface: Typeface,
    private val captionTypeface: Typeface,
    private val inpaint: (bitmap: Bitmap, region: Rect, hole: BooleanArray) -> Boolean,
    private val textMask: (bitmap: Bitmap, region: Rect) -> BooleanArray?,
    private val explain: (String) -> Unit = {},
) {

    /**
     * How translations are lettered: in [typeface], in capitals when [uppercase], and sound effects on a small label
     * beside the drawn ones when [soundEffectsBeside].
     */
    class LetteringStyle(val typeface: Typeface, val uppercase: Boolean, val soundEffectsBeside: Boolean)

    /**
     * Paints [translations] on [bitmap] in [style], hyphenating them as words of [language], a BCP 47 tag. Returns
     * the text size the page's dialogue fits in, as a share of the page's width, or null without dialogue; given
     * back as [chapterSize] for the next pages of a chapter, it keeps the size from changing from page to page.
     */
    fun paint(
        bitmap: Bitmap,
        translations: List<TranslatedText>,
        language: String,
        style: LetteringStyle,
        chapterSize: Float?,
    ): Float? {
        val locale = Locale.forLanguageTag(language)
        val texts = translations.map {
            val text = withoutAddedEmoji(it.text, it.original)
            if ((style.uppercase || isCapitals(it.original)) && !it.soundEffect) text.uppercase(locale) else text
        }
        // Worked out before painting, as a painted bubble may border the next one
        val shapes = translations.map { if (it.soundEffect) null else shapeOf(bitmap, it) }
        // A spiky bubble is a shout whatever the engine said, as the reader sees it as one
        val tones = translations.mapIndexed { index, translation ->
            val tone = toneOf(translation)
            if (tone == Tone.SPEECH && shapes[index]?.spiky == true) Tone.SHOUT else tone
        }
        val dialoguePaint = textPaint(locale, style.typeface)
        val captionPaint = textPaint(locale, captionTypeface)
        val paints = tones.map { if (it == Tone.CAPTION) captionPaint else dialoguePaint }
        val fits = { index: Int, hyphenate: Boolean ->
            shapes[index]?.let { shape ->
                paints[index].style(tones[index])
                fitSize(texts[index], paints[index], shape.text, shape.silhouette, alignmentOf(tones[index]), hyphenate)
            }
        }
        val broken = translations.indices.map { fits(it, true) }
        // Letterers keep one size for a story's dialogue, so a bubble with little text doesn't look like a shout
        val dialogue = broken.filterIndexed { index, size -> size != null && tones[index].regular }.filterNotNull()
        // The lower middle, as with two bubbles the upper is the larger, which caps nothing
        val pageSize = dialogue.takeIf { it.isNotEmpty() }?.sorted()?.let { it[(it.size - 1) / 2] }?.div(bitmap.width)
        val size = listOfNotNull(pageSize, chapterSize).minOrNull()
            ?.let { min(it * PAGE_SIZE_SLACK, MAX_TEXT_SIZE_TO_WIDTH) * bitmap.width }
            ?: Float.MAX_VALUE
        val hyphenated = BooleanArray(translations.size)
        val fitted = broken.mapIndexed { index, brokenSize ->
            brokenSize ?: return@mapIndexed null
            val cap = size * scaleOf(tones[index])
            val whole = fits(index, false)!!
            // Letterers rather set a word a little smaller than break it, as in "guar-da" with room left, and the
            // page's size often leaves no difference at all
            if (min(whole, cap) >= min(brokenSize, cap) * MIN_UNHYPHENATED_SIZE) {
                whole
            } else {
                hyphenated[index] = true
                brokenSize
            }
        }
        val canvas = Canvas(bitmap)
        translations.forEachIndexed { index, translation ->
            val shape = shapes[index]
            if (shape == null) {
                val area = soundEffectArea(translation, bitmap.width)
                if (style.soundEffectsBeside) {
                    labelSoundEffect(canvas, area, translation.text, locale, style.typeface)
                } else {
                    letterSoundEffect(canvas, area, translation.text, locale)
                }
                return@forEachIndexed
            }
            val onArt = erase(bitmap, canvas, shape)
            val tone = tones[index]
            val textSize = min(fitted[index]!!, size * scaleOf(tone)).coerceAtLeast(MIN_TEXT_SIZE)
            letter(bitmap, canvas, shape, texts[index], textSize, paints[index], tone, onArt, hyphenated[index])
        }
        return pageSize
    }

    /**
     * The tone of [translation], taking an original with several exclamation marks for a shout and one in
     * parentheses for a thought when the engine didn't say, as only Gemini sees the bubbles.
     */
    private fun toneOf(translation: TranslatedText): Tone {
        if (translation.tone != Tone.SPEECH) return translation.tone
        val original = translation.original.trim()
        val exclamations = original.count { it == '!' || it == '！' }
        return when {
            exclamations >= SHOUT_EXCLAMATIONS -> Tone.SHOUT
            original.length > 2 && original.first() in "(（" && original.last() in ")）" -> Tone.THOUGHT
            else -> Tone.SPEECH
        }
    }

    private fun scaleOf(tone: Tone): Float = when (tone) {
        Tone.SHOUT -> SHOUT_SCALE
        Tone.WHISPER -> WHISPER_SCALE
        else -> 1f
    }

    /** Whether [original] is lettered in capitals, as most English comics are, which the translation then follows. */
    private fun isCapitals(original: String): Boolean {
        val letters = original.filter { it in 'A'..'Z' || it in 'a'..'z' }
        return letters.length >= MIN_CAPITAL_LETTERS &&
            letters.count(Char::isUpperCase) >= letters.length * CAPITAL_SHARE
    }

    /** Shouts in bold and thoughts slanted, as letterers set them, whatever the font has. */
    private fun TextPaint.style(tone: Tone) {
        isFakeBoldText = tone == Tone.SHOUT
        textSkewX = if (tone == Tone.THOUGHT) THOUGHT_SKEW else 0f
    }

    /**
     * [text] without the emoji an engine added that [original] doesn't have, which the phone draws as coloured faces
     * that were never on the page.
     */
    private fun withoutAddedEmoji(text: String, original: String): String {
        if (original.codePoints().anyMatch(::isEmoji)) return text
        if (text.codePoints().noneMatch(::isEmoji)) return text
        val kept = StringBuilder()
        text.codePoints().forEach { if (!isEmoji(it)) kept.appendCodePoint(it) }
        return kept.toString().replace(SPACES, " ").trim()
    }

    private fun isEmoji(codePoint: Int): Boolean {
        return codePoint in EMOJI || codePoint in EMOJI_FACES || codePoint == VARIATION_SELECTOR ||
            codePoint == ZERO_WIDTH_JOINER
    }

    private val Tone.regular get() = this == Tone.SPEECH || this == Tone.THOUGHT || this == Tone.CAPTION

    private fun alignmentOf(tone: Tone): Layout.Alignment {
        return if (tone == Tone.CAPTION) Layout.Alignment.ALIGN_NORMAL else Layout.Alignment.ALIGN_CENTER
    }

    /**
     * Where a translation goes: [text] in the [silhouette] of its bubble, in [ink] on [background]. The original
     * letters are [glyphs] when they could be told from a flat background, or else the page is covered over
     * [cover], an [oval] with its [lines] for a bubble.
     */
    private class Shape(
        val background: Int,
        val ink: Int,
        val text: RectF,
        val silhouette: Silhouette?,
        val glyphs: Glyphs?,
        val cover: RectF,
        val oval: RectF?,
        val lines: List<RectF>,
        val clip: RectF?,
        val square: Boolean,
        val spiky: Boolean = false,
        val angle: Float = 0f,
    )

    /**
     * The pixels of [region] to paint out, row by row, and those of letters [touching] the outline, which need the
     * art drawn again.
     */
    private class Glyphs(
        val region: Rect,
        val mask: BooleanArray,
        val touching: BooleanArray?,
        val shaded: Boolean,
        val how: String,
    )

    /** The span a line of text has between [top] and [bottom], as its left and right, both in page coordinates. */
    private fun interface Silhouette {
        fun span(top: Float, bottom: Float): Pair<Float, Float>
    }

    private fun shapeOf(bitmap: Bitmap, translation: TranslatedText): Shape {
        val lines = translation.lines.map { line ->
            val padding = min(line.width(), line.height()) * LINE_PADDING + MIN_LINE_PADDING
            RectF(line).apply { inset(-padding, -padding) }
        }
        val bubble = translation.bubble
        if (bubble != null) {
            // Inset off the bubble's outline, which the detector's box takes in
            val oval = RectF(bubble).apply { inset(width() * OUTLINE_INSET, height() * OUTLINE_INSET) }
            val text = RectF(oval).apply { inset(width() * TEXT_INSET, height() * TEXT_INSET) }
            // Just inside the outline, for the lines of a round bubble that reach past the oval
            val clip = RectF(bubble).apply { inset(width() * OUTLINE_INSET / 2, height() * OUTLINE_INSET / 2) }
            val inOval = lines.mapNotNull { line -> RectF(line).takeIf { it.intersect(oval) } }
            val background = backgroundOf(bitmap, oval, oval)
            val traced = trace(bitmap, Rect(bubble), background, lines, bubble = true, translation.lines)
            return Shape(
                background = background,
                ink = inkOf(traced?.ink, background),
                text = traced?.text?.let { RectF(it).apply { if (!intersect(oval)) set(text) } } ?: text,
                silhouette = traced?.silhouette?.let { within(it, oval, round = !isSquare(bitmap, oval, background)) }
                    ?: ovalSilhouette(text),
                glyphs = traced?.glyphs,
                cover = oval,
                oval = oval,
                lines = inOval,
                clip = clip,
                square = traced == null && isSquare(bitmap, oval, background),
                spiky = traced?.spiky == true,
            )
        }

        val area = RectF(translation.bounds)
        lines.forEach { area.union(it) }
        // Vertical Japanese columns are too narrow for horizontal text, so the area is widened around its centre
        val minWidth = area.height() * MIN_WIDTH_TO_HEIGHT
        if (area.width() < minWidth) {
            val extra = (minWidth - area.width()) / 2
            area.left = max(0f, area.left - extra)
            area.right = min(bitmap.width.toFloat(), area.right + extra)
        }
        val background = backgroundOf(bitmap, area, null)
        val region = Rect(
            floor(area.left).toInt(),
            floor(area.top).toInt(),
            ceil(area.right).toInt(),
            ceil(area.bottom).toInt(),
        )
        val traced = trace(bitmap, region, background, lines, bubble = false, emptyList())
        val angle = translation.angle.takeIf { abs(it) in MIN_SLANT..MAX_SLANT } ?: 0f
        return Shape(
            background = background,
            ink = inkOf(traced?.ink ?: inkOn(bitmap, translation.lines, background), background),
            text = unturned(area, angle) ?: area,
            silhouette = null,
            glyphs = traced?.glyphs,
            cover = area,
            oval = null,
            lines = lines,
            clip = null,
            square = true,
            angle = if (unturned(area, angle) != null) angle else 0f,
        )
    }

    /**
     * The box, around the centre of [area], that turned by [angle] degrees has [area] as its bounds: where text at
     * that slant goes. Null when there is none, as for a slant near a diagonal.
     */
    private fun unturned(area: RectF, angle: Float): RectF? {
        if (angle == 0f) return null
        val radians = Math.toRadians(abs(angle).toDouble())
        val cos = kotlin.math.cos(radians).toFloat()
        val sin = kotlin.math.sin(radians).toFloat()
        val denominator = cos * cos - sin * sin
        if (denominator <= 0f) return null
        val width = (area.width() * cos - area.height() * sin) / denominator
        val height = (area.height() * cos - area.width() * sin) / denominator
        if (width < MIN_REGION_SIDE || height < MIN_REGION_SIDE) return null
        return RectF(
            area.centerX() - width / 2,
            area.centerY() - height / 2,
            area.centerX() + width / 2,
            area.centerY() + height / 2,
        )
    }

    /**
     * The colour of the original letters on [lines] of [bitmap] over the art: the cores of what differs most from
     * the [background] around them, or null when nothing does.
     */
    private fun inkOn(bitmap: Bitmap, lines: List<Rect>, background: Int): Int? {
        val samples = mutableListOf<Int>()
        lines.forEach { line ->
            val bounds = Rect(line)
            if (!bounds.intersect(0, 0, bitmap.width, bitmap.height)) return@forEach
            val step = max(1, sqrt(bounds.width() * bounds.height() / MAX_SAMPLES).toInt())
            for (y in bounds.top until bounds.bottom step step) {
                for (x in bounds.left until bounds.right step step) samples += bitmap.getPixel(x, y)
            }
        }
        val cores = samples
            .filter { colorDistance(it, background) >= SAME_COLOR_DISTANCE }
            .sortedByDescending { colorDistance(it, background) }
            .let { it.take(it.size / 2) }
        if (cores.isEmpty()) return null
        return Color.rgb(
            cores.map(Color::red).median(),
            cores.map(Color::green).median(),
            cores.map(Color::blue).median(),
        )
    }

    /**
     * Whether letters in [ink] over [area] of [bitmap] need a halo to be read: where enough of what's behind them is
     * too close to the ink, as on busy art.
     */
    private fun needsHalo(bitmap: Bitmap, area: RectF, ink: Int): Boolean {
        val bounds =
            Rect(floor(area.left).toInt(), floor(area.top).toInt(), ceil(area.right).toInt(), ceil(area.bottom).toInt())
        if (!bounds.intersect(0, 0, bitmap.width, bitmap.height)) return true
        val step = max(1, sqrt(bounds.width() * bounds.height() / MAX_SAMPLES).toInt())
        var all = 0
        var close = 0
        for (y in bounds.top until bounds.bottom step step) {
            for (x in bounds.left until bounds.right step step) {
                all++
                if (ColorUtils.calculateContrast(ink or OPAQUE, bitmap.getPixel(x, y) or OPAQUE) <
                    MIN_INK_CONTRAST
                ) {
                    close++
                }
            }
        }
        return all == 0 || close > all * MAX_CLOSE_SHARE
    }

    private class Traced(
        val glyphs: Glyphs,
        val ink: Int,
        val text: RectF?,
        val silhouette: Silhouette?,
        val spiky: Boolean = false,
    )

    /**
     * The letters within [region] of [bitmap], told from its flat [background] as what differs from it without
     * reaching the region's edge, where a bubble's outline and the art do. For a [bubble], also the inside of its
     * outline, for the translation to follow it, and what of the text on the [exactLines] touches the outline. Null
     * when the background isn't flat enough to tell them apart, such as text over the art or a gradient.
     */
    private fun trace(
        bitmap: Bitmap,
        region: Rect,
        background: Int,
        lines: List<RectF>,
        bubble: Boolean,
        exactLines: List<Rect>,
    ): Traced? {
        if (!region.intersect(0, 0, bitmap.width, bitmap.height)) return null
        val width = region.width()
        val height = region.height()
        if (width < MIN_REGION_SIDE || height < MIN_REGION_SIDE || width.toLong() * height > MAX_REGION_PIXELS) {
            return null
        }
        val pixels = IntArray(width * height)
        bitmap.getPixels(pixels, 0, width, region.left, region.top, width, height)
        val similar = BooleanArray(pixels.size) { colorDistance(pixels[it], background) < SAME_COLOR_DISTANCE }
        val outside = floodFromEdges(similar, width, height)

        val inLines = BooleanArray(pixels.size)
        lines.forEach { line ->
            // A bubble reaches further, as the engines' lines may miss part of the lettering, while art its outline
            // encloses, such as a sweat drop, stays
            val reach = if (bubble) min(line.width(), line.height()) * BUBBLE_LINE_REACH else 0f
            val left = (floor(line.left - reach).toInt() - region.left).coerceIn(0, width)
            val right = (ceil(line.right + reach).toInt() - region.left).coerceIn(0, width)
            val top = (floor(line.top - reach).toInt() - region.top).coerceIn(0, height)
            val bottom = (ceil(line.bottom + reach).toInt() - region.top).coerceIn(0, height)
            for (y in top until bottom) inLines.fill(true, y * width + left, y * width + right)
        }
        if (bubble && lines.isNotEmpty()) {
            // A line the reader missed next to those it read would stay on the page under the translation
            val block = RectF(lines.first())
            lines.forEach { block.union(it) }
            val reach = lines.map { min(it.width(), it.height()) }.median() * MISSED_LINE_REACH
            val left = (floor(block.left - reach).toInt() - region.left).coerceIn(0, width)
            val right = (ceil(block.right + reach).toInt() - region.left).coerceIn(0, width)
            val top = (floor(block.top - reach).toInt() - region.top).coerceIn(0, height)
            val bottom = (ceil(block.bottom + reach).toInt() - region.top).coerceIn(0, height)
            for (y in top until bottom) inLines.fill(true, y * width + left, y * width + right)
        }
        val lineArea = inLines.count { it }
        if (lineArea == 0) return null

        // A see-through bubble or one with a gradient has no one colour to paint the letters out with
        if (bubble && !isFlatBubble(similar, inLines, width, height)) return null
        val letters = BooleanArray(pixels.size) { !similar[it] && !outside[it] && inLines[it] }
        val letterCount = letters.count { it }
        // Letters touching an outline or the art, or a busy background, leave too little to be the text
        if (letterCount < lineArea * MIN_INK) return null
        var walls = outside
        var interior: BooleanArray? = null
        var spared: BooleanArray? = null
        var art: BooleanArray? = null
        var closed = false
        if (!bubble) {
            val flat = similar.count { it }
            if (flat < (pixels.size - letterCount) * MIN_FLAT_SHARE) return null
        } else {
            val exactSizes = exactLines.map { min(it.width(), it.height()).toFloat() }
            val lineSize = exactSizes.ifEmpty { lines.map { min(it.width(), it.height()) } }.median()
            val onLines = BooleanArray(pixels.size)
            exactLines.forEach { line ->
                val left = (line.left - region.left).coerceIn(0, width)
                val right = (line.right - region.left).coerceIn(0, width)
                for (y in (line.top - region.top).coerceIn(0, height) until
                    (line.bottom - region.top).coerceIn(0, height)) {
                    onLines.fill(true, y * width + left, y * width + right)
                }
            }
            val found =
                bubbleInside(letters, similar, width, height, lineSize, onLines.takeIf { exactLines.isNotEmpty() })
            // Screentone is no flat colour to paint the letters out with, and its dots would be taken for letters.
            // Nor is a bubble whose marks all turned out to be its wall, where no letters are left to take off
            if (found.textured || letters.none { it }) return null
            walls = BooleanArray(pixels.size) { outside[it] || found.wall[it] }
            art = found.art
            val exterior = found.exterior
            if (exterior != null) {
                closed = true
                interior = found.interior
                // The outline's own stroke, as far in from the outside as it is thick, which drawing again would blur
                val stroke = exterior.copyOf()
                repeat(max(MIN_STROKE, (lineSize * STROKE_TO_LINE).roundToInt())) {
                    grow(stroke, BooleanArray(pixels.size), width, height, null)
                }
                spared = stroke
            } else {
                // Where the region cuts into the bubble its colour runs on out of it, so only what lies within the
                // oval of its box is painted flat, and nothing joined to the outline is drawn again
                val oval = RectF(0f, 0f, width.toFloat(), height.toFloat()).apply {
                    inset(width * OUTLINE_INSET, height * OUTLINE_INSET)
                }
                interior = BooleanArray(pixels.size) { index ->
                    found.interior[index] && inOval(oval, index % width + 0.5f, index / width + 0.5f)
                }
                spared = found.wall
            }
        }
        // The cores of the letters, as their soft edges are blended with the background
        val inkSamples = pixels.filterIndexed { index, _ -> letters[index] }
            .sortedByDescending { colorDistance(it, background) }
            .let { it.take(max(1, it.size / 2)) }
        val ink = Color.rgb(
            inkSamples.map(Color::red).median(),
            inkSamples.map(Color::green).median(),
            inkSamples.map(Color::blue).median(),
        )
        // Grown into the background only, never over an outline: a little for the letters' soft edges, then on
        // through what is still faintly off the background, as the halo a JPEG leaves would show as a ghost
        val mask = letters.copyOf()
        repeat(GLYPH_GROWTH) { grow(mask, walls, width, height, null) }
        val faint = BooleanArray(pixels.size) { colorDistance(pixels[it], background) >= FAINT_DISTANCE }
        repeat(FAINT_GROWTH) { grow(mask, walls, width, height, faint) }
        // A shade or a gradient behind the text is within the colour distance of the letters' halo, so it is drawn
        // again from its own run rather than painted out in one colour
        // Within a closed bubble, its own fill, rather than the page around it
        val around = if (bubble) BooleanArray(pixels.size) { similar[it] && !outside[it] } else similar
        val shaded = isShaded(pixels, around, inLines, width, background)
        // Letters blurred by upscaling leave a halo wider than the growth reaches, which shows as a grey ghost
        if (!shaded) {
            for (index in mask.indices) {
                if (faint[index] && inLines[index] && !walls[index]) mask[index] = true
            }
        }
        // The whole inside of a closed bubble is painted flat, as faint ghosts of the original stay anywhere in it,
        // all but next to the outline, whose soft edge it keeps
        interior?.takeIf { !shaded }?.let { inner ->
            val nearWall = walls.copyOf()
            repeat(WALL_MARGIN) { grow(nearWall, BooleanArray(pixels.size), width, height, null) }
            for (index in mask.indices) if (inner[index] && !nearWall[index]) mask[index] = true
        }
        val how = when {
            !bubble -> "loose"
            closed -> "closed bubble"
            else -> "open bubble"
        } + if (shaded) ", shaded" else ""
        val glyphs = Glyphs(Rect(region), mask, touching(exactLines, region, similar, walls, spared), shaded, how)
        if (!bubble) return Traced(glyphs, ink, null, null)

        val inside = BooleanArray(pixels.size) { !outside[it] }
        if (inside.count { it } < pixels.size * MIN_INSIDE_SHARE) return Traced(glyphs, ink, null, null)
        // Lines the inside leaves out would keep their letters and squeeze the translation into the rest
        if (heldShare(exactLines, region, inside, art) < MIN_HELD_LINES) return null
        // An inside that doesn't hold the original letters isn't the bubble's, and would squeeze the translation
        val outline = outline(inside, letters, region) ?: return null
        return Traced(glyphs, ink, outline.text, outline.silhouette, outline.spiky)
    }

    /**
     * Whether the colour [around] the text, outside [inLines], varies more than a flat [background] under JPEG noise
     * does, as a shade, a gradient or light screentone. Pixels next to a mark, as the soft edge of an outline, don't
     * count.
     */
    private fun isShaded(
        pixels: IntArray,
        around: BooleanArray,
        inLines: BooleanArray,
        width: Int,
        background: Int,
    ): Boolean {
        var counted = 0
        var off = 0
        for (index in pixels.indices) {
            if (!around[index] || inLines[index]) continue
            var clear = true
            forEachNeighbour(index, width, pixels.size / width) { if (!around[it] && !inLines[it]) clear = false }
            if (!clear) continue
            counted++
            if (colorDistance(pixels[index], background) > SHADE_DISTANCE) off++
        }
        return counted >= MIN_SHADE_SAMPLES && off >= counted * MIN_SHADED_SHARE
    }

    /**
     * The [wall] of a bubble, its outline and what joins it, the [interior] of its colour around the letters, and
     * the [exterior] of that colour outside it when the outline closes the bubble in.
     */
    private class BubbleInside(
        val wall: BooleanArray,
        val art: BooleanArray,
        val interior: BooleanArray,
        val exterior: BooleanArray?,
        val textured: Boolean,
    )

    /**
     * Sorts the marks of a bubble that aren't [similar] to its colour. Those taller or much wider than a line of
     * [lineSize] are its wall, the outline and the art past it, and never [letters], even where a line's box
     * reaches them. When the outline closes the bubble in around the letters, those touching what lies outside it
     * are wall too, and the small ones its colour encloses are letters, such as a line no reader found. The
     * bubble's colour runs on out of it through a gap in the outline or where the region cuts into the bubble.
     */
    private fun bubbleInside(
        letters: BooleanArray,
        similar: BooleanArray,
        width: Int,
        height: Int,
        lineSize: Float,
        onLines: BooleanArray?,
    ): BubbleInside {
        val exterior = floodFromEdges(BooleanArray(similar.size) { !similar[it] }, width, height)
        var outward = 0
        var inward = 0
        for (index in letters.indices) {
            if (!letters[index]) continue
            forEachNeighbour(index, width, height) { next ->
                if (similar[next]) if (exterior[next]) outward++ else inward++
            }
        }
        val closed = outward < inward
        val oval = RectF(0f, 0f, width.toFloat(), height.toFloat()).apply {
            inset(width * OUTLINE_INSET * 2, height * OUTLINE_INSET * 2)
        }
        // Read before the letters change, as where the bubble's colour starts around them
        val seeds = letters.copyOf()
        val wall = BooleanArray(similar.size)
        val art = BooleanArray(similar.size)
        val seen = BooleanArray(similar.size)
        val queue = IntArray(similar.size)
        // Marks far smaller than a letter away from the lines, which screentone is made of
        var specks = 0
        for (start in similar.indices) {
            if (similar[start] || seen[start]) continue
            seen[start] = true
            queue[0] = start
            var tail = 1
            var head = 0
            var enclosed = true
            var top = height
            var bottom = -1
            var left = width
            var right = -1
            while (head < tail) {
                val index = queue[head++]
                val x = index % width
                val y = index / width
                top = min(top, y)
                bottom = max(bottom, y)
                left = min(left, x)
                right = max(right, x)
                if (x == 0 || y == 0 || x == width - 1 || y == height - 1) enclosed = false
                forEachNeighbour(index, width, height) { next ->
                    if (similar[next]) {
                        if (exterior[next]) enclosed = false
                    } else if (!seen[next]) {
                        seen[next] = true
                        queue[tail++] = next
                    }
                }
            }
            val large = bottom - top + 1 > lineSize * MAX_MARK_TO_LINE || right - left + 1 > lineSize * MAX_MARK_WIDTH
            // In a bubble the region cuts into nothing is enclosed, so its marks count within the oval of its box
            val within = enclosed || (!closed && inOval(oval, (left + right) / 2f, (top + bottom) / 2f))
            // Off the lines read, rather than off the letters, as the dots within the lines' reach are taken for them
            val away = onLines ?: seeds
            if (within && bottom - top + 1 < lineSize * MAX_SPECK_TO_LINE && (0 until tail).none { away[queue[it]] }) {
                specks++
            }
            if (large) for (i in 0 until tail) art[queue[i]] = true
            // Where the region cuts into the bubble, screentone or art past its outline within the lines' reach would
            // otherwise be painted out with the letters
            val offLines = !closed && onLines != null && (0 until tail).none { onLines[queue[it]] }
            when {
                large || (closed && !enclosed) || offLines -> for (i in 0 until tail) {
                    wall[queue[i]] = true
                    letters[queue[i]] = false
                }
                closed -> for (i in 0 until tail) letters[queue[i]] = true
            }
        }
        if (closed) {
            return BubbleInside(
                wall,
                art,
                BooleanArray(similar.size) { similar[it] && !exterior[it] },
                exterior,
                specks > MAX_SPECKS,
            )
        }
        // The bubble's colour reached from around the letters
        val interior = BooleanArray(similar.size)
        var tail = 0
        for (index in seeds.indices) {
            if (!seeds[index] || wall[index]) continue
            forEachNeighbour(index, width, height) { next ->
                if (similar[next] && !interior[next]) {
                    interior[next] = true
                    queue[tail++] = next
                }
            }
        }
        var head = 0
        while (head < tail) {
            forEachNeighbour(queue[head++], width, height) { next ->
                if (similar[next] && !interior[next]) {
                    interior[next] = true
                    queue[tail++] = next
                }
            }
        }
        return BubbleInside(wall, art, interior, null, specks > MAX_SPECKS)
    }

    private inline fun forEachNeighbour(index: Int, width: Int, height: Int, action: (Int) -> Unit) {
        val x = index % width
        if (x > 0) action(index - 1)
        if (x < width - 1) action(index + 1)
        if (index >= width) action(index - width)
        if (index < width * (height - 1)) action(index + width)
    }

    /**
     * The share of the pixels of [lines] that lie [inside], a grid covering [region], leaving out the [art] around
     * the bubble that a line's box reaches over, such as a dark background.
     */
    private fun heldShare(lines: List<Rect>, region: Rect, inside: BooleanArray, art: BooleanArray?): Float {
        val width = region.width()
        var held = 0
        var all = 0
        lines.forEach { line ->
            val bounds = Rect(line)
            if (!bounds.intersect(region)) return@forEach
            for (y in bounds.top until bounds.bottom) {
                for (x in bounds.left until bounds.right) {
                    val index = (y - region.top) * width + x - region.left
                    if (art?.get(index) == true && !inside[index]) continue
                    all++
                    if (inside[index]) held++
                }
            }
        }
        return if (all == 0) 1f else held.toFloat() / all
    }

    /**
     * Whether the inside of a bubble filling a [width] by [height] region is [similar] to its colour, away from the
     * text [inLines].
     */
    private fun isFlatBubble(similar: BooleanArray, inLines: BooleanArray, width: Int, height: Int): Boolean {
        val oval = RectF(0f, 0f, width.toFloat(), height.toFloat()).apply {
            inset(width * OUTLINE_INSET * 2, height * OUTLINE_INSET * 2)
        }
        var flat = 0
        var all = 0
        for (index in similar.indices) {
            if (inLines[index] || !inOval(oval, index % width + 0.5f, index / width + 0.5f)) continue
            all++
            if (similar[index]) flat++
        }
        return all == 0 || flat >= all * MIN_FLAT_BUBBLE
    }

    /**
     * The letters on [lines] within [region] that touch the outline, which can't be told from it by colour, grown a
     * little to take their soft edges, or null when there are too few to matter. What's [spared], the outline's own
     * stroke when it's known, is left out, as the art drawn again there would blur it.
     */
    private fun touching(
        lines: List<Rect>,
        region: Rect,
        similar: BooleanArray,
        outside: BooleanArray,
        spared: BooleanArray?,
    ): BooleanArray? {
        val width = region.width()
        val height = region.height()
        val touching = BooleanArray(similar.size)
        var area = 0
        lines.forEach { line ->
            val left = (line.left - region.left).coerceIn(0, width)
            val right = (line.right - region.left).coerceIn(0, width)
            val top = (line.top - region.top).coerceIn(0, height)
            val bottom = (line.bottom - region.top).coerceIn(0, height)
            for (y in top until bottom) {
                for (x in left until right) {
                    val index = y * width + x
                    area++
                    if (!similar[index] && outside[index] && spared?.get(index) != true) touching[index] = true
                }
            }
        }
        if (touching.count { it } < area * MIN_TOUCHING) return null
        repeat(GLYPH_GROWTH) { grow(touching, spared ?: BooleanArray(similar.size), width, height, null) }
        return touching
    }

    /**
     * Marks what can be reached from the edges of a [width] by [height] grid through the cells that aren't
     * [similar], breadth first.
     */
    private fun floodFromEdges(similar: BooleanArray, width: Int, height: Int): BooleanArray {
        val reached = BooleanArray(similar.size)
        val queue = IntArray(similar.size)
        var head = 0
        var tail = 0
        fun visit(index: Int) {
            if (!similar[index] && !reached[index]) {
                reached[index] = true
                queue[tail++] = index
            }
        }
        for (x in 0 until width) {
            visit(x)
            visit((height - 1) * width + x)
        }
        for (y in 0 until height) {
            visit(y * width)
            visit(y * width + width - 1)
        }
        while (head < tail) {
            val index = queue[head++]
            val x = index % width
            if (x > 0) visit(index - 1)
            if (x < width - 1) visit(index + 1)
            if (index >= width) visit(index - width)
            if (index < similar.size - width) visit(index + width)
        }
        return reached
    }

    /**
     * Grows [mask] by a pixel into what isn't [blocked], and is [allowed] when given.
     */
    private fun grow(mask: BooleanArray, blocked: BooleanArray, width: Int, height: Int, allowed: BooleanArray?) {
        val previous = mask.copyOf()
        fun reach(index: Int) {
            if (!blocked[index] && (allowed == null || allowed[index])) mask[index] = true
        }
        for (index in previous.indices) {
            if (!previous[index]) continue
            val x = index % width
            val y = index / width
            if (x > 0) reach(index - 1)
            if (x < width - 1) reach(index + 1)
            if (y > 0) reach(index - width)
            if (y < height - 1) reach(index + width)
        }
    }

    /**
     * The area for the translation in the [inside] of a bubble's outline within [region], and the width it has at
     * each height: on every row, the run of the inside through the middle of the original [letters].
     */
    private fun outline(inside: BooleanArray, letters: BooleanArray, region: Rect): Outline? {
        val width = region.width()
        val height = region.height()
        var minX = width
        var maxX = -1
        for (index in letters.indices) {
            if (!letters[index]) continue
            val x = index % width
            minX = min(minX, x)
            maxX = max(maxX, x)
        }
        if (maxX < 0) return null
        val middle = (minX + maxX) / 2
        val lefts = IntArray(height) { -1 }
        val rights = IntArray(height) { -1 }
        for (y in 0 until height) {
            if (!inside[y * width + middle]) continue
            var left = middle
            while (left > 0 && inside[y * width + left - 1]) left--
            var right = middle
            while (right < width - 1 && inside[y * width + right + 1]) right++
            lefts[y] = left
            rights[y] = right + 1
        }
        val rows = (0 until height).filter { lefts[it] >= 0 }
        if (rows.isEmpty()) return null
        var letterRows = 0
        var heldRows = 0
        for (y in 0 until height) {
            var first = -1
            var last = -1
            for (x in 0 until width) {
                if (!letters[y * width + x]) continue
                if (first < 0) first = x
                last = x
            }
            if (first < 0) continue
            letterRows++
            if (lefts[y] in 0..first && rights[y] > last) heldRows++
        }
        if (heldRows < letterRows * MIN_HELD_ROWS) return null
        val outerLeft = rows.minOf { lefts[it] }
        val outerRight = rows.maxOf { rights[it] }
        val margin = min(outerRight - outerLeft, rows.last() - rows.first()) * BUBBLE_MARGIN + MIN_BUBBLE_MARGIN
        val text = RectF(
            region.left + outerLeft + margin,
            region.top + rows.first() + margin,
            region.left + outerRight - margin,
            region.top + rows.last() + 1 - margin,
        )
        if (text.width() < MIN_REGION_SIDE || text.height() < MIN_REGION_SIDE) return null
        val silhouette = Silhouette { top, bottom ->
            val from = (floor(top).toInt() - region.top).coerceIn(0, height - 1)
            val to = (ceil(bottom).toInt() - region.top).coerceIn(from + 1, height)
            var left = -Float.MAX_VALUE
            var right = Float.MAX_VALUE
            for (y in from until to) {
                if (lefts[y] < 0) return@Silhouette text.centerX() to text.centerX()
                left = max(left, region.left + lefts[y] + margin)
                right = min(right, region.left + rights[y] - margin)
            }
            if (right <= left) text.centerX() to text.centerX() else left to right
        }
        return Outline(text, silhouette, isSpiky(lefts, rights, rows, width))
    }

    private class Outline(val text: RectF, val silhouette: Silhouette, val spiky: Boolean)

    /**
     * Whether the sides of an outline that spans [lefts] to [rights] on [rows], [width] wide, turn back and forth
     * as a shouted bubble's spikes do, rather than go out and back in once as a round one's.
     */
    private fun isSpiky(lefts: IntArray, rights: IntArray, rows: List<Int>, width: Int): Boolean {
        if (rows.size < MIN_SPIKY_ROWS) return false
        val step = width * SPIKE_DEPTH
        fun turns(sides: IntArray): Int {
            var turns = 0
            var direction = 0
            var extreme = sides[rows.first()]
            for (y in rows) {
                val side = sides[y]
                when {
                    direction >= 0 && side < extreme - step -> {
                        if (direction > 0) turns++
                        direction = -1
                        extreme = side
                    }
                    direction <= 0 && side > extreme + step -> {
                        if (direction < 0) turns++
                        direction = 1
                        extreme = side
                    }
                    direction > 0 -> extreme = max(extreme, side)
                    direction < 0 -> extreme = min(extreme, side)
                }
            }
            return turns
        }
        // A round bubble's tail, or a neighbour it touches, turns one side back a couple of times too
        return min(turns(lefts), turns(rights)) >= MIN_SPIKE_TURNS
    }

    /**
     * [silhouette] kept within [bounds], or the oval in them when [round]: where a bubble's inside runs on out of its
     * box, or out between a cloud's puffs, the translation would be lettered past its outline.
     */
    private fun within(silhouette: Silhouette, bounds: RectF, round: Boolean): Silhouette {
        val oval = ovalSilhouette(bounds)
        return Silhouette { top, bottom ->
            val (from, to) = silhouette.span(top, bottom)
            val (left, right) = if (round) oval.span(top, bottom) else bounds.left to bounds.right
            max(from, left) to min(to, right)
        }
    }

    private fun ovalSilhouette(oval: RectF) = Silhouette { top, bottom ->
        // The edge of the line further from the middle is the one the oval narrows
        val halfHeight = oval.height() / 2
        val distance = max(abs(top - oval.centerY()), abs(bottom - oval.centerY()))
        val ratio = (distance / halfHeight).coerceAtMost(1f)
        val halfChord = oval.width() / 2 * sqrt(1 - ratio * ratio)
        oval.centerX() - halfChord to oval.centerX() + halfChord
    }

    /**
     * [ink] when it stands out on [background], as the original letters may be coloured, or else black or white.
     */
    private fun inkOf(ink: Int?, background: Int): Int {
        if (ink != null && ColorUtils.calculateContrast(ink, background or OPAQUE) >= MIN_INK_CONTRAST) return ink
        return if (ColorUtils.calculateLuminance(background) > 0.5) Color.BLACK else Color.WHITE
    }

    /**
     * The colour most of [area] has, within [oval] when given, which is the bubble's or the background's even where
     * the original text or an outline takes part of it, unlike an average.
     */
    private fun backgroundOf(bitmap: Bitmap, area: RectF, oval: RectF?): Int {
        val bounds = RectF(area).apply {
            intersect(0f, 0f, bitmap.width - 1f, bitmap.height - 1f)
        }
        val step = max(1f, sqrt(bounds.width() * bounds.height() / MAX_SAMPLES))
        val reds = mutableListOf<Int>()
        val greens = mutableListOf<Int>()
        val blues = mutableListOf<Int>()
        var y = bounds.top
        while (y <= bounds.bottom) {
            var x = bounds.left
            while (x <= bounds.right) {
                if (oval == null || inOval(oval, x, y)) {
                    val pixel = bitmap.getPixel(x.toInt(), y.toInt())
                    reds += Color.red(pixel)
                    greens += Color.green(pixel)
                    blues += Color.blue(pixel)
                }
                x += step
            }
            y += step
        }
        if (reds.isEmpty()) return Color.WHITE
        return Color.rgb(reds.median(), greens.median(), blues.median())
    }

    /**
     * Whether a bubble is a box rather than round: the way from its [oval]'s centre out to the corners of its bounds
     * stays [background], where a round bubble crosses its outline. The corners alone don't tell, as a round bubble
     * on a page of the same colour has them too.
     */
    private fun isSquare(bitmap: Bitmap, oval: RectF, background: Int): Boolean {
        val dx = oval.width() * CORNER_PROBE
        val dy = oval.height() * CORNER_PROBE
        val corners = listOf(
            oval.left + dx to oval.top + dy,
            oval.right - dx to oval.top + dy,
            oval.left + dx to oval.bottom - dy,
            oval.right - dx to oval.bottom - dy,
        )
        val matching = corners.count { (cornerX, cornerY) ->
            // From past where the text usually sits, and past where a round bubble's outline crosses
            (0..CORNER_STEPS).all { step ->
                val share = CORNER_PATH_START + (1f - CORNER_PATH_START) * step / CORNER_STEPS
                val x = oval.centerX() + (cornerX - oval.centerX()) * share
                val y = oval.centerY() + (cornerY - oval.centerY()) * share
                val px = x.toInt().coerceIn(0, bitmap.width - 1)
                val py = y.toInt().coerceIn(0, bitmap.height - 1)
                colorDistance(bitmap.getPixel(px, py), background) < SAME_COLOR_DISTANCE
            }
        }
        return matching >= SQUARE_CORNERS
    }

    private fun colorDistance(a: Int, b: Int): Int {
        return abs(Color.red(a) - Color.red(b)) + abs(Color.green(a) - Color.green(b)) +
            abs(Color.blue(a) - Color.blue(b))
    }

    /**
     * Takes the original text of [shape] off the page, and returns whether the translation now goes over the art.
     */
    private fun erase(bitmap: Bitmap, canvas: Canvas, shape: Shape): Boolean {
        val glyphs = shape.glyphs
        if (glyphs != null) {
            // Read again, as an earlier translation may have painted part of the region
            val region = glyphs.region
            val pixels = IntArray(region.width() * region.height())
            bitmap.getPixels(pixels, 0, region.width(), region.left, region.top, region.width(), region.height())
            if (!glyphs.shaded || !redrawArt(bitmap, region, glyphs.mask)) {
                val background = shape.background or OPAQUE
                glyphs.mask.forEachIndexed { index, letter -> if (letter) pixels[index] = background }
                bitmap.setPixels(pixels, 0, region.width(), region.left, region.top, region.width(), region.height())
            }
            glyphs.touching?.let { redrawArt(bitmap, region, it) }
            explain("traced ${glyphs.how}" + if (glyphs.touching != null) ", touching redrawn" else "")
            return false
        }
        val outline = outlineIn(bitmap, shape)
        eraseLettering(bitmap, shape)?.let { overArt ->
            // Loose text takes off the letters alone, which the art crossing the halo around them would bring back
            if (shape.oval != null) outline?.restore(bitmap)
            return overArt
        }
        // The model makes up what it doesn't see, such as a face, in a hole as large as a bubble's lines, so a
        // bubble is covered with its own colour instead
        if (shape.oval == null && redraw(bitmap, shape)) return true
        val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = shape.background }
        explain(
            if (shape.oval ==
                null
            ) {
                "covered"
            } else if (shape.square) {
                "covered, square bubble"
            } else {
                "covered, round bubble"
            },
        )
        if (shape.oval != null) {
            // Only in a box: the oval of a bubble that isn't one, such as two joined, crosses its outline
            if (shape.square) canvas.drawOval(shape.oval, fill)
            // Text that reaches into the corners of a square caption is outside the oval, while in a round bubble
            // the lines' boxes would cover its outline and the art past it
            canvas.save()
            if (!shape.square && shape.clip != null) {
                canvas.clipPath(Path().apply { addOval(shape.clip, Path.Direction.CW) })
            } else if (shape.clip != null) {
                canvas.clipRect(shape.clip)
            }
            shape.lines.forEach { canvas.drawRect(it, fill) }
            canvas.restore()
            outline?.restore(bitmap)
        } else {
            // Text by a panel's border or an outline would otherwise take a piece of it under the cover
            val radius = min(shape.cover.width(), shape.cover.height()) * CORNER_RATIO
            canvas.drawRoundRect(shape.cover, radius, radius, fill)
            outline?.restore(bitmap)
        }
        return false
    }

    /**
     * Takes off the letters [textMask] finds within the lines of [shape], where tracing couldn't tell them from what
     * is around them, and returns whether the translation now goes over the art, or null when none were found. The
     * art is drawn again under the letters alone, a hole too thin for the inpainter to make anything up in, or they
     * are painted the background's colour where that is all around them.
     */
    private fun eraseLettering(bitmap: Bitmap, shape: Shape): Boolean? {
        if (shape.lines.isEmpty()) return null
        val bounds = RectF(shape.lines.first())
        shape.lines.forEach { bounds.union(it) }
        val margin = max(bounds.width(), bounds.height()) * INPAINT_CONTEXT
        val region = Rect(
            floor(bounds.left - margin).toInt(),
            floor(bounds.top - margin).toInt(),
            ceil(bounds.right + margin).toInt(),
            ceil(bounds.bottom + margin).toInt(),
        )
        if (!region.intersect(0, 0, bitmap.width, bitmap.height)) return null
        if (region.width().toLong() * region.height() > MAX_REGION_PIXELS) return null
        val found = textMask(bitmap, region) ?: return null.also { explain("no text mask") }
        val width = region.width()
        val height = region.height()
        // Kept off a round bubble's outline, which the model may take for a stroke of a letter
        val roundClip = shape.oval.takeIf { !shape.square }
        val lineHeight = shape.lines.map { min(it.width(), it.height()) }.median()
        // A line the reader missed beside those it read is lettering too, which would stay under the translation
        val block = RectF(bounds).apply { inset(-lineHeight * MISSED_LINE_REACH, -lineHeight * MISSED_LINE_REACH) }
        val inLines = BooleanArray(width * height) { index ->
            val x = region.left + index % width + 0.5f
            val y = region.top + index / width + 0.5f
            block.contains(x, y) && (roundClip == null || inOval(roundClip, x, y))
        }
        val pixels = IntArray(width * height)
        bitmap.getPixels(pixels, 0, width, region.left, region.top, width, height)
        // The model misses letters with a halo, or over busy art, that are plain to see in the ink's colour. Only on
        // the lines read, as bits of the art in that colour are as small as letters
        val reach = lineHeight * GLYPH_REACH_TO_LINE
        val readLines = shape.lines.map { RectF(it).apply { inset(-reach, -reach) } }
        val onLines = BooleanArray(width * height) { index ->
            val x = region.left + index % width + 0.5f
            val y = region.top + index / width + 0.5f
            inLines[index] && readLines.any { it.contains(x, y) }
        }
        val maxSide = (lineHeight * MAX_GLYPH_TO_LINE).roundToInt()
        val minSide = (lineHeight * MIN_GLYPH_TO_LINE).roundToInt()
        val drawn = inkLetters(pixels, width, onLines, shape.ink, maxSide, minSide)
        // Past the lines read, where only a missed line is, the model also takes curved strokes of the art and the
        // points of a spiky outline for letters, which run on out of the block or aren't in the ink
        val missed = inkLetters(pixels, width, inLines, shape.ink, maxSide, minSide)
        val letters = BooleanArray(inLines.size) {
            inLines[it] && (drawn[it] || (found[it] && (onLines[it] || missed[it])))
        }
        val lineArea = inLines.count { it }
        if (lineArea == 0 || letters.count { it } < lineArea * MIN_LETTERING_SHARE) {
            explain("too few letters found")
            return null
        }
        // The model's edge falls inside the letters' soft rims, which would be left as grey ghosts
        val radius = max(LETTERING_GROWTH, (lineHeight * LETTERING_GROWTH_TO_LINE).roundToInt())
        val hole = dilate(letters, width, height, radius)
        for (index in hole.indices) hole[index] = hole[index] && inLines[index]
        val outside = BooleanArray(inLines.size) { !inLines[it] }
        // The outline letterers draw around text over the art would stay as a ghost of it
        // Loose text is told from the page past it, as the halo can take most of its lines
        val page = if (shape.oval == null) colorAround(pixels, width, inLines) else null
        haloColor(pixels, width, letters, inLines, page ?: shape.background)?.let { halo ->
            val inHalo = BooleanArray(pixels.size) { colorDistance(pixels[it], halo) < SAME_COLOR_DISTANCE }
            repeat(max(LETTERING_GROWTH, (lineHeight * HALO_GROWTH_TO_LINE).roundToInt())) {
                grow(hole, outside, width, height, inHalo)
            }
            explain("halo")
        }
        // What is around the hole, rather than within the lines, where a halo can take most of them
        val background = (colorAround(pixels, width, hole) ?: shape.background) or OPAQUE
        if (!isFlatAround(bitmap, region, hole, background) && redrawArt(bitmap, region, hole)) {
            explain("letters found, redrawn")
            return shape.oval == null
        }
        explain("letters found, painted flat")
        hole.forEachIndexed { index, letter -> if (letter) pixels[index] = background }
        bitmap.setPixels(pixels, 0, width, region.left, region.top, width, height)
        return false
    }

    /**
     * Draws the art again in [hole] of [region]: from the pattern around it where one repeats, as screentone or a
     * shade does exactly, or else by the inpainting model, which blurs and smudges such patterns. Returns whether
     * either could.
     */
    private fun redrawArt(bitmap: Bitmap, region: Rect, hole: BooleanArray): Boolean {
        val pixels = IntArray(region.width() * region.height())
        bitmap.getPixels(pixels, 0, region.width(), region.left, region.top, region.width(), region.height())
        if (fillFromPattern(pixels, region.width(), hole)) {
            bitmap.setPixels(pixels, 0, region.width(), region.left, region.top, region.width(), region.height())
            explain("pattern")
            return true
        }
        explain("model")
        if (!inpaint(bitmap, region, hole)) return false
        // The models paint in colour, which on a black and white page shows as made up yellow or orange shapes
        if (isGrey(pixels, hole)) {
            bitmap.getPixels(pixels, 0, region.width(), region.left, region.top, region.width(), region.height())
            hole.forEachIndexed { index, inHole ->
                if (inHole) {
                    val grey = (
                        Color.red(pixels[index]) * 299 + Color.green(pixels[index]) * 587 +
                            Color.blue(pixels[index]) * 114
                        ) / 1000
                    pixels[index] = Color.rgb(grey, grey, grey)
                }
            }
            bitmap.setPixels(pixels, 0, region.width(), region.left, region.top, region.width(), region.height())
        }
        return true
    }

    /** Whether what is around [hole] in [pixels] is all shades of grey, as on a black and white page. */
    private fun isGrey(pixels: IntArray, hole: BooleanArray): Boolean = pixels.indices.all { index ->
        hole[index] || pixels[index].let { pixel ->
            val red = Color.red(pixel)
            val green = Color.green(pixel)
            val blue = Color.blue(pixel)
            max(red, max(green, blue)) - min(red, min(green, blue)) <= GREY_SPREAD
        }
    }

    /** The [pixels] of [region] that are a bubble's [outline], to be put back after the bubble is covered. */
    private class OutlineGuard(val region: Rect, val pixels: IntArray, val outline: BooleanArray) {
        fun restore(bitmap: Bitmap) {
            val width = region.width()
            val current = IntArray(pixels.size)
            bitmap.getPixels(current, 0, width, region.left, region.top, width, region.height())
            outline.forEachIndexed { index, kept -> if (kept) current[index] = pixels[index] }
            bitmap.setPixels(current, 0, width, region.left, region.top, width, region.height())
        }
    }

    /**
     * What the cover of the bubble [shape] would take of its outline: the marks within the lines' boxes and past its
     * oval that join up with marks past it outside all of them, as an outline runs on around the bubble while the
     * letters stay inside the lines. Null when the cover takes none of it, or the bubble isn't flat enough to tell.
     */
    private fun outlineIn(bitmap: Bitmap, shape: Shape): OutlineGuard? {
        val oval = shape.oval
        // Text outside a bubble is covered as a whole, which any line running into it is
        val covers = if (oval != null) shape.lines else listOf(shape.cover)
        val bounds = RectF(covers.firstOrNull() ?: return null)
        covers.forEach { bounds.union(it) }
        val region = Rect(
            floor(bounds.left).toInt() - GUARD_MARGIN,
            floor(bounds.top).toInt() - GUARD_MARGIN,
            ceil(bounds.right).toInt() + GUARD_MARGIN,
            ceil(bounds.bottom).toInt() + GUARD_MARGIN,
        )
        if (!region.intersect(0, 0, bitmap.width, bitmap.height)) return null
        val width = region.width()
        val height = region.height()
        val pixels = IntArray(width * height)
        bitmap.getPixels(pixels, 0, width, region.left, region.top, width, height)
        val mark = BooleanArray(pixels.size) { colorDistance(pixels[it], shape.background) >= SAME_COLOR_DISTANCE }
        val covered = BooleanArray(pixels.size)
        // The outline runs past the oval, while the letters keep inside it
        val rim = BooleanArray(pixels.size)
        var inner = 0
        var flat = 0
        for (index in pixels.indices) {
            val x = region.left + index % width + 0.5f
            val y = region.top + index / width + 0.5f
            covered[index] = covers.any { it.contains(x, y) }
            rim[index] = oval == null || !inOval(oval, x, y)
            if (!rim[index] && !covered[index]) {
                inner++
                if (!mark[index]) flat++
            }
        }
        // In a see-through bubble the art behind joins up with the letters, which would all be kept
        if (inner > 0 && flat < inner * MIN_FLAT_BUBBLE) return null
        val reached = BooleanArray(pixels.size)
        val queue = IntArray(pixels.size)
        var tail = 0
        for (index in pixels.indices) {
            if (mark[index] && rim[index] && !covered[index]) {
                reached[index] = true
                queue[tail++] = index
            }
        }
        var head = 0
        while (head < tail) {
            forEachNeighbour(queue[head++], width, height) { next ->
                if (mark[next] && rim[next] && !reached[next]) {
                    reached[next] = true
                    queue[tail++] = next
                }
            }
        }
        val outline = BooleanArray(pixels.size) { reached[it] && covered[it] }
        if (outline.none { it }) return null
        return OutlineGuard(region, pixels, outline)
    }

    /**
     * Has the art drawn again where the lines of [shape] were, within the outline of a round bubble, and returns
     * whether it was.
     */
    private fun redraw(bitmap: Bitmap, shape: Shape): Boolean {
        if (shape.lines.isEmpty()) return false
        val bounds = RectF(shape.lines.first())
        shape.lines.forEach { bounds.union(it) }
        val margin = max(bounds.width(), bounds.height()) * INPAINT_CONTEXT
        val region = Rect(
            floor(bounds.left - margin).toInt(),
            floor(bounds.top - margin).toInt(),
            ceil(bounds.right + margin).toInt(),
            ceil(bounds.bottom + margin).toInt(),
        )
        if (!region.intersect(0, 0, bitmap.width, bitmap.height)) return false
        val width = region.width()
        // Kept off the outline, which the art drawn again would otherwise trace a second time inside the bubble
        val roundClip = shape.oval.takeIf { !shape.square }
        val hole = BooleanArray(width * region.height()) { index ->
            val x = region.left + index % width + 0.5f
            val y = region.top + index / width + 0.5f
            shape.lines.any { it.contains(x, y) } && (roundClip == null || inOval(roundClip, x, y))
        }
        if (hole.none { it }) return false
        if (isFlatAround(bitmap, region, hole, shape.background)) return false
        explain("lines redrawn")
        return redrawArt(bitmap, region, hole)
    }

    /**
     * Whether what's around [hole] in [region] is mostly [background], such as a bubble the detector missed, which
     * its colour covers exactly where the model could make something up.
     */
    private fun isFlatAround(bitmap: Bitmap, region: Rect, hole: BooleanArray, background: Int): Boolean {
        val pixels = IntArray(region.width() * region.height())
        bitmap.getPixels(pixels, 0, region.width(), region.left, region.top, region.width(), region.height())
        var around = 0
        var flat = 0
        pixels.forEachIndexed { index, pixel ->
            if (hole[index]) return@forEachIndexed
            around++
            if (colorDistance(pixel, background) < SAME_COLOR_DISTANCE) flat++
        }
        return around == 0 || flat >= around * MIN_FLAT_SHARE
    }

    private fun textPaint(locale: Locale, typeface: Typeface) = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
        this.typeface = typeface
        textLocale = locale
        strokeJoin = Paint.Join.ROUND
    }

    /**
     * Letters [text] in [shape] on [bitmap] through [canvas] with [paint] in its [tone], at the shape's slant, with a
     * halo [onArt] where the drawing behind would hide the letters.
     */
    private fun letter(
        bitmap: Bitmap,
        canvas: Canvas,
        shape: Shape,
        text: String,
        size: Float,
        paint: TextPaint,
        tone: Tone,
        onArt: Boolean,
        hyphenate: Boolean,
    ) {
        paint.textSize = size
        paint.style(tone)
        val ink = if (tone == Tone.WHISPER) {
            ColorUtils.blendARGB(shape.ink, shape.background, WHISPER_FADE)
        } else {
            shape.ink
        }
        val area = shape.text
        var lettering = layout(text, paint, area, shape.silhouette, alignmentOf(tone), hyphenate)
        // The page's size breaks the lines elsewhere than the size the text was fitted at, which may reach the outline
        // or cut a word where a narrow line can't hold it
        while (
            paint.textSize > MIN_TEXT_SIZE &&
            !(
                withinShape(lettering, area, shape.silhouette, alignmentOf(tone)) &&
                    keepsWords(lettering, text, paint, hyphenate)
                )
        ) {
            paint.textSize = max(MIN_TEXT_SIZE, paint.textSize * SHRINK_STEP)
            lettering = layout(text, paint, area, shape.silhouette, alignmentOf(tone), hyphenate)
        }
        val layout = lettering.layout
        // Read before drawing, from what the letters go over once the original is gone
        val halo = onArt && needsHalo(bitmap, area, ink)
        explain(
            "lettered at ${paint.textSize.roundToInt()} px in ${area.width().roundToInt()}x" +
                "${area.height().roundToInt()}, ${layout.lineCount} lines" + if (halo) ", halo" else "",
        )
        canvas.save()
        if (shape.angle != 0f) canvas.rotate(shape.angle, area.centerX(), area.centerY())
        canvas.translate(area.left, area.top + (area.height() - layout.height) / 2)
        // The layout draws with the paint it was made with, so the halo goes first and the letters over it
        if (halo) {
            paint.style = Paint.Style.STROKE
            paint.strokeWidth = paint.textSize * HALO
            paint.color = if (ColorUtils.calculateLuminance(ink) > 0.5) Color.BLACK else Color.WHITE
            layout.draw(canvas)
            paint.style = Paint.Style.FILL
        }
        paint.color = ink
        layout.draw(canvas)
        canvas.restore()
    }

    private fun soundEffectArea(translation: TranslatedText, pageWidth: Int): RectF {
        val area = RectF(translation.bounds)
        translation.lines.forEach { area.union(RectF(it)) }
        val minWidth = area.height() * MIN_WIDTH_TO_HEIGHT
        if (area.width() < minWidth) {
            val extra = (minWidth - area.width()) / 2
            area.left = max(0f, area.left - extra)
            area.right = min(pageWidth.toFloat(), area.right + extra)
        }
        return area
    }

    private fun letterSoundEffect(canvas: Canvas, area: RectF, text: String, locale: Locale) {
        val paint = textPaint(locale, soundEffectTypeface)
        paint.textSize = fitSize(text, paint, area, null)
        val layout = layout(text, paint, area, null).layout
        canvas.save()
        canvas.translate(area.left, area.top + (area.height() - layout.height) / 2)
        // The layout draws with the paint it was made with, so the outline goes first and the fill over it
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = paint.textSize * SOUND_EFFECT_OUTLINE
        paint.color = Color.WHITE
        layout.draw(canvas)
        paint.style = Paint.Style.FILL
        paint.color = Color.BLACK
        layout.draw(canvas)
        canvas.restore()
    }

    /**
     * Letters [text] small on a light label under the sound effect drawn in [area], or above it at the foot of the
     * page, leaving the drawing as it is.
     */
    private fun labelSoundEffect(canvas: Canvas, area: RectF, text: String, locale: Locale, typeface: Typeface) {
        val paint = textPaint(locale, typeface)
        paint.textSize = max(MIN_TEXT_SIZE, canvas.width * LABEL_SIZE_TO_WIDTH)
        val padding = paint.textSize * LABEL_PADDING
        val maxWidth = max(area.width(), canvas.width * LABEL_MAX_WIDTH)
            .coerceAtMost(canvas.width - 2 * padding)
            .toInt()
            .coerceAtLeast(1)
        val layout = StaticLayout.Builder.obtain(text, 0, text.length, paint, maxWidth)
            .setAlignment(Layout.Alignment.ALIGN_CENTER)
            .setIncludePad(false)
            .build()
        val textWidth = (0..<layout.lineCount).maxOf { layout.getLineWidth(it) }
        val width = min(textWidth + 2 * padding, canvas.width.toFloat())
        val height = layout.height + 2 * padding
        val left = (area.centerX() - width / 2).coerceIn(0f, canvas.width - width)
        val below = area.bottom + padding
        val top = if (below + height <= canvas.height) below else max(0f, area.top - padding - height)
        val label = RectF(left, top, left + width, top + height)
        val radius = min(height / 2, paint.textSize)
        val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            alpha = LABEL_ALPHA
        }
        canvas.drawRoundRect(label, radius, radius, fill)
        val border = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = paint.textSize * LABEL_BORDER
            color = Color.BLACK
        }
        canvas.drawRoundRect(label, radius, radius, border)
        paint.color = Color.BLACK
        canvas.save()
        canvas.translate(label.centerX() - maxWidth / 2f, label.top + padding)
        layout.draw(canvas)
        canvas.restore()
    }

    /**
     * The largest size [text] fits [area] in, shaped to [silhouette] when given without any letter past it,
     * breaking words only where they hyphenate when [hyphenate], or else only between them.
     */
    private fun fitSize(
        text: String,
        paint: TextPaint,
        area: RectF,
        silhouette: Silhouette?,
        alignment: Layout.Alignment = Layout.Alignment.ALIGN_CENTER,
        hyphenate: Boolean = true,
    ): Float {
        var low = MIN_TEXT_SIZE
        var high = max(MIN_TEXT_SIZE, area.height())
        while (high - low > 1f) {
            paint.textSize = (low + high) / 2
            val lettering = layout(text, paint, area, silhouette, alignment, hyphenate)
            val fits = lettering.layout.height <= area.height() &&
                keepsWords(lettering, text, paint, hyphenate) &&
                withinShape(lettering, area, silhouette, alignment)
            if (fits) low = paint.textSize else high = paint.textSize
        }
        return low
    }

    /**
     * A [layout] whose lines are each as wide as [widths] says, starting [lefts] in, the last of each going on for
     * any further line.
     */
    private class Lettering(val layout: StaticLayout, val widths: IntArray?, val lefts: IntArray?)

    /**
     * [text] laid out in [area], with each line as wide as [silhouette] allows at its height. As the lines depend on
     * their widths, the widths are worked out again from the lines until their number settles, as a line more than
     * the widths were worked out for takes the last one, too wide for where the outline narrows below it.
     */
    private fun layout(
        text: String,
        paint: TextPaint,
        area: RectF,
        silhouette: Silhouette?,
        alignment: Layout.Alignment = Layout.Alignment.ALIGN_CENTER,
        hyphenate: Boolean = true,
    ): Lettering {
        val width = area.width().roundToInt().coerceAtLeast(1)
        var lettering = Lettering(layout(text, paint, width, null, null, alignment, hyphenate), null, null)
        if (silhouette == null) return lettering
        for (pass in 0 until SHAPE_PASSES) {
            val layout = lettering.layout
            if (pass > 0 && lettering.widths?.size == layout.lineCount) break
            val lineHeight = layout.height.toFloat() / layout.lineCount
            val top = area.top + (area.height() - layout.height) / 2
            val maxIndent = max(0, width / 2 - 1)
            val lefts = IntArray(layout.lineCount)
            val rights = IntArray(layout.lineCount)
            for (line in 0 until layout.lineCount) {
                val (from, to) = silhouette.span(top + line * lineHeight, top + (line + 1) * lineHeight)
                lefts[line] = (from - area.left).roundToInt().coerceIn(0, maxIndent)
                rights[line] = (area.right - to).roundToInt().coerceIn(0, maxIndent)
            }
            lettering = Lettering(
                layout(text, paint, width, lefts, rights, alignment, hyphenate),
                IntArray(lefts.size) { width - lefts[it] - rights[it] },
                lefts,
            )
        }
        return lettering
    }

    private fun layout(
        text: String,
        paint: TextPaint,
        width: Int,
        lefts: IntArray?,
        rights: IntArray?,
        alignment: Layout.Alignment,
        hyphenate: Boolean,
    ): StaticLayout {
        return StaticLayout.Builder.obtain(text, 0, text.length, paint, width)
            .setAlignment(alignment)
            .setBreakStrategy(Layout.BREAK_STRATEGY_BALANCED)
            .setHyphenationFrequency(
                if (hyphenate) Layout.HYPHENATION_FREQUENCY_NORMAL else Layout.HYPHENATION_FREQUENCY_NONE,
            )
            .setIncludePad(false)
            // Letterers set lines closer than the font's own spacing
            .setLineSpacing(0f, LINE_SPACING)
            .setIndents(lefts, rights)
            .build()
    }

    /**
     * Whether every line of [lettering] ends between words or, when it may [hyphenate], where a word hyphenates. A
     * word is only cut without a hyphen when it's wider than the lines it's on, so a cut word that would fit one of
     * them was hyphenated.
     */
    private fun keepsWords(lettering: Lettering, text: String, paint: TextPaint, hyphenate: Boolean): Boolean {
        val layout = lettering.layout
        return (0 until layout.lineCount - 1).all { line ->
            val end = layout.getLineEnd(line)
            if (text[end - 1].isWhitespace() || text[end].isWhitespace() || text[end - 1] == '-') return@all true
            // Without hyphenation, any word cut was cut without a hyphen
            if (!hyphenate) return@all false
            var start = end
            while (start > 0 && !text[start - 1].isWhitespace()) start--
            var stop = end
            while (stop < text.length && !text[stop].isWhitespace()) stop++
            val word = paint.measureText(text, start, stop)
            word <= max(lettering.widthOf(line), lettering.widthOf(line + 1))
        }
    }

    /**
     * Whether every line of [lettering], centred in [area] as it's drawn, lies within the span [silhouette] has at
     * its height, its descenders included.
     */
    private fun withinShape(
        lettering: Lettering,
        area: RectF,
        silhouette: Silhouette?,
        alignment: Layout.Alignment,
    ): Boolean {
        silhouette ?: return true
        val layout = lettering.layout
        val top = area.top + (area.height() - layout.height) / 2
        val descent = layout.paint.descent()
        return (0 until layout.lineCount).all { line ->
            if (layout.getLineMax(line) <= 0f) return@all true
            val lineTop = top + layout.getLineTop(line)
            val lineBottom = top + max(layout.getLineBottom(line).toFloat(), layout.getLineBaseline(line) + descent)
            val (from, to) = silhouette.span(lineTop, lineBottom)
            val indent = lettering.lefts?.let { it[min(line, it.size - 1)] } ?: 0
            val room = lettering.widthOf(line) - layout.getLineMax(line)
            // Worked out from the indents, which not every version of Layout.getLineLeft takes into account
            val left = area.left + indent + if (alignment == Layout.Alignment.ALIGN_CENTER) room / 2 else 0f
            val right = left + layout.getLineMax(line)
            left >= from - SHAPE_SLACK && right <= to + SHAPE_SLACK
        }
    }

    private fun Lettering.widthOf(line: Int): Int {
        val widths = widths ?: return layout.width
        return widths[min(line, widths.size - 1)]
    }

    private fun inOval(oval: RectF, x: Float, y: Float): Boolean {
        val dx = (x - oval.centerX()) / (oval.width() / 2)
        val dy = (y - oval.centerY()) / (oval.height() / 2)
        return dx * dx + dy * dy <= 1f
    }

    private fun List<Int>.median(): Int = sorted()[size / 2]

    @JvmName("medianOfFloats")
    private fun List<Float>.median(): Float = sorted()[size / 2]

    private companion object {
        const val MIN_TEXT_SIZE = 8f
        const val LINE_PADDING = 0.15f
        const val MIN_LINE_PADDING = 2f
        const val OUTLINE_INSET = 0.06f
        const val TEXT_INSET = 0.04f
        const val MIN_WIDTH_TO_HEIGHT = 0.7f
        const val CORNER_RATIO = 0.2f
        const val MAX_SAMPLES = 2000f
        const val SHAPE_PASSES = 4
        const val SHAPE_SLACK = 1f
        const val MAX_MARK_TO_LINE = 1.6f
        const val WALL_MARGIN = 2
        const val MAX_MARK_WIDTH = 10f
        const val MAX_SPECK_TO_LINE = 0.3f
        const val MAX_SPECKS = 20
        const val MIN_SHADE_SAMPLES = 50
        const val MIN_SHADED_SHARE = 0.03f
        const val SHADE_DISTANCE = 24
        const val GUARD_MARGIN = 2
        const val MIN_STROKE = 3
        const val STROKE_TO_LINE = 0.2f
        const val MIN_SPIKY_ROWS = 12
        const val SPIKE_DEPTH = 0.03f
        const val MIN_SPIKE_TURNS = 3
        const val MIN_CAPITAL_LETTERS = 4
        const val CAPITAL_SHARE = 0.9f
        const val MIN_SLANT = 4f
        const val MAX_SLANT = 35f
        const val MAX_CLOSE_SHARE = 0.08f
        const val SHRINK_STEP = 0.95f
        const val MIN_UNHYPHENATED_SIZE = 0.9f
        const val SOUND_EFFECT_OUTLINE = 0.18f
        const val LABEL_SIZE_TO_WIDTH = 0.028f
        const val LABEL_PADDING = 0.3f
        const val LABEL_MAX_WIDTH = 0.4f
        const val LABEL_BORDER = 0.08f
        const val LABEL_ALPHA = 235
        const val CORNER_PROBE = 0.04f
        const val CORNER_PATH_START = 0.6f
        const val CORNER_STEPS = 24
        const val SAME_COLOR_DISTANCE = 60
        const val SQUARE_CORNERS = 3
        const val OPAQUE = 0xFF000000.toInt()

        const val MIN_REGION_SIDE = 4
        const val MAX_REGION_PIXELS = 4_000_000L
        const val MIN_INK = 0.03f
        const val MIN_FLAT_SHARE = 0.8f
        const val MIN_INSIDE_SHARE = 0.3f
        const val MIN_FLAT_BUBBLE = 0.75f
        const val MIN_HELD_ROWS = 0.8f
        const val MIN_HELD_LINES = 0.85f
        const val MISSED_LINE_REACH = 1.5f
        const val GLYPH_GROWTH = 2
        const val FAINT_GROWTH = 4
        const val FAINT_DISTANCE = 12
        const val BUBBLE_LINE_REACH = 0.5f
        const val BUBBLE_MARGIN = 0.07f
        const val MIN_BUBBLE_MARGIN = 2f
        const val MIN_INK_CONTRAST = 3.0
        const val PAGE_SIZE_SLACK = 1.15f
        const val MAX_TEXT_SIZE_TO_WIDTH = 0.045f
        const val INPAINT_CONTEXT = 0.25f
        const val MIN_LETTERING_SHARE = 0.03f
        const val LETTERING_GROWTH = 2
        const val LETTERING_GROWTH_TO_LINE = 0.04f
        const val HALO_GROWTH_TO_LINE = 0.2f
        const val MAX_GLYPH_TO_LINE = 1.3f
        const val MIN_GLYPH_TO_LINE = 0.2f
        const val GLYPH_REACH_TO_LINE = 0.25f

        /** How far apart a JPEG leaves the channels of a grey. */
        const val GREY_SPREAD = 24
        const val HALO = 0.15f
        const val LINE_SPACING = 0.9f
        const val MIN_TOUCHING = 0.01f
        const val SHOUT_SCALE = 1.3f
        const val WHISPER_SCALE = 0.85f
        const val THOUGHT_SKEW = -0.2f
        const val WHISPER_FADE = 0.35f
        const val SHOUT_EXCLAMATIONS = 2
        val EMOJI = 0x1F000..0x1FAFF
        val EMOJI_FACES = 0x2639..0x263A
        const val VARIATION_SELECTOR = 0xFE0F
        const val ZERO_WIDTH_JOINER = 0x200D
        val SPACES = Regex(" {2,}")
    }
}
