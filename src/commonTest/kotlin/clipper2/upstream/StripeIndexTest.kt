package clipper2.upstream

import Clipper
import clipper2.core.ClipType
import clipper2.core.FillRule
import clipper2.core.InternalClipper.crossProductSign
import clipper2.core.Path64
import clipper2.core.Paths64
import clipper2.core.Point64
import clipper2.engine.Clipper64
import clipper2.engine.OutPt
import clipper2.engine.OutRec
import clipper2.engine.PointInPolygonResult
import clipper2.engine.PointInPolygonResult.IsInside
import clipper2.engine.PointInPolygonResult.IsOn
import clipper2.engine.PointInPolygonResult.IsOutside
import clipper2.engine.PolyPath64
import clipper2.engine.PolyPathBase
import clipper2.engine.PolyTree64
import clipper2.engine.StripeIndex
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertTrue

class StripeIndexTest {
    private fun square(size: Long) =
        Path64.of(Point64(0, 0), Point64(size, 0), Point64(size, size), Point64(0, size))

    private fun circle(radius: Int, count: Int, x: Int = 0, y: Int = 0) = Path64().apply {
        for (i in 0 until count) {
            val angle = 2.0 * PI * i / count
            add(Point64(x + radius * cos(angle), y + radius * sin(angle)))
        }
    }

    private fun isOnAnySegment(path: Path64, pt: Point64): Boolean = path.indices.any { i ->
        val a = path[(i + path.size - 1) % path.size]
        val b = path[i]
        crossProductSign(a, b, pt) == 0 && pt.x in min(a.x, b.x)..max(a.x, b.x) && pt.y in min(a.y, b.y)..max(a.y, b.y)
    }

    private fun assertMatchesBruteForce(path: Path64, points: Iterable<Point64>) {
        val index = StripeIndex.ofPath(path)
        assertTrue(!index.isEmpty())
        for (pt in points) {
            val expected = if (isOnAnySegment(path, pt)) IsOn else Clipper.pointInPolygon(pt, path)
            assertEquals(expected, index.pointInPolygon(pt), "at $pt")
        }
    }

    private fun assertResult(index: StripeIndex, expected: PointInPolygonResult, vararg points: Point64) {
        for (pt in points) assertEquals(expected, index.pointInPolygon(pt), "at $pt")
    }

    @Test
    fun squarePoints() {
        val index = StripeIndex.ofPath(square(100))
        assertResult(index, IsInside, Point64(50, 50))
        assertResult(index, IsOutside, Point64(150, 50), Point64(-10, 50), Point64(50, 200), Point64(50, -5))
        assertResult(index, IsOn, Point64(50, 0), Point64(100, 50), Point64(0, 0), Point64(100, 100))
        // on an edge's infinite line but off the edge
        assertResult(index, IsOutside, Point64(200, 0), Point64(-50, 0), Point64(100, 200))
    }

    @Test
    fun matchesBruteForceOnConcavePolygon() {
        val path = Clipper.makePath(intArrayOf(0, 0, 100, 0, 100, 30, 30, 30, 30, 70, 100, 70, 100, 100, 0, 100))
        val steps = -5L..105L step 3
        assertMatchesBruteForce(path, steps.flatMap { y -> steps.map { Point64(it, y) } })
    }

    @Test
    fun boundaryRowPointsMatchBruteForce() {
        val path = Clipper.makePath(intArrayOf(0, 0, 100, 0, 60, 50, 100, 100, 0, 100, 40, 50))
        assertMatchesBruteForce(path, listOf(0L, 50L, 100L).flatMap { y -> (-10L..110L).map { Point64(it, y) } })
    }

    @Test
    fun multiStripeMatchesBruteForce() {
        val random = Random(1)
        assertMatchesBruteForce(
            circle(10000, 256),
            List(5000) { Point64(random.nextLong(-10200, 10201), random.nextLong(-10200, 10201)) }
        )
    }

    @Test
    fun degeneratePathsAreOutside() {
        val empty = StripeIndex.ofPath(Path64())
        assertTrue(empty.isEmpty())
        assertResult(empty, IsOutside, Point64(0, 0))
        assertResult(StripeIndex.ofPath(Path64.of(Point64(0, 0), Point64(10, 0))), IsOutside, Point64(5, 0))

        val flat = StripeIndex.ofPath(Path64.of(Point64(0, 10), Point64(50, 10), Point64(100, 10)))
        assertTrue(flat.isEmpty())
        assertResult(flat, IsOutside, Point64(50, 10), Point64(0, 10), Point64(50, 0), Point64(50, 20))
    }

    @Test
    fun ringMatchesPath() {
        val path = circle(5000, 97)
        val outrec = OutRec(0)
        val ring = OutPt(path[0], outrec)
        for (i in 1 until path.size) {
            val op = OutPt(path[i], outrec)
            op.prev = ring.prev
            op.next = ring
            ring.prev.next = op
            ring.prev = op
        }
        val fromPath = StripeIndex.ofPath(path)
        val fromRing = StripeIndex.ofRing(ring)
        assertEquals(fromPath.edgeCount, fromRing.edgeCount)
        val random = Random(2)
        repeat(5000) {
            val pt = Point64(random.nextLong(-5200, 5201), random.nextLong(-5200, 5201))
            assertEquals(fromPath.pointInPolygon(pt), fromRing.pointInPolygon(pt), "at $pt")
        }
    }

    @Test
    fun combDeclinesIndexing() {
        // every edge spans the whole height, so each one lands in every stripe
        val comb = Path64().apply { for (i in 0 until 200) add(Point64(i.toLong(), if (i % 2 == 1) 100000L else 0L)) }
        assertTrue(StripeIndex.ofPath(comb).isEmpty())
    }

    private fun text(node: PolyPathBase): String =
        node.children.joinToString("") { "[${(it as PolyPath64).polygon}${text(it)}]" }

    private fun union(subject: Paths64, threshold: Int) = PolyTree64().also {
        val clipper = Clipper64()
        clipper.pipIndexThreshold = threshold
        clipper.addSubjects(subject)
        assertTrue(clipper.execute(ClipType.Union, FillRule.EvenOdd, it))
    }

    private fun assertSameTree(subject: Paths64): PolyTree64 {
        val tree = union(subject, Int.MAX_VALUE)
        assertEquals(text(tree), text(union(subject, 1)))
        return tree
    }

    @Test
    fun nestedTreeIsTheSameWithIndex() {
        val tree =
            assertSameTree(Paths64.of(circle(10000, 220), circle(7500, 200), circle(5000, 180), circle(2500, 160)))
        assertEquals(1, tree[0][0][0].count)
    }

    /** In place of upstream's clipper_subtract.txt and clipper_inflate.txt, which are 10 MB. */
    @Test
    fun treeWithManyHolesIsTheSameWithIndex() {
        val subject = Paths64.of(circle(30000, 300))
        for (x in -19..19) {
            for (y in -19..19) {
                subject.add(circle(400, 10, x * 1000, y * 1000))
                if (x % 3 == 0) subject.add(circle(200, 8, x * 1000, y * 1000))
            }
        }
        val tree = assertSameTree(subject)
        assertEquals(39 * 39, tree[0].count)
        assertEquals(13 * 39, (0 until tree[0].count).count { tree[0][it].count == 1 })
    }
}
