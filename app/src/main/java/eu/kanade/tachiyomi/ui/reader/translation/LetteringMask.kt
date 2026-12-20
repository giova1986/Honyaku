package eu.kanade.tachiyomi.ui.reader.translation

import kotlin.math.abs

/**
 * The letters among [pixels], ARGB rows [width] wide, drawn in [ink] within [allowed]: each run of pixels near the
 * ink no wider or taller than [maxSide] and at least [minSide] one way, which lies wholly within [allowed]. Lines of
 * the art in the same colour run on past the text or are longer than a letter, and dots of a tone are smaller.
 */
internal fun inkLetters(
    pixels: IntArray,
    width: Int,
    allowed: BooleanArray,
    ink: Int,
    maxSide: Int,
    minSide: Int,
): BooleanArray {
    val height = pixels.size / width
    val near = BooleanArray(pixels.size) { colorGap(pixels[it], ink) < INK_DISTANCE }
    val letters = BooleanArray(pixels.size)
    val seen = BooleanArray(pixels.size)
    val component = IntArray(pixels.size)
    for (start in pixels.indices) {
        if (!near[start] || seen[start]) continue
        var size = 0
        var left = width
        var right = -1
        var top = height
        var bottom = -1
        var inside = true
        component[size++] = start
        seen[start] = true
        var next = 0
        while (next < size) {
            val index = component[next++]
            val x = index % width
            val y = index / width
            if (!allowed[index]) inside = false
            left = minOf(left, x)
            right = maxOf(right, x)
            top = minOf(top, y)
            bottom = maxOf(bottom, y)
            for (dy in -1..1) {
                for (dx in -1..1) {
                    val nx = x + dx
                    val ny = y + dy
                    if (nx !in 0 until width || ny !in 0 until height) continue
                    val other = ny * width + nx
                    if (near[other] && !seen[other]) {
                        seen[other] = true
                        component[size++] = other
                    }
                }
            }
        }
        val across = right - left + 1
        val down = bottom - top + 1
        if (inside && across <= maxSide && down <= maxSide && maxOf(across, down) >= minSide) {
            for (i in 0 until size) letters[component[i]] = true
        }
    }
    return letters
}

/**
 * The colour of the halo letterers draw around text over the art, as found just outside [letters] within [allowed],
 * or null where there is none that differs from [background].
 */
internal fun haloColor(
    pixels: IntArray,
    width: Int,
    letters: BooleanArray,
    allowed: BooleanArray,
    background: Int,
): Int? {
    val height = pixels.size / width
    val inner = dilate(letters, width, height, HALO_RING_START)
    val outer = dilate(letters, width, height, HALO_RING_END)
    val ring = pixels.indices.filter { outer[it] && !inner[it] && allowed[it] }
    if (ring.size < MIN_HALO_SAMPLES) return null
    val color = medianColor(ring.map { pixels[it] })
    if (colorGap(color, background) < HALO_DISTANCE) return null
    val alike = ring.count { colorGap(pixels[it], color) < HALO_DISTANCE }
    return color.takeIf { alike >= ring.size * MIN_HALO_SHARE }
}

/** The colour most of the pixels just around [hole] have, or null when there are none. */
internal fun colorAround(pixels: IntArray, width: Int, hole: BooleanArray): Int? {
    val height = pixels.size / width
    val near = dilate(hole, width, height, AROUND)
    val ring = pixels.indices.filter { near[it] && !hole[it] }
    if (ring.isEmpty()) return null
    return medianColor(ring.map { pixels[it] })
}

/** [mask] grown by [radius] pixels each way, as a square. */
internal fun dilate(mask: BooleanArray, width: Int, height: Int, radius: Int): BooleanArray {
    val across = BooleanArray(mask.size)
    for (y in 0 until height) {
        var last = Int.MIN_VALUE / 2
        for (x in 0 until width) {
            if (mask[y * width + x]) last = x
            if (x - last <= radius) across[y * width + x] = true
        }
        last = Int.MAX_VALUE / 2
        for (x in width - 1 downTo 0) {
            if (mask[y * width + x]) last = x
            if (last - x <= radius) across[y * width + x] = true
        }
    }
    val grown = BooleanArray(mask.size)
    for (x in 0 until width) {
        var last = Int.MIN_VALUE / 2
        for (y in 0 until height) {
            if (across[y * width + x]) last = y
            if (y - last <= radius) grown[y * width + x] = true
        }
        last = Int.MAX_VALUE / 2
        for (y in height - 1 downTo 0) {
            if (across[y * width + x]) last = y
            if (last - y <= radius) grown[y * width + x] = true
        }
    }
    return grown
}

private fun medianColor(colors: List<Int>): Int {
    fun channel(shift: Int) = colors.map { (it shr shift) and 0xFF }.sorted()[colors.size / 2]
    return OPAQUE or (channel(16) shl 16) or (channel(8) shl 8) or channel(0)
}

private fun colorGap(a: Int, b: Int): Int = abs(((a shr 16) and 0xFF) - ((b shr 16) and 0xFF)) +
    abs(((a shr 8) and 0xFF) - ((b shr 8) and 0xFF)) + abs((a and 0xFF) - (b and 0xFF))

/** Wider than the painter's same colour, as the soft rims of letters drift from the ink. */
private const val INK_DISTANCE = 120
private const val HALO_DISTANCE = 60
private const val HALO_RING_START = 2
private const val HALO_RING_END = 3
private const val MIN_HALO_SAMPLES = 30
private const val MIN_HALO_SHARE = 0.7f
private const val AROUND = 3
private const val OPAQUE = 0xFF000000.toInt()
