package clipper2.rectClip

import Clipper
import clipper2.core.InternalClipper.crossProductSign
import clipper2.core.InternalClipper.getLineIntersectPt
import clipper2.core.InternalClipper.isCollinear
import clipper2.core.InternalClipper.pointInPolygon
import clipper2.core.JsClassExport
import clipper2.core.Path64
import clipper2.core.Paths64
import clipper2.core.Point64
import clipper2.core.Rect64
import clipper2.engine.PointInPolygonResult
import clipper2.rectClip.Location.BOTTOM
import clipper2.rectClip.Location.INSIDE
import clipper2.rectClip.Location.LEFT
import clipper2.rectClip.Location.RIGHT
import clipper2.rectClip.Location.TOP
import kotlin.jvm.JvmOverloads
import kotlin.math.abs

/**
 * ExecuteRectClip intersects subject polygons with the specified rectangular clipping
 * region. Polygons may be simple or complex (self-intersecting).
 *
 *
 * This function is extremely fast when compared to the Library's general
 * purpose Intersect clipper. Where Intersect has roughly O(n³) performance,
 * ExecuteRectClip has O(n) performance.
 *
 * @since 1.0.6
 */
@JsClassExport
open class RectClip(rect: Rect64) {
    internal val rect = rect.clone()
    private val midPoint = rect.midPoint()
    internal val rectPath = rect.asPath()

    /** The rings of the current path. It can be broken into several, and joining leaves gaps. */
    internal val results = mutableListOf<OutPt2?>()

    /** The ring points on each side of the rectangle, clockwise and counter-clockwise. */
    private val edges = List(8) { mutableListOf<OutPt2?>() }
    private val startLocs = mutableListOf<Location>()

    // the results of getNextLocation and getIntersection
    internal var location = INSIDE
    internal var nextIndex = 0
    internal var crossing = INSIDE
    internal var intersection = Point64()

    /**
     * Clips closed paths.
     *
     * @param convexOnly has no effect any more. It used to skip the cleaning up that only concave paths need.
     */
    @JvmOverloads
    open fun execute(paths: Paths64, convexOnly: Boolean = false): Paths64 {
        val solution = Paths64()
        if (rect.isEmpty()) return solution
        for (path in paths) {
            if (path.size < 3) continue
            val pathBounds = Clipper.getBounds(path)
            if (!rect.intersects(pathBounds)) continue // the path must be completely outside the rectangle
            if (rect.contains(pathBounds)) {
                // the path must be completely inside
                solution.add(Path64().also { copy -> path.forEach { copy.add(it.clone()) } })
                continue
            }
            clip(path, pathBounds)
            checkEdges()
            for (i in 0 until 4) tidyEdge(i, edges[i * 2], edges[i * 2 + 1])
            for (op in results) getPath(op)?.let { solution.add(it) }
            clear()
        }
        return solution
    }

    private fun clear() {
        results.clear()
        for (edge in edges) edge.clear()
        startLocs.clear()
    }

    internal fun add(pt: Point64, startNew: Boolean = false) {
        // This is only called while following the path. Splitting and rejoining later won't create more points.
        if (results.isEmpty() || startNew) {
            results.add(OutPt2(pt, results.size))
            return
        }
        val index = results.lastIndex
        val previous = results[index]!!
        if (previous.pt == pt) return
        val op = OutPt2(pt, index)
        op.next = previous.next
        previous.next.prev = op
        previous.next = op
        op.prev = previous
        results[index] = op
    }

    private fun addCorner(prev: Location, curr: Location) {
        add(rectPath[(if (isHeadingClockwise(prev, curr)) prev else curr).ordinal])
    }

    /** Returns the location after the corner. */
    private fun addCorner(loc: Location, isClockwise: Boolean): Location {
        val adjacent = getAdjacentLocation(loc, isClockwise)
        add(rectPath[(if (isClockwise) loc else adjacent).ordinal])
        return adjacent
    }

    /** Moves [nextIndex] to the first vertex that leaves [location], and sets that to the vertex's location. */
    internal fun getNextLocation(path: Path64) {
        var i = nextIndex
        when (location) {
            LEFT -> while (i < path.size && path[i].x <= rect.left) i++
            TOP -> while (i < path.size && path[i].y <= rect.top) i++
            RIGHT -> while (i < path.size && path[i].x >= rect.right) i++
            BOTTOM -> while (i < path.size && path[i].y >= rect.bottom) i++
            INSIDE -> while (i < path.size && isInsideOrOn(path[i])) add(path[i++])
        }
        nextIndex = i
        if (i == path.size) return
        val pt = path[i]
        location = when (location) {
            LEFT -> if (pt.x >= rect.right) RIGHT else verticalLocation(pt) ?: INSIDE
            RIGHT -> if (pt.x <= rect.left) LEFT else verticalLocation(pt) ?: INSIDE
            TOP -> if (pt.y >= rect.bottom) BOTTOM else horizontalLocation(pt) ?: INSIDE
            BOTTOM -> if (pt.y <= rect.top) TOP else horizontalLocation(pt) ?: INSIDE
            INSIDE -> when {
                pt.x < rect.left -> LEFT
                pt.x > rect.right -> RIGHT
                pt.y > rect.bottom -> BOTTOM
                else -> TOP
            }
        }
    }

    private fun isInsideOrOn(pt: Point64) =
        pt.x >= rect.left && pt.x <= rect.right && pt.y >= rect.top && pt.y <= rect.bottom

    private fun verticalLocation(pt: Point64): Location? =
        if (pt.y <= rect.top) {
            TOP
        } else if (pt.y >= rect.bottom) {
            BOTTOM
        } else {
            null
        }

    private fun horizontalLocation(pt: Point64): Location? =
        if (pt.x <= rect.left) {
            LEFT
        } else if (pt.x >= rect.right) {
            RIGHT
        } else {
            null
        }

    /**
     * Sets [intersection] to the one closest to [p] of the segment from [p] to [p2] with the rectangle, and [crossing] to
     * its side. [from] is the location of [p]. Returns false and keeps [crossing] if there is none.
     */
    internal fun getIntersection(p: Point64, p2: Point64, from: Location): Boolean {
        val side = when (from) {
            LEFT -> when {
                crosses(p, p2, LEFT) -> LEFT
                p.y < rect.top && crosses(p, p2, TOP) -> TOP
                crosses(p, p2, BOTTOM) -> BOTTOM
                else -> return false
            }
            TOP -> when {
                crosses(p, p2, TOP) -> TOP
                p.x < rect.left && crosses(p, p2, LEFT) -> LEFT
                crosses(p, p2, RIGHT) -> RIGHT
                else -> return false
            }
            RIGHT -> when {
                crosses(p, p2, RIGHT) -> RIGHT
                p.y < rect.top && crosses(p, p2, TOP) -> TOP
                crosses(p, p2, BOTTOM) -> BOTTOM
                else -> return false
            }
            BOTTOM -> when {
                crosses(p, p2, BOTTOM) -> BOTTOM
                p.x < rect.left && crosses(p, p2, LEFT) -> LEFT
                crosses(p, p2, RIGHT) -> RIGHT
                else -> return false
            }
            INSIDE -> when {
                crosses(p, p2, LEFT) -> LEFT
                crosses(p, p2, TOP) -> TOP
                crosses(p, p2, RIGHT) -> RIGHT
                crosses(p, p2, BOTTOM) -> BOTTOM
                else -> return false
            }
        }
        crossing = side
        return true
    }

    private fun crosses(p: Point64, p2: Point64, side: Location): Boolean {
        intersection = when (side) {
            LEFT -> getSegmentIntersection(p, p2, rectPath[0], rectPath[3])
            TOP -> getSegmentIntersection(p, p2, rectPath[0], rectPath[1])
            RIGHT -> getSegmentIntersection(p, p2, rectPath[1], rectPath[2])
            else -> getSegmentIntersection(p, p2, rectPath[2], rectPath[3])
        } ?: return false
        return true
    }

    /** Follows the path and collects what lies inside the rectangle, going along the rectangle's edges outside it. */
    private fun clip(path: Path64, pathBounds: Rect64) {
        val highI = path.lastIndex
        location = getLocation(rect, path[highI])
        if (isOn(path[highI])) {
            var i = highI
            while (i > 0 && isOn(path[i - 1])) i--
            if (i == 0) {
                // all of the path must be inside the rectangle
                for (pt in path) add(pt)
                return
            }
            if (getLocation(rect, path[i - 1]) == INSIDE) location = INSIDE
        }
        val startingLoc = location
        var crossingLoc = INSIDE
        var firstCross = INSIDE

        nextIndex = 0
        while (nextIndex <= highI) {
            var prev = location
            val crossingPrev = crossingLoc
            getNextLocation(path)
            val i = nextIndex
            if (i > highI) break
            val pt = path[i]
            val prevPt = path[if (i > 0) i - 1 else highI]

            crossingLoc = location
            if (!getIntersection(pt, prevPt, location)) {
                // ie remaining outside
                if (crossingPrev == INSIDE) {
                    val isClockwise = isClockwise(prev, location, prevPt, pt)
                    do {
                        startLocs.add(prev)
                        prev = getAdjacentLocation(prev, isClockwise)
                    } while (prev != location)
                    crossingLoc = crossingPrev // still not crossed
                } else if (prev != INSIDE && prev != location) {
                    val isClockwise = isClockwise(prev, location, prevPt, pt)
                    do {
                        prev = addCorner(prev, isClockwise)
                    } while (prev != location)
                }
                nextIndex++
                continue
            }

            // we must be crossing the rectangle's boundary to get here
            crossingLoc = crossing
            val ip = intersection
            if (location == INSIDE) { // path must be entering the rectangle
                if (firstCross == INSIDE) {
                    firstCross = crossingLoc
                    startLocs.add(prev)
                } else if (prev != crossingLoc) {
                    val isClockwise = isClockwise(prev, crossingLoc, prevPt, pt)
                    do {
                        prev = addCorner(prev, isClockwise)
                    } while (prev != crossingLoc)
                }
            } else if (prev != INSIDE) {
                // Passing right through the rectangle. 'ip' here will be the second intersection, but we also need the
                // first. Should rounding hide that, intersection keeps the second.
                crossing = prev
                getIntersection(prevPt, pt, prev)
                val ip2 = intersection
                if (crossingPrev != INSIDE && crossingPrev != crossing) addCorner(crossingPrev, crossing) // #579
                if (firstCross == INSIDE) {
                    firstCross = crossing
                    startLocs.add(prev)
                }
                location = crossingLoc
                add(ip2)
                if (ip == ip2) {
                    // it's very likely that path[i] is on the rectangle
                    location = getLocation(rect, pt)
                    addCorner(crossingLoc, location)
                    crossingLoc = location
                    continue
                }
            } else { // path must be exiting the rectangle
                location = crossingLoc
                if (firstCross == INSIDE) firstCross = crossingLoc
            }
            add(ip)
        }

        if (firstCross == INSIDE) {
            // The path never crosses. If it is outside the rectangle, it may still contain it.
            if (startingLoc != INSIDE && pathBounds.contains(rect) && path1ContainsPath2(path, rectPath)) {
                val isClockwisePath = startLocsAreClockwise(startLocs)
                for (j in 0 until 4) {
                    val k = if (isClockwisePath) j else 3 - j // reverses the result
                    add(rectPath[k])
                    // we may well need to do some splitting later, so
                    addToEdge(edges[k * 2], results[0]!!)
                }
            }
        } else if (location != INSIDE && (location != firstCross || startLocs.size > 2)) {
            var loc = location
            for (next in startLocs) {
                if (loc == next) continue
                addCorner(loc, isHeadingClockwise(loc, next))
                loc = next
            }
            if (loc != firstCross) addCorner(loc, isHeadingClockwise(loc, firstCross))
        }
    }

    internal fun isOn(pt: Point64) =
        isInsideOrOn(pt) && (pt.x == rect.left || pt.x == rect.right || pt.y == rect.top || pt.y == rect.bottom)

    private fun isClockwise(prev: Location, curr: Location, prevPt: Point64, currPt: Point64): Boolean =
        if (abs(prev.ordinal - curr.ordinal) == 2) {
            crossProductSign(prevPt, midPoint, currPt) < 0
        } else {
            isHeadingClockwise(prev, curr)
        }

    /** Removes collinear points from the rings and lists the ring points on each side of the rectangle. */
    private fun checkEdges() {
        for (i in results.indices) {
            val start = removeCollinear(results[i] ?: continue)
            results[i] = start
            if (start == null) continue
            var edgeSet1 = getEdgesForPt(start.prev.pt, rect)
            var op: OutPt2 = start
            do {
                val edgeSet2 = getEdgesForPt(op.pt, rect)
                if (edgeSet2 != 0 && op.edge == null) {
                    val combinedSet = edgeSet1 and edgeSet2
                    for (j in 0 until 4) {
                        if (combinedSet and (1 shl j) == 0) continue
                        addToEdge(edges[if (isClockwiseAlongEdge(op.prev.pt, op.pt, j)) j * 2 else j * 2 + 1], op)
                    }
                }
                edgeSet1 = edgeSet2
                op = op.next
            } while (op !== start)
        }
    }

    /** Returns a point of the ring, or null if nothing is left. */
    private fun removeCollinear(start: OutPt2): OutPt2? {
        var op = start
        var op2 = start
        do {
            if (isCollinear(op2.prev.pt, op2.pt, op2.next.pt)) {
                val isStart = op2 === op
                op2 = op2.unlink()?.prev ?: return null
                if (isStart) op = op2.prev
            } else {
                op2 = op2.next
            }
        } while (op2 !== op)
        return op
    }

    /** Splits and rejoins rings where they run along the same side of the rectangle in opposite directions. */
    private fun tidyEdge(index: Int, cw: MutableList<OutPt2?>, ccw: MutableList<OutPt2?>) {
        if (ccw.isEmpty()) return
        val isHorz = index == 1 || index == 3
        val cwIsTowardLarger = index == 1 || index == 2
        var i = 0
        var j = 0
        while (i < cw.size) {
            val cwOp = cw[i]
            if (cwOp == null || cwOp.next === cwOp.prev) {
                cw[i++] = null
                j = 0
                continue
            }
            while (j < ccw.size && ccw[j].let { it == null || it.next === it.prev }) j++
            if (j == ccw.size) {
                i++
                j = 0
                continue
            }
            val ccwOp = ccw[j]!!

            // p1 >>>> p1a and p2 <<<< p2a, or the other way round
            val p1 = if (cwIsTowardLarger) cwOp.prev else cwOp
            val p1a = if (cwIsTowardLarger) cwOp else cwOp.prev
            val p2 = if (cwIsTowardLarger) ccwOp else ccwOp.prev
            val p2a = if (cwIsTowardLarger) ccwOp.prev else ccwOp
            val overlap = if (isHorz) {
                p1.pt.x < p2a.pt.x && p1a.pt.x > p2.pt.x
            } else {
                p1.pt.y < p2a.pt.y && p1a.pt.y > p2.pt.y
            }
            if (!overlap) {
                j++
                continue
            }

            // to get here we're either splitting or rejoining
            val isRejoining = cwOp.ownerIdx != ccwOp.ownerIdx
            if (isRejoining) {
                results[p2.ownerIdx] = null
                p2.setOwner(p1.ownerIdx)
            }
            if (cwIsTowardLarger) {
                // p1 >> | >> p1a;
                // p2 << | << p2a;
                p1.next = p2
                p2.prev = p1
                p1a.prev = p2a
                p2a.next = p1a
            } else {
                // p1 << | << p1a;
                // p2 >> | >> p2a;
                p1.prev = p2
                p2.next = p1
                p1a.next = p2a
                p2a.prev = p1a
            }
            if (!isRejoining) {
                results.add(p1a)
                p1a.setOwner(results.lastIndex)
            }

            val op = if (cwIsTowardLarger) p2 else p1
            val op2 = if (cwIsTowardLarger) p1a else p2a
            results[op.ownerIdx] = op
            results[op2.ownerIdx] = op2

            // and now lots of work to get ready for the next loop
            val opIsCw = isTowardLarger(op, isHorz) == cwIsTowardLarger
            val op2IsCw = isTowardLarger(op2, isHorz) == cwIsTowardLarger
            if (op.next === op.prev || op.pt == op.prev.pt) {
                if (op2IsCw) {
                    cw[i] = op2
                    ccw[j++] = null
                } else {
                    ccw[j] = op2
                    cw[i++] = null
                }
            } else if (op2.next === op2.prev || op2.pt == op2.prev.pt) {
                if (opIsCw) {
                    cw[i] = op
                    ccw[j++] = null
                } else {
                    ccw[j] = op
                    cw[i++] = null
                }
            } else if (opIsCw && op2IsCw) {
                cw[i] = op
                uncoupleEdge(op2)
                addToEdge(cw, op2)
                ccw[j++] = null
            } else if (!opIsCw && !op2IsCw) {
                cw[i++] = null
                ccw[j] = op2
                uncoupleEdge(op)
                addToEdge(ccw, op)
                j = 0
            } else {
                cw[i] = if (opIsCw) op else op2
                ccw[j] = if (opIsCw) op2 else op
            }
        }
    }

    private fun isTowardLarger(op: OutPt2, isHorz: Boolean) =
        if (isHorz) op.pt.x > op.prev.pt.x else op.pt.y > op.prev.pt.y

    /** Copies a ring without its collinear points, or returns null if nothing is left. */
    private fun getPath(ring: OutPt2?): Path64? {
        if (ring == null || ring.next === ring.prev) return null
        var start: OutPt2 = ring
        var op = start.next
        while (op !== start) {
            if (isCollinear(op.prev.pt, op.pt, op.next.pt)) {
                start = op.prev
                op = op.unlink() ?: return null
            } else {
                op = op.next
            }
        }
        val result = Path64()
        do {
            result.add(op.pt.clone())
            op = op.next
        } while (op !== start)
        return result
    }

    private companion object {
        fun path1ContainsPath2(path1: Path64, path2: Path64): Boolean {
            var ioCount = 0
            // precondition: no (significant) overlap
            for (pt in path2) {
                when (pointInPolygon(pt, path1)) {
                    PointInPolygonResult.IsOutside -> ioCount++
                    PointInPolygonResult.IsInside -> ioCount--
                    PointInPolygonResult.IsOn -> continue
                }
                if (abs(ioCount) > 1) break
            }
            return ioCount <= 0
        }

        /** Returns where segment p1-p2 meets segment p3-p4, or null if it doesn't or if they are collinear. */
        fun getSegmentIntersection(p1: Point64, p2: Point64, p3: Point64, p4: Point64): Point64? {
            val res1 = crossProductSign(p1, p3, p4)
            val res2 = crossProductSign(p2, p3, p4)
            if (res1 == 0) return if (res2 != 0 && isOnSegment(p1, p3, p4)) p1 else null
            if (res2 == 0) return if (isOnSegment(p2, p3, p4)) p2 else null
            if (res1 == res2) return null
            val res3 = crossProductSign(p3, p1, p2)
            val res4 = crossProductSign(p4, p1, p2)
            if (res3 == 0) return if (isOnSegment(p3, p1, p2)) p3 else null
            if (res4 == 0) return if (isOnSegment(p4, p1, p2)) p4 else null
            if (res3 == res4) return null
            // segments must intersect to get here
            return getLineIntersectPt(p1, p2, p3, p4)
        }

        /** Whether [pt], which is on the line through a and b, lies between them. */
        private fun isOnSegment(pt: Point64, a: Point64, b: Point64): Boolean =
            pt == a || pt == b || if (a.y == b.y) pt.x > a.x == pt.x < b.x else pt.y > a.y == pt.y < b.y

        fun getAdjacentLocation(loc: Location, isClockwise: Boolean): Location =
            Location.entries[(loc.ordinal + if (isClockwise) 1 else 3) % 4]

        fun isHeadingClockwise(prev: Location, curr: Location): Boolean = (prev.ordinal + 1) % 4 == curr.ordinal

        fun startLocsAreClockwise(startLocs: List<Location>): Boolean {
            var result = 0
            for (i in 1 until startLocs.size) {
                when (startLocs[i].ordinal - startLocs[i - 1].ordinal) {
                    -1, 3 -> result--
                    1, -3 -> result++
                }
            }
            return result > 0
        }

        /** The sides of the rectangle that the point is on, as bits in the order of [Location]. */
        fun getEdgesForPt(pt: Point64, rect: Rect64): Int =
            (
                if (pt.x == rect.left) {
                    1
                } else if (pt.x == rect.right) {
                    4
                } else {
                    0
                }
                ) +
                (
                    if (pt.y == rect.top) {
                        2
                    } else if (pt.y == rect.bottom) {
                        8
                    } else {
                        0
                    }
                    )

        fun isClockwiseAlongEdge(pt1: Point64, pt2: Point64, edgeIndex: Int): Boolean = when (edgeIndex) {
            0 -> pt2.y < pt1.y
            1 -> pt2.x > pt1.x
            2 -> pt2.y > pt1.y
            else -> pt2.x < pt1.x
        }

        fun addToEdge(edge: MutableList<OutPt2?>, op: OutPt2) {
            if (op.edge != null) return
            op.edge = edge
            edge.add(op)
        }

        fun uncoupleEdge(op: OutPt2) {
            val edge = op.edge ?: return
            val index = edge.indexOfFirst { it === op }
            if (index >= 0) edge[index] = null
            op.edge = null
        }
    }
}

/** A side of the rectangle, in clockwise order, or its inside. */
internal enum class Location { LEFT, TOP, RIGHT, BOTTOM, INSIDE }

/** Where the point is. A point on the boundary belongs to that side. */
internal fun getLocation(rect: Rect64, pt: Point64): Location {
    val isBetweenTopAndBottom = pt.y >= rect.top && pt.y <= rect.bottom
    return when {
        pt.x == rect.left && isBetweenTopAndBottom -> LEFT
        pt.x == rect.right && isBetweenTopAndBottom -> RIGHT
        pt.y == rect.top && pt.x >= rect.left && pt.x <= rect.right -> TOP
        pt.y == rect.bottom && pt.x >= rect.left && pt.x <= rect.right -> BOTTOM
        pt.x < rect.left -> LEFT
        pt.x > rect.right -> RIGHT
        pt.y < rect.top -> TOP
        pt.y > rect.bottom -> BOTTOM
        else -> INSIDE
    }
}

/** A point of a ring. */
internal class OutPt2(val pt: Point64, var ownerIdx: Int) {
    var next: OutPt2 = this
    var prev: OutPt2 = this
    var edge: MutableList<OutPt2?>? = null

    /** Returns the next point, or null if this was the last one. */
    fun unlink(): OutPt2? {
        if (next === this) return null
        prev.next = next
        next.prev = prev
        return next
    }

    fun setOwner(index: Int) {
        var op = this
        do {
            op.ownerIdx = index
            op = op.next
        } while (op !== this)
    }
}
