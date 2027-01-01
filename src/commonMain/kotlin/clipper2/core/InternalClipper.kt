package clipper2.core

import Clipper
import clipper2.engine.PointInPolygonResult
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.round
import kotlin.math.roundToLong
import kotlin.math.sqrt

/** The exact math, as in clipper.core.h of C++ Clipper2. */
internal object InternalClipper {
    /** The largest coordinate that the engine accepts. As a [Double] it rounds up to 2^61. */
    const val MAX_COORD = Long.MAX_VALUE shr 2
    const val MIN_COORD = -MAX_COORD
    private const val FLOATING_POINT_TOLERANCE = 1E-12

    /** Shorter segments keep a rounded crossing, see [getLineIntersectPt]. */
    private const val MIN_SNAP_LENGTH = 8.0
    private const val PRECISION_RANGE_ERROR = "Error: Precision is out of range."
    private const val COORD_RANGE_ERROR = "Error - Values exceed the permitted range."

    fun checkPrecision(precision: Int) {
        if (precision < -8 || precision > 8) {
            throw IllegalArgumentException(PRECISION_RANGE_ERROR)
        }
    }

    /** Scales and rounds the path. Throws if that exceeds the coordinate range, and for NaN. */
    fun scaleToInt64(path: PathD, scale: Double): Path64 {
        val limit = MAX_COORD.toDouble()
        val result = Path64()
        for (pt in path) {
            // negated so that NaN fails too
            if (!(abs(pt.x * scale) <= limit && abs(pt.y * scale) <= limit)) {
                throw IllegalArgumentException(COORD_RANGE_ERROR)
            }
            result.add(Point64(pt, scale))
        }
        return result
    }

    fun isAlmostZero(value: Double): Boolean {
        return abs(value) <= FLOATING_POINT_TOLERANCE
    }

    /** Rounds ties to even, as `std::nearbyint` does. */
    fun roundHalfEven(value: Double): Long = rint(value).toLong()

    /**
     * As `round`, but faster: after adding 1.5 * 2^52 a Double has no bits left for a fraction, so the addition itself
     * rounds, with ties to even.
     */
    fun rint(value: Double): Double =
        if (value > -RINT_LIMIT && value < RINT_LIMIT) (value + RINT_SHIFT) - RINT_SHIFT else round(value)

    private const val RINT_LIMIT = 2251799813685248.0 // 2^51
    private const val RINT_SHIFT = 6755399441055744.0 // 1.5 * 2^52

    /** Rounds ties away from zero, as `std::round` does. `roundToLong` rounds them up. */
    fun roundHalfAway(value: Double): Long = if (value < 0) -(-value).roundToLong() else value.roundToLong()

    // the differences are taken as Long, since a Double can't hold every large coordinate, and multiplied as Double,
    // since a Long would overflow

    fun crossProduct(pt1: Point64, pt2: Point64, pt3: Point64): Double {
        return (pt2.x - pt1.x).toDouble() * (pt3.y - pt2.y).toDouble() -
            (pt2.y - pt1.y).toDouble() * (pt3.x - pt2.x).toDouble()
    }

    fun dotProduct(pt1: Point64, pt2: Point64, pt3: Point64): Double {
        return (pt2.x - pt1.x).toDouble() * (pt3.x - pt2.x).toDouble() +
            (pt2.y - pt1.y).toDouble() * (pt3.y - pt2.y).toDouble()
    }

    /** The exact sign (1, 0 or -1) of the cross product of the vectors pt1->pt2 and pt2->pt3. */
    fun crossProductSign(pt1: Point64, pt2: Point64, pt3: Point64): Int =
        compareProducts(pt2.x - pt1.x, pt3.y - pt2.y, pt2.y - pt1.y, pt3.x - pt2.x)

    /** Whether the three points lie exactly on one line. */
    fun isCollinear(pt1: Point64, sharedPt: Point64, pt2: Point64): Boolean = crossProductSign(pt1, sharedPt, pt2) == 0

    /** Returns 1, 0 or -1 as a * b is greater than, equal to or less than c * d, exactly. */
    fun compareProducts(a: Long, b: Long, c: Long, d: Long): Int {
        val ab = a.toDouble() * b.toDouble()
        val cd = c.toDouble() * d.toDouble()
        val difference = ab - cd
        val sum = abs(ab) + abs(cd)
        // Below 2^52 all of this is exact. Above, the rounding errors add up to less than 5 * 2^-53 * sum, so a larger
        // difference has the right sign.
        if (sum < EXACT_LIMIT || abs(difference) > 1e-15 * sum) {
            return if (difference > 0) {
                1
            } else if (difference < 0) {
                -1
            } else {
                0
            }
        }
        val high = multiplyHigh(a, b).compareTo(multiplyHigh(c, d))
        return if (high != 0) high else (a * b).toULong().compareTo((c * d).toULong())
    }

    private const val EXACT_LIMIT = 4503599627370496.0 // 2^52

    /** The high 64 bits of the signed 128-bit product a * b. The low ones are simply `a * b`. */
    fun multiplyHigh(a: Long, b: Long): Long {
        val aLow = a and LOW_32_BITS
        val aHigh = a shr 32
        val bLow = b and LOW_32_BITS
        val bHigh = b shr 32
        val x1 = aLow * bLow
        val x2 = aHigh * bLow + (x1 ushr 32)
        val x3 = aLow * bHigh + (x2 and LOW_32_BITS)
        return aHigh * bHigh + (x2 shr 32) + (x3 shr 32)
    }

    private const val LOW_32_BITS = 0xFFFFFFFFL

    fun crossProduct(vec1: PointD, vec2: PointD): Double {
        return vec1.y * vec2.x - vec2.y * vec1.x
    }

    fun dotProduct(vec1: PointD, vec2: PointD): Double {
        return vec1.x * vec2.x + vec1.y * vec2.y
    }

    /**
     * Returns where the lines through the two segments cross, or null if they are parallel. The point is limited to the
     * first segment, but may lie outside the second.
     */
    fun getLineIntersectPt(seg1a: Point64, seg1b: Point64, seg2a: Point64, seg2b: Point64): Point64? {
        // segments are evaluated from their bottom end, as the sweep does, so that a shared edge rounds to the same
        // point whichever way round it is given
        val reverse1 = seg1b.y > seg1a.y || (seg1b.y == seg1a.y && seg1b.x < seg1a.x)
        val reverse2 = seg2b.y > seg2a.y || (seg2b.y == seg2a.y && seg2b.x < seg2a.x)
        val ln1a = if (reverse1) seg1b else seg1a
        val ln1b = if (reverse1) seg1a else seg1b
        val ln2a = if (reverse2) seg2b else seg2a
        val ln2b = if (reverse2) seg2a else seg2b

        // https://en.wikipedia.org/wiki/Line%E2%80%93line_intersection
        val dx1 = (ln1b.x - ln1a.x).toDouble()
        val dy1 = (ln1b.y - ln1a.y).toDouble()
        val dx2 = (ln2b.x - ln2a.x).toDouble()
        val dy2 = (ln2b.y - ln2a.y).toDouble()
        val det = dy1 * dx2 - dy2 * dx1
        if (det == 0.0) return null

        val t = ((ln1a.x - ln2a.x).toDouble() * dy2 - (ln1a.y - ln2a.y).toDouble() * dx2) / det
        if (t <= 0.0) return ln1a
        if (t >= 1.0) return ln1b

        // rounding the absolute value resolves an exact tie the same way for any segment. Past 2^53 it can leave the
        // segment's bounds
        val ip = Point64(
            roundHalfEven(ln1a.x.toDouble() + t * dx1).coerceIn(min(ln1a.x, ln1b.x), max(ln1a.x, ln1b.x)),
            roundHalfEven(ln1a.y.toDouble() + t * dy1).coerceIn(ln1b.y, ln1a.y)
        )

        // An end of one segment within half a unit of the other's line is the crossing as nearly as rounding can place
        // it, so a crossing rounded beside it takes that end rather than leave near coincident edges a vertex a unit
        // away. A unit's move can reshape what short segments bound, so they keep the rounded crossing.
        val length1 = sqrt(dx1 * dx1 + dy1 * dy1)
        val length2 = sqrt(dx2 * dx2 + dy2 * dy2)
        if (length1 < MIN_SNAP_LENGTH || length2 < MIN_SNAP_LENGTH) return ip

        var nearest = ip
        var nearestDistance = 3L // more than the largest distance a snap may cover
        fun snapTo(end: Point64, origin: Point64, dx: Double, dy: Double, length: Double) {
            val ex = abs(end.x - ip.x)
            val ey = abs(end.y - ip.y)
            if (ex > 1 || ey > 1 || ex + ey >= nearestDistance) return
            val offLine = abs(dx * (end.y - origin.y).toDouble() - dy * (end.x - origin.x).toDouble())
            if (offLine <= 0.5 * length) {
                nearest = end
                nearestDistance = ex + ey
            }
        }
        snapTo(ln1a, ln2a, dx2, dy2, length2)
        snapTo(ln1b, ln2a, dx2, dy2, length2)
        snapTo(ln2a, ln1a, dx1, dy1, length1)
        snapTo(ln2b, ln1a, dx1, dy1, length1)
        return nearest
    }

    /** As the other function, without rounding. The point is limited to the first segment. */
    fun getLineIntersectPt(ln1a: PointD, ln1b: PointD, ln2a: PointD, ln2b: PointD): PointD? {
        val dx1 = ln1b.x - ln1a.x
        val dy1 = ln1b.y - ln1a.y
        val dx2 = ln2b.x - ln2a.x
        val dy2 = ln2b.y - ln2a.y
        val det = dy1 * dx2 - dy2 * dx1
        if (det == 0.0) return null
        val t = ((ln1a.x - ln2a.x) * dy2 - (ln1a.y - ln2a.y) * dx2) / det
        if (t <= 0.0) return ln1a
        if (t >= 1.0) return ln1b
        return PointD(ln1a.x + t * dx1, ln1a.y + t * dy1)
    }

    /** Whether the segments cross. Touching at an end point doesn't count. */
    fun segsIntersect(seg1a: Point64, seg1b: Point64, seg2a: Point64, seg2b: Point64): Boolean {
        val dy1 = (seg1b.y - seg1a.y).toDouble()
        val dx1 = (seg1b.x - seg1a.x).toDouble()
        val dy2 = (seg2b.y - seg2a.y).toDouble()
        val dx2 = (seg2b.x - seg2a.x).toDouble()
        val det = dy1 * dx2 - dy2 * dx1
        if (det == 0.0) return false // parallel
        val x = (seg1a.x - seg2a.x).toDouble()
        val y = (seg1a.y - seg2a.y).toDouble()
        return isStrictlyBetween(x * dy2 - y * dx2, det) && isStrictlyBetween(x * dy1 - y * dx1, det)
    }

    /** Whether t / det lies between 0 and 1. */
    private fun isStrictlyBetween(t: Double, det: Double): Boolean =
        if (t > 0) det > 0 && t < det else t < 0 && det < 0 && t > det

    fun getClosestPtOnSegment(offPt: Point64, seg1: Point64, seg2: Point64): Point64 {
        if (seg1.x == seg2.x && seg1.y == seg2.y) return seg1
        val dx = (seg2.x - seg1.x).toDouble()
        val dy = (seg2.y - seg1.y).toDouble()
        val q = (
            ((offPt.x - seg1.x).toDouble() * dx + (offPt.y - seg1.y).toDouble() * dy) / (dx * dx + dy * dy)
            ).coerceIn(0.0, 1.0)
        // a segment more than 2^53 wide or tall can round past its ends
        return Point64(
            (seg1.x + roundHalfEven(q * dx)).coerceIn(min(seg1.x, seg2.x), max(seg1.x, seg2.x)),
            (seg1.y + roundHalfEven(q * dy)).coerceIn(min(seg1.y, seg2.y), max(seg1.y, seg2.y))
        )
    }

    fun getClosestPtOnSegment(offPt: PointD, seg1: PointD, seg2: PointD): PointD {
        if (seg1.x == seg2.x && seg1.y == seg2.y) return seg1
        val dx = seg2.x - seg1.x
        val dy = seg2.y - seg1.y
        val q = (((offPt.x - seg1.x) * dx + (offPt.y - seg1.y) * dy) / (dx * dx + dy * dy)).coerceIn(0.0, 1.0)
        return PointD(seg1.x + q * dx, seg1.y + q * dy)
    }

    fun pointInPolygon(pt: Point64, polygon: Path64): PointInPolygonResult {
        val len: Int = polygon.size
        var start = 0
        if (len < 3) {
            return PointInPolygonResult.IsOutside
        }
        while (start < len && polygon[start].y == pt.y) {
            start++
        }
        if (start == len) {
            return PointInPolygonResult.IsOutside
        }
        var d: Int
        var isAbove = polygon[start].y < pt.y
        val startingAbove = isAbove
        var v = 0
        var i = start + 1
        var end = len
        while (true) {
            if (i == end) {
                if (end == 0 || start == 0) {
                    break
                }
                end = start
                i = 0
            }
            if (isAbove) {
                while (i < end && polygon[i].y < pt.y) {
                    i++
                }
                if (i == end) {
                    continue
                }
            } else {
                while (i < end && polygon[i].y > pt.y) {
                    i++
                }
                if (i == end) {
                    continue
                }
            }
            val curr = polygon[i]
            val prev: Point64 = if (i > 0) {
                polygon[i - 1]
            } else {
                polygon[len - 1]
            }
            if (curr.y == pt.y) {
                if (curr.x == pt.x || curr.y == prev.y && pt.x < prev.x != pt.x < curr.x) {
                    return PointInPolygonResult.IsOn
                }
                i++
                if (i == start) {
                    break
                }
                continue
            }
            if (pt.x < curr.x && pt.x < prev.x) {
                // we're only interested in edges crossing on the left
            } else if (pt.x > prev.x && pt.x > curr.x) {
                v = 1 - v // toggle val
            } else {
                d = crossProductSign(prev, curr, pt)
                if (d == 0) {
                    return PointInPolygonResult.IsOn
                }
                if (d < 0 == isAbove) {
                    v = 1 - v
                }
            }
            isAbove = !isAbove
            i++
        }
        if (isAbove != startingAbove) {
            if (i == len) {
                i = 0
            }
            d = if (i == 0) {
                crossProductSign(polygon[len - 1], polygon[0], pt)
            } else {
                crossProductSign(polygon[i - 1], polygon[i], pt)
            }
            if (d == 0) {
                return PointInPolygonResult.IsOn
            }
            if (d < 0 == isAbove) {
                v = 1 - v
            }
        }
        return if (v == 0) {
            PointInPolygonResult.IsOutside
        } else {
            PointInPolygonResult.IsInside
        }
    }

    /** Whether path2 contains path1. The paths must not cross, except for tiny crossings caused by rounding. */
    fun path2ContainsPath1(path1: Path64, path2: Path64): Boolean {
        var pip = PointInPolygonResult.IsOn
        for (pt in path1) {
            val result = pointInPolygon(pt, path2)
            if (result == PointInPolygonResult.IsOn) continue
            if (result == pip) return result == PointInPolygonResult.IsInside
            pip = result
        }
        if (pip != PointInPolygonResult.IsInside) return false
        // the result is likely true, but check the midpoint
        return pointInPolygon(Clipper.getBounds(path1).midPoint(), path2) == PointInPolygonResult.IsInside
    }
}
