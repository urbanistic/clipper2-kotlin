package clipper2.engine

import clipper2.core.Path64

abstract class PolyPathBase(var parent: PolyPathBase? = null) : Iterable<PolyPathBase?> {
    var children: MutableList<PolyPathBase> = mutableListOf()

    fun childrenAsArray(): Array<PolyPathBase> {
        return children.toTypedArray()
    }

    override fun iterator(): NodeIterator {
        return NodeIterator(children)
    }

    private fun getLevel(): Int {
        var result = 0
        var pp: PolyPathBase? = parent
        while (pp != null) {
            ++result
            pp = pp.parent
        }
        return result
    }

    val isHole: Boolean
        /**
         * Indicates whether the Polygon property represents a hole or the outer bounds
         * of a polygon.
         */
        get() {
            val lvl = getLevel()
            return lvl != 0 && lvl and 1 == 0
        }

    val count: Int
        /**
         * Indicates the number of contained children.
         */
        get() = children.size

    abstract fun addChild(p: Path64): PolyPathBase?

    /**
     * This method clears the Polygon and deletes any contained children.
     */
    fun clear() {
        children.clear()
    }

    // A tree nests as deep as its input does, so these walks keep the path down the tree in a list instead of recursing.

    private class Frame(val node: PolyPathBase, var sum: Double) {
        var next = 0
    }

    /** Calls [action] for this node and then for its descendants, each before its children. */
    internal fun forEachNode(action: (PolyPathBase) -> Unit) {
        action(this)
        val path = mutableListOf(Frame(this, 0.0))
        while (path.isNotEmpty()) {
            val top = path[path.lastIndex]
            if (top.next == top.node.children.size) {
                path.removeAt(path.lastIndex)
                continue
            }
            val child = top.node.children[top.next++]
            action(child)
            path.add(Frame(child, 0.0))
        }
    }

    /** The sum of [area] over this node and its descendants, added in the same order as C++ does. */
    internal fun sumAreas(area: (PolyPathBase) -> Double): Double {
        val path = mutableListOf(Frame(this, area(this)))
        while (true) {
            val top = path[path.lastIndex]
            if (top.next < top.node.children.size) {
                val child = top.node.children[top.next++]
                path.add(Frame(child, area(child)))
                continue
            }
            path.removeAt(path.lastIndex)
            if (path.isEmpty()) return top.sum
            path[path.lastIndex].sum += top.sum
        }
    }
}
