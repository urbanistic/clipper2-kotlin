package clipper2.engine

import Clipper.perpendicDistFromLineSqrd
import clipper2.core.ClipType
import clipper2.core.FillRule
import clipper2.core.InternalClipper.MAX_COORD
import clipper2.core.InternalClipper.MIN_COORD
import clipper2.core.InternalClipper.crossProductSign
import clipper2.core.InternalClipper.getClosestPtOnSegment
import clipper2.core.InternalClipper.roundHalfAway
import clipper2.core.PathType
import clipper2.core.Point64
import clipper2.core.PointD
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/**
 * Judges whether a small triangular loop of the solution is a real region.
 *
 * Rounding a neck narrower than a unit can twist it into an X, leaving a triangular loop beyond it with the opposite sign.
 * The loop is a real region when, at a point q inside it and inside the rest of the ring, the input's answer is the one the
 * loop claims, and no point of the loop farther than [NEAR] from the input can differ from q. The answer changes only
 * across input edges and the ring's winding only across its own edges, so each such edge entering the loop may leave beyond
 * it, as seen from q, only a piece within [NEAR] of one input edge. No other ring may enter the loop. A path or ring wholly
 * inside the loop and beyond [NEAR] of its sides is left out, its winding at q too, since the loop claims only the region
 * around it. A PolyTree may already have nested such a ring under the rest of the ring instead of under the loop, so there
 * it still counts.
 *
 * This is `ClipperBase::IsTwistARegion` in C++.
 */
internal class TwistLoop(
    private val twist: OutRec,
    private val usingPolytree: Boolean,
    private val clipType: ClipType,
    private val fillRule: FillRule
) {
    private val ip = twist.pts!!.pt
    private val corners = arrayOf(ip, twist.pts!!.next.pt, twist.pts!!.next.next.pt)
    private val orient = crossProductSign(corners[0], corners[1], corners[2])

    // edges outside these bounds can't come within NEAR of the loop
    private val left = corners.minOf { it.x } - 1
    private val right = corners.maxOf { it.x } + 1
    private val top = corners.minOf { it.y } - 1
    private val bottom = corners.maxOf { it.y } + 1

    /** The loop's centroid in half units, rounded. */
    private val q = Point64(
        2 * ip.x + roundHalfAway(2.0 * (corners[1].x - ip.x + corners[2].x - ip.x).toDouble() / 3),
        2 * ip.y + roundHalfAway(2.0 * (corners[1].y - ip.y + corners[2].y - ip.y).toDouble() / 3)
    )

    /** The local input edges near the loop, as pairs of points. */
    private val nearEdges = mutableListOf<Point64>()

    /** A twist around the loop that has to be judged first. Set by [isRegion]. */
    var waitsFor: OutRec? = null
        private set

    /** @param mayWait whether to set [waitsFor] and return false, instead of only returning false */
    fun isRegion(minima: List<LocalMinima>, outrecs: List<OutRec>, mayWait: Boolean): Boolean {
        if (!corners.all { isInRange(it) } || !isLocal(corners[1]) || !isLocal(corners[2])) return false
        if (twist.pts!!.isVerySmallTriangle() && !hasRoom()) return false

        var loopWind = 0
        for (i in 0..2) {
            val wind = edgeWinding(corners[i], corners[(i + 1) % 3])
            if (wind == ON_EDGE) return false
            loopWind += wind
        }
        val subjectWind = inputWinding(minima, PathType.Subject)
        if (subjectWind == ON_EDGE) return false
        val clipWind = inputWinding(minima, PathType.Clip)
        if (clipWind == ON_EDGE) return false

        val outrec = if (twist.isTwist) twist.owner else null
        var restWind = 0
        var otherWind = 0
        for (ring in outrecs) {
            if (ring === twist || ring.isOpen || !ring.pts.isValidClosedPath()) continue
            val wind = ringWinding(ring, ring === outrec)
            when {
                wind == ON_EDGE -> return false
                ring === outrec -> restWind += wind
                !ring.isPending -> otherWind += wind
                // a twist not yet judged may still go, so a small triangle waits for it
                wind != 0 -> if (mayWait) waitsFor = ring else return false
            }
        }
        if (waitsFor != null) return false

        // inside an outer ring the loop claims a hole with nothing else there, and inside a hole ring an island. In a
        // PolyTree the loop becomes a child of the ring, so the ring must be at the depth its winding claims.
        if (outrec == null) {
            // a lone small triangle claims an island where nothing else is filled, or a hole in one outer ring
            if (loopWind == 0 || otherWind != (if (loopWind > 0) 0 else 1)) return false
            restWind = -loopWind
        } else {
            if (loopWind == 0 || restWind != -loopWind || otherWind != (if (restWind > 0) 0 else 1)) return false
            if (usingPolytree && outrec.polypath?.isHole != (restWind < 0)) return false
        }

        val subject = isFilled(subjectWind)
        val clip = isFilled(clipWind)
        val isFilled = when (clipType) {
            ClipType.Intersection -> subject && clip
            ClipType.Union -> subject || clip
            ClipType.Difference -> subject && !clip
            ClipType.Xor -> subject != clip
            ClipType.None -> return false
        }
        return isFilled == (restWind < 0)
    }

    /** A small triangle is a region only when it has room for a point [NEAR] from each of its sides. */
    private fun hasRoom(): Boolean {
        // from the close pair, whose differences are at most 1, the doubled area is exact
        val k = if (ptsReallyClose(corners[0], corners[1])) {
            0
        } else if (ptsReallyClose(corners[1], corners[2])) {
            1
        } else {
            2
        }
        val a = corners[k]
        val b = corners[(k + 1) % 3]
        val c = corners[(k + 2) % 3]
        val twiceArea = (b.x - a.x) * (c.y - a.y) - (b.y - a.y) * (c.x - a.x)
        val perimeter = distance(a, b) + distance(b, c) + distance(c, a)
        return abs(twiceArea).toDouble() >= NEAR * perimeter
    }

    /** The winding of the closed paths of [polytype] around q, or [ON_EDGE] if they rule the region out. */
    private fun inputWinding(minima: List<LocalMinima>, polytype: PathType): Int {
        var wind = 0
        for (lm in minima) {
            if (lm.isOpen || lm.polytype != polytype) continue
            var v = lm.vertex
            // each closed path's edges run from one local minimum to the next
            do {
                val a = v.pt
                val b = v.next.pt
                v = v.next
                if (isDeep(a) && isDeep(b)) continue
                val edgeWind = edgeWinding(a, b)
                if (edgeWind == ON_EDGE) return ON_EDGE
                wind += edgeWind
                if (max(a.x, b.x) >= left &&
                    min(a.x, b.x) <= right &&
                    max(a.y, b.y) >= top &&
                    min(a.y, b.y) <= bottom
                ) {
                    val local = isLocal(a) && isLocal(b)
                    if (entersLoop(a, b) && (!local || !isCutNear(a, b, a, b))) return ON_EDGE
                    if (local) {
                        nearEdges.add(a)
                        nearEdges.add(b)
                    }
                }
            } while (!v.isMinima)
        }
        return wind
    }

    private fun ringWinding(ring: OutRec, isRest: Boolean): Int {
        var wind = 0
        ring.pts!!.forEachOp {
            val u = it.pt
            val v = it.next.pt
            if (isRest || usingPolytree || !isDeep(u) || !isDeep(v)) {
                val edgeWind = edgeWinding(u, v)
                if (edgeWind == ON_EDGE) return ON_EDGE
                wind += edgeWind
                if (entersLoop(u, v) && !(isRest && isLocal(u) && isLocal(v) && isCutNearInput(u, v))) return ON_EDGE
            }
        }
        return wind
    }

    private fun isCutNearInput(u: Point64, v: Point64): Boolean {
        for (i in 0 until nearEdges.size step 2) if (isCutNear(u, v, nearEdges[i], nearEdges[i + 1])) return true
        return false
    }

    /**
     * Whether the part of the loop beyond u-v from q lies near s0-s1. That part is the loop's corners there and a chord,
     * which u-v spans when neither end is inside the loop.
     */
    private fun isCutNear(u: Point64, v: Point64, s0: Point64, s1: Point64): Boolean {
        val qSide = crossProductSign(Point64(2 * u.x, 2 * u.y), Point64(2 * v.x, 2 * v.y), q)
        return !isStrictlyInside(u) &&
            !isStrictlyInside(v) &&
            isNear(u, s0, s1) &&
            isNear(v, s0, s1) &&
            corners.all { crossProductSign(u, v, it) * qSide > 0 || isNear(it, s0, s1) }
    }

    private fun isNear(pt: Point64, s0: Point64, s1: Point64): Boolean {
        val p = local(pt)
        return Clipper.distanceSqr(p, getClosestPtOnSegment(p, local(s0), local(s1))) < NEAR * NEAR
    }

    private fun local(pt: Point64) = PointD((pt.x - ip.x).toDouble(), (pt.y - ip.y).toDouble())

    private fun isLocal(pt: Point64): Boolean = abs(pt.x - ip.x) < LOCAL_LIMIT && abs(pt.y - ip.y) < LOCAL_LIMIT

    private fun isStrictlyInside(pt: Point64): Boolean = crossProductSign(corners[0], corners[1], pt) == orient &&
        crossProductSign(corners[1], corners[2], pt) == orient &&
        crossProductSign(corners[2], corners[0], pt) == orient

    /**
     * Whether the point is inside the loop and beyond [NEAR] of its sides. A path or ring only partly this deep still
     * vetoes the loop, at its edge with exactly one deep end.
     */
    private fun isDeep(pt: Point64): Boolean = pt.x > left &&
        pt.x < right &&
        pt.y > top &&
        pt.y < bottom &&
        isStrictlyInside(pt) &&
        corners.indices.all { perpendicDistFromLineSqrd(pt, corners[it], corners[(it + 1) % 3]) >= NEAR * NEAR }

    /**
     * The winding of the edge a->b around q. [ON_EDGE] when q is on the edge, or when an end is out of range and the
     * doubled coordinates could overflow.
     */
    private fun edgeWinding(a: Point64, b: Point64): Int {
        if (!isInRange(a) || !isInRange(b)) return ON_EDGE
        val ax = 2 * a.x
        val ay = 2 * a.y
        val bx = 2 * b.x
        val by = 2 * b.y
        if ((ay <= q.y) == (by <= q.y)) {
            return if (ay == q.y && (ax == q.x || (by == q.y && (ax < q.x) != (bx < q.x)))) ON_EDGE else 0
        }
        val side = crossProductSign(Point64(ax, ay), Point64(bx, by), q)
        return if (side == 0) {
            ON_EDGE
        } else if ((by > ay) == (side > 0)) {
            side
        } else {
            0
        }
    }

    private fun isFilled(wind: Int): Boolean = when (fillRule) {
        FillRule.EvenOdd -> wind and 1 != 0
        FillRule.NonZero -> wind != 0
        FillRule.Positive -> wind > 0
        FillRule.Negative -> wind < 0
    }

    /** Whether the segment meets the interior of the loop or runs along part of one of its sides, exactly. */
    private fun entersLoop(a: Point64, b: Point64): Boolean {
        if (a == b) return false
        var alongSide = false
        var below = false
        var above = false
        for (i in 0..2) {
            val sideA = crossProductSign(corners[i], corners[(i + 1) % 3], a)
            val sideB = crossProductSign(corners[i], corners[(i + 1) % 3], b)
            if (sideA == 0 && sideB == 0) {
                alongSide = true
            } else if (sideA != orient && sideB != orient) {
                return false
            }
            val side = crossProductSign(a, b, corners[i])
            if (side < 0) below = true
            if (side > 0) above = true
        }
        return alongSide || (below && above)
    }

    private companion object {
        /** A point nearer than this to an input edge may lie on either side of the rounded output's boundary. */
        const val NEAR = 0.7

        /** Relative to ip, doubles below this give distances to within a thousandth of a unit. */
        const val LOCAL_LIMIT = 1L shl 40

        /** No winding: q is on an edge, or the region is ruled out. */
        const val ON_EDGE = Int.MIN_VALUE

        fun isInRange(pt: Point64): Boolean = pt.x in MIN_COORD..MAX_COORD && pt.y in MIN_COORD..MAX_COORD

        fun distance(a: Point64, b: Point64): Double {
            val dx = (a.x - b.x).toDouble()
            val dy = (a.y - b.y).toDouble()
            return sqrt(dx * dx + dy * dy)
        }
    }
}
