package stream.streammux.tv.look

import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sqrt

/**
 * A blur that grows without a stop towards the foot of the page, from nothing at [TOP] to its most at the very edge: with
 * no line where it begins and none where it is full, there is no band to be seen.
 */
internal object Defocus {
    /** Where the blur begins, in fractions of the page. */
    const val TOP = .30f
    private const val GROWTH = 1.7f
    /** From this much blur on, in points of a page 1920 wide, none of the sharp picture shows through: the two mixed look like a halo. */
    private const val WHOLE = 2.5f
    private const val POINTS = 1920f

    /** The rows of [page] below [TOP], out of focus by up to [most] points of a page 1920 wide, and see-through where they are still sharp. */
    fun below(page: IntArray, width: Int, height: Int, most: Float): IntArray {
        val first = (height * TOP).roundToInt()
        val blur = FloatArray(height) { y -> most * (((y + .5f) / height - TOP) / (1f - TOP)).coerceAtLeast(0f).pow(GROWTH) }
        val scale = POINTS / width
        // Three boxes in a row are as good as a round blur; this is how far each reaches to either side.
        val reach = FloatArray(height) { y ->
            val sigma2 = (blur[y] * blur[y] - 1.2f).coerceAtLeast(0f) / (scale * scale)
            (sqrt(4f * sigma2 + 1f) - 1f) / 2f
        }
        val out = IntArray(width * (height - first)) { i ->
            val t = (blur[first + i / width] / WHOLE).coerceIn(0f, 1f)
            (t * t * (3f - 2f * t) * 255f).roundToInt() shl 24
        }
        val plane = FloatArray(width * height)
        val sums = FloatArray(maxOf(width, height) + 1)
        for (shift in intArrayOf(16, 8, 0)) {
            for (i in plane.indices) plane[i] = (page[i] shr shift and 255).toFloat()
            repeat(3) {
                for (y in first until height) if (reach[y] > 0f) {
                    val row = y * width
                    for (x in 0 until width) sums[x + 1] = sums[x] + plane[row + x]
                    for (x in 0 until width) plane[row + x] = mean(sums, width, x, reach[y])
                }
                for (x in 0 until width) {
                    for (y in 0 until height) sums[y + 1] = sums[y] + plane[y * width + x]
                    for (y in first until height) if (reach[y] > 0f) plane[y * width + x] = mean(sums, height, y, reach[y])
                }
            }
            for (i in out.indices) out[i] = out[i] or (plane[first * width + i].roundToInt().coerceIn(0, 255) shl shift)
        }
        return out
    }

    /** The mean of what lies within [reach] of [at], parts of a pixel included; past the ends of the line its last pixel goes on. */
    private fun mean(sums: FloatArray, length: Int, at: Int, reach: Float): Float =
        (upTo(sums, length, at + 1 + reach) - upTo(sums, length, at - reach)) / (2f * reach + 1f)

    private fun upTo(sums: FloatArray, length: Int, end: Float): Float = when {
        end <= 0f -> end * sums[1]
        end >= length -> sums[length] + (end - length) * (sums[length] - sums[length - 1])
        else -> end.toInt().let { sums[it] + (end - it) * (sums[it + 1] - sums[it]) }
    }
}
