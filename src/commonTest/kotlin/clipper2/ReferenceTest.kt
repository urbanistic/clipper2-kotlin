package clipper2

import Clipper
import clipper2.core.ClipType
import clipper2.core.FillRule
import clipper2.core.Path64
import clipper2.core.PathD
import clipper2.core.Paths64
import clipper2.core.PathsD
import clipper2.core.Point64
import clipper2.core.PointD
import clipper2.core.Rect64
import clipper2.core.RectD
import clipper2.engine.Clipper64
import clipper2.engine.ClipperD
import clipper2.engine.PolyPath64
import clipper2.engine.PolyPathBase
import clipper2.engine.PolyPathD
import clipper2.engine.PolyTree64
import clipper2.engine.PolyTreeD
import clipper2.offset.ClipperOffset
import clipper2.offset.DeltaCallback64
import clipper2.offset.EndType
import clipper2.offset.JoinType
import kotlin.test.Test
import kotlin.test.fail

/**
 * Compares our results with those of C++ Clipper2, point by point. `tools/cpp-reference` writes the files.
 *
 * `reference/known-differences.txt` lists the cases that still differ. A case that differs and is not listed fails the
 * test, and so does a listed case that is right by now: remove it from the list. The cases under "endless" are skipped,
 * because they never end at the moment.
 */
class ReferenceTest {
    @Test
    fun booleans() = compare("boolean") { case ->
        val clipper = Clipper64()
        clipper.preserveCollinear = case.boolean("preserveCollinear")
        clipper.reverseSolution = case.boolean("reverseSolution")
        clipper.addSubjects(case.paths("subject"))
        clipper.addOpenSubjects(case.paths("open"))
        clipper.addClips(case.paths("clip"))
        checkBoolean(case, clipper)
    }

    @Test
    fun files() {
        val files = mutableMapOf<String, List<ClipperFileIO.TestCase>>()
        compare("files") { case ->
            val input = files.getOrPut(case["file"]) {
                ClipperFileIO.loadTestCases(case["file"])
            }[
                case["number"].toInt() -
                    1
            ]
            check("clipType") { input.clipType.toString() }
            check("fillRule") { input.fillRule.toString() }
            check("points") {
                listOf(input.subj, input.subj_open, input.clip).sumOf { p -> p.sumOf { it.size } }.toString()
            }
            val clipper = Clipper64()
            clipper.addSubjects(input.subj)
            clipper.addOpenSubjects(input.subj_open)
            clipper.addClips(input.clip)
            checkBoolean(case, clipper)
        }
    }

    private fun Comparison.checkBoolean(case: Case, clipper: Clipper64) {
        val clipType = ClipType.valueOf(case["clipType"])
        val fillRule = FillRule.valueOf(case["fillRule"])
        val closed = Paths64()
        val open = Paths64()
        // a failed execute must not look like an empty solution
        check("closedOut") { if (clipper.execute(clipType, fillRule, closed, open)) text(closed) else "failed" }
        check("openOut") { text(open) }
        val tree = PolyTree64()
        check("tree") { if (clipper.execute(clipType, fillRule, tree, Paths64())) shorten(text(tree)) else "failed" }
    }

    @Test
    fun offsets() = compare("offset") { case ->
        fun offset() = ClipperOffset(
            case["miterLimit"].toDouble(),
            case["arcTolerance"].toDouble(),
            case.boolean("preserveCollinear"),
            case.boolean("reverseSolution")
        ).apply {
            val delta = case["delta"].toDouble()
            if ("nonNegativeInput" in case) nonNegativeInput = case.boolean("nonNegativeInput")
            if ("clampToRange" in case) clampToRange = case.boolean("clampToRange")
            if ("callback" in case && case.boolean("callback")) {
                deltaCallback = DeltaCallback64 { path, _, current, previous ->
                    delta * ((current * 2 % path.size) + previous % 2) / 4
                }
            }
            var i = 0
            while ("group$i" in case) {
                val (join, end, paths) = case["group${i++}"].split(" ", limit = 3)
                addPaths(parsePaths(paths), JoinType.valueOf(join), EndType.valueOf(end))
            }
        }
        val offset = offset()
        check("solution") { text(Paths64().also { offset.execute(case["delta"].toDouble(), it) }) }
        if ("errorCode" in case) check("errorCode") { offset.errorCode.toString() }
        val tree = PolyTree64().also { offset().execute(case["delta"].toDouble(), it) }
        check("tree") { if (case["tree"].startsWith("#")) shorten(text(tree)) else text(tree) }
    }

    @Test
    fun rectClips() = compare("rectclip") { case ->
        val (leftTop, rightBottom) = parsePath(case["rect"])
        val rect = Rect64(leftTop.x, leftTop.y, rightBottom.x, rightBottom.y)
        check("solution") { text(Clipper.executeRectClip(rect, case.paths("paths"))) }
        check("lines") { text(Clipper.executeRectClipLines(rect, case.paths("paths"))) }
    }

    @Test
    fun minkowskis() = compare("minkowski") { case ->
        val pattern = case.paths("pattern")[0]
        val path = case.paths("path")[0]
        check("sum") { text(Clipper.minkowskiSum(pattern, path, case.boolean("isClosed"))) }
        check("diff") { text(Clipper.minkowskiDiff(pattern, path, case.boolean("isClosed"))) }
    }

    @Test
    fun helpers() = compare("helpers") { case ->
        val path = case.paths("path")[0]
        val epsilon = case["epsilon"].toDouble()
        checkDoubles("area") { listOf(Clipper.area(path)) }
        check("bounds") { Clipper.getBounds(path).let { "${it.left},${it.top} ${it.right},${it.bottom}" } }
        check("simplifyClosed") { text(Clipper.simplifyPath(path, epsilon, true)) }
        check("simplifyOpen") { text(Clipper.simplifyPath(path, epsilon, false)) }
        check("ramerDouglasPeucker") { text(Clipper.ramerDouglasPeuckerPath(path, epsilon)) }
        check("trimClosed") { text(Clipper.trimCollinear(path, false)) }
        check("trimOpen") { text(Clipper.trimCollinear(path, true)) }
        check("stripClosed") { text(Clipper.stripDuplicates(path, true)) }
        check("stripOpen") { text(Clipper.stripDuplicates(path, false)) }
        check("pointInPolygon") { case.paths("points")[0].joinToString(" ") { Clipper.pointInPolygon(it, path).name } }
        val (radiusX, radiusY, steps) = case["ellipse"].split(" ")
        check("ellipseOut") { text(Clipper.ellipse(path[0], radiusX.toDouble(), radiusY.toDouble(), steps.toInt())) }
    }

    @Test
    fun doubles() = compare("double") { case ->
        val precision = case["precision"].toInt()
        val subject = case.pathsD("subject")
        val clip = case.pathsD("clip")
        val clipper = ClipperD(precision)
        clipper.addSubjects(subject)
        clipper.addOpenSubjects(case.pathsD("open"))
        clipper.addClips(clip)
        val clipType = ClipType.valueOf(case["clipType"])
        val fillRule = FillRule.valueOf(case["fillRule"])
        val closed = PathsD()
        val open = PathsD()
        checkD("closedOut") { if (clipper.execute(clipType, fillRule, closed, open)) text(closed) else "failed" }
        checkD("openOut") { text(open) }
        val tree = PolyTreeD()
        checkD("tree") { if (clipper.execute(clipType, fillRule, tree, PathsD())) text(tree) else "failed" }
        checkD("inflated") {
            val delta = case["delta"].toDouble()
            text(Clipper.inflatePaths(subject, delta, JoinType.Miter, EndType.Polygon, 2.0, precision))
        }
        val (leftTop, rightBottom) = parsePathD(case["rect"])
        val rect = RectD(leftTop.x, leftTop.y, rightBottom.x, rightBottom.y)
        checkD("rectClip") { text(Clipper.executeRectClip(rect, subject, precision)) }
        checkD("rectClipLines") { text(Clipper.executeRectClipLines(rect, subject, precision)) }
        checkD("minkowskiSum") { text(Minkowski.sum(clip[0], subject[0], true, precision)) }
        checkD("minkowskiDiff") { text(Minkowski.diff(clip[0], subject[0], true, precision)) }
        checkD("trimmed") { text(PathsD().apply { add(Clipper.trimCollinear(subject[0], precision, false)) }) }
        checkDoubles("area") { listOf(Clipper.area(subject)) }
    }

    /** A block of the reference file, as "key value" lines. */
    private class Case(block: String) {
        private val values = block.lines().associate { it.substringBefore(' ') to it.substringAfter(' ', "") }
        val number = this["case"].substringBefore(' ').toInt()

        operator fun get(key: String) = values.getValue(key)
        operator fun contains(key: String) = key in values
        fun boolean(key: String): Boolean = this[key].toBooleanStrict()
        fun paths(key: String): Paths64 = parsePaths(this[key])
        fun pathsD(key: String): PathsD = PathsD().apply { split(this@Case[key]).forEach { add(parsePathD(it)) } }
    }

    private class Comparison(val file: String, val case: Case) {
        val differing = mutableMapOf<String, String>()

        fun check(key: String, actual: () -> String) = compare(key, { it }, actual)

        /** The digits of a Double depend on the platform, so this compares the numbers. */
        fun checkD(key: String, actual: () -> String) = compare(key, { numbers(it) }, actual)

        fun checkDoubles(key: String, actual: () -> List<Double>) = checkD(key) { actual().joinToString(" ") }

        private fun compare(key: String, normalize: (String) -> Any, actual: () -> String) {
            val expected = case[key]
            val text = try {
                actual()
            } catch (e: Exception) {
                e.toString()
            }
            if (normalize(text) != normalize(expected)) differing[key] = "expected $expected\n  but was  $text"
        }

        private fun numbers(text: String): List<Any> =
            tokens.findAll(text).map { it.value.toDoubleOrNull()?.plus(0.0) ?: it.value }.toList()
    }

    private fun compare(file: String, check: Comparison.(Case) -> Unit) {
        val known = testText("reference/known-differences.txt").lines().filter { it.startsWith("$file.") }
            .associate { it.substringBefore(' ') to it.substringAfter(' ').split(' ').map(String::toInt).toSet() }
        val endless = known["$file.endless"].orEmpty()
        val actual = mutableMapOf<String, MutableMap<Int, String>>()
        for (block in testText("reference/$file.txt").trimEnd('\n').split("\n\n")) {
            val case = Case(block)
            if (case.number in endless) continue
            val comparison = Comparison(file, case)
            comparison.check(case)
            for ((key, text) in comparison.differing) {
                actual.getOrPut("$file.$key") { mutableMapOf() }[case.number] =
                    text
            }
        }
        val messages = mutableListOf<String>()
        for (key in known.keys + actual.keys - "$file.endless") {
            val expectedCases = known[key].orEmpty()
            val cases = actual[key].orEmpty()
            val new = cases.keys - expectedCases
            val fixed = expectedCases - cases.keys
            if (new.isEmpty() && fixed.isEmpty()) continue
            messages += "$key: new differences $new, no longer different $fixed"
            new.firstOrNull()?.let { messages += "  case $it ${cases[it]!!.take(1000)}" }
            messages +=
                "the line of known-differences.txt for this state:\n$key ${cases.keys.sorted().joinToString(" ")}"
        }
        if (messages.isNotEmpty()) fail(messages.joinToString("\n"))
    }

    private companion object {
        val tokens = Regex("[\\[\\]]|[^\\[\\], ]+")

        fun split(text: String): List<String> =
            if (text.isEmpty()) emptyList() else text.removeSurrounding("[", "]").split("][")

        fun parsePathD(text: String): PathD = PathD().apply {
            for (point in text.split(' ')) {
                if (point.isNotEmpty()) {
                    add(
                        PointD(point.substringBefore(',').toDouble(), point.substringAfter(',').toDouble())
                    )
                }
            }
        }

        fun parsePath(text: String): Path64 = Path64().apply {
            for (point in text.split(' ')) {
                if (point.isNotEmpty()) {
                    add(
                        Point64(point.substringBefore(',').toLong(), point.substringAfter(',').toLong())
                    )
                }
            }
        }

        fun parsePaths(text: String): Paths64 = Paths64().apply { split(text).forEach { add(parsePath(it)) } }

        fun points(path: Path64): String = path.joinToString(" ") { "${it.x},${it.y}" }

        fun points(path: PathD): String = path.joinToString(" ") { "${it.x},${it.y}" }

        fun text(path: Path64): String = "[${points(path)}]"

        fun text(paths: Paths64): String = paths.joinToString("") { text(it) }

        fun text(paths: PathsD): String = paths.joinToString("") { "[${points(it)}]" }

        fun text(tree: PolyPathBase): String = tree.children.joinToString("") {
            val points = if (it is PolyPath64) points(it.polygon!!) else points((it as PolyPathD).polygon!!)
            "[$points${text(it)}]"
        }

        /** As `Shorten` in generate.cpp. */
        fun shorten(text: String): String {
            if (text.length <= 2000) return text
            var hash = -0x340d631b7bdddcdb
            for (c in text) hash = (hash xor c.code.toLong()) * 0x100000001b3
            return "#${text.length} $hash"
        }
    }
}
