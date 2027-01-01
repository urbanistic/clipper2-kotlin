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
    fun editingSolutionLeavesInputAndClipperIntact() = failsUntilStep(4) {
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
    fun editingInputLeavesClipperIntact() = failsUntilStep(4) {
        val subject = Paths64.of(square(0, 100))
        val clipper = Clipper64()
        clipper.addSubjects(subject)
        shift(subject)
        val solution = Paths64()
        clipper.execute(ClipType.Union, FillRule.NonZero, solution)
        assertEquals(Rect64(0, 0, 100, 100).asPath(), Clipper.getBounds(solution).asPath())
    }

    @Test
    fun editingRectClipSolutionLeavesInputIntact() = failsUntilStep(5) {
        val rect = Rect64(0, 0, 100, 100)
        val subject = Paths64.of(square(10, 90), square(20, 120))
        shift(Clipper.executeRectClip(rect, subject))
        assertEquals(Paths64.of(square(10, 90), square(20, 120)), subject)
        shift(Clipper.executeRectClipLines(rect, subject))
        assertEquals(Paths64.of(square(10, 90), square(20, 120)), subject)
    }

    @Test
    fun clipperGetBoundsWithUnlinkedVertices() = failsUntilStep(4) {
        val clipper = Clipper64()
        clipper.addSubject(Clipper.makePath(longArrayOf(0, 0, 10, 0, 10, 20, 0, 0))) // explicitly closed
        clipper.addSubject(Clipper.makePath(longArrayOf(-5, 5)))
        assertEquals(Rect64(-5, 0, 10, 20).asPath(), clipper.getBounds().asPath())
    }

    @Test
    fun clipperGetBoundsWithFlatOpenPaths() = failsUntilStep(4) {
        val clipper = Clipper64()
        assertEquals(Rect64().asPath(), clipper.getBounds().asPath()) // nothing loaded
        clipper.addOpenSubject(Clipper.makePath(longArrayOf(10, 20, 100, 20)))
        assertEquals(Rect64(10, 20, 100, 20).asPath(), clipper.getBounds().asPath())

        clipper.clear()
        clipper.addOpenSubject(Clipper.makePath(longArrayOf(10, 20, 10, 100)))
        assertEquals(Rect64(10, 20, 10, 100).asPath(), clipper.getBounds().asPath())
    }

    @Test
    fun clipperGetBoundsWithReuseableData() = failsUntilStep(4) {
        val data = ReuseableDataContainer64()
        data.addPaths(Paths64.of(square(10, 90)), PathType.Subject, false)
        val clipper = Clipper64()
        clipper.addReuseableData(data)
        assertEquals(Rect64(10, 10, 90, 90).asPath(), clipper.getBounds().asPath())

        clipper.addClip(square(50, 150))
        assertEquals(Rect64(10, 10, 150, 150).asPath(), clipper.getBounds().asPath())
    }

    @Test
    fun clipperDRejectsOutOfRangeInput() = failsUntilStep(4) {
        val big = Clipper.makePath(doubleArrayOf(-1e18, -1e18, 1e18, -1e18, 1e18, 1e18))
        val clipper = ClipperD(2)
        assertFailsWith<IllegalArgumentException> { clipper.addSubject(big) }
        assertFailsWith<IllegalArgumentException> { clipper.addSubjects(PathsD.of(big)) }

        // the largest that fits is still accepted
        clipper.addSubject(Clipper.makePath(doubleArrayOf(0.0, 0.0, 2.3e16, 0.0, 2.3e16, 2.3e16)))
        assertTrue(clipper.execute(ClipType.Union, FillRule.NonZero, PathsD()))
    }

    @Test
    fun rectDIsRoundedWhenScaled() = failsUntilStep(5) {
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
    fun stripNearDuplicatesAtEndOfClosedPath() = failsUntilStep(5) {
        val point = PathD.of(PointD(1, 1))
        assertEquals(1, Clipper.stripNearDuplicates(point, 0.01, true).size)

        val path = Clipper.makePath(doubleArrayOf(0.0, 0.0, 10.0, 0.0, 10.0, 10.0, -0.09, 0.0, 0.06, 0.0))
        assertEquals(3, Clipper.stripNearDuplicates(path, 0.01, true).size)
    }

    @Test
    fun offsetComparesAreasExactly() = failsUntilStep(5) {
        // these areas are equal as doubles, though the second is larger by 1. The two are
        // wound oppositely, so ranking them wrongly mistakes the outer for a hole.
        val s = 1L shl 31
        val a = Clipper.makePath(longArrayOf(0, 0, s, 0, s, s, 0, s))
        val b = Clipper.makePath(longArrayOf(0, 0, 0, 8, -1, 9, 0, 10, 0, s, s, s, s, 0))
        val area1 = Clipper.area(Clipper.inflatePaths(Paths64.of(a, b), 10.0, JoinType.Miter, EndType.Polygon))
        val area2 = Clipper.area(Clipper.inflatePaths(Paths64.of(b, a), 10.0, JoinType.Miter, EndType.Polygon))
        assertEquals(area1, area2)
    }

    private fun assertSegsIntersect(
        expected: Boolean,
        inclusive: Boolean,
        a: Point64,
        b: Point64,
        c: Point64,
        d: Point64
    ) {
        // neither the order nor the direction of the segments should matter
        val segs1 = listOf(listOf(a, b), listOf(b, a))
        val segs2 = listOf(listOf(c, d), listOf(d, c))
        for (s1 in segs1) {
            for (s2 in segs2) {
                assertEquals(expected, InternalClipper.segsIntersect(s1[0], s1[1], s2[0], s2[1], inclusive))
                assertEquals(expected, InternalClipper.segsIntersect(s2[0], s2[1], s1[0], s1[1], inclusive))
            }
        }
    }

    @Test
    fun inclusiveSegsIntersect() {
        val a = Point64(0, 0)
        val b = Point64(10, 0)
        // disjoint, though one segment's line passes through an end of the other
        assertSegsIntersect(false, true, a, b, Point64(0, 20), Point64(0, 30))
        // touching at a shared end point, and at an end point within the other segment
        assertSegsIntersect(true, true, a, b, b, Point64(10, 10))
        assertSegsIntersect(false, false, a, b, b, Point64(10, 10))
        assertSegsIntersect(true, true, a, b, Point64(5, 0), Point64(5, 10))
        // crossing
        assertSegsIntersect(true, true, a, b, Point64(5, -5), Point64(5, 5))
    }
}
