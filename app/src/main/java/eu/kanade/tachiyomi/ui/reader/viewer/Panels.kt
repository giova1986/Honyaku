package eu.kanade.tachiyomi.ui.reader.viewer

import android.graphics.BitmapFactory
import okio.BufferedSource
import kotlin.math.abs

/** A panel of a page, in pixels of the image it was found in, right and bottom excluded. */
data class Panel(val left: Int, val top: Int, val right: Int, val bottom: Int) {
    val width get() = right - left
    val height get() = bottom - top

    fun scaled(factor: Float) = Panel(
        (left * factor).toInt(),
        (top * factor).toInt(),
        (right * factor).toInt(),
        (bottom * factor).toInt(),
    )
}

/**
 * The panels of the still page image in [source], read right to left when [rightToLeft], found on a copy a few
 * hundred pixels wide as gutters are wide enough to show there. Leaves [source] whole.
 */
fun findPanels(source: BufferedSource, rightToLeft: Boolean): List<Panel> {
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeStream(source.peek().inputStream(), null, bounds)
    if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return emptyList()
    var sample = 1
    while (bounds.outWidth / (sample * 2) >= PANEL_SCAN_WIDTH) sample *= 2
    val options = BitmapFactory.Options().apply { inSampleSize = sample }
    val bitmap = BitmapFactory.decodeStream(source.peek().inputStream(), null, options) ?: return emptyList()
    return try {
        val pixels = IntArray(bitmap.width * bitmap.height)
        bitmap.getPixels(pixels, 0, bitmap.width, 0, 0, bitmap.width, bitmap.height)
        val grey = IntArray(pixels.size) {
            val pixel = pixels[it]
            ((pixel shr 16 and 0xFF) * 299 + (pixel shr 8 and 0xFF) * 587 + (pixel and 0xFF) * 114) / 1000
        }
        val scale = bounds.outWidth.toFloat() / bitmap.width
        Panels.find(grey, bitmap.width, bitmap.height, rightToLeft).map { it.scaled(scale) }
    } finally {
        bitmap.recycle()
    }
}

private const val PANEL_SCAN_WIDTH = 400

/**
 * Finds the panels of a page by cutting it along the gutters, the bands of plain background running right across it
 * or a part of it, first across then down, and so on into each part (XY cut). Gutters a bubble or a drawing crosses
 * don't cut, which leaves those panels joined.
 */
object Panels {

    /**
     * The panels in the reading order of the page whose grey levels (0-255) are [grey], [width] by [height], read
     * right to left when [rightToLeft]; empty when there's only one, as then there's nothing to guide through.
     */
    fun find(grey: IntArray, width: Int, height: Int, rightToLeft: Boolean): List<Panel> {
        if (width < MIN_SIDE || height < MIN_SIDE) return emptyList()
        val page = Page(grey, width, height, background(grey, width, height), rightToLeft)
        val panels = page.cut(Panel(0, 0, width, height), depth = 0)
        return panels.takeIf { it.size > 1 }.orEmpty()
    }

    /** The commonest grey of the page's edges, which the gutters are drawn in. */
    private fun background(grey: IntArray, width: Int, height: Int): Int {
        val counts = IntArray(256)
        for (x in 0..<width) {
            counts[grey[x]]++
            counts[grey[(height - 1) * width + x]]++
        }
        for (y in 0..<height) {
            counts[grey[y * width]]++
            counts[grey[y * width + width - 1]]++
        }
        // Grouped in steps, as scans and JPEG spread one colour over a few levels
        val steps = IntArray(256 / LEVEL_STEP)
        counts.forEachIndexed { level, count -> steps[level / LEVEL_STEP] += count }
        return steps.indices.maxBy { steps[it] } * LEVEL_STEP + LEVEL_STEP / 2
    }

    private class Page(
        val grey: IntArray,
        val width: Int,
        val height: Int,
        val background: Int,
        val rightToLeft: Boolean,
    ) {
        private val minGutter = maxOf(2, minOf(width, height) / GUTTER_DIVISOR)

        private fun isPlain(x: Int, y: Int) = abs(grey[y * width + x] - background) <= TOLERANCE

        private fun isPlainRow(y: Int, area: Panel): Boolean {
            var ink = 0
            val allowed = (area.width * NOISE).toInt()
            for (x in area.left..<area.right) {
                if (!isPlain(x, y) && ++ink > allowed) return false
            }
            return true
        }

        private fun isPlainColumn(x: Int, area: Panel): Boolean {
            var ink = 0
            val allowed = (area.height * NOISE).toInt()
            for (y in area.top..<area.bottom) {
                if (!isPlain(x, y) && ++ink > allowed) return false
            }
            return true
        }

        fun cut(area: Panel, depth: Int): List<Panel> {
            val trimmed = trim(area) ?: return emptyList()
            if (depth >= MAX_DEPTH) return listOf(trimmed)
            val rows = runs(trimmed.top, trimmed.bottom, minOf(width, height) / MIN_PANEL_DIVISOR) {
                isPlainRow(it, trimmed)
            }
            if (rows.size > 1) {
                return rows.flatMap { (top, bottom) ->
                    cut(Panel(trimmed.left, top, trimmed.right, bottom), depth + 1)
                }
            }
            val columns = runs(trimmed.left, trimmed.right, minOf(width, height) / MIN_PANEL_DIVISOR) {
                isPlainColumn(it, trimmed)
            }
            if (columns.size > 1) {
                val ordered = if (rightToLeft) columns.reversed() else columns
                return ordered.flatMap { (left, right) ->
                    cut(Panel(left, trimmed.top, right, trimmed.bottom), depth + 1)
                }
            }
            return listOf(trimmed)
        }

        /** [area] without the plain margins around it, or null when it's all plain. */
        private fun trim(area: Panel): Panel? {
            var top = area.top
            while (top < area.bottom && isPlainRow(top, area)) top++
            var bottom = area.bottom
            while (bottom > top && isPlainRow(bottom - 1, area)) bottom--
            if (top >= bottom) return null
            val rows = Panel(area.left, top, area.right, bottom)
            var left = area.left
            while (left < area.right && isPlainColumn(left, rows)) left++
            var right = area.right
            while (right > left && isPlainColumn(right - 1, rows)) right--
            if (left >= right) return null
            return Panel(left, top, right, bottom)
        }

        /**
         * The stretches of [start] until [end] between gutters, the runs at least [minGutter] long where [plain]
         * holds. A stretch shorter than [minSize], such as a page number, joins the one before it, or after it when
         * first.
         */
        private fun runs(start: Int, end: Int, minSize: Int, plain: (Int) -> Boolean): List<Pair<Int, Int>> {
            val stretches = mutableListOf<Pair<Int, Int>>()
            var from = start
            var at = start
            while (at < end) {
                if (!plain(at)) {
                    at++
                    continue
                }
                var gutterEnd = at
                while (gutterEnd < end && plain(gutterEnd)) gutterEnd++
                if (gutterEnd - at >= minGutter && at > from) {
                    stretches += from to at
                    from = gutterEnd
                }
                at = gutterEnd
            }
            if (from < end) stretches += from to end
            val joined = mutableListOf<Pair<Int, Int>>()
            for (stretch in stretches) {
                val last = joined.lastOrNull()
                when {
                    last != null && stretch.second - stretch.first < minSize ->
                        joined[joined.lastIndex] = last.first to stretch.second
                    last != null && last.second - last.first < minSize ->
                        joined[joined.lastIndex] = last.first to stretch.second
                    else -> joined += stretch
                }
            }
            return joined
        }
    }

    /** Grey levels closer than this to the background count as background. */
    private const val TOLERANCE = 40

    /** Share of a gutter line that may be ink, for specks and scan dust. */
    private const val NOISE = 0.01f

    private const val LEVEL_STEP = 16

    /** A gutter is at least the page's shorter side over this. */
    private const val GUTTER_DIVISOR = 150

    /** A panel is at least the page's shorter side over this. */
    private const val MIN_PANEL_DIVISOR = 8

    private const val MAX_DEPTH = 6

    private const val MIN_SIDE = 32
}
