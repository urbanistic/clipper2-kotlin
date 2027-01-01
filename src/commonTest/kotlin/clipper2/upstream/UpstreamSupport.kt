package clipper2.upstream

import Clipper
import clipper2.core.Path64
import clipper2.core.Paths64
import clipper2.core.PathsD
import clipper2.core.Point64
import clipper2.engine.PointInPolygonResult
import clipper2.offset.ClipperOffset
import clipper2.offset.EndType
import clipper2.offset.JoinType
import kotlin.math.abs
import kotlin.test.assertTrue
import kotlin.test.fail

/*
 * The tests in this package come from C++ Clipper2 and Clipper2-java, with the same names in camel case and without
 * "Test". docs/porting-status.md lists those that need an API which we don't have yet.
 */

/**
 * For a test that [step] of docs/porting-status.md has to make pass. It fails once [block] passes, so that this wrapper
 * is removed then.
 */
internal fun failsUntilStep(step: Int, block: () -> Unit) {
    try {
        block()
    } catch (e: Throwable) {
        println("fails until step $step: ${e.toString().take(300)}")
        return
    }
    fail("This passes now, so remove failsUntilStep($step).")
}

/** Numbers are equal whatever their type, as in C++, and paths when their points are. Our path classes lack equals. */
internal fun assertEquals(expected: Any?, actual: Any?, message: String = "") {
    val equal = when (expected) {
        is Number ->
            actual is Number &&
                if (expected is Double || actual is Double) {
                    expected.toDouble() == actual.toDouble()
                } else {
                    expected.toLong() == actual.toLong()
                }
        is Path64, is Paths64, is PathsD ->
            expected::class == actual!!::class &&
                expected.toString() == actual.toString()
        else -> expected == actual
    }
    assertTrue(equal, "$message expected <$expected> but was <$actual>")
}

internal fun assertEquals(expected: Number, actual: Double, tolerance: Double) =
    assertTrue(abs(expected.toDouble() - actual) <= tolerance, "expected <$expected> but was <$actual>")

internal fun inflatePaths(
    paths: Paths64,
    delta: Double,
    joinType: JoinType,
    endType: EndType,
    miterLimit: Double,
    arcTolerance: Double
) = Paths64().also {
    val offset = ClipperOffset(miterLimit, arcTolerance)
    offset.addPaths(paths, joinType, endType)
    offset.execute(delta, it)
}

internal fun winding(paths: Paths64, pt: Point64) =
    paths.filter { Clipper.pointInPolygon(pt, it) == PointInPolygonResult.IsInside }.sumOf { path: Path64 ->
        if (Clipper.isPositive(path)) 1 else -1
    }
