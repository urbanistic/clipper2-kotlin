package clipper2

import Clipper
import clipper2.core.ClipType
import clipper2.core.FillRule
import clipper2.core.InternalClipper
import clipper2.core.PathD
import clipper2.core.Paths64
import clipper2.core.Point64
import clipper2.core.PointD
import clipper2.engine.PolyPathD
import clipper2.engine.PolyTree64
import clipper2.engine.PolyTreeD
import kotlin.math.abs
import kotlin.math.round
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class PathHelpersTest {
    @Test
    fun ellipseStartsAtTheHeightOfItsCentre() {
        // the first Point64 used to take its y from the x of the centre
        assertEquals(Point64(150, 7), Clipper.ellipse(Point64(50, 7), 100.0, 60.0)[0])
        val first = Clipper.ellipse(PointD(50.0, 7.0), 100.0, 60.0)[0]
        assertEquals(150.0, first.x)
        assertEquals(7.0, first.y)
    }

    @Test
    fun rintRoundsLikeRound() {
        val random = Random(1)
        val edges = listOf(0.0, 0.5, 1.5, 2.5, 0.49999999999999994, 2251799813685247.5, 2251799813685248.0, 1e300)
        val values = edges + List(10000) { random.nextDouble(1e6) } + List(1000) { random.nextLong(1L shl 52) / 2.0 }
        for (value in values) {
            assertEquals(round(value), InternalClipper.rint(value), "$value")
            assertEquals(round(-value) + 0.0, InternalClipper.rint(-value) + 0.0, "-$value")
        }
        assertTrue(InternalClipper.rint(Double.NaN).isNaN())
    }

    @Test
    fun hugeEdgesBesideSmallOnes() {
        // the sweep computes with Double while all coordinates are small, and has to stop when a huge edge appears
        val triangle = Clipper.makePath(longArrayOf(0, 0, 700, -900, 100, -1300))
        val huge = Clipper.makePath(longArrayOf(300, -200, 1L shl 60, -1L shl 60, -1L shl 59, -1L shl 60))
        val expected = Clipper.intersect(Paths64.of(huge), Paths64.of(triangle), FillRule.NonZero)
        val rest = Clipper.difference(Paths64.of(triangle), Paths64.of(huge), FillRule.NonZero)
        assertTrue(Clipper.area(expected) != 0.0)
        assertEquals(abs(Clipper.area(triangle)), abs(Clipper.area(expected)) + abs(Clipper.area(rest)), 2000.0)
    }

    @Test
    fun polyTreeDKeepsPointsWithoutAScale() {
        val path = Clipper.makePath(intArrayOf(0, 0, 4, 0, 4, 4))
        val child = PolyTreeD().addChild(path) as PolyPathD
        assertEquals(PathD.ofPath64(path).toList(), child.polygon?.toList())
    }

    @Test
    fun booleanOpWithoutSubjectEmptiesTheTree() {
        val square = Clipper.makePath(intArrayOf(0, 0, 4, 0, 4, 4))
        val tree = PolyTree64().apply { addChild(square) }
        Clipper.booleanOp(ClipType.Union, null, null, tree, FillRule.NonZero)
        assertEquals(0, tree.count)
        val treeD = PolyTreeD().apply { addChild(square) }
        Clipper.booleanOp(ClipType.Union, null, null, treeD, FillRule.NonZero)
        assertEquals(0, treeD.count)
    }
}
