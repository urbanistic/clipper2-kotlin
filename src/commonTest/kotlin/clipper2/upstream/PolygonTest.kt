package clipper2.upstream

import Clipper
import clipper2.ClipperFileIO
import clipper2.core.ClipType
import clipper2.core.FillRule
import clipper2.core.Paths64
import clipper2.core.Point64
import clipper2.engine.Clipper64
import clipper2.engine.PointInPolygonResult
import clipper2.engine.PolyTree64
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

class PolygonTest {
    /** The stored counts and areas are approximate; [clipper2.ReferenceTest] compares the exact results. */

    @Test
    fun multiplePolygons() = failsUntilStep(4) {
        for (test in ClipperFileIO.loadTestCases("Polygons.txt")) {
            val message = "in test ${test.testNum}"
            val clipper = clipperOf(test)
            val solution = Paths64()
            val solutionOpen = Paths64()
            clipper.execute(test.clipType!!, test.fillRule!!, solution, solutionOpen)
            val count = solution.size + solutionOpen.size
            val area = Clipper.area(solution).toLong()

            val tree = PolyTree64()
            clipperOf(test).execute(test.clipType, test.fillRule, tree, Paths64())
            // upstream ignores the open paths here as well, as Polygons.txt has none
            assertEquals(count, Clipper.polyTreeToPaths64(tree).size, message)
            assertEquals(area, tree.area().toLong(), message)

            if (test.count > 0) {
                assertTrue(abs(test.count - count) <= countTolerance(test.testNum), "$message: count $count")
            }
            if (test.area > 0) {
                assertTrue(abs(test.area - area) <= areaTolerance(test.testNum) * area, "$message: area $area")
            }
        }
    }

    private fun clipperOf(test: ClipperFileIO.TestCase) = Clipper64().apply {
        addSubjects(test.subj)
        addOpenSubjects(test.subj_open)
        addClips(test.clip)
    }

    private fun countTolerance(testNum: Int): Int {
        if (listOf(120, 121, 130, 138, 140, 148, 163, 165, 166, 167, 168, 172, 173, 175, 178, 180).contains(testNum)) {
            return 5
        } else if (testNum == 126) {
            return 3
        } else if (listOf(16, 27, 181).contains(testNum)) {
            return 2
        } else if (testNum >= 120 && testNum <= 184) {
            return 2
        } else if (listOf(23, 45, 87, 102, 111, 113, 191).contains(testNum)) {
            return 1
        } else {
            return 0
        }
    }

    /** As a fraction of the measured area */
    private fun areaTolerance(testNum: Int): Double {
        if (listOf(19, 22, 23, 24).contains(testNum)) {
            return 0.5
        } else if (testNum == 193) {
            return 0.2
        } else if (testNum == 63) {
            return 0.1
        } else if (testNum == 16) {
            return 0.075
        } else if (testNum == 26) {
            return 0.05
        } else if (listOf(15, 52, 53, 54, 59, 60, 64, 66, 117, 119, 184).contains(testNum)) {
            return 0.02
        } else {
            return 0.01
        }
    }

    @Test
    fun differenceClampsIntersectionToSegment() {
        // the lines of two edges cross just beyond the subject vertex at 6,6
        val subject = Paths64.of(Clipper.makePath(longArrayOf(6, 6, 8, 2, 2, 12, 3, 7, 12, 4)))
        val clip = Paths64.of(Clipper.makePath(longArrayOf(10, 3, 7, 12, 3, 1, 2, 11, 11, 2, 1, 8)))
        val solution = Clipper.difference(subject, clip, FillRule.EvenOdd)

        for (path in solution) {
            assertTrue(Clipper.isPositive(path))
        }
    }

    @Test
    fun unionKeepsIntersectionInScanbeam() {
        // the clip edge leaving -28785,-61 starts almost on the subject's flat edge, so
        // their intersection is computed just below the scanbeam, and clamping it used
        // to leave it 6 units before that vertex
        val subject = Paths64.of(Clipper.makePath(longArrayOf(-69425, 73, -33569, -35, -24000, -87)))
        val clip = Paths64.of(
            Clipper.makePath(longArrayOf(-3862, 183, -33569, -35, -28785, -61, -26393, -75, -24000, -87))
        )
        val solution = Clipper.union(subject, clip, FillRule.EvenOdd)

        assertEquals(1, solution.size)
        assertEquals(4, solution[0].size)
        assertEquals(2230933, Clipper.area(solution))
    }

    @Test
    fun collinearOnMacOs() { // #777
        val subject = Paths64()
        subject.add(Clipper.makePath(longArrayOf(0, -453054451, 0, -433253797, -455550000, 0)))
        subject.add(Clipper.makePath(longArrayOf(0, -433253797, 0, 0, -455550000, 0)))
        val clipper = Clipper64()
        clipper.preserveCollinear = false
        clipper.addSubjects(subject)
        val solution = Paths64()
        clipper.execute(ClipType.Union, FillRule.NonZero, solution)
        assertEquals(1, solution.size)
        assertEquals(3, solution[0].size)
        assertEquals(Clipper.isPositive(subject[0]), Clipper.isPositive(solution[0]))
    }

    @Test
    fun xorDivergingSharedEdges() = failsUntilStep(4) {
        // PolyClipping/Clipper2#13
        // the paths share edges that diverge at 33889,18931 by less than half a unit
        // for several scanbeams
        val subject = Paths64.of(
            Clipper.makePath(
                longArrayOf(
                    97513, 3213, 97542, 3449, 97548, 169199, 97559, 169465, 97626, 170263, 97663,
                    170547, 97747, 170984, 97915, 171671, 97999, 171956, 98156, 172387, 98420, 173010,
                    98536, 173254, 98766, 173674, 99129, 174259, 99290, 174494, 99585, 174873, 100292,
                    175675, 133417, 208800, 133586, 209021, 133442, 209203, 129002, 213655, 128782,
                    213824, 128600, 213682, 7772, 92854, 7604, 92634, 7752, 92446, 13507, 86686, 13738,
                    86509, 14008, 86472, 26760, 86465, 27036, 86453, 27811, 86385, 28080, 86349, 28535,
                    86262, 29186, 86101, 29446, 86025, 29917, 85856, 30530, 85596, 30783, 85475, 31229,
                    85228, 31842, 84841, 32182, 84600, 32810, 84072, 33032, 83862, 33342, 83530, 33958,
                    82797, 34128, 82575, 34408, 82159, 34675, 81711, 34805, 81471, 35000, 81054, 35259,
                    80418, 35352, 80157, 35483, 79709, 35634, 79071, 35688, 78786, 35750, 78289, 35820,
                    77190, 35816, 24593, 35807, 24353, 35739, 23457, 35684, 23032, 35633, 22770, 35468,
                    22076, 35370, 21745, 35176, 21200, 35042, 20881, 34747, 20272, 34566, 19941, 34037,
                    19135, 33889, 18931, 33621, 18600, 32723, 17588, 32698, 3608, 32710, 3376, 32737,
                    3177, 97246, 3177
                )
            )
        )
        val clip = Paths64.of(
            Clipper.makePath(
                longArrayOf(
                    97512, 3212, 97542, 3449, 97548, 169199, 97559, 169465, 97626, 170263, 97663,
                    170547, 97747, 170984, 97915, 171671, 97999, 171956, 98156, 172387, 98420, 173010,
                    98536, 173254, 98766, 173674, 99129, 174259, 99290, 174494, 99585, 174873, 100292,
                    175675, 133417, 208800, 133586, 209021, 133442, 209203, 129002, 213655, 128782,
                    213824, 128600, 213682, 7772, 92854, 7604, 92634, 7752, 92446, 13507, 86686, 13738,
                    86509, 14008, 86472, 26760, 86465, 27036, 86453, 27811, 86385, 28080, 86349, 28535,
                    86262, 29186, 86101, 29446, 86025, 29917, 85856, 30530, 85596, 30783, 85475, 31229,
                    85228, 31842, 84841, 32182, 84600, 32810, 84072, 33032, 83862, 33342, 83530, 33958,
                    82797, 34128, 82575, 34408, 82159, 34675, 81711, 34805, 81471, 35000, 81054, 35259,
                    80418, 35352, 80157, 35483, 79709, 35634, 79071, 35688, 78786, 35750, 78289, 35820,
                    77190, 35816, 24593, 35807, 24353, 35739, 23457, 35684, 23032, 35633, 22770, 35468,
                    22076, 35370, 21745, 35176, 21200, 35042, 20881, 34747, 20272, 34566, 19941, 34037,
                    19135, 33889, 18931, 33622, 18601, 33118, 18033, 33040, 17609, 33017, 3570, 33032,
                    3337, 33058, 3177, 97246, 3177
                )
            )
        )

        val solution = Clipper.xor(subject, clip, FillRule.EvenOdd)
        val swapped = Clipper.xor(clip, subject, FillRule.EvenOdd)
        assertFalse(solution.isEmpty())
        assertFalse(swapped.isEmpty())

        for (path in solution) {
            assertTrue(Clipper.isPositive(path))
        }
        for (path in swapped) {
            assertTrue(Clipper.isPositive(path))
        }

        assertEquals(Clipper.area(swapped), Clipper.area(solution))
    }

    @Test
    fun differenceRoundsIntersections() { // PolyClipping/Clipper2#13
        // the exact difference has an area of 3.27; truncating its intersection points
        // reversed the only contour to an area of -3.5
        val subject = Paths64.of(Clipper.makePath(longArrayOf(0, 10, 5, 2, 7, 1)))
        val clip = Paths64.of(Clipper.makePath(longArrayOf(3, 6, 6, 1, 11, 11)))
        val solution = Clipper.difference(subject, clip, FillRule.NonZero)

        assertEquals(1, solution.size)
        assertTrue(Clipper.isPositive(solution[0]))
        assertEquals(3.27, Clipper.area(solution), 1.0)
    }

    @Test
    fun reusedClipperMatchesFreshClipper() {
        // a clipper's working objects are released after each execute(), so executing
        // again on the same clipper must give the same results
        for (test in ClipperFileIO.loadTestCases("Polygons.txt").subList(0, 100)) {
            val reused = clipperOf(test)
            for (clipType in listOf(ClipType.Intersection, ClipType.Union, ClipType.Difference, ClipType.Xor)) {
                val message = "in test ${test.testNum} $clipType"
                val results = listOf(reused, clipperOf(test)).map { clipper ->
                    val closed = Paths64()
                    val open = Paths64()
                    clipper.execute(clipType, test.fillRule!!, closed, open)
                    "$closed $open"
                }
                assertEquals(results[1], results[0], message)
                val trees = listOf(reused, clipperOf(test)).map { clipper ->
                    val tree = PolyTree64()
                    val open = Paths64()
                    clipper.execute(clipType, test.fillRule!!, tree, open)
                    "${Clipper.polyTreeToPaths64(tree)} $open"
                }
                assertEquals(trees[1], trees[0], message)
            }
        }
    }

    @Test
    fun unionKeepsHoleBetweenTouchingContours() = failsUntilStep(4) {
        // #17
        // the subject's vertex at 8467159,-916142 lies 0.35 units right of the clip's
        // edge, so the output ring passed through it from both sides and crossed itself
        // there. The notch beyond the crossing was discarded as a twist.
        val subject = Paths64.of(
            Clipper.makePath(
                longArrayOf(
                    9035040, -1518829, 8467159, -916142, 3130000, 0, 3351655, 4512897, 2983653, 4903454,
                    -4290000, 1480000, 2860000, -7470000
                )
            )
        )
        val clip = Paths64.of(Clipper.makePath(longArrayOf(6864912, 5923282, -155381, 8234882, 9645694, -2166911)))
        val notch = Point64(4982938, 1198918)

        val solution = Clipper.union(subject, clip, FillRule.NonZero)
        assertEquals(2, solution.size)

        for (path in solution) {
            assertEquals(PointInPolygonResult.IsInside, Clipper.pointInPolygon(notch, path))
        }

        assertNotEquals(Clipper.isPositive(solution[0]), Clipper.isPositive(solution[1]))
    }

    @Test
    fun differenceKeepsCornerWhereRingsJoin() = failsUntilStep(4) {
        // the edges into 10,6 bound one filled region but belonged to different output
        // rings when they were joined near 14,8, so the ring ran straight from 68,35 to
        // 239,97 and dropped the 634.5 square units between them
        val subject = Paths64.of(
            Clipper.makePath(longArrayOf(239, 97, 10, 6, 148, 76)),
            Clipper.makePath(longArrayOf(93, 48, 86, 44, 0, 3, 19, 17))
        )
        val clip = Paths64.of(Clipper.makePath(longArrayOf(92, 48, 56, 48, 6, 0)))
        val solution = Clipper.difference(subject, clip, FillRule.Negative)

        assertEquals(1, solution.size)
        assertEquals(PointInPolygonResult.IsInside, Clipper.pointInPolygon(Point64(107, 47), solution[0]))
    }

    @Test
    fun unionKeepsHoleAroundIsland() = failsUntilStep(4) {
        // the notch of TestUnionKeepsHoleBetweenTouchingContours is again a twisted
        // loop, now with an island inside it, which used to stop the input from proving
        // the notch a hole
        val subject = Paths64.of(
            Clipper.makePath(
                longArrayOf(
                    9035040, -1518829, 8467159, -916142, 3130000, 0, 3351655, 4512897, 2983653, 4903454,
                    -4290000, 1480000, 2860000, -7470000
                )
            ),
            Clipper.makePath(longArrayOf(4950453, 1244003, 4855102, 1105348, 4910564, 1067208, 5005915, 1205863))
        )
        val clip = Paths64.of(Clipper.makePath(longArrayOf(6864912, 5923282, -155381, 8234882, 9645694, -2166911)))
        val solution = Clipper.union(subject, clip, FillRule.NonZero)

        assertEquals(0, winding(solution, Point64(4000000, 1000000)))
        assertEquals(1, winding(solution, Point64(4930000, 1150000)))
    }

    @Test
    fun unionKeepsThinLobe() = failsUntilStep(4) {
        // the crossing rounds onto a vertex beside it, leaving one lobe a triangle
        // about 140 long and 1.4 wide that two close vertices made look like an
        // artefact
        val subject = Paths64.of(
            Clipper.makePath(longArrayOf(4983885, 1171476, 4983984, 1171376, 4983788, 1171580, 4983894, 1171485))
        )
        val solution = Clipper.union(subject, FillRule.NonZero)

        assertEquals(1, winding(solution, Point64(4983888, 1171474)))
    }
}
