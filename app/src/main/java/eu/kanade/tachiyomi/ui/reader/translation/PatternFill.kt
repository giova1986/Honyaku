package eu.kanade.tachiyomi.ui.reader.translation

import kotlin.math.abs

/**
 * Fills the [hole] of [pixels], ARGB rows [width] wide, from the regular pattern around it: a flat colour, a smooth
 * shade or printed dots, found as the shortest shift that maps what surrounds the hole onto itself. Each pixel is
 * blended from the nearest kept ones that shift away on either side, so dots line up and shades run on. Returns
 * false, changing nothing, when no shift fits, as for drawn art, which an inpainting model draws better.
 */
internal fun fillFromPattern(pixels: IntArray, width: Int, hole: BooleanArray): Boolean {
    val height = pixels.size / width
    if (width < 2 || height < 2 || hole.none { it }) return false
    val ring = ringAround(hole, width, height)
    if (ring.size < MIN_RING) return false
    val step = maxOf(1, ring.size / MAX_SAMPLES)
    val samples = ring.filterIndexed { index, _ -> index % step == 0 }

    val shift = SHIFTS.firstOrNull { (dx, dy) ->
        var compared = 0
        var matched = 0
        for (index in samples) {
            val x = index % width + dx
            val y = index / width + dy
            if (x !in 0 until width || y !in 0 until height) continue
            val other = y * width + x
            if (hole[other]) continue
            compared++
            if (distance(pixels[index], pixels[other]) < MATCH) matched++
        }
        compared >= samples.size * MIN_COMPARED && matched >= compared * MIN_MATCH
    } ?: return false

    val (dx, dy) = shift
    val filled = pixels.copyOf()
    for (index in hole.indices) {
        if (!hole[index]) continue
        val x = index % width
        val y = index / width
        val ahead = nearestKept(hole, width, height, x, y, dx, dy)
        val behind = nearestKept(hole, width, height, x, y, -dx, -dy)
        filled[index] = when {
            ahead == null && behind == null -> return false
            ahead == null -> pixels[behind!!.first]
            behind == null -> pixels[ahead.first]
            else -> blend(pixels[ahead.first], ahead.second, pixels[behind.first], behind.second)
        }
    }
    filled.copyInto(pixels)
    return true
}

/** The kept pixels within [RING] of the hole. */
private fun ringAround(hole: BooleanArray, width: Int, height: Int): List<Int> {
    val near = hole.copyOf()
    repeat(RING) {
        val grown = near.copyOf()
        for (index in near.indices) {
            if (!near[index]) continue
            val x = index % width
            if (x > 0) grown[index - 1] = true
            if (x < width - 1) grown[index + 1] = true
            if (index >= width) grown[index - width] = true
            if (index < near.size - width) grown[index + width] = true
        }
        grown.copyInto(near)
    }
    return near.indices.filter { near[it] && !hole[it] }
}

/** The first pixel outside the hole from [x], [y] by steps of [dx], [dy], and how many steps away. */
private fun nearestKept(
    hole: BooleanArray,
    width: Int,
    height: Int,
    x: Int,
    y: Int,
    dx: Int,
    dy: Int,
): Pair<Int, Int>? {
    var steps = 1
    while (true) {
        val nx = x + dx * steps
        val ny = y + dy * steps
        if (nx !in 0 until width || ny !in 0 until height) return null
        val index = ny * width + nx
        if (!hole[index]) return index to steps
        steps++
    }
}

/** [a] and [b] mixed by how near each is, [aSteps] and [bSteps] away. */
private fun blend(a: Int, aSteps: Int, b: Int, bSteps: Int): Int {
    val total = aSteps + bSteps
    fun channel(shift: Int) = (((a shr shift) and 0xFF) * bSteps + ((b shr shift) and 0xFF) * aSteps) / total
    return OPAQUE or (channel(16) shl 16) or (channel(8) shl 8) or channel(0)
}

private fun distance(a: Int, b: Int): Int = abs(((a shr 16) and 0xFF) - ((b shr 16) and 0xFF)) +
    abs(((a shr 8) and 0xFF) - ((b shr 8) and 0xFF)) + abs((a and 0xFF) - (b and 0xFF))

private const val RING = 6
private const val MIN_RING = 40
private const val MAX_SAMPLES = 4000
private const val MAX_SHIFT = 16
private const val MATCH = 60
private const val MIN_MATCH = 0.93f
private const val MIN_COMPARED = 0.5f
private const val OPAQUE = 0xFF000000.toInt()

/** The shifts a pattern may repeat by, shortest first, one of each opposite pair. */
private val SHIFTS = buildList {
    for (dy in 0..MAX_SHIFT) {
        for (dx in -MAX_SHIFT..MAX_SHIFT) {
            if (dy == 0 && dx <= 0) continue
            add(dx to dy)
        }
    }
}.sortedBy { (dx, dy) -> dx * dx + dy * dy }
