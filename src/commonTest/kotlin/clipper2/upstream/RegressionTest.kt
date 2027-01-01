package clipper2.upstream

import Clipper
import clipper2.core.ClipType
import clipper2.core.FillRule
import clipper2.core.InternalClipper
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
import clipper2.engine.ReuseableDataContainer64
import clipper2.offset.EndType
import clipper2.offset.JoinType
import kotlin.test.Test
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class RegressionTest {
    private fun square(min: Long, max: Long): Path64 {
        return Clipper.makePath(longArrayOf(min, min, max, min, max, max, min, max))
    }

    private fun shift(paths: Paths64) {
        for (path in paths) {
            for (pt in path) {
                pt.x += 1000
            }
        }
    }

    @Test
    fun editingSolutionLeavesInputAndClipperIntact() {
        val subject = Paths64.of(square(0, 100))
        val clip = Paths64.of(square(50, 150))
        val clipper = Clipper64()
        clipper.addSubjects(subject)
        clipper.addClips(clip)
        val first = Paths64()
        val second = Paths64()
        clipper.execute(ClipType.Union, FillRule.NonZero, first)
        val expected = first.toString()
        shift(first)

        assertEquals(Paths64.of(square(0, 100)), subject)
        assertEquals(Paths64.of(square(50, 150)), clip)
        clipper.execute(ClipType.Union, FillRule.NonZero, second)
        assertEquals(expected, second.toString())
    }

    @Test
    fun editingInputLeavesClipperIntact() {
        val subject = Paths64.of(square(0, 100))
        val clipper = Clipper64()
        clipper.addSubjects(subject)
        shift(subject)
        val solution = Paths64()
        clipper.execute(ClipType.Union, FillRule.NonZero, solution)
        assertEquals(Rect64(0, 0, 100, 100).asPath(), Clipper.getBounds(solution).asPath())
    }

    @Test
    fun editingRectClipSolutionLeavesInputIntact() {
        val rect = Rect64(0, 0, 100, 100)
        val subject = Paths64.of(square(10, 90), square(20, 120))
        shift(Clipper.executeRectClip(rect, subject))
        assertEquals(Paths64.of(square(10, 90), square(20, 120)), subject)
        shift(Clipper.executeRectClipLines(rect, subject))
        assertEquals(Paths64.of(square(10, 90), square(20, 120)), subject)
    }

    @Test
    fun clipperGetBoundsWithUnlinkedVertices() {
        val clipper = Clipper64()
        clipper.addSubject(Clipper.makePath(longArrayOf(0, 0, 10, 0, 10, 20, 0, 0))) // explicitly closed
        clipper.addSubject(Clipper.makePath(longArrayOf(-5, 5)))
        assertEquals(Rect64(-5, 0, 10, 20).asPath(), clipper.getBounds().asPath())
    }

    @Test
    fun clipperGetBoundsWithFlatOpenPaths() {
        val clipper = Clipper64()
        assertEquals(Rect64().asPath(), clipper.getBounds().asPath()) // nothing loaded
        clipper.addOpenSubject(Clipper.makePath(longArrayOf(10, 20, 100, 20)))
        assertEquals(Rect64(10, 20, 100, 20).asPath(), clipper.getBounds().asPath())

        clipper.clear()
        clipper.addOpenSubject(Clipper.makePath(longArrayOf(10, 20, 10, 100)))
        assertEquals(Rect64(10, 20, 10, 100).asPath(), clipper.getBounds().asPath())
    }

    @Test
    fun clipperGetBoundsWithReuseableData() {
        val data = ReuseableDataContainer64()
        data.addPaths(Paths64.of(square(10, 90)), PathType.Subject, false)
        val clipper = Clipper64()
        clipper.addReuseableData(data)
        assertEquals(Rect64(10, 10, 90, 90).asPath(), clipper.getBounds().asPath())

        clipper.addClip(square(50, 150))
        assertEquals(Rect64(10, 10, 150, 150).asPath(), clipper.getBounds().asPath())
    }

    @Test
    fun clipperDRejectsOutOfRangeInput() {
        val big = Clipper.makePath(doubleArrayOf(-1e18, -1e18, 1e18, -1e18, 1e18, 1e18))
        val clipper = ClipperD(2)
        assertFailsWith<IllegalArgumentException> { clipper.addSubject(big) }
        assertFailsWith<IllegalArgumentException> { clipper.addSubjects(PathsD.of(big)) }

        // the largest that fits is still accepted, see ClipperD.scaleFor
        clipper.addSubject(Clipper.makePath(doubleArrayOf(0.0, 0.0, 1.8e16, 0.0, 1.8e16, 1.8e16)))
        assertTrue(clipper.execute(ClipType.Union, FillRule.NonZero, PathsD()))
    }

    @Test
    fun rectDIsRoundedWhenScaled() {
        // 0.29 * 100 is slightly under 29
        val subject = PathsD.of(Clipper.makePath(doubleArrayOf(0.0, 0.0, 2.0, 0.0, 2.0, 2.0, 0.0, 2.0)))
        val bounds = Clipper.getBounds(Clipper.executeRectClip(RectD(0.29, 0.29, 1.15, 1.15), subject))
        assertEquals(0.29, bounds.left, 1e-9)
        assertEquals(0.29, bounds.top, 1e-9)
        assertEquals(1.15, bounds.right, 1e-9)
        assertEquals(1.15, bounds.bottom, 1e-9)
        assertEquals(1, Clipper.executeRectClip(RectD(0.28, 0.0, 0.29, 1.0), subject).size)
    }

    @Test
    fun minkowskiWithEmptyPath() {
        val pattern = square(0, 10)
        for (isClosed in listOf(true, false)) {
            assertTrue(Clipper.minkowskiSum(pattern, Path64(), isClosed).isEmpty())
            assertTrue(Clipper.minkowskiDiff(pattern, Path64(), isClosed).isEmpty())
            assertTrue(Clipper.minkowskiSum(Path64(), pattern, isClosed).isEmpty())
        }
    }

    @Test
    fun stripNearDuplicatesAtEndOfClosedPath() {
        val point = PathD.of(PointD(1, 1))
        assertEquals(1, Clipper.stripNearDuplicates(point, 0.01, true).size)

        val path = Clipper.makePath(doubleArrayOf(0.0, 0.0, 10.0, 0.0, 10.0, 10.0, -0.09, 0.0, 0.06, 0.0))
        assertEquals(3, Clipper.stripNearDuplicates(path, 0.01, true).size)
    }

    @Test
    fun offsetComparesAreasExactly() {
        // these areas are equal as doubles, though the second is larger by 1. The two are
        // wound oppositely, so ranking them wrongly mistakes the outer for a hole.
        val s = 1L shl 31
        val a = Clipper.makePath(longArrayOf(0, 0, s, 0, s, s, 0, s))
        val b = Clipper.makePath(longArrayOf(0, 0, 0, 8, -1, 9, 0, 10, 0, s, s, s, s, 0))
        val area1 = Clipper.area(Clipper.inflatePaths(Paths64.of(a, b), 10.0, JoinType.Miter, EndType.Polygon))
        val area2 = Clipper.area(Clipper.inflatePaths(Paths64.of(b, a), 10.0, JoinType.Miter, EndType.Polygon))
        assertEquals(area1, area2)
    }

    private fun assertSegsIntersect(expected: Boolean, a: Point64, b: Point64, c: Point64, d: Point64) {
        // neither the order nor the direction of the segments should matter
        val segs1 = listOf(listOf(a, b), listOf(b, a))
        val segs2 = listOf(listOf(c, d), listOf(d, c))
        for (s1 in segs1) {
            for (s2 in segs2) {
                assertEquals(expected, InternalClipper.segsIntersect(s1[0], s1[1], s2[0], s2[1]))
                assertEquals(expected, InternalClipper.segsIntersect(s2[0], s2[1], s1[0], s1[1]))
            }
        }
    }

    // inclusiveSegsIntersect of the Java port, without the inclusive variant, which nothing uses
    @Test
    fun segsIntersect() {
        val a = Point64(0, 0)
        val b = Point64(10, 0)
        // disjoint, though one segment's line passes through an end of the other
        assertSegsIntersect(false, a, b, Point64(0, 20), Point64(0, 30))
        // touching at a shared end point, and at an end point within the other segment
        assertSegsIntersect(false, a, b, b, Point64(10, 10))
        assertSegsIntersect(false, a, b, Point64(5, 0), Point64(5, 10))
        // crossing
        assertSegsIntersect(true, a, b, Point64(5, -5), Point64(5, 5))
    }

    @Test
    fun pointDEqualityIsExact() {
        val a = PointD(0.0, 1.0)
        val near = PointD(5e-13, 1.0)
        assertFalse(a == near)
        assertTrue(PointD.opEquals(a, near))
        assertFalse(PointD.opNotEquals(a, near))

        val negativeZero = PointD(-0.0, 1.0)
        assertTrue(a == negativeZero)
        assertEquals(a.hashCode(), negativeZero.hashCode())

        val nan = PointD(Double.NaN, 1.0)
        assertTrue(nan == nan.clone())
        assertEquals(nan.hashCode(), nan.clone().hashCode())
    }

    @Test
    fun touchingRectDsIntersect() {
        // as for Rect64
        assertTrue(RectD(0.0, 0.0, 1.0, 1.0).intersects(RectD(1.0, 0.0, 2.0, 1.0)))
        assertFalse(RectD(0.0, 0.0, 1.0, 1.0).intersects(RectD(1.1, 0.0, 2.0, 1.0)))
    }

    @Test
    fun scalingOutOfRangeFails() {
        val path = PathD.of(PointD(1e17, 0.0))
        assertEquals(Point64(100000000000000000, 0), Clipper.scalePath64(path, 1.0)[0])
        assertFailsWith<IllegalArgumentException> { Clipper.scalePath64(path, 100.0) }
        assertFailsWith<IllegalArgumentException> { Clipper.scalePath64(PathD.of(PointD(0.0, Double.NaN)), 1.0) }
        // a rectangle is limited instead, so that a huge one contains everything
        val rect = Clipper.scaleRect(RectD(-1e300, -1.0, 1e300, 1.0), 10.0)
        assertEquals(Rect64(-InternalClipper.MAX_COORD, -10, InternalClipper.MAX_COORD, 10).asPath(), rect.asPath())
    }
}
