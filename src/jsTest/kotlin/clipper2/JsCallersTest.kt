package clipper2

import Clipper
import clipper2.core.Path64
import clipper2.core.Paths64
import clipper2.core.Rect64
import clipper2.offset.ClipperOffset
import clipper2.offset.EndType
import clipper2.offset.JoinType
import kotlin.test.Test
import kotlin.test.assertEquals

/** Uses the library the way plain JavaScript does, by the exported names. */
class JsCallersTest {
    private val square = Paths64.of(Clipper.makePath(intArrayOf(0, 0, 100, 0, 100, 100, 0, 100)))

    @Test
    fun deltaCallback() {
        val offset = ClipperOffset()
        offset.addPaths(square, JoinType.Miter, EndType.Polygon)
        offset.asDynamic().deltaCallback = js("({ calculate: function (path, normals, curr, prev) { return 10; } })")
        val solution = Paths64()
        offset.execute(1.0, solution)
        assertEquals(14400.0, Clipper.area(solution))
    }

    @Test
    fun rect64HasStableNames() {
        val rect = Rect64(1, 2, 11, 22).asDynamic()
        assertEquals(1L, rect.left.unsafeCast<Long>())
        assertEquals(20L, rect.height.unsafeCast<Long>())
        assertEquals(4, rect.asPath().unsafeCast<Path64>().size)
    }
}
