package clipper2.offset

import clipper2.core.Rect64
import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/**
 * A static R-tree, packed by sorting the boxes into tiles. Tiling by rank rather than by coordinate keeps it balanced
 * however the boxes cluster. Boxes can be marked active, and each node counts its active boxes, so a query for active
 * boxes skips whole subtrees of the others.
 */
internal class BoundsTree(private val boxes: List<Rect64>) {
    /** Covers the run of [count] items of its level from [first]. */
    private class Node(val bounds: Rect64, val first: Int, val count: Int) {
        var activeCount = 0
    }

    /** [items] are nodes of the level below, or boxes, and [parents] maps each of those to the node covering it. */
    private class Level(val items: List<Int>, val parents: IntArray, val nodes: List<Node>)

    private val isActive = BooleanArray(boxes.size)
    private val levels = mutableListOf<Level>()

    init {
        var rects = boxes
        while (rects.isNotEmpty()) {
            val items = tileOrder(rects)
            val parents = IntArray(rects.size)
            val nodes = mutableListOf<Node>()
            for (first in items.indices step NODE_SIZE) {
                val count = min(NODE_SIZE, items.size - first)
                val bounds = Rect64(false)
                for (i in first until first + count) {
                    val rect = rects[items[i]]
                    bounds.left = min(bounds.left, rect.left)
                    bounds.top = min(bounds.top, rect.top)
                    bounds.right = max(bounds.right, rect.right)
                    bounds.bottom = max(bounds.bottom, rect.bottom)
                    parents[items[i]] = nodes.size
                }
                nodes.add(Node(bounds, first, count))
            }
            levels.add(Level(items, parents, nodes))
            if (nodes.size == 1) break
            rects = nodes.map { it.bounds }
        }
    }

    fun setActive(box: Int, active: Boolean) {
        if (isActive[box] == active) return
        isActive[box] = active
        var item = box
        for (level in levels) {
            item = level.parents[item]
            level.nodes[item].activeCount += if (active) 1 else -1
        }
    }

    /**
     * Calls [action] with the index of every box, or every active one, that [meets] accepts. [meets] must also accept
     * every rectangle that encloses an accepted one.
     */
    fun query(activeOnly: Boolean, meets: (Rect64) -> Boolean, action: (Int) -> Unit) {
        if (levels.isEmpty()) return
        // a level holds 16 times as many boxes as the one below, so this recursion stays shallow
        fun visit(levelIndex: Int, nodeIndex: Int) {
            val level = levels[levelIndex]
            val node = level.nodes[nodeIndex]
            if (activeOnly && node.activeCount == 0 || !meets(node.bounds)) return
            for (i in node.first until node.first + node.count) {
                val item = level.items[i]
                if (levelIndex > 0) {
                    visit(levelIndex - 1, item)
                } else if ((!activeOnly || isActive[item]) && meets(boxes[item])) {
                    action(item)
                }
            }
        }
        visit(levels.lastIndex, 0)
    }

    private companion object {
        const val NODE_SIZE = 16

        /** Sorts by x into vertical slices, about as many as there are tiles per slice, then by y. */
        fun tileOrder(rects: List<Rect64>): List<Int> {
            val tiles = (rects.size + NODE_SIZE - 1) / NODE_SIZE
            val slices = ceil(sqrt(tiles.toDouble())).toInt()
            val sliceLength = (tiles + slices - 1) / slices * NODE_SIZE
            return rects.indices.sortedBy { rects[it].left / 2.0 + rects[it].right / 2.0 }
                .chunked(sliceLength)
                .flatMap { slice -> slice.sortedBy { rects[it].top / 2.0 + rects[it].bottom / 2.0 } }
        }
    }
}
