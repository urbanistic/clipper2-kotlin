package clipper2

import clipper2.core.ClipType
import clipper2.core.FillRule
import clipper2.core.Path64
import clipper2.core.Paths64
import clipper2.core.Point64

/** A case of upstream's text files. [area] and [count] are the stored results, or 0. */
internal class TestCase(val number: Int) {
    var clipType = ClipType.None
    var fillRule = FillRule.EvenOdd
    var area = 0L
    var count = 0
    val subject = Paths64()
    val subjectOpen = Paths64()
    val clip = Paths64()
}

private val NUMBER = Regex("-?\\d+")

/** Reads all cases of a file in `resources`, as `LoadTestNum` in upstream's `ClipFileLoad.cpp` does. */
internal fun loadTestCases(fileName: String): List<TestCase> {
    val cases = mutableListOf<TestCase>()
    var paths: Paths64? = null
    for (line in testText(fileName).lineSequence()) {
        if ("CAPTION:" in line) {
            cases.add(TestCase(cases.size + 1))
            paths = null
            continue
        }
        val case = cases.lastOrNull() ?: continue
        if (paths != null && line.trimStart().firstOrNull().let { it == '-' || it in '0'..'9' }) {
            paths.add(parsePath(line))
            continue
        }
        paths = null
        when {
            "INTERSECTION" in line -> case.clipType = ClipType.Intersection
            "UNION" in line -> case.clipType = ClipType.Union
            "DIFFERENCE" in line -> case.clipType = ClipType.Difference
            "XOR" in line -> case.clipType = ClipType.Xor
            "EVENODD" in line -> case.fillRule = FillRule.EvenOdd
            "NONZERO" in line -> case.fillRule = FillRule.NonZero
            "POSITIVE" in line -> case.fillRule = FillRule.Positive
            "NEGATIVE" in line -> case.fillRule = FillRule.Negative
            "SOL_AREA" in line -> case.area = NUMBER.find(line)?.value?.toLong() ?: 0
            "SOL_COUNT" in line -> case.count = NUMBER.find(line)?.value?.toInt() ?: 0
            "SUBJECTS_OPEN" in line -> paths = case.subjectOpen
            "SUBJECTS" in line -> paths = case.subject
            "CLIPS" in line -> paths = case.clip
        }
    }
    return cases
}

private fun parsePath(line: String) = Path64().apply {
    for (xy in NUMBER.findAll(line).map { it.value.toLong() }.chunked(2)) add(Point64(xy[0], xy[1]))
}
