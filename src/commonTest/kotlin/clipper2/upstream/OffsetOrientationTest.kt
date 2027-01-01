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
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class OffsetOrientationTest {
    @Test
    fun offsettingOrientation1() = failsUntilStep(5) {
        val subject = Paths64.of(Clipper.makePath(intArrayOf(0, 0, 0, 5, 5, 5, 5, 0)))

        val solution = Clipper.inflatePaths(subject, 1.0, JoinType.Round, EndType.Polygon)

        assertEquals(1, solution.size)
        // when offsetting, output orientation is positive whatever the input's
        // orientation
        assertFalse(Clipper.isPositive(subject[0]))
        assertTrue(Clipper.isPositive(solution[0]))
    }

    @Test
    fun offsettingOrientation2() = failsUntilStep(5) {
        val s1 = Clipper.makePath(intArrayOf(20, 220, 280, 220, 280, 280, 20, 280))
        val s2 = Clipper.makePath(intArrayOf(0, 200, 0, 300, 300, 300, 300, 200))
        val subject = Paths64.of(s1, s2)

        val co = ClipperOffset()
        co.reverseSolution = true
        co.addPaths(subject, JoinType.Round, EndType.Polygon)

        val solution = Paths64()
        co.execute(5.0, solution)

        assertEquals(2, solution.size)
        /*
         * When offsetting, output orientation is positive EXCEPT when
         * ReverseSolution == true. However, input path ORDER may not match output path
         * order. For example, order will change whenever inner paths (holes) are
         * defined before their container outer paths (as above). And when offsetting
         * multiple outer paths, their order will likely change too. Due to the
         * sweep-line algorithm used, paths with larger Y coordinates will likely be
         * listed first.
         */
        assertFalse(Clipper.isPositive(solution[0]))
    }

    @Test
    fun offsettingOrientation3() = failsUntilStep(5) {
        // PolyClipping/Clipper2#13
        // a stray negative sliver lower than the outer path must not reverse the group
        val sliver = Clipper.makePath(longArrayOf(33621, 18600, 33889, 18931, 33622, 18601, 33118, 18033))
        val outer = Clipper.makePath(
            longArrayOf(
                33058, 3177, 33032, 3337, 33017, 3570, 33040, 17609, 33118, 18033, 32723, 17588,
                32698, 3608, 32710, 3376, 32737, 3177
            )
        )

        val solution = Clipper.inflatePaths(Paths64.of(sliver, outer), -8.0, JoinType.Round, EndType.Polygon)

        assertEquals(1, solution.size)
        // the sliver is a hole, so the result is the outer path's own inward offset
        assertEquals(
            Clipper.area(
                Clipper.inflatePaths(Paths64.of(outer), -8.0, JoinType.Round, EndType.Polygon)
            ),
            Clipper.area(solution)
        )
    }

    @Test
    fun offsettingOrientation4() = failsUntilStep(5) {
        // a group holding only holes takes its orientation from the outer in another
        // group
        val outer = Clipper.makePath(longArrayOf(0, 0, 300, 0, 300, 300, 0, 300))
        val hole = Clipper.makePath(longArrayOf(100, 100, 100, 200, 200, 200, 200, 100))

        for (mirror in 0 until 2) {
            for (outerFirst in listOf(true, false)) {
                val co = ClipperOffset()
                co.addPath(if (outerFirst) outer else hole, JoinType.Miter, EndType.Polygon)
                co.addPath(if (outerFirst) hole else outer, JoinType.Miter, EndType.Polygon)
                val solution = Paths64()
                co.execute(10.0, solution)
                assertEquals(320 * 320 - 80 * 80, Clipper.area(solution))
            }

            outer.reverse()
            hole.reverse()
        }
    }

    @Test
    fun offsettingOrientation5() = failsUntilStep(5) {
        // a group wound against another is its own outer, unless it lies inside that
        // group's outer
        val outer = makeSquare(0, 0, 1000, false)
        val disjoint = makeSquare(2000, 0, 100, true)
        val hole = makeSquare(400, 400, 200, true)

        for (outerFirst in listOf(true, false)) {
            val withDisjoint = if (outerFirst) Paths64.of(outer, disjoint) else Paths64.of(disjoint, outer)
            val withHole = if (outerFirst) Paths64.of(outer, hole) else Paths64.of(hole, outer)

            assertEquals(listOf(14308.0, 1040308.0), offsetAreas(withDisjoint, 10.0))
            assertEquals(listOf(6400.0, 960400.0), offsetAreas(withDisjoint, -10.0))
            assertEquals(listOf(-32400.0, 1040308.0), offsetAreas(withHole, 10.0))
            assertEquals(listOf(-48308.0, 960400.0), offsetAreas(withHole, -10.0))
        }
    }

    @Test
    fun offsettingOrientation6() = failsUntilStep(5) {
        // the innermost enclosing path decides, so a group inside another group's hole
        // is an island
        val chain =
            listOf(makeSquare(0, 0, 1000, false), makeSquare(200, 200, 500, true), makeSquare(300, 300, 100, false))
        val orders =
            listOf(listOf(0, 1, 2), listOf(0, 2, 1), listOf(1, 0, 2), listOf(1, 2, 0), listOf(2, 0, 1), listOf(2, 1, 0))

        for (order in orders) {
            val groups = Paths64.of(chain[order[0]], chain[order[1]], chain[order[2]])
            assertEquals(listOf(-230400.0, 14308.0, 1040308.0), offsetAreas(groups, 10.0), order.toString())
        }
    }

    @Test
    fun offsettingOrientation7() = failsUntilStep(5) {
        // separate groups behave like one group when their paths' roles are unambiguous
        val outer = makeSquare(0, 0, 1000, false)
        val ringHole = makeSquare(500, 500, 400, true)
        val touching = makeSquare(0, 400, 200, true) // first vertex on the outer's edge
        val inscribed = Clipper.makePath(longArrayOf(0, 500, 500, 1000, 1000, 500, 500, 0))
        val island = makeSquare(600, 600, 100, false)
        val hole = makeSquare(100, 100, 100, true)

        assertEquals(oneGroupAreas(Paths64.of(outer, touching), 10.0), offsetAreas(Paths64.of(touching, outer), 10.0))
        assertEquals(oneGroupAreas(Paths64.of(outer, inscribed), 10.0), offsetAreas(Paths64.of(inscribed, outer), 10.0))

        // a group of an outer and its hole encloses an island in the hole and a hole in
        // the ring
        val co = ClipperOffset()
        co.addPath(island, JoinType.Round, EndType.Polygon)
        co.addPath(hole, JoinType.Round, EndType.Polygon)
        co.addPaths(Paths64.of(outer, ringHole), JoinType.Round, EndType.Polygon)
        val solution = Paths64()
        co.execute(10.0, solution)
        assertEquals(oneGroupAreas(Paths64.of(outer, ringHole, island, hole), 10.0), sortedAreas(solution))

        // the hole lies in an outer and in another group's hole of the same area, and
        // the outer decides
        val frame = makeSquare(-500, -500, 2000, false)
        val frameHole = makeSquare(0, 0, 1000, true)

        for (outerFirst in listOf(true, false)) {
            val tie = ClipperOffset()
            tie.addPath(hole, JoinType.Round, EndType.Polygon)
            if (outerFirst) {
                tie.addPath(outer, JoinType.Round, EndType.Polygon)
            }
            tie.addPaths(Paths64.of(frame, frameHole), JoinType.Round, EndType.Polygon)
            if (!outerFirst) {
                tie.addPath(outer, JoinType.Round, EndType.Polygon)
            }
            tie.execute(10.0, solution)
            assertEquals(oneGroupAreas(Paths64.of(frame, frameHole, outer, hole), 10.0), sortedAreas(solution))
        }
    }

    @Test
    fun offsettingOrientation8() = failsUntilStep(5) {
        // a container with many collinear vertices is searched through an index of its
        // edges
        val corners = Clipper.makePath(longArrayOf(0, 0, 1000, 0, 1000, 400, 400, 400, 400, 1000, 0, 1000))
        val lShape = Path64()

        for (i in 0 until corners.size) {
            val a = corners[i]
            val b = corners[(i + 1) % corners.size]
            val steps = (abs(b.x - a.x) + abs(b.y - a.y)) / 50

            for (k in 0 until steps) {
                lShape.add(Point64(a.x + (b.x - a.x) * k / steps, a.y + (b.y - a.y) * k / steps))
            }
        }

        assertTrue(lShape.size >= 64)
        val inArm = makeSquare(100, 100, 100, true)
        val touching = makeSquare(0, 500, 100, true) // first vertex on an edge's vertex
        val inNotch = makeSquare(600, 600, 100, true) // inside the bounds only
        val notchOuter = makeSquare(600, 600, 100, false)

        for (delta in doubleArrayOf(10.0, -10.0)) {
            assertEquals(
                oneGroupAreas(Paths64.of(lShape, inArm, touching, notchOuter), delta),
                offsetAreas(Paths64.of(inNotch, inArm, touching, lShape), delta)
            )
        }
    }

    @Test
    fun offsettingStrayHoles() = failsUntilStep(5) {
        // a hole that no outer encloses contributes nothing, not even the loops of its
        // concave joins
        val outer = makeSquare(0, 0, 100, false)
        val stray = makeSquare(500, 500, 50, true)
        val cwOuter = makeSquare(0, 0, 100, true)
        val ccwStray = makeSquare(500, 500, 50, false)

        for (joinType in listOf(JoinType.Miter, JoinType.Round)) {
            for (delta in doubleArrayOf(10.0, -10.0)) {
                assertEquals(
                    Clipper.inflatePaths(Paths64.of(outer), delta, joinType, EndType.Polygon),
                    Clipper.inflatePaths(Paths64.of(outer, stray), delta, joinType, EndType.Polygon)
                )
                assertEquals(
                    Clipper.inflatePaths(Paths64.of(cwOuter), delta, joinType, EndType.Polygon),
                    Clipper.inflatePaths(Paths64.of(cwOuter, ccwStray), delta, joinType, EndType.Polygon)
                )
            }
        }

        // a hole around another group's island is still stray, since none of its
        // vertices is inside an outer
        val farOuter = makeSquare(0, 0, 1000, false)
        val around = makeSquare(2000, 0, 300, true)
        val island = makeSquare(2100, 100, 50, false)
        val co = ClipperOffset()
        co.addPath(island, JoinType.Round, EndType.Polygon)
        co.addPaths(Paths64.of(farOuter, around), JoinType.Round, EndType.Polygon)
        val solution = Paths64()
        co.execute(10.0, solution)
        assertEquals(
            Clipper.inflatePaths(Paths64.of(farOuter, island), 10.0, JoinType.Round, EndType.Polygon), solution
        )

        // a hole poking out of its outer still cuts it
        val poking = makeSquare(80, 40, 40, true)
        assertTrue(
            Clipper.area(Clipper.inflatePaths(Paths64.of(outer, poking), 10.0, JoinType.Miter, EndType.Polygon)) <
                120 * 120
        )

        // round joins keep the loops of its concave corners too, since NonNegativeInput
        // is off by default
        val rounded = Clipper.inflatePaths(Paths64.of(outer, poking), 10.0, JoinType.Round, EndType.Polygon)
        assertEquals(1, rounded.size)
        assertEquals(PointInPolygonResult.IsInside, Clipper.pointInPolygon(Point64(115, 45), rounded[0]))
    }

    @Test
    fun offsettingStrayHoleDoesNotOrient() = failsUntilStep(5) {
        // the stray strip crosses the middle square without enclosing any of its
        // vertices, so it must not decide that the small square inside it is an island
        // rather than the middle square's hole
        val farOuter = makeSquare(5000, 5000, 10000, false)
        val strip = Clipper.makePath(longArrayOf(-100, 600, 1100, 600, 1100, 400, -100, 400))
        val middle = makeSquare(0, 0, 1000, false)
        val hole = makeSquare(450, 450, 100, true)

        for (mirror in 0 until 2) {
            for (delta in doubleArrayOf(0.0, 10.0, -10.0)) {
                assertEquals(
                    offsetGroups(listOf(Paths64.of(farOuter), Paths64.of(middle), Paths64.of(hole)), delta),
                    offsetGroups(listOf(Paths64.of(farOuter, strip), Paths64.of(middle), Paths64.of(hole)), delta)
                )
            }

            for (path in listOf(farOuter, strip, middle, hole)) {
                path.reverse()
            }
        }
    }

    @Test
    fun offsettingStrayHoleChain() = failsUntilStep(5) {
        // each strip is stray only once the hole beside the previous strip is known to
        // be a hole, so the whole chain must settle, however long
        for (mirror in listOf(false, true)) {
            val withStrips = mutableListOf<Paths64>()
            val withoutStrips = mutableListOf<Paths64>()
            val farOuter = makeSquare(-300000000, -50000000, 100000000, mirror)
            withStrips.add(Paths64.of(farOuter))
            withoutStrips.add(Paths64.of(farOuter))
            var stripGroup = 0
            var size = 10_000_000L

            for (i in 1L..6L) {
                val x = i * 300000000
                val strip = Clipper.makePath(
                    longArrayOf(
                        x - size * 6 / 10, -size / 10, x + size * 6 / 10, -size / 10, x + size * 6 / 10,
                        size / 10, x - size * 6 / 10, size / 10
                    )
                )
                if (!mirror) {
                    strip.reverse()
                }

                val small = makeSquare(x - size / 20, -size / 20, size / 10, !mirror)
                val middle = makeSquare(x - size / 2, -size / 2, size, mirror)
                // the strip sits in the group of the previous level's small square
                withStrips[stripGroup].add(strip)
                stripGroup = withStrips.size
                withStrips.add(Paths64.of(small))
                withStrips.add(Paths64.of(middle))
                withoutStrips.add(Paths64.of(small))
                withoutStrips.add(Paths64.of(middle))
                size /= 10
            }

            for (delta in doubleArrayOf(0.0, 10.0, -10.0)) {
                assertEquals(offsetGroups(withoutStrips, delta), offsetGroups(withStrips, delta))
            }
        }
    }

    @Test
    fun offsettingHoleSizesCompareExactly() {
        // area() rounds both of these, and a hole compared as larger than its outer was
        // dropped as stray
        val farOuter = makeSquare(-300000000, -300000000, 200000000, false)
        val outer = Clipper.makePath(
            longArrayOf(
                7786030, 124989629, 13919251, 42104456, 167208900, 68570499, 199121929, 96243643,
                185340413, 198615010, 66854563, 174207781
            )
        )
        val coincident = Clipper.reversePath(outer)

        // a thin outer and a thin hole strictly inside it, whose areas are exactly 36
        // and 16
        val thinOuter = Clipper.makePath(
            longArrayOf(-310414360, -251832566, 13677104, 72258904, 337768562, 396350368, 13677098, 72258898)
        )
        val thinHole = Clipper.makePath(
            longArrayOf(13677099, 72258899, 229738075, 288319879, 13677103, 72258903, -202383873, -143802077)
        )
        val smallOuter = makeSquare(-1000000, -1000000, 100000, false)

        for (delta in doubleArrayOf(0.0, 10.0, -10.0)) {
            assertEquals(
                offsetGroups(listOf(Paths64.of(farOuter), Paths64.of(outer, coincident)), delta),
                offsetGroups(listOf(Paths64.of(farOuter, outer, coincident)), delta)
            )
            assertEquals(
                offsetGroups(listOf(Paths64.of(smallOuter), Paths64.of(thinOuter, thinHole)), delta),
                offsetGroups(listOf(Paths64.of(smallOuter, thinOuter, thinHole)), delta)
            )
        }
    }

    @Test
    fun offsettingZeroDeltaNormalizes() = failsUntilStep(5) {
        // a zero delta is insignificant like any other below half a unit, so it
        // normalizes the winding too
        val square = Paths64.of(makeSquare(0, 0, 100, true))
        val solution = Clipper.inflatePaths(square, 0.0, JoinType.Miter, EndType.Polygon)
        assertEquals(Clipper.inflatePaths(square, 0.3, JoinType.Miter, EndType.Polygon), solution)
        assertEquals(100 * 100, Clipper.area(solution))

        val squareD = PathsD()
        squareD.add(Clipper.makePath(doubleArrayOf(0.0, 0.0, 0.0, 1.0, 1.0, 1.0, 1.0, 0.0)))
        val solutionD = Clipper.inflatePaths(squareD, 0.0, JoinType.Miter, EndType.Polygon, 2.0, 2)
        assertEquals(Clipper.inflatePaths(squareD, 0.003, JoinType.Miter, EndType.Polygon, 2.0, 2), solutionD)
        assertEquals(1, Clipper.area(solutionD), 1e-15)
    }

    private fun makeSquare(left: Long, top: Long, size: Long, clockwise: Boolean): Path64 {
        val result = Clipper.makePath(
            longArrayOf(left, top, left + size, top, left + size, top + size, left, top + size)
        )
        if (clockwise) {
            result.reverse()
        }
        return result
    }

    private fun sortedAreas(paths: Paths64): List<Double> = paths.map { Clipper.area(it) }.sorted()

    /**
     * Offsets every path as a group of its own.
     */

    private fun offsetAreas(groups: Paths64, delta: Double): List<Double> {
        val co = ClipperOffset()
        for (path in groups) {
            co.addPath(path, JoinType.Round, EndType.Polygon)
        }
        val solution = Paths64()
        co.execute(delta, solution)
        return sortedAreas(solution)
    }

    /**
     * Offsets all the paths as one group.
     */

    private fun oneGroupAreas(paths: Paths64, delta: Double): List<Double> {
        return sortedAreas(Clipper.inflatePaths(paths, delta, JoinType.Round, EndType.Polygon))
    }

    private fun offsetGroups(groups: List<Paths64>, delta: Double): Paths64 {
        val co = ClipperOffset()
        for (group in groups) {
            co.addPaths(group, JoinType.Miter, EndType.Polygon)
        }
        val solution = Paths64()
        co.execute(delta, solution)
        return solution
    }
}
