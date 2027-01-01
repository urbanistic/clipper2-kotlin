package clipper2.offset

import clipper2.core.InternalClipper.MAX_COORD
import clipper2.core.InternalClipper.MIN_COORD
import clipper2.core.Path64
import clipper2.core.Paths64
import clipper2.core.Point64

/** The paths of one call of [ClipperOffset.addPaths]. */
internal class Group(source: Paths64, val joinType: JoinType, val endType: EndType) {
    /** Copies of the added paths, without duplicate vertices and empty paths. */
    val paths = mutableListOf<Path64>()

    /** The area of each path, only for polygons. */
    val areas: List<ExactArea>

    /** The index of the largest polygon, which is an outer one. */
    val outerIndex: Int

    /** The sign of the largest polygon's area, 0 if there is none. */
    val outerSign: Int

    /** Whether the input reached beyond the coordinate range. [paths] is limited to it. */
    var isOutOfRange = false
        private set

    /** Whether the outer polygons have a negative orientation. Set by [GroupOrienter]. */
    var isReversed = false

    /** Which paths are holes that no outer polygon encloses, or null if there are none. Set by [GroupOrienter]. */
    var strays: BooleanArray? = null

    init {
        val isJoined = endType == EndType.Polygon || endType == EndType.Joined
        for (path in source) {
            val copy = Path64()
            var last: Point64? = null
            for (pt in path) {
                val limited = Point64(pt.x.coerceIn(MIN_COORD, MAX_COORD), pt.y.coerceIn(MIN_COORD, MAX_COORD))
                if (limited != pt) isOutOfRange = true
                if (limited == last) continue
                copy.add(limited)
                last = limited
            }
            if (isJoined) while (copy.size > 1 && copy[copy.lastIndex] == copy[0]) copy.removeAt(copy.lastIndex)
            if (copy.isNotEmpty()) paths.add(copy)
        }

        areas = if (endType == EndType.Polygon) paths.map { ExactArea(it) } else emptyList()
        var largest = -1
        for (i in areas.indices) {
            // the first path wins a tie
            if (areas[i].sign != 0 && (largest < 0 || areas[i] > areas[largest])) largest = i
        }
        outerIndex = if (largest < 0) 0 else largest
        outerSign = if (largest < 0) 0 else areas[largest].sign
    }

    fun isStray(index: Int): Boolean = strays?.get(index) ?: false
}
