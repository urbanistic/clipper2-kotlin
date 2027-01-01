package clipper2

import Clipper
import clipper2.core.Point64
import clipper2.core.PointD
import kotlin.test.Test
import kotlin.test.assertEquals

class PathHelpersTest {
    @Test
    fun ellipseStartsAtTheHeightOfItsCentre() {
        // the first Point64 used to take its y from the x of the centre
        assertEquals(Point64(150, 7), Clipper.ellipse(Point64(50, 7), 100.0, 60.0)[0])
        val first = Clipper.ellipse(PointD(50.0, 7.0), 100.0, 60.0)[0]
        assertEquals(150.0, first.x)
        assertEquals(7.0, first.y)
    }
}
