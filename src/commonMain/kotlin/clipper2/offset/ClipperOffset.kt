@file:Suppress("unused")

package clipper2.offset

import Clipper
import clipper2.core.ClipType
import clipper2.core.FillRule
import clipper2.core.InternalClipper.MAX_COORD
import clipper2.core.InternalClipper.MIN_COORD
import clipper2.core.InternalClipper.crossProduct
import clipper2.core.InternalClipper.crossProductSign
import clipper2.core.InternalClipper.dotProduct
import clipper2.core.InternalClipper.getLineIntersectPt
import clipper2.core.InternalClipper.roundHalfAway
import clipper2.core.JsClassExport
import clipper2.core.Path64
import clipper2.core.PathD
import clipper2.core.Paths64
import clipper2.core.Point64
import clipper2.core.PointD
import clipper2.core.Rect64
import clipper2.engine.Clipper64
import clipper2.engine.PolyTree64
import kotlin.js.JsName
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.acos
import kotlin.math.atan2
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Geometric offsetting refers to the process of creating parallel curves that
 * are offset a specified distance from their primary curves.
 *
 *
 * The ClipperOffset class manages the process of offsetting
 * (inflating/deflating) both open and closed paths using a number of different
 * join types and end types. The library user will rarely need to access this
 * unit directly since it will generally be easier to use the
 * [ InflatePaths()][Clipper.inflatePaths] function when doing polygon offsetting.
 *
 *
 * With [EndType.Polygon], delta moves the outline outwards, or inwards if negative. Open paths, including
 * [EndType.Joined], are widened by delta to each side.
 *
 *
 * Caution: Offsetting self-intersecting polygons may produce unexpected
 * results.
 *
 *
 * Note: When inflating polygons, it's important that you select
 * [EndType.Polygon]. If you select one of the open path end types instead
 * (including EndType.Join), you'll simply inflate the polygon's outline.
 */
@JsClassExport
class ClipperOffset(
    /**
     * The maximum distance in multiples of delta that vertices can be offset from their original positions before
     * squaring is applied. (Squaring truncates a miter by 'cutting it off' at 1 × delta distance from the original
     * vertex.) The default of 2 is also the smallest limit that's allowed. Without a limit, very acute angles would
     * generate unacceptably long spikes.
     */
    var miterLimit: Double = 2.0,
    /**
     * The maximum acceptable imperfection of rounded curves, for [JoinType.Round] and [EndType.Round]. Large tolerances
     * relative to delta give poor arcs, and very small ones slow offsetting without noticeably improving the curve. The
     * default of 0 scales with the offset (delta / 500).
     */
    var arcTolerance: Double = 0.0,
    /**
     * Keeps vertices between collinear edges of the solution. A vertex where edges overlap as a 'spike' is always removed.
     */
    var preserveCollinear: Boolean = false,
    /** Reverses the solution's orientation. Otherwise outer polygons are positive, whatever the input's orientation. */
    var reverseSolution: Boolean = false
) {
    /** Has no effect. All groups are always merged. */
    var mergeGroups = true

    /**
     * When set, it computes the delta of every vertex, and the delta given to [execute] only has to be at least 0.5.
     */
    var deltaCallback: DeltaCallback64? = null

    /**
     * Enable only when the combined input winds nowhere negatively after group orientation, as for any result of a
     * boolean operation. Growing round offsets then emit some concave joins as the single point where their offset edges
     * cross. That rounds differently, so boundaries may move by about a unit and features narrower than that may open or
     * close.
     */
    var nonNegativeInput = false

    /**
     * Enable to limit what would otherwise fail with [RANGE_ERROR]. A delta that is too large, from [execute] or
     * [deltaCallback], keeps its sign at the largest allowed magnitude. Input and output coordinates beyond the
     * coordinate range (±2^61) are moved to its limit, which can cut across the region where an edge left the range. Arc
     * steps are capped at a rate of 2^20 per full circle, so arcs can be coarser than [arcTolerance] asks. A NaN delta
     * still fails.
     */
    var clampToRange = false

    /** 0, or [RANGE_ERROR] when the last [execute] failed. Its solution is empty then. */
    var errorCode = 0
        private set

    private val groups = mutableListOf<Group>()
    private val normals = PathD()
    private val solution = Paths64()
    private var pathOut = Path64()
    private var delta = 0.0
    private var groupDelta = 0.0 // negated for groups with negative outer polygons
    private var miterThreshold = 0.0
    private var stepsPerRad = 0.0
    private var stepSin = 0.0
    private var stepCos = 0.0
    private var joinType = JoinType.Bevel
    private var concaveCrossings = false

    fun clear() {
        groups.clear()
    }

    fun addPath(path: Path64, joinType: JoinType, endType: EndType) {
        addPaths(Paths64.of(path), joinType, endType)
    }

    fun addPaths(paths: Paths64, joinType: JoinType, endType: EndType) {
        if (paths.isNotEmpty()) groups.add(Group(paths, joinType, endType))
    }

    /** Offsets the added paths by [delta]. Check [errorCode] when coordinates, [delta] or [miterLimit] may be huge. */
    fun execute(delta: Double, solution: Paths64) {
        solution.clear()
        executeInternal(delta) { it.execute(ClipType.Union, FillRule.Positive, solution) }
    }

    @JsName("executePolyTree")
    fun execute(delta: Double, solution: PolyTree64) {
        solution.clear()
        executeInternal(delta) { it.execute(ClipType.Union, FillRule.Positive, solution) }
    }

    /** Sets [deltaCallback] and offsets the added paths by the deltas that it returns. */
    @JsName("executeDeltaCallback")
    fun execute(deltaCallback: DeltaCallback64, solution: Paths64) {
        this.deltaCallback = deltaCallback
        execute(1.0, solution)
    }

    private fun executeInternal(requestedDelta: Double, tidy: (Clipper64) -> Unit) {
        errorCode = 0
        solution.clear()
        val delta = checkDelta(requestedDelta)
        if (delta.isNaN() || groups.isEmpty()) return
        if (!clampToRange && groups.any { it.isOutOfRange }) {
            errorCode = RANGE_ERROR
            return
        }
        GroupOrienter(groups).orient()

        if (abs(delta) < 0.5) {
            // the offset is insignificant
            for (group in groups) {
                // an open path is only as wide as its delta, so nothing of it is left
                if (group.endType != EndType.Polygon) continue
                group.paths.forEachIndexed { i, path ->
                    if (!group.isStray(i)) solution.add(if (group.isReversed) Clipper.reversePath(path) else path)
                }
            }
        } else {
            concaveCrossings = nonNegativeInput &&
                delta > 0 &&
                delta < CROSSING_DELTA_LIMIT &&
                deltaCallback == null &&
                groups.all { it.joinType == JoinType.Round && it.endType == EndType.Polygon }
            miterThreshold = if (miterLimit <= 1) 2.0 else 2.0 / (miterLimit * miterLimit)
            this.delta = delta
            for (group in groups) {
                doGroupOffset(group)
                if (errorCode != 0) break
            }
            if (errorCode != 0 || !fitToCoordRange(solution)) solution.clear()
        }

        if (solution.isNotEmpty()) {
            // clean up self-intersections. Outer polygons are wound positively, whatever the orientation of the input
            val clipper = createClipper()
            clipper.reverseSolution = reverseSolution
            clipper.addSubjects(solution)
            tidy(clipper)
        }
        solution.clear()
    }

    private fun createClipper() = Clipper64().also { it.preserveCollinear = preserveCollinear }

    /** Returns [delta], limited if allowed, or NaN after setting [errorCode]. */
    private fun checkDelta(delta: Double): Double {
        if (abs(delta) < MAX_COORD.toDouble()) return delta
        if (clampToRange && !delta.isNaN()) return if (delta < 0) -MAX_DELTA else MAX_DELTA
        errorCode = RANGE_ERROR
        return Double.NaN
    }

    /** The unions that tidy an offset need its points in range, which a large delta or miter can carry them past. */
    private fun fitToCoordRange(paths: Paths64): Boolean {
        for (path in paths) {
            for (pt in path) {
                if (pt.x in MIN_COORD..MAX_COORD && pt.y in MIN_COORD..MAX_COORD) continue
                if (!clampToRange) {
                    errorCode = RANGE_ERROR
                    return false
                }
                pt.x = pt.x.coerceIn(MIN_COORD, MAX_COORD)
                pt.y = pt.y.coerceIn(MIN_COORD, MAX_COORD)
            }
        }
        return true
    }

    private fun doGroupOffset(group: Group) {
        groupDelta = if (group.endType == EndType.Polygon) {
            // a path without area can only grow
            val groupDelta = if (group.outerSign != 0) delta else abs(delta)
            if (group.isReversed) -groupDelta else groupDelta
        } else {
            abs(delta)
        }
        joinType = group.joinType
        if (group.joinType == JoinType.Round || group.endType == EndType.Round) setArcSteps(groupDelta)
        concaveCrossings = concaveCrossings && stepsPerRad * PI >= 2

        group.paths.forEachIndexed { i, path ->
            if (group.isStray(i)) return@forEachIndexed
            pathOut = Path64()
            buildNormals(path)
            if (path.size == 1) offsetSinglePoint(group, path) else offsetPath(group, path)
            // a failed group is dropped, so its other paths aren't worth offsetting
            if (errorCode != 0) return
        }
    }

    private fun offsetPath(group: Group, path: Path64) {
        when (group.endType) {
            EndType.Polygon -> {
                val isFlat = isFlat(path)
                // a path without area can only grow, so a negative delta erodes it to nothing
                if (isFlat && deltaCallback == null && delta < 0) return
                offsetPolygon(group, path)
                // a callback can grow some vertices and erode others, so keep only what grew
                if (isFlat && deltaCallback != null && errorCode == 0) keepGrownRegions()
            }
            EndType.Joined ->
                if (path.size == 2) {
                    offsetOpenPath(group, path, if (joinType == JoinType.Round) EndType.Round else EndType.Square)
                } else {
                    offsetOpenJoined(group, path)
                }
            else -> offsetOpenPath(group, path, group.endType)
        }
    }

    /** Builds a circle or square around a single vertex. */
    private fun offsetSinglePoint(group: Group, path: Path64) {
        var pointDelta = if (group.endType == EndType.Polygon) delta else abs(delta)
        deltaCallback?.let {
            pointDelta = checkDelta(it.calculate(path, normals, 0, 0))
            if (pointDelta.isNaN()) return
            groupDelta = if (group.isReversed) -pointDelta else pointDelta
        }
        // a point can only grow, so the caller's delta decides and not the group's orientation
        if (pointDelta < 1) return

        val pt = path[0]
        val radius = abs(groupDelta)
        if (group.joinType != JoinType.Round) {
            val d = ceil(radius).toLong()
            solution.add(Rect64(pt.x - d, pt.y - d, pt.x + d, pt.y + d).asPath())
            return
        }
        // doRound may have left the arc steps of another path's delta
        if (deltaCallback != null) setArcSteps(groupDelta)
        var steps = ceil(stepsPerRad * 2 * PI) // #617
        // clamping caps the circle, and the ellipse's own count for 2 steps or fewer, as it does an arc
        if (clampToRange) steps = min(if (steps > 2) steps else PI * sqrt(radius), CLAMPED_STEPS_PER_360)
        if (!(steps <= Int.MAX_VALUE)) {
            errorCode = RANGE_ERROR
            return
        }
        var circle = Clipper.ellipse(pt, radius, radius, steps.toInt())
        if (circle.isEmpty()) {
            // it has too many steps, or reaches beyond the coordinate range
            if (!clampToRange) {
                errorCode = RANGE_ERROR
                return
            }
            circle = Path64()
            for (p in Clipper.ellipse(PointD(0.0, 0.0), radius, radius, steps.toInt())) {
                circle.add(Point64(saturatedSum(pt.x, p.x), saturatedSum(pt.y, p.y)))
            }
        }
        solution.add(circle)
    }

    private fun keepGrownRegions() {
        val subject = Paths64.of(solution.removeAt(solution.lastIndex))
        if (!fitToCoordRange(subject)) return
        // growth is always wound positively, so a positive union removes the eroded regions
        val clipper = createClipper()
        clipper.addSubjects(subject)
        val grown = Paths64()
        clipper.execute(ClipType.Union, FillRule.Positive, grown)
        solution.addAll(grown)
    }

    private fun buildNormals(path: Path64) {
        normals.clear()
        for (i in path.indices) normals.add(getUnitNormal(path[i], path[if (i == path.lastIndex) 0 else i + 1]))
    }

    private fun setArcSteps(delta: Double) {
        // The number of steps that approximates a circle, see
        // https://github.com/PolyClipping/Clipper2/wiki/Trigonometry
        // When arcTolerance is undefined (0), the imprecision is relative to the size of the offset. Very large offsets
        // almost always require much less precision.
        val absDelta = abs(delta)
        val tolerance =
            if (arcTolerance > FLOATING_POINT_TOLERANCE) min(absDelta, arcTolerance) else absDelta * ARC_CONST
        var stepsPer360 = min(PI / acos(1 - tolerance / absDelta), absDelta * PI)
        if (clampToRange && stepsPer360 > CLAMPED_STEPS_PER_360) stepsPer360 = CLAMPED_STEPS_PER_360
        stepSin = sin(2 * PI / stepsPer360)
        stepCos = cos(2 * PI / stepsPer360)
        if (delta < 0.0) stepSin = -stepSin
        stepsPerRad = stepsPer360 / (2 * PI)
    }

    private fun addPerpendicular(pt: Point64, normal: PointD) {
        pathOut.add(Point64(pt.x + normal.x * groupDelta, pt.y + normal.y * groupDelta))
    }

    private fun doBevel(path: Path64, j: Int, k: Int) {
        if (j == k) {
            val absDelta = abs(groupDelta)
            pathOut.add(Point64(path[j].x - absDelta * normals[j].x, path[j].y - absDelta * normals[j].y))
            pathOut.add(Point64(path[j].x + absDelta * normals[j].x, path[j].y + absDelta * normals[j].y))
        } else {
            addPerpendicular(path[j], normals[k])
            addPerpendicular(path[j], normals[j])
        }
    }

    private fun doSquare(path: Path64, j: Int, k: Int) {
        val vec = if (j == k) {
            PointD(normals[j].y, -normals[j].x)
        } else {
            getAvgUnitVector(PointD(-normals[k].y, normals[k].x), PointD(normals[j].y, -normals[j].x))
        }
        // offset the original vertex delta units along the unit vector
        val absDelta = abs(groupDelta)
        val ptQ = PointD(path[j].x + absDelta * vec.x, path[j].y + absDelta * vec.y)
        // get perpendicular vertices
        val pt1 = PointD(ptQ.x + groupDelta * vec.y, ptQ.y + groupDelta * -vec.x)
        val pt2 = PointD(ptQ.x + groupDelta * -vec.y, ptQ.y + groupDelta * vec.x)
        // get 2 vertices along one edge offset
        val pt3 = getPerpendicular(path[k], normals[k])
        val pt4 = if (j == k) {
            PointD(pt3.x + vec.x * groupDelta, pt3.y + vec.y * groupDelta)
        } else {
            getPerpendicular(path[j], normals[k])
        }
        val pt = getLineIntersectPt(pt1, pt2, pt3, pt4) ?: ptQ
        // get the second intersection through reflection
        val reflected = PointD(ptQ.x + (ptQ.x - pt.x), ptQ.y + (ptQ.y - pt.y))
        pathOut.add(Point64(if (j == k) reflected else pt))
        pathOut.add(Point64(if (j == k) pt else reflected))
    }

    private fun getPerpendicular(pt: Point64, normal: PointD) =
        PointD(pt.x + normal.x * groupDelta, pt.y + normal.y * groupDelta)

    private fun doMiter(path: Path64, j: Int, k: Int, cosA: Double) {
        val q = groupDelta / (cosA + 1)
        val x = path[j].x + (normals[k].x + normals[j].x) * q
        val y = path[j].y + (normals[k].y + normals[j].y) * q
        // A large miter limit can carry a sharp join's point past what Point64 holds, even with delta in range.
        // Otherwise it saturates, and fitToCoordRange limits it.
        if (!(abs(x) < LONG_RANGE && abs(y) < LONG_RANGE) && !clampToRange) {
            errorCode = RANGE_ERROR
            return
        }
        pathOut.add(Point64(x, y))
    }

    private fun doRound(path: Path64, j: Int, k: Int, angle: Double) {
        // groupDelta isn't constant with a callback, so the arc steps need recalculating for every vertex
        if (deltaCallback != null) setArcSteps(groupDelta)
        val steps = ceil(stepsPerRad * abs(angle)) // #448, #456
        // an arc needing more steps than an Int holds can't be built, so the offset fails
        if (!(steps <= Int.MAX_VALUE)) errorCode = RANGE_ERROR
        // once the offset has failed its solution is dropped, so no further arc is worth building
        if (errorCode != 0) return

        val pt = path[j]
        var x = normals[k].x * groupDelta
        var y = normals[k].y * groupDelta
        if (j == k) {
            x = -x
            y = -y
        }
        pathOut.add(Point64(pt.x + x, pt.y + y))
        for (i in 1 until steps.toInt()) {
            val previousX = x
            x = x * stepCos - stepSin * y
            y = previousX * stepSin + y * stepCos
            pathOut.add(Point64(pt.x + x, pt.y + y))
        }
        addPerpendicular(pt, normals[j])
    }

    private fun offsetPoint(group: Group, path: Path64, j: Int, k: Int) {
        // Let A = change in angle where edges join
        // A == 0: ie no change in angle (flat join)
        // A == PI: edges 'spike'
        // sin(A) < 0: right turning
        // cos(A) < 0: change in angle is more than 90 degree
        if (path[j] == path[k]) return
        val sinA = crossProduct(normals[j], normals[k]).coerceIn(-1.0, 1.0)
        val cosA = dotProduct(normals[j], normals[k])

        val callback = deltaCallback
        // a failed group is dropped, so its callback isn't asked again
        if (callback != null && errorCode == 0) {
            val calculated = callback.calculate(path, normals, j, k)
            groupDelta = checkDelta(if (group.isReversed) -calculated else calculated)
            if (groupDelta.isNaN()) groupDelta = 0.0
        }
        if (abs(groupDelta) <= FLOATING_POINT_TOLERANCE) {
            pathOut.add(path[j].clone())
            return
        }

        // A closed path loops at near reversals too, as no join type reliably cancels an over-shrunk tip's inverted copy.
        // There its points give the turn, since at an exact reversal the normals' cross product can take either sign.
        val isConcave = if (cosA > -0.999) {
            sinA * groupDelta < 0
        } else {
            group.endType == EndType.Polygon &&
                crossProductSign(path[k], path[j], path[if (j == path.lastIndex) 0 else j + 1]) * groupDelta < 0
        }
        if (isConcave) { // test for concavity first (#593)
            // By far the simplest way to construct concave joins, especially those joining very short segments, is to
            // insert 3 points that produce negative regions. These regions will be removed later by the finishing union
            // operation. This is also the best way to ensure that path reversals (ie over-shrunk paths) are removed.
            addPerpendicular(path[j], normals[k])
            pathOut.add(path[j].clone()) // (#405, #873, #916)
            addPerpendicular(path[j], normals[j])
        } else if (cosA > 0.999 && joinType != JoinType.Round) {
            // almost straight - less than 2.5 degree (#424, #482, #526 & #724)
            doMiter(path, j, k, cosA)
        } else {
            when (joinType) {
                // miter unless the angle is so acute that the miter would exceed the limit
                JoinType.Miter -> if (cosA > miterThreshold - 1) doMiter(path, j, k, cosA) else doSquare(path, j, k)
                JoinType.Round -> doRound(path, j, k, atan2(sinA, cosA))
                JoinType.Bevel -> doBevel(path, j, k)
                JoinType.Square -> doSquare(path, j, k)
            }
        }
    }

    private fun offsetPolygon(group: Group, path: Path64) {
        pathOut = Path64()
        val isShrinking = group.outerSign != 0 && delta < 0 && delta > -CROSSING_DELTA_LIMIT && deltaCallback == null
        if (!concaveCrossings && !isShrinking || path.size < 3) {
            for (j in path.indices) offsetPoint(group, path, j, if (j == 0) path.lastIndex else j - 1)
        } else {
            offsetPolygonCrossings(group, path)
        }
        // a reversed group's outers come out negative, but the solution's outers are always positive
        if (group.isReversed) pathOut.reverse()
        solution.add(pathOut)
    }

    /**
     * Before rounding, both incident strips cover a concave join's loop, so dropping it leaves the region unchanged unless
     * another path's offset winds there. The reach sums stop two dropped loops relying on one strip.
     */
    private fun offsetPolygonCrossings(group: Group, path: Path64) {
        val n = path.size
        // beyond this a Double can't place the crossing, or the sweep its edges, to within a unit
        val limit = EXACT_LIMIT - 2 * abs(groupDelta)
        fun isInRange(pt: Point64) = abs(pt.x.toDouble()) < limit && abs(pt.y.toDouble()) < limit

        // how far each edge must reach past vertex j for its join to become the crossing, 0 if it can't
        fun reach(j: Int, k: Int): Double {
            val sinA = crossProduct(normals[j], normals[k])
            val cosA = dotProduct(normals[j], normals[k])
            if (sinA * groupDelta >= 0 || cosA < 0) return 0.0
            // When shrinking, only where rounding can move a tip across the other offset edge. Rounding the crossing can
            // still leave a sliver about a unit wide where a shape is shrunk past its width.
            if (!concaveCrossings && abs(groupDelta) * (1 - cosA) >= 2) return 0.0
            if (!isInRange(path[k]) || !isInRange(path[j]) || !isInRange(path[(j + 1) % n])) return 0.0
            return abs(groupDelta * sinA) + 1.0 // a unit for rounding
        }

        val reachFirst = reach(0, n - 1)
        var reachK = reach(n - 1, n - 2)
        var reachJ = reachFirst
        for (j in 0 until n) {
            val k = if (j == 0) n - 1 else j - 1
            val next = (j + 1) % n
            val reachNext = if (next == 0) reachFirst else reach(next, j)
            if (reachJ > 0 &&
                reachK + reachJ <= Clipper.distance(path[k], path[j]) &&
                reachJ + reachNext <= Clipper.distance(path[j], path[next])
            ) {
                doMiter(path, j, k, dotProduct(normals[j], normals[k]))
            } else {
                offsetPoint(group, path, j, k)
            }
            reachK = reachJ
            reachJ = reachNext
        }
    }

    private fun offsetOpenJoined(group: Group, path: Path64) {
        offsetPolygon(group, path)
        // the edges of the reversed path
        normals.reverse()
        normals.add(normals.removeAt(0))
        for (i in normals.indices) normals[i] = PointD(-normals[i].x, -normals[i].y)
        offsetPolygon(group, Clipper.reversePath(path))
    }

    private fun offsetOpenPath(group: Group, path: Path64, endType: EndType) {
        val highI = path.lastIndex
        if (!addCap(path, 0, endType)) return
        // offset the left side going forward
        for (j in 1 until highI) offsetPoint(group, path, j, j - 1)

        // reverse the normals
        for (i in highI downTo 1) normals[i] = PointD(-normals[i - 1].x, -normals[i - 1].y)
        normals[0] = normals[highI]

        if (!addCap(path, highI, endType)) return
        // offset the left side going back
        for (j in highI - 1 downTo 1) offsetPoint(group, path, j, j + 1)
        solution.add(pathOut)
    }

    /** Returns false if the offset has failed. */
    private fun addCap(path: Path64, j: Int, endType: EndType): Boolean {
        if (errorCode != 0) return false
        deltaCallback?.let { groupDelta = checkDelta(it.calculate(path, normals, j, j)) }
        if (groupDelta.isNaN()) return false
        if (abs(groupDelta) <= FLOATING_POINT_TOLERANCE) {
            pathOut.add(path[j].clone())
        } else {
            when (endType) {
                EndType.Butt -> doBevel(path, j, j)
                EndType.Round -> doRound(path, j, j, PI)
                else -> doSquare(path, j, j)
            }
        }
        return true
    }

    companion object {
        /** The [errorCode] for a delta, coordinate or number of arc steps out of range. */
        const val RANGE_ERROR = 64

        private const val FLOATING_POINT_TOLERANCE = 1e-12

        // Arcs are approximated by short line segments. Shorter ones give better curves, but very short ones cost speed
        // and can even make the curve worse, due to rounding to integers. This default is generally a good compromise.
        private const val ARC_CONST = 0.002

        /** The largest Double below 2^61. */
        private const val MAX_DELTA = 2305843009213693696.0
        private const val CLAMPED_STEPS_PER_360 = 1048576.0 // 2^20
        private const val CROSSING_DELTA_LIMIT = 17592186044416.0 // 2^44
        private const val EXACT_LIMIT = 4503599627370496.0 // 2^52
        private const val LONG_RANGE = 9223372036854775808.0 // 2^63

        private fun getUnitNormal(pt1: Point64, pt2: Point64): PointD {
            if (pt1 == pt2) return PointD(0.0, 0.0)
            val dx = (pt2.x - pt1.x).toDouble()
            val dy = (pt2.y - pt1.y).toDouble()
            val inverseHypot = 1.0 / sqrt(dx * dx + dy * dy)
            return PointD(dy * inverseHypot, -(dx * inverseHypot))
        }

        private fun getAvgUnitVector(vec1: PointD, vec2: PointD): PointD {
            val x = vec1.x + vec2.x
            val y = vec1.y + vec2.y
            val h = sqrt(x * x + y * y)
            if (h < 0.001) return PointD(0.0, 0.0)
            val inverseHypot = 1 / h
            return PointD(x * inverseHypot, y * inverseHypot)
        }

        /** Whether every vertex lies on one line, so that the path encloses no area. */
        private fun isFlat(path: Path64): Boolean {
            val other = path.firstOrNull { it != path[0] } ?: return true
            return path.all { crossProductSign(path[0], other, it) == 0 }
        }

        /**
         * Adds an offset to a centre as [Clipper.ellipse] does, but keeps a large centre's precision and limits the sum to
         * the coordinate range without overflowing.
         */
        private fun saturatedSum(centre: Long, offset: Double): Long {
            // a Double holds such a centre exactly
            if (abs(centre) <= 1L shl 53) return roundHalfAway(centre + offset).coerceIn(MIN_COORD, MAX_COORD)
            // a Double would drop this centre's low bits, so the rounded offset is added as Long instead
            val d = roundHalfAway(offset)
            return centre.coerceIn(MIN_COORD - d, MAX_COORD - d) + d
        }
    }
}
