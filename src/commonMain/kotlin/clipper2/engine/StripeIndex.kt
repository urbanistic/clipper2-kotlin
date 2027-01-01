package clipper2.engine

import clipper2.core.InternalClipper.crossProductSign
import clipper2.core.Path64
import clipper2.core.Point64
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/**
 * Sorts the edges of a ring into horizontal stripes, so that a point in polygon test only looks at the edges of one stripe:
 * about the square root of their number.
 *
 * It is empty if the ring has no height, or if so many edges span many stripes that the index doesn't pay off. Then the
 * caller has to test without it.
 */
internal class StripeIndex private constructor(starts: List<Point64>, ends: List<Point64>) {
    private var starts: List<Point64> = emptyList()
    private var ends: List<Point64> = emptyList()
    private var yMin = 0L
    private var stripeHeight = 1L
    private var stripeCount = 1

    /** The edges of stripe s are at stripeStarts[s] until stripeStarts[s + 1] in [stripeEdges]. */
    private var stripeStarts = IntArray(0)
    private var stripeEdges = IntArray(0)

    val edgeCount: Int get() = starts.size

    fun isEmpty(): Boolean = starts.isEmpty()

    init {
        if (starts.isNotEmpty()) build(starts, ends)
    }

    private fun build(from: List<Point64>, to: List<Point64>) {
        // every point of a ring is the start of an edge
        yMin = from.minOf { it.y }
        val yMax = from.maxOf { it.y }
        // pointInOpPolygon calls every point outside a ring without height, even one on the ring
        if (yMax == yMin) return

        stripeCount = sqrt(from.size.toDouble()).toInt().coerceIn(1, MAX_STRIPES)
        stripeHeight = (yMax - yMin + stripeCount - 1) / stripeCount

        var references = 0L
        for (i in from.indices) references += lastStripe(from[i], to[i]) - firstStripe(from[i], to[i]) + 1
        if (references > from.size.toLong() * MAX_STRIPES_PER_EDGE) return

        val counts = IntArray(stripeCount + 1)
        for (i in from.indices) for (s in firstStripe(from[i], to[i])..lastStripe(from[i], to[i])) counts[s + 1]++
        for (s in 0 until stripeCount) counts[s + 1] += counts[s]
        val next = counts.copyOf()
        stripeStarts = counts
        stripeEdges = IntArray(references.toInt())
        for (i in from.indices) {
            for (s in firstStripe(from[i], to[i])..lastStripe(from[i], to[i])) stripeEdges[next[s]++] = i
        }
        starts = from
        ends = to
    }

    private fun firstStripe(a: Point64, b: Point64): Int = yToStripe(min(a.y, b.y))

    private fun lastStripe(a: Point64, b: Point64): Int = yToStripe(max(a.y, b.y))

    private fun yToStripe(y: Long): Int = ((y - yMin) / stripeHeight).coerceIn(0L, stripeCount - 1L).toInt()

    fun pointInPolygon(pt: Point64): PointInPolygonResult {
        if (isEmpty()) return PointInPolygonResult.IsOutside
        val stripe = yToStripe(pt.y)
        var inside = false
        for (i in stripeStarts[stripe] until stripeStarts[stripe + 1]) {
            val a = starts[stripeEdges[i]]
            val b = ends[stripeEdges[i]]
            // skip edges that can't meet the ray to the right
            if ((a.y < pt.y && b.y < pt.y) || (a.y > pt.y && b.y > pt.y) || (a.x < pt.x && b.x < pt.x)) continue

            val cross = crossProductSign(a, b, pt)
            // pt.y and the upper x are in bounds already
            if (cross == 0 && pt.x >= min(a.x, b.x)) return PointInPolygonResult.IsOn
            // half open, so that horizontal edges never affect the parity
            if ((a.y > pt.y) != (b.y > pt.y) && (if (b.y > pt.y) cross > 0 else cross < 0)) inside = !inside
        }
        return if (inside) PointInPolygonResult.IsInside else PointInPolygonResult.IsOutside
    }

    companion object {
        private const val MAX_STRIPES = 65536
        private const val MAX_STRIPES_PER_EDGE = 8

        fun ofPath(path: Path64): StripeIndex {
            val starts = mutableListOf<Point64>()
            val ends = mutableListOf<Point64>()
            if (path.size >= 3) {
                var prev = path[path.size - 1]
                for (pt in path) {
                    if (prev != pt) {
                        starts.add(prev)
                        ends.add(pt)
                    }
                    prev = pt
                }
            }
            return StripeIndex(starts, ends)
        }

        fun ofRing(ring: OutPt): StripeIndex {
            val starts = mutableListOf<Point64>()
            val ends = mutableListOf<Point64>()
            if (ring.next !== ring && ring.prev !== ring.next) {
                ring.forEachOp {
                    if (it.pt != it.next.pt) {
                        starts.add(it.pt)
                        ends.add(it.next.pt)
                    }
                }
            }
            return StripeIndex(starts, ends)
        }
    }
}
