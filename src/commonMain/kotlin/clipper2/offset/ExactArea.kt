package clipper2.offset

import clipper2.core.InternalClipper.multiplyHigh
import clipper2.core.Path64
import kotlin.math.abs
import kotlin.math.max

/** The exact area of a path, as its [sign] and twice its magnitude. Comparing ignores the sign. */
internal class ExactArea(path: Path64) : Comparable<ExactArea> {
    val sign: Int

    // twice the magnitude, as an unsigned 128-bit number
    private val high: Long
    private val low: Long

    init {
        var hi = 0L
        var lo = 0L

        // The shoelace sum may wrap around on the way, but it ends exact when the result fits.
        if (fitsInLong(path)) {
            forEachEdge(path) { x1, y1, x2, y2 -> lo += x1 * y2 - x2 * y1 }
            hi = lo shr 63
        } else {
            forEachEdge(path) { x1, y1, x2, y2 ->
                val added = x1 * y2
                lo += added
                hi += multiplyHigh(x1, y2) + if (lo.toULong() < added.toULong()) 1 else 0
                val subtracted = x2 * y1
                hi -= multiplyHigh(x2, y1) + if (lo.toULong() < subtracted.toULong()) 1 else 0
                lo -= subtracted
            }
        }
        if (hi < 0) {
            sign = -1
            lo = -lo
            hi = hi.inv() + if (lo == 0L) 1 else 0
        } else {
            sign = if (hi != 0L || lo != 0L) 1 else 0
        }
        high = hi
        low = lo
    }

    override fun compareTo(other: ExactArea): Int =
        if (high != other.high) high.compareTo(other.high) else low.toULong().compareTo(other.low.toULong())

    private companion object {
        private const val LONG_LIMIT = 4611686018427387904.0 // 2^62

        fun fitsInLong(path: Path64): Boolean {
            var largest = 0.0
            for (pt in path) largest = max(largest, max(abs(pt.x.toDouble()), abs(pt.y.toDouble())))
            return 2.0 * path.size * largest * largest < LONG_LIMIT
        }

        inline fun forEachEdge(path: Path64, action: (Long, Long, Long, Long) -> Unit) {
            var previous = path[path.lastIndex]
            for (pt in path) {
                action(previous.x, previous.y, pt.x, pt.y)
                previous = pt
            }
        }
    }
}
