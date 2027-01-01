package clipper2.offset

import Clipper
import clipper2.core.Path64
import clipper2.core.Point64
import clipper2.core.Rect64
import clipper2.engine.PointInPolygonResult
import clipper2.engine.StripeIndex

/**
 * Finds out which groups are wound negatively and which holes are stray, as `ClipperOffset::SetGroupOrientations` in C++.
 *
 * A group's outer polygons share the orientation of its largest one, which a hole touching its outer or a stray sliver
 * left by clipping can't outweigh. Marking a group as reversed (and negating its delta) is much cheaper than reversing
 * every path.
 */
internal class GroupOrienter(private val groups: List<Group>) {
    private class PathRef(val group: Group, val pathIndex: Int) {
        val path: Path64 get() = group.paths[pathIndex]
        val area: ExactArea get() = group.areas[pathIndex]
        val isLargest: Boolean get() = pathIndex == group.outerIndex
        val isOuter: Boolean get() = area.sign < 0 == group.isReversed
        val bounds: Rect64 by lazy(LazyThreadSafetyMode.NONE) { Clipper.getBounds(path) }
        private var index: StripeIndex? = null

        /** A large polygon gets an index on its first use, since many small paths may be tested against it. */
        fun locate(pt: Point64): PointInPolygonResult {
            if (path.size < INDEX_THRESHOLD) return Clipper.pointInPolygon(pt, path)
            val index = index ?: StripeIndex.ofPath(path).also { index = it }
            return if (index.isEmpty()) Clipper.pointInPolygon(pt, path) else index.pointInPolygon(pt)
        }

        /**
         * Whether this path lies inside [container], judged by the first vertex that isn't on the container's edge. A
         * path touching it at every vertex counts as inside.
         */
        fun isInside(container: PathRef): Boolean {
            for (pt in path) {
                val result = container.locate(pt)
                if (result != PointInPolygonResult.IsOn) return result == PointInPolygonResult.IsInside
            }
            return true
        }

        /** Whether any vertex of this path is inside [container], or all of them are on its edge. */
        fun hasVertexInside(container: PathRef): Boolean {
            var allOn = true
            for (pt in path) {
                val result = container.locate(pt)
                if (result == PointInPolygonResult.IsInside) return true
                if (result == PointInPolygonResult.IsOutside) allOn = false
            }
            return allOn
        }
    }

    private val refs = mutableListOf<PathRef>()

    /** Each group's paths in [refs]. */
    private val ranges = mutableMapOf<Group, IntRange>()
    private val largest = mutableMapOf<Group, PathRef>()

    // The outer polygons are active, so a hole looking for one skips the holes around it. Holes inside their own group's
    // outer don't need the tree at all.
    private val tree by lazy(LazyThreadSafetyMode.NONE) {
        BoundsTree(
            refs.map {
                it.bounds
            }
        ).also { tree -> refs.forEachIndexed { i, ref -> tree.setActive(i, ref.isOuter) } }
    }

    fun orient() {
        for (group in groups) {
            group.isReversed = group.outerSign < 0
            group.strays = null
            val first = refs.size
            for (i in group.areas.indices) {
                if (group.areas[i].sign != 0) refs.add(PathRef(group, i).also { if (it.isLargest) largest[group] = it })
            }
            ranges[group] = first until refs.size
        }
        // only a group wound against another can hold that group's holes
        val isMixed = groups.any { it.outerSign > 0 } && groups.any { it.outerSign < 0 }
        if (!isMixed && refs.all { it.isOuter }) return

        // A group wound against another holds that group's holes when its largest path lies inside one of that group's
        // outers, and the innermost enclosing path decides, so a group inside another group's hole stays an island. A
        // hole that no outer at least as large encloses is stray and contributes nothing, since offsetting it alone
        // would leave the loops its concave joins add. Each decision depends only on paths at least as large, so
        // settling from the largest path down, with a group's own largest path first among equals, settles everything
        // in one pass whatever the order of addPaths. Without mixed orientations any order will do.
        val order = if (isMixed) {
            refs.indices.sortedWith { a, b ->
                val bySize = refs[b].area.compareTo(refs[a].area)
                if (bySize != 0) bySize else refs[b].isLargest.compareTo(refs[a].isLargest)
            }
        } else {
            refs.indices
        }
        for (i in order) {
            val ref = refs[i]
            if (ref.isLargest) {
                if (isMixed && isHoleOfOtherGroup(ref)) {
                    ref.group.isReversed = !ref.group.isReversed
                    for (k in ranges.getValue(ref.group)) tree.setActive(k, refs[k].isOuter)
                }
            } else if (!ref.isOuter && !isEnclosed(ref)) {
                val strays = ref.group.strays ?: BooleanArray(ref.group.paths.size).also { ref.group.strays = it }
                strays[ref.pathIndex] = true
            }
        }
    }

    private fun isHoleOfOtherGroup(ref: PathRef): Boolean {
        val enclosers = mutableListOf<PathRef>()
        tree.query(activeOnly = false, { it.contains(ref.bounds) }) { i ->
            val other = refs[i]
            if (other.group !== ref.group && other.area > ref.area && !other.group.isStray(other.pathIndex)) {
                enclosers.add(other)
            }
        }
        enclosers.sortWith { a, b -> a.area.compareTo(b.area) }
        var innermost: PathRef? = null
        for (other in enclosers) {
            if (innermost != null && other.area > innermost.area) break
            if (!ref.isInside(other)) continue
            innermost = other
            // the enclosing path must be one of its group's outers, wound against this group
            if (other.isOuter && other.area.sign != ref.group.outerSign) return true
        }
        return false
    }

    /** A hole with a vertex inside an outer counts as enclosed, so one poking out still cuts it. */
    private fun isEnclosed(hole: PathRef): Boolean {
        val ownOuter = largest.getValue(hole.group)
        if (ownOuter.isOuter && hole.hasVertexInside(ownOuter)) return true
        var isEnclosed = false
        tree.query(activeOnly = true, { !isEnclosed && it.intersects(hole.bounds) }) { i ->
            if (refs[i].area >= hole.area) isEnclosed = hole.hasVertexInside(refs[i])
        }
        return isEnclosed
    }

    private companion object {
        const val INDEX_THRESHOLD = 64
    }
}
