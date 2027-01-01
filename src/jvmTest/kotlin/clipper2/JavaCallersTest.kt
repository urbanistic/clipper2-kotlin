package clipper2

import clipper2.core.Path64
import clipper2.core.Paths64
import clipper2.core.Point64
import clipper2.core.Rect64
import clipper2.rectClip.RectClip
import clipper2.rectClip.RectClipLines
import kotlin.test.Test
import kotlin.test.assertEquals

/** Java doesn't see default arguments, so the shorter forms need `@JvmOverloads`. */
class JavaCallersTest {
    @Test
    fun rectClipExecuteWithOneArgument() {
        val rect = Rect64(0, 0, 10, 10)
        val line = Paths64.of(Path64.of(Point64(-5, 5), Point64(5, 5)))
        val execute = RectClipLines::class.java.getMethod("execute", Paths64::class.java)
        val solution = execute.invoke(RectClipLines(rect), line) as Paths64
        assertEquals(listOf(Point64(0, 5), Point64(5, 5)), solution.single().toList())
        RectClip::class.java.getMethod("execute", Paths64::class.java)
    }
}
