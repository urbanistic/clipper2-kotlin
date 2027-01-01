package clipper2.upstream

import Clipper
import clipper2.ClipperFileIO
import clipper2.core.ClipType
import clipper2.core.FillRule
import clipper2.core.Path64
import clipper2.core.Paths64
import clipper2.core.Point64
import clipper2.core.Rect64
import clipper2.engine.Clipper64
import clipper2.engine.PointInPolygonResult
import clipper2.engine.PolyPath64
import clipper2.engine.PolyTree64
import clipper2.offset.ClipperOffset
import clipper2.offset.EndType
import clipper2.offset.JoinType
import kotlin.math.abs
import kotlin.math.max
import kotlin.random.Random
import kotlin.test.Ignore
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** The tests of C++ Clipper2 that Clipper2-java doesn't have, or has in another form. */
class CppTest {
    private val maxCoord = Long.MAX_VALUE shr 2

    private fun makePath(vararg xy: Long) = Clipper.makePath(xy)

    private fun point(x: Int, y: Int) = Point64(x.toLong(), y.toLong())

    private fun pathsOf(vararg paths: Path64) = Paths64.of(*paths)

    private operator fun Paths64.plus(other: Paths64) = Paths64.of(*(toTypedArray() + other.toTypedArray()))

    private fun polytree(
        clipType: ClipType,
        fillRule: FillRule,
        subject: Paths64,
        clip: Paths64 = Paths64()
    ): PolyTree64 {
        val clipper = Clipper64()
        clipper.addSubjects(subject)
        clipper.addClips(clip)
        val tree = PolyTree64()
        assertTrue(clipper.execute(clipType, fillRule, tree), "execute failed")
        return tree
    }

    private fun containsPoint(tree: PolyPath64, pt: Point64): Boolean {
        fun count(node: PolyPath64): Int = node.children.sumOf {
            val child = it as PolyPath64
            val inside = Clipper.pointInPolygon(pt, child.polygon!!) != PointInPolygonResult.IsOutside
            count(child) + (
                if (!inside) {
                    0
                } else if (child.isHole) {
                    -1
                } else {
                    1
                }
                )
        }
        val count = count(tree)
        assertTrue(count >= 0, "$pt is in more holes than outers")
        return count != 0
    }

    private fun containsItsChildren(node: PolyPath64): Boolean = node.children.all { child ->
        val polygon = (child as PolyPath64).polygon!!
        // a vertex on the edge says nothing, as in Path2ContainsPath1
        val parent = node.polygon
        (
            parent == null ||
                polygon.count {
                    Clipper.pointInPolygon(it, parent) == PointInPolygonResult.IsOutside
                } <= 1
            ) &&
            containsItsChildren(child)
    }

    /** The points of each path in order, and the paths in order, whatever the start and direction of a ring. */
    private fun sortedVertexSets(paths: Paths64) =
        paths.map { path -> path.map { "${it.x},${it.y}" }.sorted().toString() }.sorted().toString()

    @Test
    fun multipleLines() {
        val tests = ClipperFileIO.loadTestCases("Lines.txt")
        assertTrue(tests.size >= 16)
        for (test in tests) {
            val message = "in test ${test.testNum}"
            val clipper = Clipper64()
            clipper.addSubjects(test.subj)
            clipper.addOpenSubjects(test.subj_open)
            clipper.addClips(test.clip)
            val solution = Paths64()
            val solutionOpen = Paths64()
            assertTrue(clipper.execute(test.clipType!!, test.fillRule!!, solution, solutionOpen), message)
            if (test.testNum == 1) {
                assertEquals(1, solution.size)
                assertEquals(6, solution[0].size)
                assertTrue(Clipper.isPositive(solution[0]))
                assertEquals(1, solutionOpen.size)
                assertEquals(2, solutionOpen[0].size)
                // expect the vertex closest to the start of the input path
                assertEquals(6, solutionOpen[0][0].y)
            } else {
                val difference = abs(solution.size + solutionOpen.size - test.count)
                assertTrue(difference <= 8, message)
                assertTrue(test.count == 0 || difference <= 0.1 * test.count, message)
            }
        }
    }

    @Test
    fun randomPaths() {
        // other random numbers than C++, as its engine depends on the compiler
        val random = Random(42)

        fun randomPaths(minCount: Int, complexity: Int) = Paths64().apply {
            repeat(random.nextInt(minCount, complexity + 1)) {
                val path = Path64()
                repeat(random.nextInt(0, complexity + 1)) {
                    val last = path.lastOrNull()
                    path.add(
                        if (last == null) {
                            point(
                                random.nextInt(-complexity, complexity * 2 + 1),
                                random.nextInt(
                                    -complexity,
                                    complexity * 2 + 1
                                )
                            )
                        } else {
                            Point64(last.x + random.nextInt(-5, 6), last.y + random.nextInt(-5, 6))
                        }
                    )
                }
                add(path)
            }
        }
        for (i in 0 until 300) {
            val complexity = max(1, i / 10)
            val subject = randomPaths(1, complexity)
            val subjectOpen = randomPaths(0, complexity)
            val clip = randomPaths(0, complexity)
            val clipType = ClipType.entries[random.nextInt(0, 5)]
            val fillRule = FillRule.entries[random.nextInt(0, 4)]
            val (forPaths, forTree) = List(2) {
                Clipper64().apply {
                    addSubjects(subject)
                    addOpenSubjects(subjectOpen)
                    addClips(clip)
                }
            }
            val solution = Paths64()
            forPaths.execute(clipType, fillRule, solution, Paths64())
            val tree = PolyTree64()
            forTree.execute(clipType, fillRule, tree, Paths64())
            assertEquals(
                Clipper.area(solution), Clipper.area(Clipper.polyTreeToPaths64(tree)), "$i $clipType $fillRule"
            )
        }
    }

    @Test
    fun negativeOrientation() {
        val subjects = pathsOf(makePath(0, 0, 0, 100, 100, 100, 100, 0), makePath(10, 10, 10, 110, 110, 110, 110, 10))
        val clips = pathsOf(makePath(50, 50, 50, 150, 150, 150, 150, 50))
        for (path in subjects + clips) assertFalse(Clipper.isPositive(path))
        val solution = Clipper.union(subjects, clips, FillRule.Negative)
        assertEquals(1, solution.size)
        assertEquals(12, solution[0].size)
    }

    @Test
    fun trimCollinear() {
        val output1 = Clipper.trimCollinear(
            makePath(10, 10, 10, 10, 50, 10, 100, 10, 100, 100, 10, 100, 10, 10, 20, 10), false
        )
        assertEquals(4, output1.size)
        val output2 = Clipper.trimCollinear(makePath(10, 10, 10, 10, 100, 10, 100, 100, 10, 100, 10, 10, 10, 10), true)
        assertEquals(5, output2.size)
        val output3 = Clipper.trimCollinear(
            makePath(
                10, 10, 10, 50, 10, 10, 50, 10, 50, 50, 50, 10, 70, 10, 70, 50, 70, 10,
                50, 10, 100, 10, 100, 50, 100, 10
            )
        )
        assertEquals(0, output3.size)
        val output4 = Clipper.trimCollinear(
            makePath(2, 3, 3, 4, 4, 4, 4, 5, 7, 5, 8, 4, 8, 3, 9, 3, 8, 3, 7, 3, 6, 3, 5, 3, 4, 3, 3, 3, 2, 3)
        )
        assertEquals(7, output4.size)
        assertEquals(-9, Clipper.area(output4).toInt())
        assertEquals(output4, Clipper.trimCollinear(output4))
    }

    @Test
    fun simplifyPath() = failsUntilStep(5) {
        val path = makePath(0, 0, 1, 1, 0, 20, 0, 21, 1, 40, 0, 41, 0, 60, 0, 61, 0, 80, 1, 81, 0, 100)
        assertEquals(makePath(0, 0, 0, 100), Clipper.simplifyPath(path, 2.0, isClosedPath = false))
    }

    @Test
    fun rectClipOrientation() = failsUntilStep(5) {
        // #864
        val subject = makePath(375, 1680, 1915, 4716, 5943, 586, 3987, 152)
        val solution = Clipper.executeRectClip(Rect64(1222, 1323, 3247, 3348), pathsOf(subject))
        assertEquals(1, solution.size)
        assertEquals(Clipper.isPositive(subject), Clipper.isPositive(solution[0]))
    }

    @Test
    fun offsets() {
        for (test in ClipperFileIO.loadTestCases("Offsets.txt")) {
            val offset = ClipperOffset()
            offset.addPaths(test.subj, JoinType.Round, EndType.Polygon)
            val outputs = Paths64()
            offset.execute(1.0, outputs)
            // there should be exactly one exterior path
            val positive = outputs.count { Clipper.isPositive(it) }
            assertEquals(1, if (Clipper.area(outputs) > 0) positive else outputs.size - positive)
        }
    }

    @Test
    fun offsets5() { // modified from #593 (tests offset clean up)
        val subject = pathsOf(
            makePath(
                524, 1483, 524, 2711, 610, 2744, 693, 2782, 773, 2825, 852, 2872, 927, 2924, 999, 2980,
                1068, 3040, 1133, 3103, 1195, 3171, 1252, 3242, 1305, 3316, 1354, 3394, 1398, 3473,
                1437, 3556, 1472, 3640, 1502, 3727, 1526, 3815, 1546, 3904, 1560, 3994, 1569, 4085,
                1573, 4176, 1571, 4267, 1564, 4358, 1552, 4449, 1535, 4539, 1512, 4627, 1485, 4714,
                1452, 4799, 1414, 4883, 1372, 4964, 1325, 5042, 1274, 5117, 1218, 5190, 1158, 5259,
                1094, 5324, 1027, 5386, 956, 5443, 882, 5497, 805, 5546, 725, 5590, 643, 5630, 559,
                5665, 524, 5677, 524, 6906, 610, 6939, 693, 6977, 773, 7019, 852, 7066, 927, 7118, 999,
                7174, 1068, 7234, 1133, 7298, 1195, 7365, 1252, 7436, 1305, 7511, 1354, 7588, 1398,
                7668, 1437, 7750, 1472, 7835, 1502, 7921, 1526, 8009, 1546, 8098, 1560, 8188, 1569,
                8279, 1573, 8370, 1571, 8462, 1564, 8553, 1552, 8643, 1535, 8733, 1512, 8821, 1485,
                8908, 1452, 8994, 1414, 9077, 1372, 9158, 1325, 9236, 1274, 9312, 1218, 9384, 1158,
                9453, 1094, 9518, 1027, 9580, 956, 9638, 882, 9691, 805, 9740, 725, 9784, 643, 9824,
                559, 9859, 524, 9872, 524, 11100, 610, 11133, 693, 11171, 773, 11213, 852, 11261, 927,
                11312, 999, 11368, 1068, 11428, 1133, 11492, 1195, 11560, 1252, 11631, 1305, 11705,
                1354, 11782, 1398, 11862, 1437, 11945, 1472, 12029, 1502, 12115, 1526, 12203, 1546,
                12293, 1560, 12383, 1569, 12474, 1573, 12565, 1571, 12656, 1564, 12747, 1552, 12838,
                1535, 12927, 1512, 13016, 1485, 13103, 1452, 13188, 1414, 13271, 1372, 13352, 1325,
                13431, 1274, 13506, 1218, 13578, 1158, 13647, 1094, 13713, 1027, 13774, 956, 13832, 882,
                13885, 805, 13934, 725, 13979, 643, 14019, 559, 14053, 524, 14066, 524, 15295, 610,
                15327, 693, 15365, 773, 15408, 852, 15455, 927, 15507, 999, 15563, 1068, 15623, 1133,
                15687, 1195, 15754, 1252, 15825, 1305, 15899, 1354, 15977, 1398, 16057, 1437, 16139,
                1472, 16223, 1502, 16310, 1526, 16398, 1546, 16487, 1560, 16577, 1569, 16668, 1573,
                16759, 1571, 16850, 1564, 16942, 1552, 17032, 1535, 17122, 1512, 17210, 1485, 17297,
                1452, 17382, 1414, 17466, 1372, 17547, 1325, 17625, 1274, 17700, 1218, 17773, 1158,
                17842, 1094, 17907, 1027, 17969, 956, 18026, 882, 18080, 805, 18129, 725, 18173, 643,
                18213, 559, 18248, 524, 18260, 524, 19489, 610, 19522, 693, 19560, 773, 19602, 852,
                19649, 927, 19701, 999, 19757, 1068, 19817, 1133, 19881, 1195, 19948, 1252, 20019, 1305,
                20094, 1354, 20171, 1398, 20251, 1437, 20333, 1472, 20418, 1502, 20504, 1526, 20592,
                1546, 20681, 1560, 20771, 1569, 20862, 1573, 20954, 1571, 21045, 1564, 21136, 1552,
                21226, 1535, 21316, 1512, 21404, 1485, 21492, 1452, 21577, 1414, 21660, 1372, 21741,
                1325, 21819, 1274, 21895, 1218, 21967, 1158, 22036, 1094, 22101, 1027, 22163, 956,
                22221, 882, 22274, 805, 22323, 725, 22368, 643, 22407, 559, 22442, 524, 22455, 524,
                23683, 610, 23716, 693, 23754, 773, 23797, 852, 23844, 927, 23895, 999, 23951, 1068,
                24011, 1133, 24075, 1195, 24143, 1252, 24214, 1305, 24288, 1354, 24365, 1398, 24445,
                1437, 24528, 1472, 24612, 1502, 24698, 1526, 24786, 1546, 24876, 1560, 24966, 1569,
                25057, 1573, 25148, 1571, 25239, 1564, 25330, 1552, 25421, 1535, 25510, 1512, 25599,
                1485, 25686, 1452, 25771, 1414, 25854, 1372, 25935, 1325, 26014, 1274, 26089, 1218,
                26161, 1158, 26230, 1094, 26296, 1027, 26357, 956, 26415, 882, 26468, 805, 26517, 725,
                26562, 643, 26602, 559, 26636, 524, 26649, 524, 27878, 610, 27910, 693, 27948, 773,
                27991, 852, 28038, 927, 28090, 999, 28146, 1068, 28206, 1133, 28270, 1195, 28337, 1252,
                28408, 1305, 28482, 1354, 28560, 1398, 28640, 1437, 28722, 1472, 28806, 1502, 28893,
                1526, 28981, 1546, 29070, 1560, 29160, 1569, 29251, 1573, 29342, 1571, 29434, 1564,
                29525, 1552, 29615, 1535, 29705, 1512, 29793, 1485, 29880, 1452, 29965, 1414, 30049,
                1372, 30130, 1325, 30208, 1274, 30283, 1218, 30356, 1158, 30425, 1094, 30490, 1027,
                30552, 956, 30609, 882, 30663, 805, 30712, 725, 30756, 643, 30796, 559, 30831, 524,
                30843, 524, 32072, 609, 32105, 692, 32142, 773, 32185, 851, 32232, 926, 32283, 998,
                32339, 1066, 32398, 1131, 32462, 1193, 32529, 1250, 32600, 1303, 32674, 1352, 32751,
                1396, 32830, 1436, 32912, 1470, 32996, 1483, 33031, 3131, 33031, 3164, 32945, 3202,
                32862, 3244, 32781, 3291, 32703, 3343, 32628, 3399, 32556, 3459, 32487, 3523, 32422,
                3591, 32360, 3662, 32303, 3736, 32250, 3813, 32201, 3893, 32157, 3975, 32117, 4060,
                32083, 4146, 32053, 4234, 32028, 4323, 32009, 4413, 31995, 4504, 31986, 4596, 31982,
                4687, 31984, 4778, 31991, 4868, 32003, 4958, 32020, 5047, 32043, 5134, 32070, 5219,
                32103, 5302, 32141, 5383, 32183, 5461, 32230, 5537, 32281, 5609, 32337, 5678, 32397,
                5744, 32460, 5805, 32528, 5863, 32599, 5916, 32673, 5965, 32750, 6010, 32830, 6049,
                32912, 6084, 32996, 6097, 33031, 7745, 33031, 7778, 32945, 7815, 32862, 7858, 32781,
                7905, 32703, 7957, 32628, 8013, 32556, 8073, 32487, 8137, 32422, 8204, 32360, 8275,
                32303, 8350, 32250, 8427, 32201, 8507, 32157, 8589, 32117, 8674, 32083, 8760, 32053,
                8848, 32028, 8937, 32009, 9027, 31995, 9118, 31986, 9209, 31982, 9301, 31984, 9392,
                31991, 9482, 32003, 9572, 32020, 9660, 32043, 9747, 32070, 9833, 32103, 9916, 32141,
                9997, 32183, 10075, 32230, 10151, 32281, 10223, 32337, 10292, 32397, 10357, 32460,
                10419, 32528, 10477, 32599, 10530, 32673, 10579, 32750, 10623, 32830, 10663, 32912,
                10698, 32996, 10711, 33031, 12358, 33031, 12391, 32945, 12429, 32862, 12472, 32781,
                12519, 32703, 12571, 32628, 12627, 32556, 12687, 32487, 12750, 32422, 12818, 32360,
                12889, 32303, 12963, 32250, 13041, 32201, 13120, 32157, 13203, 32117, 13287, 32083,
                13374, 32053, 13462, 32028, 13551, 32009, 13641, 31995, 13732, 31986, 13823, 31982,
                13914, 31984, 14005, 31991, 14096, 32003, 14186, 32020, 14274, 32043, 14361, 32070,
                14446, 32103, 14530, 32141, 14611, 32183, 14689, 32230, 14764, 32281, 14837, 32337,
                14906, 32397, 14971, 32460, 15033, 32528, 15090, 32599, 15144, 32673, 15193, 32750,
                15237, 32830, 15277, 32912, 15312, 32996, 15324, 33031, 16972, 33031, 17005, 32945,
                17043, 32862, 17086, 32781, 17133, 32703, 17184, 32628, 17240, 32556, 17300, 32487,
                17364, 32422, 17432, 32360, 17503, 32303, 17577, 32250, 17654, 32201, 17734, 32157,
                17817, 32117, 17901, 32083, 17987, 32053, 18075, 32028, 18165, 32009, 18255, 31995,
                18346, 31986, 18437, 31982, 18528, 31984, 18619, 31991, 18710, 32003, 18799, 32020,
                18888, 32043, 18975, 32070, 19060, 32103, 19143, 32141, 19224, 32183, 19303, 32230,
                19378, 32281, 19450, 32337, 19519, 32397, 19585, 32460, 19646, 32528, 19704, 32599,
                19757, 32673, 19806, 32750, 19851, 32830, 19891, 32912, 19926, 32996, 19938, 33031,
                21586, 33031, 21619, 32945, 21657, 32862, 21699, 32781, 21747, 32703, 21798, 32628,
                21854, 32556, 21914, 32487, 21978, 32422, 22046, 32360, 22117, 32303, 22191, 32250,
                22268, 32201, 22348, 32157, 22430, 32117, 22515, 32083, 22601, 32053, 22689, 32028,
                22778, 32009, 22869, 31995, 22959, 31986, 23051, 31982, 23142, 31984, 23233, 31991,
                23324, 32003, 23413, 32020, 23502, 32043, 23589, 32070, 23674, 32103, 23757, 32141,
                23838, 32183, 23916, 32230, 23992, 32281, 24064, 32337, 24133, 32397, 24199, 32460,
                24260, 32528, 24318, 32599, 24371, 32673, 24420, 32750, 24465, 32830, 24504, 32912,
                24539, 32996, 24552, 33031, 26200, 33031, 26233, 32945, 26271, 32862, 26313, 32781,
                26360, 32703, 26412, 32628, 26468, 32556, 26528, 32487, 26592, 32422, 26659, 32360,
                26730, 32303, 26805, 32250, 26882, 32201, 26962, 32157, 27044, 32117, 27129, 32083,
                27215, 32053, 27303, 32028, 27392, 32009, 27482, 31995, 27573, 31986, 27664, 31982,
                27756, 31984, 27847, 31991, 27937, 32003, 28027, 32020, 28115, 32043, 28202, 32070,
                28288, 32103, 28371, 32141, 28452, 32183, 28530, 32230, 28606, 32281, 28678, 32337,
                28747, 32397, 28812, 32460, 28874, 32528, 28932, 32599, 28985, 32673, 29034, 32750,
                29078, 32830, 29118, 32912, 29153, 32996, 29166, 33031, 30814, 33031, 30847, 32945,
                30884, 32862, 30927, 32781, 30974, 32703, 31026, 32628, 31082, 32556, 31142, 32487,
                31206, 32422, 31273, 32360, 31344, 32303, 31418, 32250, 31496, 32201, 31576, 32157,
                31658, 32117, 31742, 32083, 31829, 32053, 31917, 32028, 32006, 32009, 32096, 31995,
                32187, 31986, 32278, 31982, 32370, 31984, 32461, 31991, 32551, 32003, 32641, 32020,
                32729, 32043, 32816, 32070, 32902, 32103, 32985, 32141, 33066, 32183, 33144, 32230,
                33219, 32281, 33292, 32337, 33361, 32397, 33426, 32460, 33488, 32528, 33545, 32599,
                33599, 32673, 33648, 32750, 33692, 32830, 33732, 32912, 33767, 32996, 33779, 33031,
                35427, 33031, 35460, 32946, 35498, 32863, 35540, 32782, 35587, 32704, 35639, 32629,
                35694, 32557, 35754, 32489, 35818, 32423, 35885, 32362, 35956, 32305, 36029, 32252,
                36106, 32203, 36186, 32159, 36268, 32119, 36352, 32084, 36386, 32072, 36386, 30843,
                36301, 30810, 36218, 30773, 36137, 30730, 36059, 30683, 35983, 30631, 35911, 30575,
                35842, 30515, 35777, 30451, 35716, 30384, 35658, 30313, 35605, 30239, 35557, 30161,
                35512, 30081, 35473, 29999, 35438, 29915, 35409, 29828, 35384, 29740, 35364, 29651,
                35350, 29561, 35341, 29470, 35338, 29379, 35339, 29287, 35346, 29196, 35358, 29106,
                35376, 29016, 35398, 28928, 35426, 28841, 35458, 28755, 35496, 28672, 35538, 28591,
                35585, 28513, 35637, 28438, 35692, 28365, 35752, 28296, 35816, 28231, 35883, 28169,
                35954, 28112, 36028, 28058, 36105, 28009, 36185, 27965, 36267, 27925, 36352, 27890,
                36386, 27878, 36386, 26649, 36301, 26616, 36218, 26578, 36137, 26536, 36059, 26489,
                35983, 26437, 35911, 26381, 35842, 26321, 35777, 26257, 35716, 26189, 35658, 26118,
                35605, 26044, 35557, 25967, 35512, 25887, 35473, 25805, 35438, 25720, 35409, 25634,
                35384, 25546, 35364, 25457, 35350, 25366, 35341, 25276, 35338, 25184, 35339, 25093,
                35346, 25002, 35358, 24912, 35376, 24822, 35398, 24733, 35426, 24646, 35458, 24561,
                35496, 24478, 35538, 24397, 35585, 24319, 35637, 24243, 35692, 24171, 35752, 24102,
                35816, 24036, 35883, 23975, 35954, 23917, 36028, 23864, 36105, 23815, 36185, 23770,
                36267, 23731, 36352, 23696, 36386, 23683, 36386, 22455, 36301, 22422, 36218, 22384,
                36137, 22341, 36059, 22294, 35983, 22243, 35911, 22187, 35842, 22127, 35777, 22063,
                35716, 21995, 35658, 21924, 35605, 21850, 35557, 21773, 35512, 21693, 35473, 21610,
                35438, 21526, 35409, 21440, 35384, 21352, 35364, 21262, 35350, 21172, 35341, 21081,
                35338, 20990, 35339, 20899, 35346, 20808, 35358, 20717, 35376, 20628, 35398, 20539,
                35426, 20452, 35458, 20367, 35496, 20284, 35538, 20203, 35585, 20124, 35637, 20049,
                35692, 19976, 35752, 19907, 35816, 19842, 35883, 19780, 35954, 19723, 36028, 19669,
                36105, 19620, 36185, 19576, 36267, 19536, 36352, 19501, 36386, 19489, 36386, 18260,
                36301, 18227, 36218, 18190, 36137, 18147, 36059, 18100, 35983, 18048, 35911, 17992,
                35842, 17932, 35777, 17868, 35716, 17801, 35658, 17730, 35605, 17655, 35557, 17578,
                35512, 17498, 35473, 17416, 35438, 17332, 35409, 17245, 35384, 17157, 35364, 17068,
                35350, 16978, 35341, 16887, 35338, 16796, 35339, 16704, 35346, 16613, 35358, 16523,
                35376, 16433, 35398, 16345, 35426, 16258, 35458, 16172, 35496, 16089, 35538, 16008,
                35585, 15930, 35637, 15854, 35692, 15782, 35752, 15713, 35816, 15648, 35883, 15586,
                35954, 15529, 36028, 15475, 36105, 15426, 36185, 15382, 36267, 15342, 36352, 15307,
                36386, 15295, 36386, 14066, 36301, 14033, 36218, 13995, 36137, 13953, 36059, 13906,
                35983, 13854, 35911, 13798, 35842, 13738, 35777, 13674, 35716, 13606, 35658, 13535,
                35605, 13461, 35557, 13384, 35512, 13304, 35473, 13222, 35438, 13137, 35409, 13051,
                35384, 12963, 35364, 12874, 35350, 12783, 35341, 12693, 35338, 12601, 35339, 12510,
                35346, 12419, 35358, 12328, 35376, 12239, 35398, 12150, 35426, 12063, 35458, 11978,
                35496, 11895, 35538, 11814, 35585, 11736, 35637, 11660, 35692, 11588, 35752, 11519,
                35816, 11453, 35883, 11392, 35954, 11334, 36028, 11281, 36105, 11232, 36185, 11187,
                36267, 11148, 36352, 11113, 36386, 11100, 36386, 9872, 36301, 9839, 36218, 9801, 36137,
                9758, 36059, 9711, 35983, 9660, 35911, 9604, 35842, 9544, 35777, 9480, 35716, 9412,
                35658, 9341, 35605, 9267, 35557, 9190, 35512, 9110, 35473, 9027, 35438, 8943, 35409,
                8856, 35384, 8769, 35364, 8679, 35350, 8589, 35341, 8498, 35338, 8407, 35339, 8316,
                35346, 8225, 35358, 8134, 35376, 8045, 35398, 7956, 35426, 7869, 35458, 7784, 35496,
                7700, 35538, 7620, 35585, 7541, 35637, 7466, 35692, 7393, 35752, 7324, 35816, 7259,
                35883, 7197, 35954, 7140, 36028, 7086, 36105, 7037, 36185, 6993, 36267, 6953, 36352,
                6918, 36386, 6906, 36386, 5677, 36301, 5644, 36218, 5607, 36137, 5564, 36059, 5517,
                35983, 5465, 35911, 5409, 35842, 5349, 35777, 5285, 35716, 5218, 35658, 5147, 35605,
                5072, 35557, 4995, 35512, 4915, 35473, 4833, 35438, 4748, 35409, 4662, 35384, 4574,
                35364, 4485, 35350, 4395, 35341, 4304, 35338, 4213, 35339, 4121, 35346, 4030, 35358,
                3940, 35376, 3850, 35398, 3762, 35426, 3675, 35458, 3589, 35496, 3506, 35538, 3425,
                35585, 3347, 35637, 3271, 35692, 3199, 35752, 3130, 35816, 3065, 35883, 3003, 35954,
                2945, 36028, 2892, 36105, 2843, 36185, 2799, 36267, 2759, 36352, 2724, 36386, 2711,
                36386, 1483, 36301, 1450, 36218, 1413, 36138, 1370, 36060, 1323, 35985, 1272, 35913,
                1216, 35844, 1156, 35779, 1093, 35718, 1026, 35660, 955, 35607, 881, 35558, 804, 35514,
                725, 35475, 643, 35440, 559, 35427, 524, 33779, 524, 33747, 610, 33709, 693, 33666, 773,
                33619, 852, 33567, 927, 33511, 999, 33451, 1068, 33387, 1133, 33320, 1195, 33249, 1252,
                33175, 1305, 33097, 1354, 33017, 1398, 32935, 1437, 32851, 1472, 32764, 1502, 32676,
                1526, 32587, 1546, 32497, 1560, 32406, 1569, 32315, 1573, 32223, 1571, 32132, 1564,
                32042, 1552, 31952, 1535, 31864, 1512, 31777, 1485, 31691, 1452, 31608, 1414, 31527,
                1372, 31449, 1325, 31374, 1274, 31301, 1218, 31232, 1158, 31167, 1094, 31105, 1027,
                31048, 956, 30994, 882, 30945, 805, 30901, 725, 30861, 643, 30826, 559, 30814, 524,
                29166, 524, 29133, 610, 29095, 693, 29052, 773, 29005, 852, 28954, 927, 28898, 999,
                28838, 1068, 28774, 1133, 28706, 1195, 28635, 1252, 28561, 1305, 28484, 1354, 28404,
                1398, 28321, 1437, 28237, 1472, 28150, 1502, 28063, 1526, 27973, 1546, 27883, 1560,
                27792, 1569, 27701, 1573, 27610, 1571, 27519, 1564, 27428, 1552, 27338, 1535, 27250,
                1512, 27163, 1485, 27078, 1452, 26994, 1414, 26914, 1372, 26835, 1325, 26760, 1274,
                26687, 1218, 26618, 1158, 26553, 1094, 26491, 1027, 26434, 956, 26380, 882, 26331, 805,
                26287, 725, 26247, 643, 26212, 559, 26200, 524, 24552, 524, 24519, 610, 24481, 693,
                24439, 773, 24391, 852, 24340, 927, 24284, 999, 24224, 1068, 24160, 1133, 24092, 1195,
                24021, 1252, 23947, 1305, 23870, 1354, 23790, 1398, 23708, 1437, 23623, 1472, 23537,
                1502, 23449, 1526, 23360, 1546, 23269, 1560, 23178, 1569, 23087, 1573, 22996, 1571,
                22905, 1564, 22814, 1552, 22725, 1535, 22636, 1512, 22549, 1485, 22464, 1452, 22381,
                1414, 22300, 1372, 22221, 1325, 22146, 1274, 22074, 1218, 22005, 1158, 21939, 1094,
                21878, 1027, 21820, 956, 21767, 882, 21718, 805, 21673, 725, 21633, 643, 21599, 559,
                21586, 524, 19938, 524, 19905, 610, 19867, 693, 19825, 773, 19778, 852, 19726, 927,
                19670, 999, 19610, 1068, 19546, 1133, 19478, 1195, 19407, 1252, 19333, 1305, 19256,
                1354, 19176, 1398, 19094, 1437, 19009, 1472, 18923, 1502, 18835, 1526, 18746, 1546,
                18656, 1560, 18565, 1569, 18473, 1573, 18382, 1571, 18291, 1564, 18201, 1552, 18111,
                1535, 18022, 1512, 17935, 1485, 17850, 1452, 17767, 1414, 17686, 1372, 17608, 1325,
                17532, 1274, 17460, 1218, 17391, 1158, 17325, 1094, 17264, 1027, 17206, 956, 17153, 882,
                17104, 805, 17059, 725, 17020, 643, 16985, 559, 16972, 524, 15324, 524, 15291, 610,
                15254, 693, 15211, 773, 15164, 852, 15112, 927, 15056, 999, 14996, 1068, 14932, 1133,
                14865, 1195, 14794, 1252, 14719, 1305, 14642, 1354, 14562, 1398, 14480, 1437, 14395,
                1472, 14309, 1502, 14221, 1526, 14132, 1546, 14042, 1560, 13951, 1569, 13860, 1573,
                13768, 1571, 13677, 1564, 13587, 1552, 13497, 1535, 13409, 1512, 13322, 1485, 13236,
                1452, 13153, 1414, 13072, 1372, 12994, 1325, 12918, 1274, 12846, 1218, 12777, 1158,
                12712, 1094, 12650, 1027, 12592, 956, 12539, 882, 12490, 805, 12446, 725, 12406, 643,
                12371, 559, 12358, 524, 10711, 524, 10678, 610, 10640, 693, 10597, 773, 10550, 852,
                10498, 927, 10442, 999, 10382, 1068, 10319, 1133, 10251, 1195, 10180, 1252, 10106, 1305,
                10028, 1354, 9949, 1398, 9866, 1437, 9782, 1472, 9695, 1502, 9607, 1526, 9518, 1546,
                9428, 1560, 9337, 1569, 9246, 1573, 9155, 1571, 9064, 1564, 8973, 1552, 8883, 1535,
                8795, 1512, 8708, 1485, 8623, 1452, 8539, 1414, 8458, 1372, 8380, 1325, 8305, 1274,
                8232, 1218, 8163, 1158, 8098, 1094, 8036, 1027, 7979, 956, 7925, 882, 7876, 805, 7832,
                725, 7792, 643, 7757, 559, 7745, 524, 6097, 524, 6064, 610, 6026, 693, 5983, 773, 5936,
                852, 5885, 927, 5829, 999, 5769, 1068, 5705, 1133, 5637, 1195, 5566, 1252, 5492, 1305,
                5415, 1354, 5335, 1398, 5252, 1437, 5168, 1472, 5082, 1502, 4994, 1526, 4904, 1546,
                4814, 1560, 4723, 1569, 4632, 1573, 4541, 1571, 4450, 1564, 4359, 1552, 4270, 1535,
                4181, 1512, 4094, 1485, 4009, 1452, 3926, 1414, 3845, 1372, 3766, 1325, 3691, 1274,
                3619, 1218, 3550, 1158, 3484, 1094, 3423, 1027, 3365, 956, 3312, 882, 3263, 805, 3218,
                725, 3178, 643, 3143, 559, 3131, 524, 1483, 524, 1450, 609, 1413, 692, 1370, 773, 1323,
                851, 1272, 926, 1216, 998, 1156, 1066, 1093, 1131, 1026, 1193, 955, 1250, 881, 1303,
                804, 1352, 725, 1396, 643, 1436, 559, 1470
            ),
            makePath(-47877, -47877, 84788, -47877, 84788, 81432, -47877, 81432)
        )
        assertEquals(2, Clipper.inflatePaths(subject, -10000.0, JoinType.Round, EndType.Polygon).size)
    }

    @Test
    fun horzSpikes() = failsUntilStep(4) {
        // #720
        val paths = pathsOf(
            makePath(1600, 0, 1600, 100, 2050, 100, 2050, 300, 450, 300, 450, 0),
            makePath(1800, 200, 1800, 100, 1600, 100, 2000, 100, 2000, 200)
        )
        assertTrue(Clipper.union(paths, FillRule.NonZero).size >= 1)
    }

    @Test
    fun unionKeepsHoleBesideFarCrossing() = failsUntilStep(6) {
        // PolyClipping/Clipper2#24
        // the far triangles crossed where the default build rounded x to MAX_COORD + 1, and that vertex stopped the
        // notch of unionKeepsHoleBetweenTouchingContours being proven a hole
        val notch = Point64(4982938, 1198918)
        for (farX in listOf(maxCoord - 16, maxCoord - 8192)) {
            val subject = pathsOf(
                makePath(
                    9035040, -1518829, 8467159, -916142, 3130000, 0, 3351655, 4512897, 2983653, 4903454,
                    -4290000, 1480000, 2860000, -7470000
                ),
                Clipper.translatePath(makePath(-127, -1000, 0, 1000, -4096, 1000), farX, 0)
            )
            val clip = pathsOf(
                makePath(6864912, 5923282, -155381, 8234882, 9645694, -2166911),
                Clipper.translatePath(makePath(0, -900, -120, 1100, -1024, 1100), farX, 0)
            )
            val solution = Clipper.union(subject, clip, FillRule.NonZero)
            assertInRange(solution)
            val around = solution.filter { Clipper.pointInPolygon(notch, it) == PointInPolygonResult.IsInside }
            assertEquals(listOf(false, true), around.map { Clipper.isPositive(it) }.sorted(), "$farX")

            val tree = polytree(ClipType.Union, FillRule.NonZero, subject, clip)
            fun inside(node: PolyPath64) = node.children.map { it as PolyPath64 }
                .filter { Clipper.pointInPolygon(notch, it.polygon!!) == PointInPolygonResult.IsInside }
            assertEquals(1, inside(tree).sumOf { inside(it).size }, "$farX")
        }
    }

    /** There is output, and all of it lies within the coordinate range. */
    private fun assertInRange(paths: Paths64) {
        assertTrue(paths.isNotEmpty())
        for (pt in paths.flatten()) assertTrue(abs(pt.x) <= maxCoord && abs(pt.y) <= maxCoord, pt.toString())
    }

    private fun unionTree(subject: Paths64) =
        Clipper.polyTreeToPaths64(polytree(ClipType.Union, FillRule.NonZero, subject))

    @Test
    fun sweepKeepsEdgeXWithinEdge() = failsUntilStep(6) {
        // x interpolated along an edge this long rounded past the edge's end, there MAX_COORD + 1. The triangles of
        // each separate pair are a unit apart, yet that x put their parallel edges out of order and joined them
        val m = maxCoord
        for (shift in listOf(0L, -1L)) {
            val separate = Clipper.translatePaths(
                pathsOf(makePath(0, 0, m, 0, 0, m), makePath(1, m, m, 1, m, m)), shift, 0
            )
            assertEquals(
                sortedVertexSets(separate), sortedVertexSets(Clipper.union(separate, FillRule.NonZero)), "$shift"
            )
            val tree = polytree(ClipType.Union, FillRule.NonZero, separate)
            assertEquals(2, tree.count)
            assertEquals(0, tree[0].count + tree[1].count)
            assertEquals(sortedVertexSets(separate), sortedVertexSets(Clipper.polyTreeToPaths64(tree)), "$shift")
        }

        val crossing = pathsOf(makePath(0, 0, m, -m, 0, -m), makePath(m, -m + 129, m - 256, -m + 1, m, -m + 1))
        assertInRange(Clipper.union(crossing, FillRule.NonZero))
        assertInRange(unionTree(crossing))

        // looking ahead from the open path's horizontal, x on the clip's left edge rounded past that edge's top and
        // skipped where the path enters the clip
        val clipper = Clipper64()
        clipper.addOpenSubject(makePath(0, m - 1, 1, m - 1, m - 1, 4))
        clipper.addClip(makePath(0, m, m, m, m, 3, m - 3, 3))
        val open = Paths64()
        assertTrue(clipper.execute(ClipType.Intersection, FillRule.NonZero, Paths64(), open))
        assertEquals(pathsOf(makePath(1, m - 1, m - 1, 4)), open)
    }

    @Test
    fun unionKeepsProjectedCrossingInRange() {
        // the crossing computed outside the scanbeam moves onto the flatter edge, and rounding the projection along
        // that edge's 2^61 width put it at MIN_COORD - 1
        val m = maxCoord
        val subject = pathsOf(
            makePath(-m + 1, -m + 1000, -m + 1, -m, -m, -m),
            makePath(
                0, -m + 1000, -m, -m + 16, 0,
                -m + 16
            )
        )
        assertInRange(Clipper.union(subject, FillRule.NonZero))
        assertInRange(unionTree(subject))
    }

    @Test
    fun unionKeepsTrianglesApartAtFarLookahead() {
        // the long edge passes through the end of the small triangle's horizontal. Extrapolated to y = -d, that edge's
        // x lies 2^64 away, past a Long, and the wrong x joined the triangles where they touch
        val d = 1L shl 32
        for (shift in listOf(0L, -(1L shl 40))) {
            val triangles = Clipper.translatePaths(
                pathsOf(makePath(0, 1, 2 * d, -1, 2 * d, 1), makePath(d, 0, d - 2, 0, d, -d)), shift, 0
            )
            for (fillRule in listOf(FillRule.NonZero, FillRule.EvenOdd)) {
                assertEquals(
                    sortedVertexSets(triangles), sortedVertexSets(Clipper.union(triangles, fillRule)), "$shift"
                )
            }
        }
    }

    @Test
    fun selfClipKeepsConvergingEdges() = failsUntilStep(6) {
        // PolyClipping/Clipper2#22
        // the edges from 1,4 and 1,2 meet at 0,0 and lie half a unit apart at y = 2, where rounding gave them one x
        val subject = pathsOf(makePath(0, 0, 1, 4, 1, 2))
        assertEquals(1, Clipper.area(Clipper.intersect(subject, subject, FillRule.NonZero)))
        assertTrue(Clipper.xor(subject, subject, FillRule.NonZero).isEmpty())
    }

    private fun assertSelfClipKeepsArea(area: Double, path: Path64) {
        val paths = pathsOf(path)
        assertEquals(area, Clipper.area(Clipper.union(paths, paths, FillRule.NonZero)))
        assertEquals(area, Clipper.area(Clipper.intersect(paths, paths, FillRule.NonZero)))
    }

    @Test
    fun selfClipKeepsSpike() = failsUntilStep(6) {
        // PolyClipping/Clipper2#28
        // at y = 5 the edge from 6,8 to 9,1 lies 2/7 right of the minimum at 7,5 and rounds onto it, and its top is in
        // line with the minimum's right bound, so the two edges seem to run together
        assertSelfClipKeepsArea(22.0, makePath(1, 1, 1, 8, 4, 5, 6, 8, 9, 1, 8, 3, 7, 5))
    }

    @Test
    fun selfClipSkipsTiedCrossings() = failsUntilStep(6) {
        // PolyClipping/Clipper2#28
        // at y = 8 the edge from 0,10 to 3,0 lies 0.4 left of the minimum at 1,8, and at y = 15 the edges from 17,22
        // and 14,28 lie 0.45 and 0.2 left of the minimum at 22,15, yet all of them round onto their minimum
        assertSelfClipKeepsArea(6.0, makePath(3, 0, 0, 10, 8, 4, 1, 8, 1, 7))
        assertSelfClipKeepsArea(7.5, makePath(30, 2, 17, 22, 14, 28, 23, 13, 22, 15))
    }

    @Test
    fun nearlyParallelBoundsKeepOrientation() = failsUntilStep(6) {
        // the slopes of the two edges leaving 536870913,536870915 differ by about 2^-57, so their dx values are equal
        val subject = pathsOf(makePath(0, 0, 268435457, 268435458, 536870913, 536870915))
        val solution = Clipper.union(subject, FillRule.NonZero)
        assertEquals(1, solution.size)
        assertEquals(3, solution[0].size)
        // the Double area of this triangle is 0, so check the orientation exactly
        val (a, b, c) = solution[0]
        assertTrue((b.x - a.x) * (c.y - b.y) > (b.y - a.y) * (c.x - b.x))
        assertEquals(1, Clipper.union(subject, FillRule.Positive).size)
        assertTrue(Clipper.union(subject, FillRule.Negative).isEmpty())
    }

    @Test
    fun wideEqualDxBoundsDontCross() {
        // both bounds leaving (2^60, 2^60 - 1) get dx 1, and this far above that vertex TopX is a few units out. In
        // their exact order the bounds were out of order in x where one ends, so the sweep crossed them there
        val n = 1L shl 60
        val triangle = makePath(3, 3, 0, 0, n, n - 1)
        val square = makePath(-20, 0, -10, 0, -10, 5, -20, 5)
        for (subject in listOf(pathsOf(triangle, square), pathsOf(triangle))) {
            assertEquals(sortedVertexSets(subject), sortedVertexSets(Clipper.union(subject, FillRule.NonZero)))
        }
    }

    @Test
    fun equalDxBoundsNestHoleOfSplitRing() {
        // the dart's bounds from -29131201,7073248 have equal dx, so the sweep misses where -303486633,-199824023
        // meets the other bound within rounding. The ring is split there after the sweep, and the hole's vertices all
        // lie on it
        val subject =
            pathsOf(makePath(-29131201, 7073248, -376411335, -254818093, 0, -536870912, -303486633, -199824023))
        val clip = pathsOf(makePath(-134217728, 0, 0, -134217728, -285212672, 0, 0, -218103808))
        val tree = polytree(ClipType.Union, FillRule.EvenOdd, subject, clip)
        assertEquals(2, tree.count)
        assertEquals(1, tree[0].count + tree[1].count)
        val owner = if (tree[0].count > 0) tree[0] else tree[1]
        val inHole = Point64(-100000000, -75000000)
        assertEquals(PointInPolygonResult.IsInside, Clipper.pointInPolygon(inHole, owner.polygon!!))
        assertEquals(PointInPolygonResult.IsInside, Clipper.pointInPolygon(inHole, owner[0].polygon!!))
    }

    @Test
    fun differenceKeepsHoleBelowSharedTop() = failsUntilStep(6) {
        // the clip's edges into -9924,-5706 came within rounding of each other at a crossing three rows below that top
        // and were joined there, so the ring ran straight between their last points 4630,7834 and 1945,4019 and lost
        // the hole
        val subject =
            pathsOf(makePath(-9940, -5704, 6164, -4632, 4630, 7836), makePath(-7132, 7306, -9995, -6027, -5538, 2628))
        val clip = pathsOf(makePath(-9924, -5706, 1945, 4019, 4632, 7836))
        val solution = Clipper.difference(subject, clip, FillRule.NonZero)
        assertEquals(0, winding(solution, Point64(-1116, 2050)))
        assertEquals(1, winding(solution, Point64(0, 0)))
    }

    @Test
    fun polytreeIntersection() {
        val subject = pathsOf(makePath(0, 0, 0, 5, 5, 5, 5, 0))
        val fillRule = if (Clipper.isPositive(subject[0])) FillRule.Positive else FillRule.Negative
        val tree = polytree(ClipType.Intersection, fillRule, subject, pathsOf(makePath(1, 1, 1, 6, 6, 6, 6, 1)))
        assertEquals(1, tree.count)
        assertEquals(4, tree[0].polygon!!.size)
    }

    @Test
    fun polytreeHoles1() {
        val test = ClipperFileIO.loadTestCases("PolytreeHoleOwner.txt")[0]
        assertTrue(containsItsChildren(polytree(test.clipType!!, test.fillRule!!, test.subj, test.clip)))
    }

    @Test
    fun polytreeHoles2() {
        val test = ClipperFileIO.loadTestCases("PolytreeHoleOwner2.txt")[0]
        val outside = listOf(Point64(21887, 10420), Point64(21726, 10825), Point64(21662, 10845), Point64(21617, 10890))
        val inside = listOf(Point64(21887, 10430), Point64(21843, 10520), Point64(21810, 10686), Point64(21900, 10461))
        fun around(pt: Point64) = test.subj.count { Clipper.pointInPolygon(pt, it) != PointInPolygonResult.IsOutside }
        for (pt in outside) assertEquals(0, around(pt))
        for (pt in inside) assertEquals(1, around(pt))

        val tree = polytree(test.clipType!!, test.fillRule!!, test.subj, test.clip)
        val area = Clipper.area(Clipper.polyTreeToPaths64(tree))
        assertTrue(area > 330000)
        assertEquals(area, tree.area(), 0.0001)
        assertTrue(containsItsChildren(tree))
        for (pt in outside) assertFalse(containsPoint(tree, pt), "$pt")
        for (pt in inside) assertTrue(containsPoint(tree, pt), "$pt")
    }

    @Test
    fun polytreeHoles3() {
        val subject = pathsOf(
            makePath(
                1072, 501, 1072, 501, 1072, 539, 1072, 539, 1072, 539, 870, 539, 870, 539, 870, 539,
                870, 520, 894, 520, 898, 524, 911, 524, 915, 520, 915, 520, 936, 520, 940, 524, 953,
                524, 957, 520, 957, 520, 978, 520, 983, 524, 995, 524, 1000, 520, 1021, 520, 1025, 524,
                1038, 524, 1042, 520, 1038, 516, 1025, 516, 1021, 520, 1000, 520, 995, 516, 983, 516,
                978, 520, 957, 520, 953, 516, 940, 516, 936, 520, 915, 520, 911, 516, 898, 516, 894,
                520, 870, 520, 870, 516, 870, 501, 870, 501, 870, 501, 1072, 501
            )
        )
        val clip = pathsOf(
            makePath(870, 501, 971, 501, 971, 539, 870, 539)
        )
        val tree = polytree(ClipType.Intersection, FillRule.NonZero, subject, clip)
        assertTrue(tree.count == 1 && tree[0].count == 2, tree.toString())
    }

    @Test
    fun polytreeHoles4() = failsUntilStep(4) {
        val subject = pathsOf(
            makePath(
                50, 500, 50, 300, 100, 300, 100, 350, 150, 350, 150, 250, 200, 250, 200, 450, 350, 450,
                350, 200, 400, 200, 400, 225, 450, 225, 450, 175, 400, 175, 400, 200, 350, 200, 350,
                175, 200, 175, 200, 250, 150, 250, 150, 200, 100, 200, 100, 300, 50, 300, 50, 125, 500,
                125, 500, 500
            ),
            makePath(250, 425, 250, 375, 300, 375, 300, 425)
        )
        val tree = polytree(ClipType.Union, FillRule.NonZero, subject + subject)
        assertTrue(tree.count == 1 && tree[0].count == 3, tree.toString())
    }

    @Test
    fun polytreeHoles5() = failsUntilStep(4) {
        val subject = pathsOf(
            makePath(0, 30, 400, 30, 400, 100, 0, 100)
        )
        val clip = pathsOf(
            makePath(20, 30, 30, 30, 30, 150, 20, 150),
            makePath(200, 0, 300, 0, 300, 30, 280, 30, 280, 20, 220, 20, 220, 30, 200, 30),
            makePath(200, 50, 300, 50, 300, 80, 200, 80)
        )
        val tree = polytree(ClipType.Xor, FillRule.NonZero, subject, clip)
        assertTrue(tree.count == 3 && tree[2].count == 2, tree.toString())
    }

    @Test
    fun polytreeHoles6() = failsUntilStep(4) {
        val subject = pathsOf(
            makePath(150, 50, 200, 50, 200, 100, 150, 100),
            makePath(125, 100, 150, 100, 150, 150, 125, 150),
            makePath(225, 50, 300, 50, 300, 80, 225, 80),
            makePath(
                225, 100, 300, 100, 300, 150, 275, 150, 275, 175, 260, 175, 260, 250, 235, 250, 235,
                300, 275, 300, 275, 275, 300, 275, 300, 350, 225, 350
            ),
            makePath(300, 150, 350, 150, 350, 175, 300, 175)
        )
        val clip = pathsOf(
            makePath(0, 0, 400, 0, 400, 50, 0, 50),
            makePath(0, 100, 400, 100, 400, 150, 0, 150),
            makePath(260, 175, 325, 175, 325, 275, 260, 275)
        )
        val tree = polytree(ClipType.Xor, FillRule.NonZero, subject, clip)
        assertTrue(tree.count == 3 && tree[2].count == 1, tree.toString())
    }

    @Test
    fun polytreeHoles7() {
        val subject = pathsOf(
            makePath(
                0, 0, 100000, 0, 100000, 100000, 200000, 100000, 200000, 0, 300000, 0, 300000, 200000,
                0, 200000
            ),
            makePath(0, 0, 0, -100000, 250000, -100000, 250000, 0)
        )
        val tree = polytree(ClipType.Union, FillRule.NonZero, subject)
        assertTrue(tree.count == 1 && tree[0].count == 1, tree.toString())
    }

    /*
     * These recurse too deeply at the moment; C++ runs the last four on a stack of 64 KB. An overflow of the stack
     * ends the whole process on native, so they are ignored until steps 4 and 5 replace the recursion.
     */

    @Ignore
    @Test
    fun ramerDouglasPeuckerNaNTolerance() {
        // a NaN tolerance never accepts a range, so the range holding the collinear point has to end by itself
        val path = makePath(0, 0, 5, 0, 10, 0, 10, 10, 0, 10)
        assertEquals(makePath(0, 0, 10, 0, 10, 10, 0, 10), Clipper.ramerDouglasPeuckerPath(path, Double.NaN))
    }

    @Ignore
    @Test
    fun deepPolyTree() {
        val tree = PolyTree64()
        var node: PolyPath64 = tree
        repeat(20000) { node = node.addChild(makePath(0, 0, 2, 0, 2, 2)) as PolyPath64 }
        assertEquals(20000, Clipper.polyTreeToPaths64(tree).size)
        assertEquals(40000, tree.area())
    }

    @Ignore
    @Test
    fun deepRamerDouglasPeucker() {
        // every chord from the last kept point leaves the next point farthest, so each split peels off one point
        val path = Path64()
        for (i in 0 until 4000) path.add(point(i * 10, if (i % 2 == 1) -1000 else 1000))
        assertEquals(path, Clipper.ramerDouglasPeuckerPath(path, 1.0))
    }

    @Ignore
    @Test
    fun deepSplitChain() {
        // An outline with a row of holes, fractured into one polygon by bridges from hole to hole. Each bridge's
        // horizontal join splits the next hole off the piece the last split left, and the island in the first hole is
        // owned through that whole chain
        val holes = 1500
        val fractured = makePath(-10, 0, 3, 0)
        for (i in 0 until holes) {
            val x = 10 * i
            if (i > 0) fractured.add(point(x + 3, 0))
            fractured.addAll(listOf(point(x + 3, 2), point(x + 7, 2), point(x + 7, 0)))
        }
        for (i in holes - 1 downTo 0) {
            val x = 10 * i
            if (i != holes - 1) fractured.add(point(x + 7, 0))
            fractured.addAll(listOf(point(x + 7, -2), point(x + 3, -2), point(x + 3, 0)))
        }
        fractured.addAll(makePath(-10, 0, -10, -10, 10L * holes, -10, 10L * holes, 10, -10, 10))
        val tree = polytree(ClipType.Union, FillRule.NonZero, pathsOf(fractured, makePath(4, -1, 6, -1, 6, 1, 4, 1)))
        assertEquals(1, tree.count)
        assertEquals(holes, tree[0].count)
        assertEquals(1, tree[0][0].count)
    }

    @Ignore
    @Test
    fun deepNesting() {
        // each pair of rectangles adds two rings around the last ones
        val count = 2000L
        val subject = Paths64()
        for (k in 0 until count) {
            subject.add(makePath(-k, 5 - k, 3 + k, 5 - k, 3 + k, 9 + k, -k, 9 + k))
            subject.add(makePath(4 + k, 2 - k, 6 + k, 2 - k, 6 + k, 4 - k, 4 + k, 4 - k))
        }
        val tree = polytree(ClipType.Union, FillRule.EvenOdd, subject)
        assertEquals(count + 3, Clipper.polyTreeToPaths64(tree).size)
        // one ring at each level holds the rest
        var node: PolyPath64 = tree
        var depth = 0
        while (node.count > 0) {
            val parent = node
            node = (0 until parent.count).map { parent[it] }.firstOrNull { it.count > 0 } ?: parent[parent.count - 1]
            depth++
        }
        assertEquals(count - 2, depth)
    }
}
