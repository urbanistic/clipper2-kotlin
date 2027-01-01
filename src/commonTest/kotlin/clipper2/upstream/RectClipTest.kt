package clipper2.upstream

import Clipper
import clipper2.core.FillRule
import clipper2.core.Paths64
import clipper2.core.Rect64
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class RectClipTest {
    @Test
    fun rectClip() {
        val sub = Paths64()
        val clp = Paths64()
        var sol: Paths64 // Solution will be assigned by RectClip

        var rect = Rect64(100, 100, 700, 500)
        clp.add(rect.asPath())

        // Test case 1: Subject is identical to clip rect
        sub.add(Clipper.makePath(longArrayOf(100, 100, 700, 100, 700, 500, 100, 500)))
        sol = Clipper.executeRectClip(rect, sub)
        // Use Math.abs because area can be negative depending on orientation
        assertEquals(abs(Clipper.area(sub)), abs(Clipper.area(sol)), "Test 1 failed")

        // Test case 2: Subject partially outside but covers same area within clip rect
        sub.clear()
        sub.add(Clipper.makePath(longArrayOf(110, 110, 700, 100, 700, 500, 100, 500)))
        sol = Clipper.executeRectClip(rect, sub)
        // Area might differ slightly due to clipping precise shape, but conceptually
        // check against original subject
        // A better check might involve comparing vertices if area isn't exact?
        // Or check against the expected clipped shape area if known.
        // For now, let's keep the original logic's intent, assuming Area reflects the
        // clipped portion.
        assertEquals(abs(Clipper.area(sub)), abs(Clipper.area(sol)), "Test 2 failed") // Might be brittle

        // Test case 3: Subject partially outside, clipped area should equal clip rect
        // area
        sub.clear()
        sub.add(Clipper.makePath(longArrayOf(90, 90, 700, 100, 700, 500, 100, 500)))
        sol = Clipper.executeRectClip(rect, sub)
        assertEquals(abs(Clipper.area(clp)), abs(Clipper.area(sol)), "Test 3 failed")

        // Test case 4: Subject fully inside clip rect
        sub.clear()
        sub.add(Clipper.makePath(longArrayOf(110, 110, 690, 110, 690, 490, 110, 490)))
        sol = Clipper.executeRectClip(rect, sub)
        assertEquals(abs(Clipper.area(sub)), abs(Clipper.area(sol)), "Test 4 failed")

        // Test case 5: Subject touches edge, should result in empty solution
        sub.clear()
        clp.clear() // Clear previous clip path
        rect = Rect64(390, 290, 410, 310)
        // No need to add rect.asPath() to clp for RectClip, rect object is passed
        // directly
        sub.add(Clipper.makePath(longArrayOf(410, 290, 500, 290, 500, 310, 410, 310)))
        sol = Clipper.executeRectClip(rect, sub)
        assertTrue(sol.isEmpty(), "Test 5 failed - should be empty")

        // Test case 6: Triangle outside rect
        sub.clear()
        sub.add(Clipper.makePath(longArrayOf(430, 290, 470, 330, 390, 330)))
        sol = Clipper.executeRectClip(rect, sub)
        assertTrue(sol.isEmpty(), "Test 6 failed - should be empty")

        // Test case 7: Triangle outside rect
        sub.clear()
        sub.add(Clipper.makePath(longArrayOf(450, 290, 480, 330, 450, 330)))
        sol = Clipper.executeRectClip(rect, sub)
        assertTrue(sol.isEmpty(), "Test 7 failed - should be empty")

        // Test case 8: Complex polygon clipped, check bounds of result
        sub.clear()
        sub.add(
            Clipper.makePath(longArrayOf(208, 66, 366, 112, 402, 303, 234, 332, 233, 262, 243, 140, 215, 126, 40, 172))
        )
        rect = Rect64(237, 164, 322, 248)
        sol = Clipper.executeRectClip(rect, sub)
        assertFalse(sol.isEmpty(), "Test 8 failed - should not be empty") // Basic check
        val solBounds = Clipper.getBounds(sol)
        // Check if the resulting bounds match the clipping rectangle bounds
        // Note: The clipped polygon might not *fill* the entire rect, but its bounds
        // should ideally be constrained *within* or *equal to* the clip rect if it
        // intersects fully.
        // The C++ test checks if the width/height *match* the clip rect width/height.
        // This implies the clipped result must touch all four sides of the clip rect.
        assertEquals(rect.width, solBounds.width, "Test 8 failed - Width mismatch")
        assertEquals(rect.height, solBounds.height, "Test 8 failed - Height mismatch")
    }

    @Test
    fun rectClip2() {
        val rect = Rect64(54690, 0, 65628, 6000)
        val subject = Paths64()
        subject.add(Clipper.makePath(longArrayOf(700000, 6000, 0, 6000, 0, 5925, 700000, 5925)))

        val solution = Clipper.executeRectClip(rect, subject)

        assertNotNull(solution, "TestRectClip2 Solution should not be null")
        assertEquals(1, solution.size, "TestRectClip2 Should have 1 path")
        assertEquals(4, solution[0].size, "TestRectClip2 Path should have 4 points")
    }

    @Test
    fun rectClip3() {
        val r = Rect64(-1800000000L, -137573171L, -1741475021L, 3355443L)
        val subject = Paths64()
        var solution: Paths64

        subject.add(
            Clipper.makePath(
                longArrayOf(
                    -1800000000L, 10005000L, -1800000000L, -5000L, -1789994999L, -5000L, -1789994999L,
                    10005000L
                )
            )
        )

        solution = Clipper.executeRectClip(r, subject)

        assertNotNull(solution, "TestRectClip3 Solution should not be null")
        assertEquals(1, solution.size, "TestRectClip3 Should have 1 path")
        assertFalse(solution[0].isEmpty(), "TestRectClip3 Path should not be empty")
        val expectedPath = Clipper.makePath(
            longArrayOf(-1789994999L, 3355443L, -1800000000L, 3355443L, -1800000000L, -5000L, -1789994999L, -5000L)
        )
        assertEquals(abs(Clipper.area(expectedPath)), abs(Clipper.area(solution[0])), "TestRectClip3 Area check")
    }

    @Test
    fun rectClipSharedEdge() {
        // the shared edge crosses the top of the rect at exactly x = 7.5, and the two
        // triangles give it in opposite directions, so both must round that crossing to
        // the same point
        val rect = Rect64(-10, 115, 30, 150)
        val adjacent = Paths64.of(
            Clipper.makePath(longArrayOf(0, 100, 11, 122, 0, 144)),
            Clipper.makePath(longArrayOf(11, 122, 0, 100, 11, 78))
        )
        val separate = Clipper.executeRectClip(rect, adjacent)
        val merged = Clipper.executeRectClip(rect, Clipper.union(adjacent, FillRule.NonZero))
        assertEquals(Clipper.area(merged), Clipper.area(separate))
    }

    @Test
    fun rectClipVertexOnBoundary() {
        // a vertex on the rect's left edge used to lose the whole polygon
        val rect = Rect64(0, -16, 37, 20)
        val subject = Paths64.of(Clipper.makePath(longArrayOf(0, 0, 40, 0, 40, 40, 0, 40)))
        val solution = Clipper.executeRectClip(rect, subject)
        assertEquals(1, solution.size)
        assertEquals(37 * 20, Clipper.area(solution))
    }

    @Test
    fun rectClipLinesPassingThrough() {
        val rect = Rect64(0, 0, 100, 100)
        val solution = Clipper.executeRectClipLines(rect, Paths64.of(Clipper.makePath(longArrayOf(-50, 50, 150, 50))))
        assertEquals(Paths64.of(Clipper.makePath(longArrayOf(0, 50, 100, 50))), solution)
    }

    @Test
    fun rectClipLinesKeepsInnerVertices() = failsUntilStep(5) {
        val rect = Rect64(0, 0, 100, 100)
        val solution = Clipper.executeRectClipLines(
            rect,
            Paths64.of(Clipper.makePath(longArrayOf(-50, 50, 50, 50, 50, 150, 80, 150, 80, 50)))
        )
        assertEquals(
            Paths64.of(
                Clipper.makePath(longArrayOf(0, 50, 50, 50, 50, 100)), Clipper.makePath(longArrayOf(80, 100, 80, 50))
            ),
            solution
        )
    }
}
