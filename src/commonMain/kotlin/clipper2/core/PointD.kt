@file:Suppress("unused")

package clipper2.core

import kotlin.js.JsName

/**
 * The PointD structure is used to represent a single floating point coordinate.
 * A series of these coordinates forms a PathD structure.
 */
@JsClassExport
class PointD(var x: Double = 0.0, var y: Double = 0.0) {

    @JsName("zero")
    constructor() : this(0.0, 0.0)

    @JsName("ofPointD")
    constructor(pt: PointD) : this(pt.x, pt.y)

    @JsName("ofPoint64")
    constructor(pt: Point64) : this(pt.x.toDouble(), pt.y.toDouble())

    @JsName("ofPointDScale")
    constructor(pt: PointD, scale: Double) : this(pt.x * scale, pt.y * scale)

    @JsName("ofPoint64Scale")
    constructor(pt: Point64, scale: Double) : this(pt.x * scale, pt.y * scale)

    @JsName("ofLong")
    constructor(x: Long, y: Long) : this(x.toDouble(), y.toDouble())

    fun negate() {
        x = -x
        y = -y
    }

    override fun toString(): String {
        return "($x,$y) "
    }

    /**
     * Compares the coordinates exactly, so that equality is transitive and consistent with [hashCode]. 0.0 equals -0.0, and
     * NaN equals NaN. See [opEquals] for a comparison with a tolerance.
     */
    override fun equals(other: Any?): Boolean =
        // adding 0.0 turns -0.0 into 0.0
        other is PointD && (x + 0.0).compareTo(other.x + 0.0) == 0 && (y + 0.0).compareTo(other.y + 0.0) == 0

    override fun hashCode(): Int = 31 * (x + 0.0).hashCode() + (y + 0.0).hashCode()

    fun clone(): PointD {
        return PointD(x, y)
    }

    companion object {
        fun opEquals(lhs: PointD, rhs: PointD): Boolean {
            return InternalClipper.isAlmostZero(lhs.x - rhs.x) && InternalClipper.isAlmostZero(lhs.y - rhs.y)
        }

        fun opNotEquals(lhs: PointD, rhs: PointD): Boolean {
            return !InternalClipper.isAlmostZero(lhs.x - rhs.x) || !InternalClipper.isAlmostZero(lhs.y - rhs.y)
        }
    }
}
