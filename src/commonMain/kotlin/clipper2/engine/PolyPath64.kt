package clipper2.engine

import Clipper
import clipper2.core.Path64
import kotlin.jvm.JvmOverloads

/**
 * PolyPath64 objects are contained inside PolyTree64s and represents a single
 * polygon contour. PolyPath64s can also contain children, and there's no limit
 * to nesting. Each child's Polygon will be inside its parent's Polygon.
 */
open class PolyPath64 @JvmOverloads constructor(parent: PolyPathBase? = null) : PolyPathBase(parent) {
    var polygon: Path64? = null
        private set

    override fun addChild(p: Path64): PolyPathBase {
        val newChild = PolyPath64(this)
        newChild.setPolygon(p)
        children.add(newChild)
        return newChild
    }

    operator fun get(index: Int): PolyPath64 {
        if (index < 0 || index >= children.size) {
            throw IllegalStateException()
        }
        return children[index] as PolyPath64
    }

    /** The area of this polygon and all polygons inside it. Holes count negative. */
    fun area(): Double = sumAreas { node -> (node as PolyPath64).polygon?.let { Clipper.area(it) } ?: 0.0 }

    private fun setPolygon(value: Path64) {
        polygon = value
    }

    override fun toString(): String {
        return "children: $count, polygon: $polygon"
    }
}
