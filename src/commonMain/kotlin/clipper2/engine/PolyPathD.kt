package clipper2.engine

import Clipper
import Clipper.scalePathD
import clipper2.core.JsClassExport
import clipper2.core.Path64
import clipper2.core.PathD

@JsClassExport
open class PolyPathD internal constructor(parent: PolyPathBase? = null) : PolyPathBase(parent) {
    var polygon: PathD? = null
        private set

    var scale = 1.0

    override fun addChild(p: Path64): PolyPathBase? {
        val newChild = PolyPathD(this)
        newChild.scale = scale
        newChild.setPolygon(scalePathD(p, 1 / scale))
        children.add(newChild)
        return newChild
    }

    operator fun get(index: Int): PolyPathD {
        if (index < 0 || index >= children.size) {
            throw IllegalStateException()
        }
        return children[index] as PolyPathD
    }

    /** The area of this polygon and all polygons inside it. Holes count negative. */
    fun area(): Double = sumAreas { node -> (node as PolyPathD).polygon?.let { Clipper.area(it) } ?: 0.0 }

    private fun setPolygon(value: PathD) {
        polygon = value
    }

    override fun toString(): String {
        return "children: $count, polygon: $polygon"
    }
}
