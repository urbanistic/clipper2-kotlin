package clipper2

import Clipper
import clipper2.clipper32.core.Path32
import clipper2.clipper32.core.Paths32
import clipper2.clipper32.core.Point32
import clipper2.clipper32.core.Rect32
import clipper2.clipper32.engine.Clipper32
import clipper2.clipper32.engine.PolyTree32
import clipper2.clipper32.offset.ClipperOffset32
import clipper2.core.ClipType
import clipper2.core.FillRule
import clipper2.core.Path64
import clipper2.core.PathD
import clipper2.core.PathType
import clipper2.core.Paths64
import clipper2.core.PathsD
import clipper2.core.Point64
import clipper2.core.PointD
import clipper2.core.Rect64
import clipper2.core.RectD
import clipper2.engine.Clipper64
import clipper2.engine.ClipperD
import clipper2.engine.PointInPolygonResult
import clipper2.engine.PolyTree64
import clipper2.engine.PolyTreeD
import clipper2.engine.ReuseableDataContainer64
import clipper2.offset.ClipperOffset
import clipper2.offset.EndType
import clipper2.offset.JoinType
import clipper2.rectClip.RectClip
import clipper2.rectClip.RectClipLines
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Calls the public API the way client code does, with positional, named and default arguments.
 *
 * This is the source compatibility contract of the library: these tests must keep compiling
 * unchanged. The expected values are simple shapes, so they hold for every Clipper2 version.
 */
class ApiUsageTest {
    private val a64 = Paths64.of(Clipper.makePath(intArrayOf(0, 0, 100, 0, 100, 100, 0, 100)))
    private val b64 = Paths64.of(Clipper.makePath(longArrayOf(50, 50, 150, 50, 150, 150, 50, 150)))
    private val aD = PathsD.of(Clipper.makePath(doubleArrayOf(0.0, 0.0, 10.5, 0.0, 10.5, 10.0, 0.0, 10.0)))
    private val bD = PathsD.of(Clipper.makePath(doubleArrayOf(5.5, 5.0, 15.0, 5.0, 15.0, 15.0, 5.5, 15.0)))

    private fun square32(from: Int, to: Int): Path32 =
        Path32.of(Point32(from, from), Point32(to, from), Point32(to, to), Point32(from, to))

    private fun assertArea(expected: Double, actual: Double, tolerance: Double = 1e-6) {
        assertTrue(abs(expected - abs(actual)) <= tolerance, "expected area $expected but was $actual")
    }

    @Test
    fun booleanFunctions64() {
        val rule = FillRule.NonZero
        assertArea(2500.0, Clipper.area(Clipper.intersect(a64, b64, rule)))
        assertArea(17500.0, Clipper.area(Clipper.union(a64, b64, rule)))
        assertArea(17500.0, Clipper.area(Clipper.union(subject = a64, clip = b64, fillRule = rule)))
        assertArea(10000.0, Clipper.area(Clipper.union(a64, rule)))
        assertArea(7500.0, Clipper.area(Clipper.difference(a64, b64, rule)))
        assertArea(15000.0, Clipper.area(Clipper.xor(a64, b64, rule)))
        assertArea(2500.0, Clipper.area(Clipper.booleanOp(ClipType.Intersection, a64, b64, rule)))

        val tree = PolyTree64()
        Clipper.booleanOp(ClipType.Union, a64, b64, tree, rule)
        assertArea(17500.0, tree.area())
        assertArea(17500.0, Clipper.area(Clipper.polyTreeToPaths64(tree)))
    }

    @Test
    fun booleanFunctionsD() {
        val rule = FillRule.EvenOdd
        assertArea(25.0, Clipper.area(Clipper.intersect(aD, bD, rule)))
        assertArea(25.0, Clipper.area(Clipper.intersect(aD, bD, rule, precision = 4)))
        assertArea(175.0, Clipper.area(Clipper.union(aD, bD, rule)))
        assertArea(105.0, Clipper.area(Clipper.union(aD, rule)))
        assertArea(80.0, Clipper.area(Clipper.difference(aD, bD, rule)))
        assertArea(150.0, Clipper.area(Clipper.xor(aD, bD, rule)))
        assertArea(25.0, Clipper.area(Clipper.booleanOp(ClipType.Intersection, aD, bD, rule, 3)))
    }

    @Test
    fun polyTreeDKeepsTheInputScale() {
        for (precision in listOf(0, 2, 4)) {
            val tree = PolyTreeD()
            Clipper.booleanOp(ClipType.Intersection, scaledBy2(aD), scaledBy2(bD), tree, FillRule.NonZero, precision)
            assertArea(100.0, tree.area(), 1e-6)
            assertArea(100.0, Clipper.area(Clipper.polyTreeToPathsD(tree)), 1e-6)
        }
        val tree = PolyTreeD()
        Clipper.booleanOp(ClipType.Intersection, aD, bD, tree, FillRule.NonZero)
        assertArea(25.0, tree.area())
    }

    // doubled, the coordinates are whole numbers and so exact at every precision
    private fun scaledBy2(paths: PathsD): PathsD {
        val result = PathsD()
        for (path in paths) {
            val scaled = PathD()
            for (pt in path) scaled.add(PointD(pt.x * 2, pt.y * 2))
            result.add(scaled)
        }
        return result
    }

    @Test
    fun clipper64Class() {
        val clipper = Clipper64()
        clipper.preserveCollinear = false
        clipper.reverseSolution = false
        clipper.addSubject(a64[0])
        clipper.addClips(b64)
        val closed = Paths64()
        val open = Paths64()
        assertTrue(clipper.execute(ClipType.Difference, FillRule.NonZero, closed))
        assertTrue(clipper.execute(ClipType.Difference, FillRule.NonZero, closed, open))
        assertArea(7500.0, Clipper.area(closed))
        assertEquals(0, open.size)
        assertEquals(150, clipper.getBounds().right)

        clipper.clear()
        clipper.addPaths(a64, PathType.Subject)
        clipper.addPath(Path64.of(Point64(10, 10), Point64(10, 20), Point64(20, 20), Point64(20, 10)), PathType.Clip)
        clipper.addOpenSubject(Path64.of(Point64(-50, 5), Point64(50, 5)))
        val tree = PolyTree64()
        assertTrue(clipper.execute(ClipType.Difference, FillRule.NonZero, tree, open))
        assertEquals(1, tree.count)
        assertEquals(1, tree[0].count)
        assertEquals(4, tree[0].polygon!!.size)
        assertEquals(false, tree[0].isHole)
        assertEquals(true, tree[0][0].isHole)
        assertEquals(1, tree.children.size)
        for (child in tree) assertTrue(!child.isHole)
        assertEquals(1, open.size)
    }

    @Test
    fun clipperDClass() {
        val clipper = ClipperD(3)
        clipper.addSubjects(aD)
        clipper.addClip(bD[0])
        clipper.addOpenSubject(PathD.of(PointD(0.0, 1.0), PointD(20.0, 1.0)))
        val closed = PathsD()
        val open = PathsD()
        assertTrue(clipper.execute(ClipType.Union, FillRule.NonZero, closed, open))
        assertArea(175.0, Clipper.area(closed))
        assertEquals(1, open.size)
        assertTrue(ClipperD().execute(ClipType.Union, FillRule.NonZero, closed))
    }

    @Test
    fun reusableData() {
        val data = ReuseableDataContainer64()
        data.addPaths(a64, PathType.Subject, false)
        val clipper = Clipper64()
        clipper.addReuseableData(data)
        clipper.addClips(b64)
        val closed = Paths64()
        clipper.execute(ClipType.Intersection, FillRule.NonZero, closed)
        assertArea(2500.0, Clipper.area(closed))
    }

    @Test
    fun offsetting() {
        val inflated = Clipper.inflatePaths(a64, 10.0, JoinType.Miter, EndType.Polygon)
        assertArea(14400.0, Clipper.area(inflated))
        assertArea(6400.0, Clipper.area(Clipper.inflatePaths(a64, -10.0, JoinType.Miter, EndType.Polygon, 3.0)))
        assertArea(132.0 + 24.0, Clipper.area(Clipper.inflatePaths(aD, 1.0, JoinType.Miter, EndType.Polygon)), 8.0)
        Clipper.inflatePaths(aD, 1.0, JoinType.Square, EndType.Joined, 2.0)
        Clipper.inflatePaths(aD, 1.0, JoinType.Round, EndType.Round, 2.0, 3)

        val offset =
            ClipperOffset(miterLimit = 2.0, arcTolerance = 0.25, preserveCollinear = false, reverseSolution = false)
        offset.addPaths(a64, JoinType.Miter, EndType.Polygon)
        val solution = Paths64()
        offset.execute(10.0, solution)
        assertArea(14400.0, Clipper.area(solution))
        val tree = PolyTree64()
        offset.execute(10.0, tree)
        assertArea(14400.0, tree.area())
        offset.clear()
        offset.miterLimit = 4.0
        offset.arcTolerance = 0.1
        offset.mergeGroups = true
        offset.addPath(Path64.of(Point64(0, 0), Point64(100, 0)), JoinType.Square, EndType.Butt)
        offset.execute(10.0, solution)
        // the width of an offset open path is not checked: it doubled in Clipper2 1.3.0 (#707)
        assertEquals(1, solution.size)
        ClipperOffset()
    }

    @Test
    fun rectClipping() {
        val rect = Rect64(50, 50, 200, 200)
        assertArea(2500.0, Clipper.area(Clipper.executeRectClip(rect, a64)))
        assertArea(2500.0, Clipper.area(Clipper.executeRectClip(rect, a64[0], convexOnly = true)))
        assertArea(2500.0, Clipper.area(RectClip(rect).execute(a64, false)))
        val rectD = RectD(5.0, 5.0, 20.0, 20.0)
        assertArea(27.5, Clipper.area(Clipper.executeRectClip(rectD, aD)))
        assertArea(27.5, Clipper.area(Clipper.executeRectClip(rectD, aD[0], precision = 3, convexOnly = true)))

        val line = Path64.of(Point64(0, 60), Point64(300, 60))
        assertEquals(1, Clipper.executeRectClipLines(rect, line).size)
        assertEquals(1, Clipper.executeRectClipLines(rect, Paths64.of(line)).size)
        assertEquals(1, RectClipLines(rect).execute(Paths64.of(line)).size)
        val lineD = PathD.of(PointD(0.0, 6.0), PointD(30.0, 6.0))
        assertEquals(1, Clipper.executeRectClipLines(rectD, lineD).size)
        assertEquals(1, Clipper.executeRectClipLines(rectD, PathsD.of(lineD), 2).size)
    }

    @Test
    fun minkowski() {
        val pattern = Clipper.makePath(intArrayOf(-5, -5, 5, -5, 5, 5, -5, 5))
        assertTrue(Clipper.minkowskiSum(pattern, a64[0], true).size > 0)
        assertTrue(Clipper.minkowskiDiff(pattern, a64[0], true).size > 0)
        val patternD = Clipper.makePath(doubleArrayOf(-1.0, -1.0, 1.0, -1.0, 1.0, 1.0, -1.0, 1.0))
        assertTrue(Clipper.minkowskiSum(patternD, aD[0], true).size > 0)
        assertTrue(Clipper.minkowskiDiff(patternD, aD[0], isClosed = true).size > 0)
    }

    @Test
    fun pathHelpers() {
        val path = a64[0]
        assertTrue(Clipper.isPositive(path) != Clipper.isPositive(Clipper.reversePath(path)))
        assertEquals(Point64(107, 3), Clipper.translatePath(path, 7, 3)[1])
        assertEquals(100, Clipper.getBounds(path).width)
        assertEquals(100, Clipper.getBounds(a64).height)
        assertEquals(10.5, Clipper.getBounds(aD).right)
        assertEquals(PointInPolygonResult.IsInside, Clipper.pointInPolygon(Point64(50, 50), path))
        assertEquals(PointInPolygonResult.IsOn, Clipper.pointInPolygon(Point64(0, 50), path))
        assertEquals(PointInPolygonResult.IsOutside, Clipper.pointInPolygon(Point64(-1, 50), path))
        assertEquals(PointInPolygonResult.IsInside, Clipper.pointInPolygon(PointD(1.0, 1.0), aD[0]))

        val withMidpoint = Clipper.makePath(intArrayOf(0, 0, 50, 0, 100, 0, 100, 100, 0, 100))
        assertEquals(4, Clipper.trimCollinear(withMidpoint).size)
        assertEquals(4, Clipper.simplifyPath(withMidpoint, 1.0).size)
        assertEquals(4, Clipper.simplifyPaths(Paths64.of(withMidpoint), 1.0)[0].size)
        assertEquals(4, Clipper.ramerDouglasPeucker(Paths64.of(withMidpoint), 1.0)[0].size)
        assertEquals(1, Clipper.stripDuplicates(Path64.of(Point64(1, 1), Point64(1, 1)), false).size)
        assertTrue(Clipper.ellipse(Point64(0, 0), 100.0, 50.0).size > 8)
        assertTrue(Clipper.ellipse(PointD(0.0, 0.0), 10.0).size > 2)

        assertEquals(Point64(150, 0), Clipper.scalePath64(Clipper.scalePathD(path, 1.0), 1.5)[1])
        assertEquals(5.0, Clipper.distance(Point64(0, 0), Point64(3, 4)))
    }

    @Test
    fun pathTypesAreMutableLists() {
        val path = Path64()
        path.add(Point64(1, 2))
        path.add(Point64(1.6, 2.4))
        assertEquals(Point64(2, 2), path[1])
        path[0].x = 9
        assertEquals(9, path.first().x)
        assertEquals(2, path.map { it.y }.distinct().single())
        assertEquals(2, Path64.copy(path).size)
        assertEquals(2, path.asArray().size)
        assertEquals(PointD(2.0, 2.0), PathD.ofPath64(path)[1])
        assertEquals(2, Path64.ofPathD(PathD.ofPath64(path)).size)
        assertEquals(1, Paths64.of(path).size)
    }

    @Test
    fun clipper32() {
        val subject = Paths32.of(square32(0, 100))
        val clip = Paths32.of(square32(50, 150))
        val clipper = Clipper32()
        clipper.addSubjects(subject)
        clipper.addClips(clip)
        val closed = Paths32()
        assertTrue(clipper.execute(ClipType.Union, FillRule.NonZero, closed))
        assertArea(17500.0, Clipper.area(closed))
        val tree = PolyTree32()
        assertTrue(clipper.execute(ClipType.Union, FillRule.NonZero, tree))
        assertArea(17500.0, tree.area())
        assertArea(17500.0, Clipper.area(Clipper.polyTreeToPaths32(tree)))

        val offset = ClipperOffset32()
        offset.addPaths(subject, JoinType.Miter, EndType.Polygon)
        val solution = Paths32()
        offset.execute(10.0, solution)
        assertArea(14400.0, Clipper.area(solution))

        assertArea(2500.0, Clipper.area(Clipper.executeRectClip(Rect32(50, 50, 200, 200), subject)))
        assertEquals(PointInPolygonResult.IsInside, Clipper.pointInPolygon(Point32(5, 5), subject[0]))
    }
}
