package clipper2.upstream

import Clipper
import clipper2.core.FillRule
import clipper2.core.Path64
import clipper2.core.Paths64
import clipper2.core.Rect64
import kotlin.test.Test
import kotlin.test.assertTrue

class RectClipTest {
    private fun clip(rect: Rect64, vararg xy: Long) = Clipper.executeRectClip(rect, Paths64.of(Clipper.makePath(xy)))

    @Test
    fun rectClip() {
        var rect = Rect64(100, 100, 700, 500)
        fun assertArea(expected: Path64, subject: Path64) =
            assertEquals(Clipper.area(expected), Clipper.area(Clipper.executeRectClip(rect, Paths64.of(subject))))
        for (inside in listOf(
            longArrayOf(100, 100, 700, 100, 700, 500, 100, 500),
            longArrayOf(110, 110, 700, 100, 700, 500, 100, 500),
            longArrayOf(110, 110, 690, 110, 690, 490, 110, 490)
        ).map { Clipper.makePath(it) }) {
            assertArea(inside, inside)
        }
        assertArea(rect.asPath(), Clipper.makePath(longArrayOf(90, 90, 700, 100, 700, 500, 100, 500)))

        rect = Rect64(390, 290, 410, 310)
        assertTrue(clip(rect, 410, 290, 500, 290, 500, 310, 410, 310).isEmpty())
        assertTrue(clip(rect, 430, 290, 470, 330, 390, 330).isEmpty())
        assertTrue(clip(rect, 450, 290, 480, 330, 450, 330).isEmpty())

        rect = Rect64(237, 164, 322, 248)
        val bounds = Clipper.getBounds(
            clip(rect, 208, 66, 366, 112, 402, 303, 234, 332, 233, 262, 243, 140, 215, 126, 40, 172)
        )
        assertEquals(rect.width, bounds.width)
        assertEquals(rect.height, bounds.height)
    }

    @Test
    fun rectClip2() {
        val solution = clip(Rect64(54690, 0, 65628, 6000), 700000, 6000, 0, 6000, 0, 5925, 700000, 5925)
        assertEquals(1, solution.size)
        assertEquals(4, solution[0].size)
    }

    @Test
    fun rectClip3() {
        val solution = clip(
            Rect64(-1800000000L, -137573171L, -1741475021L, 3355443L),
            -1800000000L, 10005000L, -1800000000L, -5000L, -1789994999L, -5000L, -1789994999L, 10005000L
        )
        assertEquals(1, solution.size)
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
    fun rectClipLinesKeepsInnerVertices() {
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
