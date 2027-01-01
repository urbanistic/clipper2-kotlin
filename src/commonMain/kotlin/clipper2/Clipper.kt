@file:Suppress("unused")

import clipper2.Minkowski
import clipper2.core.*
import clipper2.engine.Clipper64
import clipper2.engine.ClipperD
import clipper2.engine.PointInPolygonResult
import clipper2.engine.PolyPath64
import clipper2.engine.PolyPathD
import clipper2.engine.PolyTree64
import clipper2.engine.PolyTreeD
import clipper2.offset.ClipperOffset
import clipper2.offset.EndType
import clipper2.offset.JoinType
import clipper2.rectClip.RectClip
import clipper2.rectClip.RectClipLines
import kotlin.jvm.JvmOverloads
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

object Clipper {
    val InvalidRect64 = Rect64(false)
    val InvalidRectD = RectD(false)

    fun intersect(subject: Paths64, clip: Paths64, fillRule: FillRule): Paths64 {
        return booleanOp(ClipType.Intersection, subject, clip, fillRule)
    }

    fun intersect(subject: PathsD, clip: PathsD, fillRule: FillRule, precision: Int = 2): PathsD {
        return booleanOp(ClipType.Intersection, subject, clip, fillRule, precision)
    }

    fun union(subject: Paths64, fillRule: FillRule): Paths64 {
        return booleanOp(ClipType.Union, subject, null, fillRule)
    }

    fun union(subject: Paths64, clip: Paths64? = null, fillRule: FillRule): Paths64 {
        return booleanOp(ClipType.Union, subject, clip, fillRule)
    }

    fun union(subject: PathsD, fillRule: FillRule): PathsD {
        return booleanOp(ClipType.Union, subject, null, fillRule)
    }

    fun union(subject: PathsD, clip: PathsD? = null, fillRule: FillRule, precision: Int = 2): PathsD {
        return booleanOp(ClipType.Union, subject, clip, fillRule, precision)
    }

    fun difference(subject: Paths64, clip: Paths64, fillRule: FillRule): Paths64 {
        return booleanOp(ClipType.Difference, subject, clip, fillRule)
    }

    fun difference(subject: PathsD, clip: PathsD, fillRule: FillRule, precision: Int = 2): PathsD {
        return booleanOp(ClipType.Difference, subject, clip, fillRule, precision)
    }

    fun xor(subject: Paths64, clip: Paths64, fillRule: FillRule): Paths64 {
        return booleanOp(ClipType.Xor, subject, clip, fillRule)
    }

    fun xor(subject: PathsD, clip: PathsD, fillRule: FillRule, precision: Int = 2): PathsD {
        return booleanOp(ClipType.Xor, subject, clip, fillRule, precision)
    }

    fun booleanOp(clipType: ClipType, subject: Paths64?, clip: Paths64?, fillRule: FillRule): Paths64 {
        val solution = Paths64()
        if (subject == null) {
            return solution
        }
        val c = Clipper64()
        c.addPaths(subject, PathType.Subject)
        if (clip != null) {
            c.addPaths(clip, PathType.Clip)
        }
        c.execute(clipType, fillRule, solution)
        return solution
    }

    fun booleanOp(clipType: ClipType, subject: Paths64?, clip: Paths64?, polytree: PolyTree64, fillRule: FillRule) {
        if (subject == null) {
            polytree.clear()
            return
        }
        val c = Clipper64()
        c.addPaths(subject, PathType.Subject)
        if (clip != null) {
            c.addPaths(clip, PathType.Clip)
        }
        c.execute(clipType, fillRule, polytree)
    }

    fun booleanOp(clipType: ClipType, subject: PathsD, clip: PathsD?, fillRule: FillRule, precision: Int = 2): PathsD {
        val solution = PathsD()
        val c = ClipperD(precision)
        c.addSubjects(subject)
        if (clip != null) {
            c.addClips(clip)
        }
        c.execute(clipType, fillRule, solution)
        return solution
    }

    fun booleanOp(clipType: ClipType, subject: PathsD?, clip: PathsD?, polytree: PolyTreeD, fillRule: FillRule) {
        booleanOp(clipType, subject, clip, polytree, fillRule, 2)
    }

    fun booleanOp(
        clipType: ClipType,
        subject: PathsD?,
        clip: PathsD?,
        polytree: PolyTreeD,
        fillRule: FillRule,
        precision: Int
    ) {
        if (subject == null) {
            polytree.clear()
            return
        }
        val c = ClipperD(precision)
        c.addPaths(subject, PathType.Subject)
        if (clip != null) {
            c.addPaths(clip, PathType.Clip)
        }
        c.execute(clipType, fillRule, polytree)
    }

    /**
     * These functions encapsulate [ClipperOffset], the class that performs
     * both polygon and open path offsetting.
     *
     *
     * When using this function to inflate polygons (ie closed paths), it's
     * important that you select [EndType.Polygon]. If instead you select one
     * of the open path end types (including [EndType.Joined]), you'll inflate
     * the polygon's outline.
     *
     *
     * With closed paths (polygons), a positive delta specifies how much outer
     * polygon contours will expand and how much inner "hole" contours will contract
     * (and the converse with negative deltas).
     *
     *
     * With open paths (polylines), including [EndType.Joined], delta
     * moves the outline to each side, so the line gets twice as wide.
     *
     *
     * Outer polygons of the solution are always positively oriented and holes negatively, whatever the orientation of
     * the input. The solution is empty when it exceeds the coordinate range.
     *
     *
     * Caution: Offsetting self-intersecting polygons may produce unexpected
     * results.
     *
     * @param paths
     * @param delta      With closed paths (polygons), a positive `delta`
     * specifies how much outer polygon contours will expand and
     * how much inner "hole" contours will contract (and the
     * converse with negative deltas).
     *
     *
     * With open paths (polylines), including EndType.Join,
     * `delta` is the distance to each side.
     * @param joinType
     * @param endType
     * @param miterLimit sets the maximum distance in multiples of delta that
     * vertices can be offset from their original positions before
     * squaring is applied. (Squaring truncates a miter by
     * 'cutting it off' at 1 × delta distance from the original
     * vertex.)
     *
     *
     * The default value for MiterLimit is 2 (ie twice delta).
     * This is also the smallest MiterLimit that's allowed. If
     * mitering was unrestricted (ie without any squaring), then
     * offsets at very acute angles would generate unacceptably
     * long 'spikes'.
     * @param arcTolerance the maximum distance of flattened arcs from true ones, for [JoinType.Round] and
     * [EndType.Round]. The default of 0 scales with delta (delta / 500).
     * @return
     */
    @JvmOverloads
    fun inflatePaths(
        paths: Paths64,
        delta: Double,
        joinType: JoinType,
        endType: EndType,
        miterLimit: Double = 2.0,
        arcTolerance: Double = 0.0
    ): Paths64 {
        val co = ClipperOffset(miterLimit, arcTolerance)
        co.addPaths(paths, joinType, endType)
        val solution = Paths64()
        co.execute(delta, solution)
        return solution
    }

    @JvmOverloads
    fun inflatePaths(
        paths: PathsD,
        delta: Double,
        joinType: JoinType,
        endType: EndType,
        miterLimit: Double = 2.0,
        precision: Int = 2,
        arcTolerance: Double = 0.0
    ): PathsD {
        InternalClipper.checkPrecision(precision)
        val scale: Double = 10.0.pow(precision.toDouble())
        val solution = inflatePaths(
            scalePaths64(paths, scale), delta * scale, joinType, endType, miterLimit, arcTolerance * scale
        )
        return scalePathsD(solution, 1 / scale)
    }

    // convexOnly has no effect any more, see RectClip.execute

    fun executeRectClip(rect: Rect64, paths: Paths64, convexOnly: Boolean = false): Paths64 {
        if (rect.isEmpty() || paths.size == 0) {
            return Paths64()
        }
        val rc = RectClip(rect)
        return rc.execute(paths, convexOnly)
    }

    fun executeRectClip(rect: Rect64, path: Path64, convexOnly: Boolean = false): Paths64 {
        if (rect.isEmpty() || path.size == 0) {
            return Paths64()
        }
        val tmp = Paths64()
        tmp.add(path)
        return executeRectClip(rect, tmp, convexOnly)
    }

    fun executeRectClip(rect: RectD, paths: PathsD, precision: Int = 2, convexOnly: Boolean = false): PathsD {
        InternalClipper.checkPrecision(precision)
        if (rect.isEmpty() || paths.size == 0) {
            return PathsD()
        }
        val scale: Double = 10.0.pow(precision.toDouble())
        val r = scaleRect(rect, scale)
        var tmpPath = scalePaths64(paths, scale)
        val rc = RectClip(r)
        tmpPath = rc.execute(tmpPath, convexOnly)
        return scalePathsD(tmpPath, 1 / scale)
    }

    fun executeRectClip(rect: RectD, path: PathD, precision: Int = 2, convexOnly: Boolean = false): PathsD {
        if (rect.isEmpty() || path.size == 0) {
            return PathsD()
        }
        val tmp = PathsD()
        tmp.add(path)
        return executeRectClip(rect, tmp, precision, convexOnly)
    }

    fun executeRectClipLines(rect: Rect64, paths: Paths64): Paths64 {
        if (rect.isEmpty() || paths.size == 0) {
            return Paths64()
        }
        val rc = RectClipLines(rect)
        return rc.execute(paths)
    }

    fun executeRectClipLines(rect: Rect64, path: Path64): Paths64 {
        if (rect.isEmpty() || path.size == 0) {
            return Paths64()
        }
        val tmp = Paths64()
        tmp.add(path)
        return executeRectClipLines(rect, tmp)
    }

    fun executeRectClipLines(rect: RectD, paths: PathsD, precision: Int = 2): PathsD {
        InternalClipper.checkPrecision(precision)
        if (rect.isEmpty() || paths.size == 0) {
            return PathsD()
        }
        val scale: Double = 10.0.pow(precision.toDouble())
        val r = scaleRect(rect, scale)
        var tmpPath = scalePaths64(paths, scale)
        val rc = RectClipLines(r)
        tmpPath = rc.execute(tmpPath)
        return scalePathsD(tmpPath, 1 / scale)
    }

    fun executeRectClipLines(rect: RectD, path: PathD, precision: Int = 2): PathsD {
        if (rect.isEmpty() || path.size == 0) {
            return PathsD()
        }
        val tmp = PathsD()
        tmp.add(path)
        return executeRectClipLines(rect, tmp, precision)
    }

    fun minkowskiSum(pattern: Path64?, path: Path64?, isClosed: Boolean): Paths64 {
        return Minkowski.sum(pattern!!, path!!, isClosed)
    }

    fun minkowskiSum(pattern: PathD, path: PathD, isClosed: Boolean): PathsD {
        return Minkowski.sum(pattern, path, isClosed)
    }

    fun minkowskiDiff(pattern: Path64, path: Path64, isClosed: Boolean): Paths64 {
        return Minkowski.diff(pattern, path, isClosed)
    }

    fun minkowskiDiff(pattern: PathD, path: PathD, isClosed: Boolean): PathsD {
        return Minkowski.diff(pattern, path, isClosed)
    }

    /**
     * Returns the area of the supplied polygon. It's assumed that the path is
     * closed and does not self-intersect. Depending on the path's winding
     * orientation, this value may be positive or negative. If the winding is
     * clockwise, then the area will be positive and conversely, if winding is
     * counter-clockwise, then the area will be negative.
     *
     * @param path
     * @return
     */
    fun area(path: Path64): Double {
        // https://en.wikipedia.org/wiki/Shoelace_formula
        var a = 0.0
        val cnt = path.size
        if (cnt < 3) {
            return 0.0
        }
        var prevPt = path[cnt - 1]
        for (pt in path) {
            a += (prevPt.y + pt.y).toDouble() * (prevPt.x - pt.x)
            prevPt = pt
        }
        return a * 0.5
    }

    /**
     * Returns the area of the supplied polygon. It's assumed that the path is
     * closed and does not self-intersect. Depending on the path's winding
     * orientation, this value may be positive or negative. If the winding is
     * clockwise, then the area will be positive and conversely, if winding is
     * counter-clockwise, then the area will be negative.
     *
     * @param paths
     * @return
     */
    fun area(paths: Paths64): Double {
        var a = 0.0
        for (path in paths) {
            a += area(path)
        }
        return a
    }

    fun area(path: PathD): Double {
        var a = 0.0
        val cnt = path.size
        if (cnt < 3) {
            return 0.0
        }
        var prevPt = path[cnt - 1]
        for (pt in path) {
            a += (prevPt.y + pt.y) * (prevPt.x - pt.x)
            prevPt = pt
        }
        return a * 0.5
    }

    fun area(paths: PathsD): Double {
        var a = 0.0
        for (path in paths) {
            a += area(path)
        }
        return a
    }

    /**
     * This function assesses the winding orientation of closed paths.
     *
     *
     * Positive winding paths will be oriented in an anti-clockwise direction in
     * Cartesian coordinates (where coordinate values increase when heading
     * rightward and upward). Nevertheless, it's common for graphics libraries to use
     * inverted Y-axes (where Y values decrease heading upward). In these libraries,
     * paths with Positive winding will be oriented clockwise.
     *
     *
     * Note: Self-intersecting polygons have indeterminate orientation since some
     * path segments will commonly wind in opposite directions to other segments.
     */
    fun isPositive(poly: Path64): Boolean {
        return area(poly) >= 0
    }

    /**
     * This function assesses the winding orientation of closed paths.
     *
     *
     * Positive winding paths will be oriented in an anti-clockwise direction in
     * Cartesian coordinates (where coordinate values increase when heading
     * rightward and upward). Nevertheless, it's common for graphics libraries to use
     * inverted Y-axes (where Y values decrease heading upward). In these libraries,
     * paths with Positive winding will be oriented clockwise.
     *
     *
     * Note: Self-intersecting polygons have indeterminate orientation since some
     * path segments will commonly wind in opposite directions to other segments.
     */
    fun isPositive(poly: PathD): Boolean {
        return area(poly) >= 0
    }

    fun path64ToString(path: Path64): String {
        return path.toString() + "\n"
    }

    fun paths64ToString(paths: Paths64): String {
        return paths.toString()
    }

    fun pathDToString(path: PathD): String {
        return path.toString() + "\n"
    }

    fun pathsDToString(paths: PathsD): String {
        return paths.toString()
    }

    fun offsetPath(path: Path64, dx: Long, dy: Long): Path64 {
        val result = Path64()
        for (pt in path) {
            result.add(Point64(pt.x + dx, pt.y + dy))
        }
        return result
    }

    fun scalePoint64(pt: Point64, scale: Double): Point64 {
        val result = Point64()
        result.x = InternalClipper.roundHalfAway(pt.x * scale)
        result.y = InternalClipper.roundHalfAway(pt.y * scale)
        return result
    }

    fun scalePointD(pt: Point64, scale: Double): PointD {
        val result = PointD()
        result.x = pt.x * scale
        result.y = pt.y * scale
        return result
    }

    /** Scales and rounds the rectangle, and limits it to the coordinate range. */
    fun scaleRect(rec: RectD, scale: Double): Rect64 {
        fun scaled(value: Double) =
            InternalClipper.roundHalfAway(value * scale).coerceIn(InternalClipper.MIN_COORD, InternalClipper.MAX_COORD)
        return Rect64(scaled(rec.left), scaled(rec.top), scaled(rec.right), scaled(rec.bottom))
    }

    private fun scalePath(path: Path64, scale: Double): Path64 {
        if (InternalClipper.isAlmostZero(scale - 1)) {
            return path
        }
        val result = Path64()
        for (pt in path) {
            result.add(Point64(pt.x * scale, pt.y * scale))
        }
        return result
    }

    fun scalePaths(paths: Paths64, scale: Double): Paths64 {
        if (InternalClipper.isAlmostZero(scale - 1)) {
            return paths
        }
        val result = Paths64()
        for (path in paths) {
            result.add(scalePath(path, scale))
        }
        return result
    }

    private fun scalePath(path: PathD, scale: Double): PathD {
        if (InternalClipper.isAlmostZero(scale - 1)) {
            return path
        }
        val result = PathD()
        for (pt in path) {
            result.add(PointD(pt, scale))
        }
        return result
    }

    private fun scalePaths(paths: PathsD, scale: Double): PathsD {
        if (InternalClipper.isAlmostZero(scale - 1)) {
            return paths
        }
        val result = PathsD()
        for (path in paths) {
            result.add(scalePath(path, scale))
        }
        return result
    }

    // Unlike ScalePath, both ScalePath64 & ScalePathD also involve type conversion
    /** Throws an [IllegalArgumentException] if a scaled coordinate exceeds the permitted range (±2^61) or is NaN. */
    fun scalePath64(path: PathD, scale: Double): Path64 = InternalClipper.scaleToInt64(path, scale)

    fun scalePaths64(paths: PathsD, scale: Double): Paths64 {
        val res = Paths64() // paths.size
        for (path in paths) {
            res.add(scalePath64(path, scale))
        }
        return res
    }

    fun scalePathD(path: Path64, scale: Double): PathD {
        val res = PathD() // path.size
        for (pt in path) {
            res.add(PointD(pt, scale))
        }
        return res
    }

    fun scalePathsD(paths: Paths64, scale: Double): PathsD {
        val res = PathsD() // paths.size
        for (path in paths) {
            res.add(scalePathD(path, scale))
        }
        return res
    }

    fun translatePath(path: Path64, dx: Long, dy: Long): Path64 {
        val result = Path64() // path.size
        for (pt in path) {
            result.add(Point64(pt.x + dx, pt.y + dy))
        }
        return result
    }

    fun translatePaths(paths: Paths64, dx: Long, dy: Long): Paths64 {
        val result = Paths64() // paths.size
        for (path in paths) {
            result.add(offsetPath(path, dx, dy))
        }
        return result
    }

    fun translatePath(path: PathD, dx: Double, dy: Double): PathD {
        val result = PathD() // path.size
        for (pt in path) {
            result.add(PointD(pt.x + dx, pt.y + dy))
        }
        return result
    }

    fun translatePaths(paths: PathsD, dx: Double, dy: Double): PathsD {
        val result = PathsD() // paths.size
        for (path in paths) {
            result.add(translatePath(path, dx, dy))
        }
        return result
    }

    /**
     * returns a reversed copy of the Path
     */
    fun reversePath(path: Path64): Path64 {
        val pathCopy = Path64.copy(path)
        pathCopy.reverse()
        return pathCopy
    }

    fun reversePath(path: PathD): PathD {
        val pathCopy = PathD.copy(path)
        pathCopy.reverse()
        return pathCopy
    }

    fun reversePaths(paths: Paths64): Paths64 {
        val result = Paths64() // paths.size
        for (t in paths) {
            result.add(reversePath(t))
        }
        return result
    }

    fun reversePaths(paths: PathsD): PathsD {
        val result = PathsD() // paths.size
        for (path in paths) {
            result.add(reversePath(path))
        }
        return result
    }

    fun getBounds(path: Path64): Rect64 {
        val result = InvalidRect64.clone()
        for (pt in path) {
            if (pt.x < result.left) {
                result.left = pt.x
            }
            if (pt.x > result.right) {
                result.right = pt.x
            }
            if (pt.y < result.top) {
                result.top = pt.y
            }
            if (pt.y > result.bottom) {
                result.bottom = pt.y
            }
        }
        return if (result.left == Long.MAX_VALUE) Rect64() else result
    }

    fun getBounds(paths: Paths64): Rect64 {
        val result = InvalidRect64.clone()
        for (path in paths) {
            for (pt in path) {
                if (pt.x < result.left) {
                    result.left = pt.x
                }
                if (pt.x > result.right) {
                    result.right = pt.x
                }
                if (pt.y < result.top) {
                    result.top = pt.y
                }
                if (pt.y > result.bottom) {
                    result.bottom = pt.y
                }
            }
        }
        return if (result.left == Long.MAX_VALUE) Rect64() else result
    }

    fun getBounds(path: PathD): RectD {
        val result = InvalidRectD.clone()
        for (pt in path) {
            if (pt.x < result.left) {
                result.left = pt.x
            }
            if (pt.x > result.right) {
                result.right = pt.x
            }
            if (pt.y < result.top) {
                result.top = pt.y
            }
            if (pt.y > result.bottom) {
                result.bottom = pt.y
            }
        }
        return if (result.left == Double.MAX_VALUE) RectD() else result
    }

    fun getBounds(paths: PathsD): RectD {
        val result = InvalidRectD.clone()
        for (path in paths) {
            for (pt in path) {
                if (pt.x < result.left) {
                    result.left = pt.x
                }
                if (pt.x > result.right) {
                    result.right = pt.x
                }
                if (pt.y < result.top) {
                    result.top = pt.y
                }
                if (pt.y > result.bottom) {
                    result.bottom = pt.y
                }
            }
        }
        return if (result.left == Double.MAX_VALUE) RectD() else result
    }

    fun makePath(arr: IntArray): Path64 {
        val len = arr.size / 2
        val p = Path64() // len
        for (i in 0 until len) {
            p.add(Point64(arr[i * 2].toLong(), arr[i * 2 + 1].toLong()))
        }
        return p
    }

    fun makePath(arr: LongArray): Path64 {
        val len = arr.size / 2
        val p = Path64() // len
        for (i in 0 until len) {
            p.add(Point64(arr[i * 2], arr[i * 2 + 1]))
        }
        return p
    }

    fun makePath(arr: DoubleArray): PathD {
        val len = arr.size / 2
        val p = PathD() // len
        for (i in 0 until len) {
            p.add(PointD(arr[i * 2], arr[i * 2 + 1]))
        }
        return p
    }

    fun sqr(value: Double): Double {
        return value * value
    }

    fun sqr(value: Long): Long {
        return value * value
    }

    fun sqr(value: Int): Int {
        return value * value
    }

    /** Overflows for distances above about 3e9. [distance] doesn't. */
    fun distanceSqr(pt1: Point64, pt2: Point64): Long {
        return sqr(pt1.x - pt2.x) + sqr(pt1.y - pt2.y)
    }

    fun distanceSqr(pt1: PointD, pt2: PointD): Double {
        return sqr(pt1.x - pt2.x) + sqr(pt1.y - pt2.y)
    }

    fun distance(pt1: Point64, pt2: Point64): Double {
        return sqrt(sqr((pt1.x - pt2.x).toDouble()) + sqr((pt1.y - pt2.y).toDouble()))
    }

    fun distance(pt1: PointD, pt2: PointD): Double {
        return sqrt(distanceSqr(pt1, pt2))
    }

    fun pointsNearEqual(pt1: PointD, pt2: PointD, distanceSqrd: Double): Boolean {
        return sqr(pt1.x - pt2.x) + sqr(pt1.y - pt2.y) < distanceSqrd
    }

    fun stripNearDuplicates(path: PathD, minEdgeLenSqrd: Double, isClosedPath: Boolean): PathD {
        val cnt = path.size
        val result = PathD() // cnt
        if (cnt == 0) {
            return result
        }
        var lastPt = path[0]
        result.add(lastPt)
        for (i in 1 until cnt) {
            if (!pointsNearEqual(lastPt, path[i], minEdgeLenSqrd)) {
                lastPt = path[i]
                result.add(lastPt)
            }
        }
        while (isClosedPath &&
            result.size > 1 &&
            pointsNearEqual(result[result.lastIndex], result[0], minEdgeLenSqrd)
        ) {
            result.removeAt(result.lastIndex)
        }
        return result
    }

    fun stripDuplicates(path: Path64, isClosedPath: Boolean): Path64 {
        val cnt = path.size
        val result = Path64() // cnt
        if (cnt == 0) {
            return result
        }
        var lastPt = path[0]
        result.add(lastPt)
        for (i in 1 until cnt) {
            if (path[i] != lastPt) {
                lastPt = path[i]
                result.add(lastPt)
            }
        }
        while (isClosedPath && result.size > 1 && result[result.lastIndex] == result[0]) {
            result.removeAt(result.lastIndex)
        }
        return result
    }

    fun polyTreeToPaths64(polyTree: PolyTree64): Paths64 {
        val result = Paths64()
        polyTree.forEachNode { node ->
            val polygon = (node as PolyPath64).polygon
            if (!polygon.isNullOrEmpty()) result.add(polygon)
        }
        return result
    }

    fun addPolyNodeToPathsD(polyPath: PolyPathD, paths: PathsD) {
        polyPath.forEachNode { node ->
            val polygon = (node as PolyPathD).polygon
            if (!polygon.isNullOrEmpty()) paths.add(polygon)
        }
    }

    fun polyTreeToPathsD(polyTree: PolyTreeD): PathsD {
        val result = PathsD()
        addPolyNodeToPathsD(polyTree, result)
        return result
    }

    fun perpendicDistFromLineSqrd(pt: PointD, line1: PointD, line2: PointD): Double {
        val a = pt.x - line1.x
        val b = pt.y - line1.y
        val c = line2.x - line1.x
        val d = line2.y - line1.y
        return if (c == 0.0 && d == 0.0) {
            0.0
        } else {
            sqr(a * d - c * b) / (c * c + d * d)
        }
    }

    // the differences are taken as Long, since a Double can't hold every large coordinate
    fun perpendicDistFromLineSqrd(pt: Point64, line1: Point64, line2: Point64): Double {
        val a = (pt.x - line1.x).toDouble()
        val b = (pt.y - line1.y).toDouble()
        val c = (line2.x - line1.x).toDouble()
        val d = (line2.y - line1.y).toDouble()
        return if (c == 0.0 && d == 0.0) {
            0.0
        } else {
            sqr(a * d - c * b) / (c * c + d * d)
        }
    }

    fun rdp(path: Path64, begin: Int, end: Int, epsSqrd: Double, flags: MutableList<Boolean>) {
        rdp(begin, end, epsSqrd, flags, { i, k -> path[i] == path[k] }) { i, a, b ->
            perpendicDistFromLineSqrd(path[i], path[a], path[b])
        }
    }

    /** Sets [flags] for the vertices to keep between [begin] and [end]. */
    private inline fun rdp(
        begin: Int,
        end: Int,
        epsSqrd: Double,
        flags: MutableList<Boolean>,
        isEqual: (Int, Int) -> Boolean,
        distanceSqrd: (Int, Int, Int) -> Double
    ) {
        // A split can peel off a single point, so the ranges wait in a list instead of recursing.
        val waiting = mutableListOf(begin to end)
        while (waiting.isNotEmpty()) {
            val (first, rangeEnd) = waiting.removeAt(waiting.lastIndex)
            var last = rangeEnd
            while (last > first && isEqual(first, last)) flags[last--] = false
            var idx = -1
            var maxD = 0.0
            for (i in first + 1 until last) {
                // squared, which avoids an expensive sqrt
                val d = distanceSqrd(i, first, last)
                if (d <= maxD) continue
                maxD = d
                idx = i
            }
            // a range with no point off its line ends here whatever the tolerance, which may be NaN or negative
            if (idx < 0 || maxD <= epsSqrd) continue
            flags[idx] = true
            if (idx < last - 1) waiting.add(idx to last)
            if (idx > first + 1) waiting.add(first to idx)
        }
    }

    /**
     * The Ramer-Douglas-Peucker algorithm is very useful in removing path segments
     * that don't contribute meaningfully to the path's shape. The algorithm's
     * aggressiveness is determined by the epsilon parameter, with larger values
     * removing more vertices. (Somewhat simplistically, the algorithm removes
     * vertices that are less than epsilon distance from imaginary lines passing
     * through their adjacent vertices.)
     *
     *
     * This function can be particularly useful when offsetting paths (ie
     * inflating/shrinking) where the offsetting process often creates tiny
     * segments. These segments don't enhance curve quality, but they will slow path
     * processing (whether during file storage, or when rendering, or in subsequent
     * offsetting procedures).
     *
     * @param path
     * @param epsilon
     * @return
     */
    fun ramerDouglasPeuckerPath(path: Path64, epsilon: Double): Path64 {
        val len = path.size
        if (len < 5) {
            return path
        }
        val flags: MutableList<Boolean> = MutableList<Boolean>(len) { false }
        flags[0] = true
        flags[len - 1] = true
        rdp(path, 0, len - 1, sqr(epsilon), flags)
        val result = Path64() // len
        for (i in 0 until len) {
            if (flags[i]) {
                result.add(path[i])
            }
        }
        return result
    }

    /**
     * The Ramer-Douglas-Peucker algorithm is very useful in removing path segments
     * that don't contribute meaningfully to the path's shape. The algorithm's
     * aggressiveness is determined by the epsilon parameter, with larger values
     * removing more vertices. (Somewhat simplistically, the algorithm removes
     * vertices that are less than epsilon distance from imaginary lines passing
     * through their adjacent vertices.)
     *
     *
     * This function can be particularly useful when offsetting paths (ie
     * inflating/shrinking) where the offsetting process often creates tiny
     * segments. These segments don't enhance curve quality, but they will slow path
     * processing (whether during file storage, or when rendering, or in subsequent
     * offsetting procedures).
     *
     * @param paths
     * @param epsilon
     * @return
     */
    fun ramerDouglasPeucker(paths: Paths64, epsilon: Double): Paths64 {
        val result = Paths64() // paths.size
        for (path in paths) {
            result.add(ramerDouglasPeuckerPath(path, epsilon))
        }
        return result
    }

    fun rdp(path: PathD, begin: Int, end: Int, epsSqrd: Double, flags: MutableList<Boolean>) {
        rdp(begin, end, epsSqrd, flags, { i, k -> path[i] == path[k] }) { i, a, b ->
            perpendicDistFromLineSqrd(path[i], path[a], path[b])
        }
    }

    fun ramerDouglasPeucker(path: PathD, epsilon: Double): PathD {
        val len = path.size
        if (len < 5) {
            return path
        }
        val flags: MutableList<Boolean> = MutableList<Boolean>(len) { false }
        flags[0] = true
        flags[len - 1] = true
        rdp(path, 0, len - 1, sqr(epsilon), flags)
        val result = PathD() // len
        for (i in 0 until len) {
            if (flags[i]) {
                result.add(path[i])
            }
        }
        return result
    }

    fun ramerDouglasPeucker(paths: PathsD, epsilon: Double): PathsD {
        val result = PathsD() // paths.size
        for (path in paths) {
            result.add(ramerDouglasPeucker(path, epsilon))
        }
        return result
    }

    private fun getNext(current: Int, high: Int, flags: BooleanArray): Int {
        var current = current
        ++current
        while (current <= high && flags[current]) {
            ++current
        }
        if (current <= high) {
            return current
        }
        current = 0
        while (flags[current]) {
            ++current
        }
        return current
    }

    private fun getPrior(current: Int, high: Int, flags: BooleanArray): Int {
        var current = current
        if (current == 0) {
            current = high
        } else {
            --current
        }
        while (current > 0 && flags[current]) {
            --current
        }
        if (!flags[current]) {
            return current
        }
        current = high
        while (flags[current]) {
            --current
        }
        return current
    }

    /**
     * Removes vertices that are less than [epsilon] away from the line through their neighbours, the closest first. It is
     * better than [ramerDouglasPeucker] for most purposes, and doesn't depend on where a closed path starts.
     *
     * @param isClosedPath false by default, so the ends are kept. Set it for polygons.
     */
    fun simplifyPath(path: Path64, epsilon: Double, isClosedPath: Boolean = false): Path64 {
        if (path.size < 4) return path
        val isRemoved = findInsignificant(path.size, sqr(epsilon), isClosedPath) { i, a, b ->
            perpendicDistFromLineSqrd(path[i], path[a], path[b])
        }
        val result = Path64()
        for (i in path.indices) if (!isRemoved[i]) result.add(path[i])
        return result
    }

    private inline fun findInsignificant(
        size: Int,
        epsSqr: Double,
        isClosed: Boolean,
        distanceSqrd: (Int, Int, Int) -> Double
    ): BooleanArray {
        val high = size - 1
        val flags = BooleanArray(size)
        val distSqr = DoubleArray(size) { i ->
            if (!isClosed && (i == 0 || i == high)) {
                Double.MAX_VALUE
            } else {
                distanceSqrd(i, if (i == 0) high else i - 1, if (i == high) 0 else i + 1)
            }
        }
        var curr = 0
        while (true) {
            if (distSqr[curr] > epsSqr) {
                val start = curr
                do {
                    curr = getNext(curr, high, flags)
                } while (curr != start && distSqr[curr] > epsSqr)
                if (curr == start) break
            }
            var prior = getPrior(curr, high, flags)
            var next = getNext(curr, high, flags)
            if (next == prior) break

            // remove the one with the smaller of adjacent distances
            val prior2: Int
            if (distSqr[next] < distSqr[curr]) {
                prior2 = prior
                prior = curr
                curr = next
                next = getNext(next, high, flags)
            } else {
                prior2 = getPrior(prior, high, flags)
            }
            flags[curr] = true
            curr = next
            next = getNext(next, high, flags)

            if (isClosed || (curr != high && curr != 0)) distSqr[curr] = distanceSqrd(curr, prior, next)
            if (isClosed || (prior != 0 && prior != high)) distSqr[prior] = distanceSqrd(prior, prior2, curr)
        }
        return flags
    }

    fun simplifyPaths(paths: Paths64, epsilon: Double, isClosedPath: Boolean = false): Paths64 {
        val result = Paths64() // paths.size
        for (path in paths) {
            result.add(simplifyPath(path, epsilon, isClosedPath))
        }
        return result
    }

    /**
     * Removes vertices that are less than [epsilon] away from the line through their neighbours, the closest first. It is
     * better than [ramerDouglasPeucker] for most purposes, and doesn't depend on where a closed path starts.
     *
     * @param isOpenPath false by default, unlike for [Path64], so the path is taken as a polygon.
     */
    fun simplifyPath(path: PathD, epsilon: Double, isOpenPath: Boolean = false): PathD {
        if (path.size < 4) return path
        val isRemoved = findInsignificant(path.size, sqr(epsilon), !isOpenPath) { i, a, b ->
            perpendicDistFromLineSqrd(path[i], path[a], path[b])
        }
        val result = PathD()
        for (i in path.indices) if (!isRemoved[i]) result.add(path[i])
        return result
    }

    fun simplifyPaths(paths: PathsD, epsilon: Double, isOpenPath: Boolean = false): PathsD {
        val result = PathsD() // paths.size
        for (path in paths) {
            result.add(simplifyPath(path, epsilon, isOpenPath))
        }
        return result
    }

    /**
     * This function removes the vertices between adjacent collinear segments. It
     * will also remove duplicate vertices (adjacent vertices with identical
     * coordinates).
     *
     *
     * Note: Duplicate vertices will be removed automatically from clipping
     * solutions, but not collinear edges unless the Clipper object's
     * PreserveCollinear property had been disabled.
     */
    fun trimCollinear(path: Path64, isOpen: Boolean = false): Path64 {
        var len = path.size
        var i = 0
        if (!isOpen) {
            while (i < len - 1 && InternalClipper.isCollinear(path[len - 1], path[i], path[i + 1])) {
                i++
            }
            while (i < len - 1 && InternalClipper.isCollinear(path[len - 2], path[len - 1], path[i])) {
                len--
            }
        }
        if (len - i < 3) {
            return if (!isOpen || len < 2 || path[0] == path[1]) {
                Path64()
            } else {
                path
            }
        }
        val result = Path64() // len - i
        var last = path[i]
        result.add(last)
        i++
        while (i < len - 1) {
            if (InternalClipper.isCollinear(last, path[i], path[i + 1])) {
                i++
                continue
            }
            last = path[i]
            result.add(last)
            i++
        }
        if (isOpen) {
            result.add(path[len - 1])
        } else if (!InternalClipper.isCollinear(last, path[len - 1], result[0])) {
            result.add(path[len - 1])
        } else {
            while (result.size > 2 &&
                InternalClipper.isCollinear(result[result.size - 1], result[result.size - 2], result[0])
            ) {
                result.removeAt(result.size - 1)
            }
            if (result.size < 3) {
                result.clear()
            }
        }
        return result
    }

    /**
     * This function removes the vertices between adjacent collinear segments. It
     * will also remove duplicate vertices (adjacent vertices with identical
     * coordinates).
     *
     *
     * With floating point paths, the precision parameter indicates the decimal
     * precision that's required when determining collinearity.
     *
     *
     * Note: Duplicate vertices will be removed automatically from clipping
     * solutions, but not collinear edges unless the Clipper object's
     * PreserveCollinear property had been disabled.
     */
    fun trimCollinear(path: PathD, precision: Int, isOpen: Boolean = false): PathD {
        InternalClipper.checkPrecision(precision)
        val scale: Double = 10.0.pow(precision.toDouble())
        var p = scalePath64(path, scale)
        p = trimCollinear(p, isOpen)
        return scalePathD(p, 1 / scale)
    }

    fun pointInPolygon(pt: Point64, polygon: Path64): PointInPolygonResult {
        return InternalClipper.pointInPolygon(pt, polygon)
    }

    fun pointInPolygon(pt: PointD?, polygon: PathD, precision: Int = 2): PointInPolygonResult {
        InternalClipper.checkPrecision(precision)
        val scale: Double = 10.0.pow(precision.toDouble())
        val p = Point64(pt!!, scale)
        val path = scalePath64(polygon, scale)
        return InternalClipper.pointInPolygon(p, path)
    }

    /**
     * Returns an ellipse, or a circle if [radiusY] isn't positive. By default, it has enough [steps] to be accurate to half
     * a unit. Returns an empty path if that is more than an Int holds, if a radius isn't finite or [radiusX] isn't
     * positive, or if the ellipse exceeds the coordinate range.
     */
    fun ellipse(center: Point64, radiusX: Double, radiusY: Double = 0.0, steps: Int = 0): Path64 {
        val result = Path64()
        val isComplete = ellipsePoints(center.x.toDouble(), center.y.toDouble(), radiusX, radiusY, steps) { x, y ->
            val pt = Point64(x, y)
            result.add(pt)
            pt.x in InternalClipper.MIN_COORD..InternalClipper.MAX_COORD &&
                pt.y in InternalClipper.MIN_COORD..InternalClipper.MAX_COORD
        }
        return if (isComplete) result else Path64()
    }

    /** As for [Path64], without a coordinate range. */
    fun ellipse(center: PointD, radiusX: Double, radiusY: Double = 0.0, steps: Int = 0): PathD {
        val result = PathD()
        ellipsePoints(center.x, center.y, radiusX, radiusY, steps) { x, y -> result.add(PointD(x, y)) }
        return result
    }

    /** Calls [add] for every point until it returns false. Returns whether the ellipse is complete. */
    private inline fun ellipsePoints(
        centerX: Double,
        centerY: Double,
        radiusX: Double,
        radiusY: Double,
        steps: Int,
        add: (Double, Double) -> Boolean
    ): Boolean {
        val ry = if (radiusY <= 0) radiusX else radiusY
        if (!(radiusX > 0 && radiusX.isFinite() && ry.isFinite())) return true
        var count = steps
        if (count <= 2) {
            val needed = PI * sqrt((radiusX + ry) / 2)
            if (!(needed < Int.MAX_VALUE + 1.0)) return true
            // one step keeps a tiny radius's single point without dividing by zero
            count = max(1, needed.toInt())
        }
        val si = sin(2 * PI / count)
        val co = cos(2 * PI / count)
        var dx = co
        var dy = si
        if (!add(centerX + radiusX, centerY)) return false
        for (i in 1 until count) {
            if (!add(centerX + radiusX * dx, centerY + ry * dy)) return false
            val x = dx * co - dy * si
            dy = dy * co + dx * si
            dx = x
        }
        return true
    }

    private fun showPolyPathStructure(pp: PolyPath64, level: Int) {
        val spaces: String = " ".repeat(level * 2)
        val caption: String = if (pp.isHole) "Hole " else "Outer "

        if (pp.count == 0) {
            println(spaces + caption)
        } else {
            println(spaces + caption + "({${pp.count}})")
            for (child in pp) {
                showPolyPathStructure(child as PolyPath64, level + 1)
            }
        }
    }

    private fun showPolyTreeStructure(polytree: PolyTree64) {
        println("Polytree Root")
        for (child in polytree) {
            showPolyPathStructure(child as PolyPath64, 1)
        }
    }

    private fun showPolyPathStructure(pp: PolyPathD, level: Int) {
        val spaces: String = " ".repeat(level * 2)
        val caption: String = if (pp.isHole) "Hole " else "Outer "

        if (pp.count == 0) {
            println(spaces + caption)
        } else {
            println(spaces + caption + "({${pp.count}})")
            for (child in pp) {
                showPolyPathStructure(child as PolyPathD, level + 1)
            }
        }
    }

    public fun showPolyTreeStructure(polytree: PolyTreeD) {
        println("Polytree Root")
        for (child in polytree) {
            showPolyPathStructure(child as PolyPathD, 1)
        }
    }
}
