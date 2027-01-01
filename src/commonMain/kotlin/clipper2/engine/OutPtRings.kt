package clipper2.engine

import clipper2.core.InternalClipper
import clipper2.core.InternalClipper.crossProductSign
import clipper2.core.Path64
import clipper2.core.Point64
import clipper2.core.Rect64
import kotlin.math.abs

// Functions on rings of OutPt.

internal inline fun OutPt.forEachOp(action: (OutPt) -> Unit) {
    var op = this
    do {
        val next = op.next
        action(op)
        op = next
    } while (op !== this)
}

/** Takes the point out of its ring and returns the next one. */
internal fun OutPt.unlink(): OutPt {
    prev.next = next
    next.prev = prev
    return next
}

/** Inserts a copy of the point after or before it. */
internal fun OutPt.duplicate(insertAfter: Boolean): OutPt {
    val result = OutPt(pt, outrec)
    if (insertAfter) {
        result.next = next
        next.prev = result
        result.prev = this
        next = result
    } else {
        result.prev = prev
        prev.next = result
        result.next = this
        prev = result
    }
    return result
}

internal fun OutPt.area(): Double {
    // https://en.wikipedia.org/wiki/Shoelace_formula
    var result = 0.0
    forEachOp { result += (it.prev.pt.y + it.pt.y).toDouble() * (it.prev.pt.x - it.pt.x).toDouble() }
    return result * 0.5
}

/** Twice the area. */
internal fun areaTriangle(pt1: Point64, pt2: Point64, pt3: Point64): Double =
    (pt3.y + pt1.y).toDouble() * (pt3.x - pt1.x).toDouble() +
        (pt1.y + pt2.y).toDouble() * (pt1.x - pt2.x).toDouble() +
        (pt2.y + pt3.y).toDouble() * (pt2.x - pt3.x).toDouble()

internal fun ptsReallyClose(pt1: Point64, pt2: Point64): Boolean = abs(pt1.x - pt2.x) < 2 && abs(pt1.y - pt2.y) < 2

internal fun OutPt.isVerySmallTriangle(): Boolean = next.next === prev &&
    (ptsReallyClose(prev.pt, next.pt) || ptsReallyClose(pt, next.pt) || ptsReallyClose(pt, prev.pt))

internal fun OutPt?.isValidClosedPath(): Boolean =
    this != null && next !== this && next !== prev && !isVerySmallTriangle()

/** Writes the ring to [path] without duplicates. Returns false if it is too short to be a path. */
internal fun buildPath(ring: OutPt?, reverse: Boolean, isOpen: Boolean, path: Path64): Boolean {
    if (ring == null || ring.next === ring || (!isOpen && ring.next === ring.prev)) return false
    path.clear()
    val start = if (reverse) ring else ring.next
    var lastPt = start.pt
    path.add(Point64(lastPt))
    var op = if (reverse) start.prev else start.next
    while (op !== start) {
        if (op.pt != lastPt) {
            lastPt = op.pt
            path.add(Point64(lastPt))
        }
        op = if (reverse) op.prev else op.next
    }
    return true
}

/** As [InternalClipper.pointInPolygon], but for a ring. */
internal fun pointInOpPolygon(pt: Point64, ring: OutPt): PointInPolygonResult {
    if (ring === ring.next || ring.prev === ring.next) return PointInPolygonResult.IsOutside

    var start = ring
    do {
        if (start.pt.y != pt.y) break
        start = start.next
    } while (start !== ring)
    if (start.pt.y == pt.y) return PointInPolygonResult.IsOutside // not a proper polygon

    var isAbove = start.pt.y < pt.y
    val startingAbove = isAbove
    var inside = false
    var op = start.next
    while (op !== start) {
        if (isAbove) {
            while (op !== start && op.pt.y < pt.y) op = op.next
        } else {
            while (op !== start && op.pt.y > pt.y) op = op.next
        }
        if (op === start) break

        // must have touched or crossed the horizontal through pt, and this must happen an even number of times
        val curr = op.pt
        val prev = op.prev.pt
        if (curr.y == pt.y) { // touching the horizontal
            if (curr.x == pt.x || (curr.y == prev.y && (pt.x < prev.x) != (pt.x < curr.x))) {
                return PointInPolygonResult.IsOn
            }
            op = op.next
            continue
        }

        if (pt.x >= curr.x || pt.x >= prev.x) { // only edges crossing on the left matter
            if (pt.x > prev.x && pt.x > curr.x) {
                inside = !inside
            } else {
                val sign = crossProductSign(prev, curr, pt)
                if (sign == 0) return PointInPolygonResult.IsOn
                if ((sign < 0) == isAbove) inside = !inside
            }
        }
        isAbove = !isAbove
        op = op.next
    }

    if (isAbove != startingAbove) {
        val sign = crossProductSign(op.prev.pt, op.pt, pt)
        if (sign == 0) return PointInPolygonResult.IsOn
        if ((sign < 0) == isAbove) inside = !inside
    }
    return if (inside) PointInPolygonResult.IsInside else PointInPolygonResult.IsOutside
}

private fun getCleanPath(ring: OutPt): Path64 {
    val result = Path64()
    var op = ring
    while (op.next !== ring &&
        (
            (op.pt.x == op.next.pt.x && op.pt.x == op.prev.pt.x) ||
                (op.pt.y == op.next.pt.y && op.pt.y == op.prev.pt.y)
            )
    ) {
        op = op.next
    }
    result.add(op.pt)
    var prevOp = op
    op = op.next
    while (op !== ring) {
        if ((op.pt.x != op.next.pt.x || op.pt.x != prevOp.pt.x) &&
            (op.pt.y != op.next.pt.y || op.pt.y != prevOp.pt.y)
        ) {
            result.add(op.pt)
            prevOp = op
        }
        op = op.next
    }
    return result
}

/**
 * Whether ring2 contains ring1. Tolerates the tiny crossings that rounding can cause.
 *
 * @param pointInRing2 where a point lies relative to ring2
 */
private inline fun path2ContainsPath1(
    ring1: OutPt,
    ring2: OutPt,
    pointInRing2: (Point64) -> PointInPolygonResult
): Boolean {
    var pip = PointInPolygonResult.IsOn
    ring1.forEachOp {
        val result = pointInRing2(it.pt)
        if (result != PointInPolygonResult.IsOn) {
            if (result == pip) return result == PointInPolygonResult.IsInside
            pip = result
        }
    }
    // result unclear, so try again using cleaned paths
    return InternalClipper.path2ContainsPath1(getCleanPath(ring1), getCleanPath(ring2)) // (#973)
}

/** @param bounds2 the bounds of ring2, if known. They spare walking ring2 for the points outside of them. */
internal fun path2ContainsPath1(ring1: OutPt, ring2: OutPt, bounds2: Rect64? = null): Boolean =
    path2ContainsPath1(ring1, ring2) { pt ->
        if (bounds2 != null &&
            (pt.x < bounds2.left || pt.x > bounds2.right || pt.y < bounds2.top || pt.y > bounds2.bottom)
        ) {
            PointInPolygonResult.IsOutside
        } else {
            pointInOpPolygon(pt, ring2)
        }
    }

/** As [path2ContainsPath1], with a [StripeIndex] for an owner of more than [indexThreshold] points. */
internal fun path2ContainsPath1Indexed(ring1: OutPt, owner: OutRec, indexThreshold: Int): Boolean {
    val ring2 = owner.pts!!
    if (owner.path.size <= indexThreshold) return path2ContainsPath1(ring1, ring2)
    val index = owner.pipIndex ?: StripeIndex.ofRing(ring2).also { owner.pipIndex = it }
    if (index.isEmpty()) return path2ContainsPath1(ring1, ring2)
    return path2ContainsPath1(ring1, ring2) { index.pointInPolygon(it) }
}
