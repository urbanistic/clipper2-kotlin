package clipper2.upstream

import Clipper
import clipper2.core.ClipType
import clipper2.core.FillRule
import clipper2.core.InternalClipper
import clipper2.core.InternalClipper.compareProducts
import clipper2.core.InternalClipper.getLineIntersectPt
import clipper2.core.InternalClipper.isCollinear
import clipper2.core.InternalClipper.multiplyHigh
import clipper2.core.Path64
import clipper2.core.Paths64
import clipper2.core.Point64
import clipper2.engine.Clipper64
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class CollinearTest {
    private fun assertMulHi(aHex: String, bHex: String, expectedHex: String) {
        val a = aHex.toULong(16).toLong()
        val b = bHex.toULong(16).toLong()
        // the unsigned high half, from the signed one
        val high = multiplyHigh(a, b) + ((a shr 63) and b) + ((b shr 63) and a)
        assertEquals(expectedHex.toULong(16).toLong(), high)
    }

    @Test
    fun hiCalculation() {
        assertMulHi("51eaed81157de061", "3a271fb2745b6fe9", "129bbebdfae0464e")
        assertMulHi("3a271fb2745b6fe9", "51eaed81157de061", "129bbebdfae0464e")
        assertMulHi("c2055706a62883fa", "26c78bc79c2322cc", "1d640701d192519b")
        assertMulHi("26c78bc79c2322cc", "c2055706a62883fa", "1d640701d192519b")
        assertMulHi("874ddae32094b0de", "9b1559a06fdf83e0", "51f76c49563e5bfe")
        assertMulHi("9b1559a06fdf83e0", "874ddae32094b0de", "51f76c49563e5bfe")
        assertMulHi("81fb3ad3636ca900", "239c000a982a8da4", "12148e28207b83a3")
        assertMulHi("239c000a982a8da4", "81fb3ad3636ca900", "12148e28207b83a3")
        assertMulHi("4be0b4c5d2725c44", "990cd6db34a04c30", "2d5d1a4183fd6165")
        assertMulHi("990cd6db34a04c30", "4be0b4c5d2725c44", "2d5d1a4183fd6165")
        assertMulHi("978ec0c0433c01f6", "2df03d097966b536", "1b3251d91fe272a5")
        assertMulHi("2df03d097966b536", "978ec0c0433c01f6", "1b3251d91fe272a5")
        assertMulHi("49c5cbbcfd716344", "c489e3b34b007ad3", "38a32c74c8c191a4")
        assertMulHi("c489e3b34b007ad3", "49c5cbbcfd716344", "38a32c74c8c191a4")
        assertMulHi("d3361cdbeed655d5", "1240da41e324953a", "0f0f4fa11e7e8f2a")
        assertMulHi("1240da41e324953a", "d3361cdbeed655d5", "0f0f4fa11e7e8f2a")
        assertMulHi("51b854f8e71b0ae0", "6f8d438aae530af5", "239c04ee3c8cc248")
        assertMulHi("6f8d438aae530af5", "51b854f8e71b0ae0", "239c04ee3c8cc248")
        assertMulHi("bbecf7dbc6147480", "bb0f73d0f82e2236", "895170f4e9a216a7")
        assertMulHi("bb0f73d0f82e2236", "bbecf7dbc6147480", "895170f4e9a216a7")
    }

    @Test
    fun isCollinear1() {
        val i = 9007199254740993L // not representable by a Double
        assertTrue(isCollinear(Point64(0, 0), Point64(i, i * 10), Point64(i * 10, i * 100)))
        assertFalse(isCollinear(Point64(0, 0), Point64(i, i * 10), Point64(i * 10, i * 100 + 1)))
    }

    @Test
    fun compareProducts() {
        // the largest coordinate difference, and two products above 2^64 that differ only in the low word
        val m = 2 * InternalClipper.MAX_COORD
        val q = 1L shl 32
        val p = q + 1

        assertEquals(-1, multiplyHigh(-1, 1))
        assertEquals(1L shl 62, multiplyHigh(Long.MIN_VALUE, Long.MIN_VALUE))
        assertEquals(-(1L shl 62), multiplyHigh(Long.MIN_VALUE, Long.MAX_VALUE))
        assertEquals(multiplyHigh(m, -m), multiplyHigh(-m, m))

        assertEquals(0, compareProducts(0, m, 0, -m))
        assertEquals(1, compareProducts(0, 0, -1, 1))
        assertEquals(-1, compareProducts(0, 0, 1, 1))
        assertEquals(0, compareProducts(m, m, m, m))
        assertEquals(0, compareProducts(-m, -m, m, m))
        assertEquals(0, compareProducts(-m, m, m, -m))
        assertEquals(1, compareProducts(m, m, m, m - 1))
        assertEquals(-1, compareProducts(-m, m, m, 1 - m))
        assertEquals(-1, compareProducts(-m, m, m, m))
        assertEquals(1, compareProducts(m, m, -m, m))
        assertEquals(1, compareProducts(p, p, q, q + 2))
        assertEquals(-1, compareProducts(q, q + 2, p, p))
        assertEquals(-1, compareProducts(-p, p, -q, q + 2))
        assertEquals(1, compareProducts(-p, -p, q, -q - 2))
        assertEquals(0, compareProducts(-p, p, p, -p))
    }

    /** Not from upstream: our shortcut with doubles must agree with the exact halves. */
    @Test
    fun compareProductsShortcut() {
        val random = Random(1)
        repeat(20000) {
            val bits = random.nextInt(1, 62)
            fun next() = random.nextLong() shr (63 - bits)
            val a = next()
            val b = next()
            val c = if (it % 2 == 0) next() else a + random.nextLong(-2, 3)
            val d = if (it % 2 == 0) next() else b + random.nextLong(-2, 3)
            val high = multiplyHigh(a, b).compareTo(multiplyHigh(c, d))
            val expected = if (high != 0) high else (a * b).toULong().compareTo((c * d).toULong())
            assertEquals(expected, compareProducts(a, b, c, d), "$a * $b and $c * $d")
        }
    }

    @Test
    fun roundToInt64() {
        for ((value, expected) in listOf(
            0.0 to 0L, -0.0 to 0L, 0.5 to 0L, -0.5 to 0L, 1.5 to 2L, -1.5 to -2L, 2.5 to 2L, -2.5 to -2L, 2.4 to 2L,
            -2.6 to -3L, 0.49999999999999994 to 0L, -0.49999999999999994 to 0L,
            4503599627370495.5 to 4503599627370496L, -4503599627370495.5 to -4503599627370496L,
            9007199254740992.0 to 9007199254740992L, 1e18 to 1000000000000000000L,
            InternalClipper.MAX_COORD.toDouble() to (1L shl 61)
        )) {
            assertEquals(expected, InternalClipper.roundHalfEven(value), "$value")
        }
        // points from doubles round ties away from zero, as std::round
        assertEquals(Point64(1, -1), Point64(0.5, -0.5))
        assertEquals(Point64(3, -3), Point64(2.5, -2.5))
    }

    @Test
    fun intersectPointIsNotFused() {
        // both exact intersections have a coordinate of -100.5, and the tie rounds to even
        assertEquals(
            Point64(66, -100),
            getLineIntersectPt(Point64(-207, -383), Point64(350, 194), Point64(347, 193), Point64(-206, -384))
        )
        assertEquals(
            Point64(-100, 66),
            getLineIntersectPt(Point64(-383, -207), Point64(194, 350), Point64(193, 347), Point64(-384, -206))
        )
    }

    @Test
    fun intersectSnapsToNearbyEnd() {
        // the lines cross at (0.73, 0.09), which rounds to (1, 0), a unit beside the first segment's start, and that start
        // lies within half a unit of the second segment
        assertEquals(
            Point64(0, 0),
            getLineIntersectPt(Point64(0, 0), Point64(8, 1), Point64(-12, 2), Point64(8, -1))
        )
    }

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
    fun perpendicDistKeepsPrecision() {
        // differences must be taken before converting to double, which can't hold these
        // coordinates exactly
        val k = (1L shl 60) + 1
        assertEquals(9.0, Clipper.perpendicDistFromLineSqrd(Point64(k + 5, k + 3), Point64(k, k), Point64(k + 10, k)))
    }
}
