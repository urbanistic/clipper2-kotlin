package clipper2

import Clipper
import clipper2.clipper32.core.Path32
import clipper2.clipper32.core.Paths32
import clipper2.clipper32.core.Point32
import clipper2.core.Path64
import clipper2.core.PathD
import clipper2.core.Paths64
import clipper2.core.PathsD
import clipper2.core.Point64
import clipper2.core.PointD
import clipper2.engine.Clipper64
import clipper2.engine.ClipperBase
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotSame

/**
 * Every getBounds used to widen and return the shared Clipper.InvalidRect, so one call changed the
 * result of all later ones. Each test therefore asks for large bounds first and small ones second.
 */
class BoundsTest {
    private val large = Path64.of(Point64(-1000, -2000), Point64(3000, 4000))
    private val small = Path64.of(Point64(1, 2), Point64(3, 4))

    private fun sides(left: Number, top: Number, right: Number, bottom: Number) = listOf(left, top, right, bottom)

    @Test
    fun boundsOf64AreIndependent() {
        val first = Clipper.getBounds(large)
        val second = Clipper.getBounds(small)
        val third = Clipper.getBounds(Paths64.of(small))
        assertNotSame(first, second)
        assertEquals(sides(-1000L, -2000L, 3000L, 4000L), sides(first.left, first.top, first.right, first.bottom))
        assertEquals(sides(1L, 2L, 3L, 4L), sides(second.left, second.top, second.right, second.bottom))
        assertEquals(sides(1L, 2L, 3L, 4L), sides(third.left, third.top, third.right, third.bottom))
    }

    @Test
    fun boundsOfDAreIndependent() {
        Clipper.getBounds(PathD.ofPath64(large))
        val path = Clipper.getBounds(PathD.ofPath64(small))
        val paths = Clipper.getBounds(PathsD.of(PathD.of(PointD(1.0, 2.0), PointD(3.0, 4.0))))
        assertEquals(sides(1.0, 2.0, 3.0, 4.0), sides(path.left, path.top, path.right, path.bottom))
        assertEquals(sides(1.0, 2.0, 3.0, 4.0), sides(paths.left, paths.top, paths.right, paths.bottom))
    }

    @Test
    fun boundsOf32AreIndependent() {
        Clipper.getBounds(Path32.of(Point32(-1000, -2000), Point32(3000, 4000)))
        val path = Clipper.getBounds(Path32.of(Point32(1, 2), Point32(3, 4)))
        val paths = Clipper.getBounds(Paths32.of(Path32.of(Point32(1, 2), Point32(3, 4))))
        assertEquals(sides(1, 2, 3, 4), sides(path.left, path.top, path.right, path.bottom))
        assertEquals(sides(1, 2, 3, 4), sides(paths.left, paths.top, paths.right, paths.bottom))
    }

    @Test
    fun boundsOfTheEngineAreIndependent() {
        ClipperBase.getBounds(large)
        val inner = ClipperBase.getBounds(small)
        assertEquals(sides(1L, 2L, 3L, 4L), sides(inner.left, inner.top, inner.right, inner.bottom))

        val clipper = Clipper64()
        clipper.addSubject(Path64.of(Point64(1, 2), Point64(5, 2), Point64(5, 9)))
        val loaded = clipper.getBounds()
        assertEquals(sides(1L, 2L, 5L, 9L), sides(loaded.left, loaded.top, loaded.right, loaded.bottom))
    }

    @Test
    fun invalidRectStaysInvalid() {
        Clipper.getBounds(large)
        assertEquals(Long.MAX_VALUE, Clipper.InvalidRect64.left)
        assertEquals(Long.MIN_VALUE, Clipper.InvalidRect64.right)
    }
}
