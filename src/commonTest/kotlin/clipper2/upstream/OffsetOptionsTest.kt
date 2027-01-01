package clipper2.upstream

import Clipper
import clipper2.core.FillRule
import clipper2.core.InternalClipper.MAX_COORD
import clipper2.core.InternalClipper.MIN_COORD
import clipper2.core.Path64
import clipper2.core.Paths64
import clipper2.core.Point64
import clipper2.core.PointD
import clipper2.core.Rect64
import clipper2.engine.PointInPolygonResult
import clipper2.offset.ClipperOffset
import clipper2.offset.DeltaCallback64
import clipper2.offset.EndType
import clipper2.offset.JoinType
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.nextUp
import kotlin.math.pow
import kotlin.test.Test
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** The tests of TestOffsets.cpp for the delta callback, for the options of ClipperOffset and for range errors. */
class OffsetOptionsTest {
    private fun path(vararg coordinates: Long): Path64 = Clipper.makePath(coordinates)

    private fun pow2(exponent: Int): Double = 2.0.pow(exponent)

    private val square = Paths64.of(path(0, 0, 1000, 0, 1000, 1000, 0, 1000))
    private val point = Paths64.of(path(0, 0))

    private fun ClipperOffset.execute(delta: Double): Paths64 = Paths64().also { execute(delta, it) }

    private fun ClipperOffset.execute(callback: DeltaCallback64): Paths64 = Paths64().also { execute(callback, it) }

    private fun assertRangeError(offset: ClipperOffset, solution: Paths64) {
        assertEquals(ClipperOffset.RANGE_ERROR, offset.errorCode)
        assertTrue(solution.isEmpty())
    }

    private fun assertBounds(expected: Rect64, paths: Paths64) {
        assertEquals(expected.asPath(), Clipper.getBounds(paths).asPath())
    }

    @Test
    fun offsetsDeltaCallbackRoundPointOrder() {
        // a single point must be rounded for its own delta, not the arc steps left by an earlier path
        val point = path(0, 0)
        val line = path(0, 1000, 100, 1000)
        fun area(paths: Paths64): Double {
            val offset = ClipperOffset()
            offset.addPaths(paths, JoinType.Round, EndType.Joined)
            offset.deltaCallback = DeltaCallback64 { _, _, _, _ -> 20.0 }
            return Clipper.area(offset.execute(1.0))
        }
        assertEquals(area(Paths64.of(point, line)), area(Paths64.of(line, point)))
    }

    @Test
    fun offsetsSinglePointDeltaCallbackNormals() {
        // the points come before and after a longer path so neither can see another path's normals
        val offset = ClipperOffset()
        offset.addPaths(
            Paths64.of(path(0, 0), path(100, 0, 200, 0, 200, 100), path(500, 500)),
            JoinType.Square,
            EndType.Polygon
        )
        var normalsMatchPath = true
        offset.deltaCallback = DeltaCallback64 { path, normals, _, _ ->
            normalsMatchPath = normalsMatchPath && normals.size == path.size
            10.0
        }
        assertEquals(3, offset.execute(1.0).size)
        assertTrue(normalsMatchPath)
    }

    @Test
    fun offsetsDegeneratePathCallbackKeepsGrowth() {
        // the line grows at one end and erodes at the other, and its eroded end must not cut into the square
        val line = path(0, 0, 100, 0)
        val square = path(-50, -50, 150, -50, 150, 50, -50, 50)
        val callback = DeltaCallback64 { path, _, current, _ ->
            if (path.size != 2) {
                0.0
            } else if (current == 0) {
                -20.0
            } else {
                10.0
            }
        }
        for (joinType in JoinType.entries) {
            val offset = ClipperOffset()
            offset.addPaths(Paths64.of(square, line), joinType, EndType.Polygon)
            assertEquals(Clipper.area(square), Clipper.area(offset.execute(callback)))

            // alone, the grown end survives
            offset.clear()
            offset.addPath(line, joinType, EndType.Polygon)
            assertTrue(Clipper.area(offset.execute(callback)) > 0)
        }
    }

    @Test
    fun offsetsNonNegativeInputKeepsRegion() {
        fun offset(
            paths: Paths64,
            joinType: JoinType,
            delta: Double,
            nonNegative: Boolean,
            arcTolerance: Double = 0.0
        ): Paths64 {
            val offset = ClipperOffset(2.0, arcTolerance)
            offset.nonNegativeInput = nonNegative
            offset.addPaths(paths, joinType, EndType.Polygon)
            return offset.execute(delta)
        }

        fun assertSameWithOption(paths: Paths64, delta: Double, arcTolerance: Double = 0.0) {
            assertEquals(
                offset(paths, JoinType.Round, delta, true, arcTolerance),
                offset(paths, JoinType.Round, delta, false, arcTolerance)
            )
        }

        // axis-aligned teeth and an integer delta make every crossing exact
        val comb = path(0, 0, 450, 0, 450, 300)
        for (x in 400L downTo 0L step 100L) comb.addAll(path(x, 300, x, 100, x - 50, 100, x - 50, 300))
        repeat(2) { comb.removeAt(comb.lastIndex) }
        val combAndHole = Paths64.of(comb, path(200, 15, 200, 85, 320, 85, 320, 55, 260, 55, 260, 15))
        assertTrue(
            Clipper.xor(
                offset(combAndHole, JoinType.Round, 10.0, true),
                offset(combAndHole, JoinType.Round, 10.0, false),
                FillRule.NonZero
            ).isEmpty()
        )

        // the bend's offset edges cross at (111.55, 123.1), unless arc steps beyond a quarter turn disable the crossing
        val bend = Paths64.of(path(0, 0, 200, 0, 200, 100, 100, 100, 70, 140, 0, 140))
        val crossed = offset(bend, JoinType.Round, 23.1, true)
        assertEquals(1, crossed.size)
        assertTrue(Point64(112, 123) in crossed[0])
        assertSameWithOption(bend, 23.1, 23.1)

        // each corner of the hole needs 11 units of its 15-unit edges, so two corners can't share one
        val narrowHole =
            Paths64.of(path(0, 0, 100, 0, 100, 100, 0, 100), path(40, 40, 40, 55, 55, 55, 55, 40))
        assertEquals(1, offset(narrowHole, JoinType.Round, 10.0, true).size)

        // a join with an edge reaching where doubles are coarser than a unit keeps its loop, as the sweep would round
        // that edge onto a crossing 123 units away
        val far = 3L shl 58
        val side = 4096L
        assertSameWithOption(
            Paths64.of(
                path(side, 0, 0, 0, -far, far, -far - side, far, -far - side, -side, side, -side)
            ),
            320.0
        )

        // a group of another join type keeps every group's concave loops
        fun withSquare(nonNegative: Boolean): Paths64 {
            val offset = ClipperOffset()
            offset.nonNegativeInput = nonNegative
            offset.addPaths(bend, JoinType.Round, EndType.Polygon)
            offset.addPath(path(500, 0, 600, 0, 600, 100, 500, 100), JoinType.Square, EndType.Polygon)
            return offset.execute(23.1)
        }
        assertEquals(withSquare(true), withSquare(false))

        // an edge too short to reach past its concave end, and a concave turn of more than 90 degrees, keep their loops
        assertSameWithOption(Paths64.of(path(5230, 3140, 5270, 3120, 3880, 4160, 2000, 0)), 474.5)
        assertSameWithOption(Paths64.of(path(297, 198, 269, 147, 287, 186, 250, 108)), 10.0)
    }

    @Test
    fun offsetsNearReversedConcaveJoins() {
        // shrinking a needle far past its width must leave nothing, whatever its tip joins add
        val needle = Paths64.of(path(0, 0, 100, 0, 50, 1))
        assertTrue(Clipper.inflatePaths(needle, -10000.0, JoinType.Bevel, EndType.Polygon).isEmpty())
        assertTrue(Clipper.inflatePaths(needle, -10000.0, JoinType.Miter, EndType.Polygon, 200.0).isEmpty())
        assertTrue(Clipper.inflatePaths(needle, -10000.0, JoinType.Round, EndType.Polygon, 2.0, 10000.0).isEmpty())

        // growing an outer far past the width of its needle-shaped hole must close the hole
        val needleHole = Paths64.of(
            path(-50000, -50000, 50000, -50000, 50000, 50000, -50000, 50000),
            path(0, -1000, 0, -999, 25, -1000)
        )
        assertEquals(1, Clipper.inflatePaths(needleHole, 10000.0, JoinType.Bevel, EndType.Polygon).size)

        // an exact reversal is not concave, so it keeps its round cap
        val flat = Clipper.inflatePaths(Paths64.of(path(6, 8, 9, 12, 0, 0)), 10.0, JoinType.Round, EndType.Polygon)
        assertEquals(1, flat.size)
        assertEquals(PointInPolygonResult.IsInside, Clipper.pointInPolygon(Point64(12, 16), flat[0]))
    }

    @Test
    fun offsetsArcStepsOutOfRange() {
        // so tight an arc tolerance on so large a delta needs more arc steps than an int holds
        for (paths in listOf(square, point)) {
            val offset = ClipperOffset(2.0, pow2(-26))
            offset.addPaths(paths, JoinType.Round, EndType.Polygon)
            assertRangeError(offset, offset.execute(pow2(33)))
        }
    }

    @Test
    fun offsetsDeltaOutOfRange() {
        val line = Paths64.of(path(0, 0, 1000, 0))

        fun assertRangeError(paths: Paths64, endType: EndType, execute: ClipperOffset.() -> Paths64) {
            val offset = ClipperOffset()
            offset.addPaths(paths, JoinType.Miter, endType)
            assertRangeError(offset, offset.execute())
        }

        // every delta entry point must report the same range error
        for (delta in doubleArrayOf(pow2(61), -pow2(61), Double.POSITIVE_INFINITY, Double.NaN)) {
            val always = DeltaCallback64 { _, _, _, _ -> delta }
            val start = DeltaCallback64 { _, _, j, _ -> if (j != 0) 10.0 else delta }
            val end = DeltaCallback64 { _, _, j, _ -> if (j != 0) delta else 10.0 }
            assertRangeError(square, EndType.Polygon) { execute(delta) }
            assertRangeError(square, EndType.Polygon) { execute(always) }
            assertRangeError(line, EndType.Butt) { execute(start) }
            assertRangeError(line, EndType.Butt) { execute(end) }
            assertRangeError(point, EndType.Polygon) { execute(always) }
        }

        // a delta in range with a large miter limit can still carry points past Long, or past MAX_COORD on either side
        for ((triangle, miterLimit) in listOf(
            path(0, -1, 8, 0, 0, 1) to 9.0,
            path(-12, 0, 12, 0, 0, 5) to 6.0,
            path(0, -1, 2, 0, 0, 1) to 3.0
        )) {
            val offset = ClipperOffset(miterLimit)
            offset.addPath(triangle, JoinType.Miter, EndType.Polygon)
            assertRangeError(offset, offset.execute(pow2(60)))
        }
    }

    @Test
    fun offsetsDeltaCallbackStopsAfterError() {
        // a group is dropped once a delta fails, so neither the rest of its path, its end cap nor its other paths ask
        val offset = ClipperOffset()
        offset.addPaths(Paths64.of(path(0, 0, 1000, 0, 1000, 1000), path(2000, 0)), JoinType.Miter, EndType.Butt)
        var calls = 0
        val solution = offset.execute { _, _, j, _ ->
            calls++
            if (j == 1) Double.NaN else 10.0
        }
        assertRangeError(offset, solution)
        assertEquals(2, calls)
    }

    @Test
    fun executeAfterDeltaCallbackThrows() {
        // ours, in place of executeAfterZCallbackThrows: a failed callback must leave nothing behind
        val offset = ClipperOffset()
        offset.addPaths(square, JoinType.Round, EndType.Polygon)
        assertFailsWith<IllegalStateException> {
            offset.execute { _, _, j, _ -> if (j == 2) throw IllegalStateException() else 10.0 }
        }
        offset.deltaCallback = null
        assertEquals(Clipper.inflatePaths(square, 10.0, JoinType.Round, EndType.Polygon), offset.execute(10.0))
    }

    @Test
    fun offsetsClampToRange() {
        val maxDelta = MAX_COORD - 255 // the largest double below 2^61
        var error = 0

        fun offset(
            paths: Paths64,
            joinType: JoinType,
            delta: Double,
            miterLimit: Double = 2.0,
            arcTolerance: Double = 0.0,
            callback: DeltaCallback64? = null
        ): Paths64 {
            val offset = ClipperOffset(miterLimit, arcTolerance)
            assertFalse(offset.clampToRange)
            offset.clampToRange = true
            offset.addPaths(paths, joinType, EndType.Polygon)
            val solution = if (callback != null) offset.execute(callback) else offset.execute(delta)
            error = offset.errorCode
            return solution
        }

        // so tight an arc tolerance on so large a delta takes 2^20 steps per circle, not more than an int holds
        for (paths in listOf(square, point)) {
            val solution = offset(paths, JoinType.Round, pow2(33), 2.0, pow2(-26))
            val sides = if (paths[0].size > 1) 4 * 1000 * pow2(33) else 0.0
            val expected = abs(Clipper.area(paths)) + sides + PI * pow2(66)
            assertEquals(0, error)
            assertEquals(1, solution.size)
            assertTrue(solution[0].size <= (1 shl 20) + 8)
            assertEquals(1.0, Clipper.area(solution) / expected, 1e-9)
        }

        // a delta from MAX_COORD up keeps its sign at the largest valid magnitude, and points past MAX_COORD saturate
        for (delta in doubleArrayOf(pow2(62), Double.POSITIVE_INFINITY)) {
            val limits = Rect64(-maxDelta, -maxDelta, MAX_COORD, MAX_COORD)
            assertBounds(limits, offset(square, JoinType.Miter, delta))
            assertEquals(0, error)
            assertBounds(limits, offset(square, JoinType.Miter, 0.0) { _, _, _, _ -> delta })
            assertEquals(0, error)
            assertTrue(offset(square, JoinType.Miter, -delta).isEmpty())
            assertEquals(0, error)
        }

        // a flat path grown by a callback keeps only what grew, and what grew past MAX_COORD saturates first
        val line = Paths64.of(path(MAX_COORD - 1536, 0, MAX_COORD - 512, 0))
        val grown = offset(line, JoinType.Round, 0.0) { _, _, _, _ -> 1024.0 }
        assertEquals(0, error)
        assertFalse(grown.isEmpty())
        assertEquals(MAX_COORD, Clipper.getBounds(grown).right)

        // a NaN delta has no magnitude to clamp
        assertTrue(offset(square, JoinType.Miter, Double.NaN).isEmpty())
        assertEquals(ClipperOffset.RANGE_ERROR, error)

        // miters past Long and past MAX_COORD saturate on whichever side they leave
        for ((triangle, miterLimit, left) in listOf(
            Triple(path(0, -1, 8, 0, 0, 1), 9.0, false),
            Triple(path(-12, 0, 12, 0, 0, 5), 6.0, true),
            Triple(path(0, -1, 2, 0, 0, 1), 3.0, false)
        )) {
            val bounds = Clipper.getBounds(offset(Paths64.of(triangle), JoinType.Miter, pow2(60), miterLimit))
            assertEquals(0, error)
            assertEquals(MAX_COORD, bounds.right)
            assertEquals(left, bounds.left == MIN_COORD)
        }

        // a circle that fits beside MAX_COORD keeps its shape, though its centre doesn't fit a double
        val atOrigin = offset(point, JoinType.Round, 16.0)
        assertEquals(
            Clipper.translatePaths(atOrigin, MAX_COORD - 32, 0L),
            offset(Paths64.of(path(MAX_COORD - 32, 0)), JoinType.Round, 16.0)
        )
        assertEquals(0, error)

        // a coordinate that needn't saturate is ellipse's, so -100 + 10.5 and -100 + the next double both round to -90
        for (radius in doubleArrayOf(10.5, 10.5.nextUp())) {
            val top = offset(Paths64.of(path(-100, MAX_COORD)), JoinType.Round, radius)
            assertEquals(-90, Clipper.getBounds(top).right)
            assertEquals(0, error)
        }

        // a point's circle saturates too, and ellipse's own step count for a coarse arc tolerance takes the same cap
        val circleBounds = Clipper.getBounds(offset(Paths64.of(path(1000, 0)), JoinType.Round, pow2(62)))
        assertEquals(MAX_COORD, circleBounds.right)
        assertEquals(0, error)
        val circle = offset(point, JoinType.Round, pow2(60), 2.0, pow2(60))
        assertEquals(0, error)
        assertEquals(1, circle.size)
        assertTrue(circle[0].size <= 1 shl 20)
        assertEquals(1.0, Clipper.area(circle) / (PI * pow2(120)), 1e-9)
    }

    @Test
    fun offsetsInputOutOfRange() {
        // clamping saturates input beyond MAX_COORD to the limit, so this is the result to expect from it
        val atLimit = ClipperOffset()
        atLimit.clampToRange = true
        atLimit.addPath(path(MAX_COORD, 0), JoinType.Round, EndType.Polygon)
        val expected = atLimit.execute(16.0)
        assertFalse(expected.isEmpty())

        // input beyond MAX_COORD fails, even a point that a negative delta leaves out
        val offset = ClipperOffset()
        offset.addPath(path(MAX_COORD + 1000, 0), JoinType.Round, EndType.Polygon)
        assertRangeError(offset, offset.execute(-16.0))

        // execute decides, so clamping set after addPaths applies, and clearing it fails again
        offset.clampToRange = true
        assertEquals(expected, offset.execute(16.0))
        assertEquals(0, offset.errorCode)
        offset.clampToRange = false
        assertRangeError(offset, offset.execute(16.0))
    }

    @Test
    fun offsetsEllipseStepsOutOfRange() {
        // at half a unit of accuracy, a circle of radius 2^60 needs 3.4e9 steps
        assertTrue(Clipper.ellipse(Point64(0, 0), pow2(60)).isEmpty())
        assertTrue(Clipper.ellipse(PointD(0, 0), Double.POSITIVE_INFINITY, 0.0, 4).isEmpty())

        // an integral ellipse's points must fit the coordinate range, and a tiny one must not divide by zero
        assertTrue(Clipper.ellipse(Point64(1023, 0), pow2(63) - 1024, 1.0, 4).isEmpty())
        assertTrue(Clipper.ellipse(Point64(0, 0), pow2(61), 1.0, 4).isEmpty())
        assertEquals(4, Clipper.ellipse(Point64(0, 0), pow2(61) - 256, 1.0, 4).size)
        assertTrue(Clipper.ellipse(Point64(0, 0), 1.0, pow2(61), 4).isEmpty())
        assertEquals(1, Clipper.ellipse(PointD(0, 0), 0.0625).size)

        // an arc tolerance as coarse as the delta leaves a point's circle to ellipse, and the offset reports its failure
        val offset = ClipperOffset(2.0, pow2(60))
        offset.addPaths(point, JoinType.Round, EndType.Polygon)
        assertRangeError(offset, offset.execute(pow2(60)))
    }

    @Test
    fun rectOpPlus() {
        fun assertSum(expected: Rect64, lhs: Rect64, rhs: Rect64) {
            assertEquals(expected.asPath(), Rect64.opAdd(lhs, rhs).asPath())
            assertEquals(expected.asPath(), Rect64.opAdd(rhs, lhs).asPath())
        }
        assertSum(Rect64(-1, -1, 10, 10), Clipper.InvalidRect64, Rect64(-1, -1, 10, 10))
        assertSum(Rect64(1, 1, 10, 10), Clipper.InvalidRect64, Rect64(1, 1, 10, 10))
        assertSum(Rect64(-1, -1, 1, 1), Rect64(0, 0, 1, 1), Rect64(-1, -1, 0, 0))
        assertSum(Rect64(-10, -10, 10, 10), Rect64(-10, -10, -1, -1), Rect64(1, 1, 10, 10))
    }
}
