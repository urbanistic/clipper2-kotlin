package clipper2.upstream

import Clipper
import clipper2.core.ClipType
import clipper2.core.FillRule
import clipper2.core.Path64
import clipper2.core.Paths64
import clipper2.core.Point64
import clipper2.engine.Clipper64
import kotlin.test.Test

class CollinearTest {
    @Test
    fun isCollinear2() { // see #831
        val i = 0x4000000000000L
        val subject = Path64.of(Point64(-i, -i), Point64(i, -i), Point64(-i, i), Point64(i, i))
        val clipper = Clipper64()
        clipper.addSubjects(Paths64.of(subject))
        val solution = Paths64()
        clipper.execute(ClipType.Union, FillRule.EvenOdd, solution)
        assertEquals(2, solution.size)
    }

    @Test
    fun perpendicDistKeepsPrecision() = failsUntilStep(5) {
        // differences must be taken before converting to double, which can't hold these
        // coordinates exactly
        val k = (1L shl 60) + 1
        assertEquals(9.0, Clipper.perpendicDistFromLineSqrd(Point64(k + 5, k + 3), Point64(k, k), Point64(k + 10, k)))
    }
}
