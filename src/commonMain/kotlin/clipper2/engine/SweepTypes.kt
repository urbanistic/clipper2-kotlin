package clipper2.engine

import clipper2.core.InternalClipper.roundHalfEven
import clipper2.core.Path64
import clipper2.core.PathType
import clipper2.core.Point64
import clipper2.core.Rect64
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

// The data structures of the sweep, as in clipper.engine.h of C++ Clipper2. They share their points, so the engine never
// changes a Point64: it copies the points when they come in and when they go out.
//
// UP and DOWN are premised on displays whose y axis points down.

internal object VertexFlags {
    const val NONE = 0
    const val OPEN_START = 1
    const val OPEN_END = 2
    const val LOCAL_MAX = 4
    const val LOCAL_MIN = 8
}

/** A point of an input path, in a ring that separates the path into ascending and descending bounds. */
internal class Vertex(val pt: Point64) {
    var next: Vertex = this
    var prev: Vertex = this
    var flags = VertexFlags.NONE

    val isOpenEnd: Boolean get() = flags and (VertexFlags.OPEN_START or VertexFlags.OPEN_END) != 0
    val isMaxima: Boolean get() = flags and VertexFlags.LOCAL_MAX != 0
    val isMinima: Boolean get() = flags and VertexFlags.LOCAL_MIN != 0
}

/** A point of a solution, in a ring. */
internal class OutPt(val pt: Point64, var outrec: OutRec) {
    var next: OutPt = this
    var prev: OutPt = this

    /** Whether a [HorzSegment] starts here. */
    var hasHorz = false
}

/** A path of the solution. Edges in the AEL point to one while they form a part of it. */
internal class OutRec(val idx: Int) {
    var owner: OutRec? = null
    var frontEdge: Active? = null
    var backEdge: Active? = null
    var pts: OutPt? = null
    var polypath: PolyPathBase? = null
    var splits: MutableList<OutRec>? = null
    var recursiveSplit: OutRec? = null
    var bounds = Rect64()
    var path = Path64()
    var isOpen = false

    /** A loop split off as a twist lies inside its owner. */
    var isTwist = false

    /** Still to be judged, see [TwistLoop]. */
    var isPending = false

    /** Closed by the sweep, until a split or redirect makes [isSweepOuter] stale. */
    var isSweepRing = false
    var isSweepOuter = false

    /** Placed where the sweep nests it, so rings that the sweep put beside it can share its parent. */
    var nestsAsSweep = false

    /** Joined into its owner before closing, so the sweep nests rings beside it as beside its owner. */
    var isJoined = false

    /** Emptied other than by a join, so its owner doesn't stand in for it. */
    var isDisposed = false

    /** Built only when the tree needs it, once [pts] no longer changes. */
    var pipIndex: StripeIndex? = null

    fun setSides(front: Active, back: Active) {
        frontEdge = front
        backEdge = back
    }

    fun swapFrontBackSides() {
        val front = frontEdge
        frontEdge = backEdge
        backEdge = front
        pts = pts!!.next
    }

    fun dispose() {
        pts = null
        isDisposed = true
    }

    fun addSplit(split: OutRec) {
        val list = splits ?: mutableListOf<OutRec>().also { splits = it }
        list.add(split)
    }
}

internal enum class JoinWith {
    None,
    Left,
    Right
}

/** The edge of a bound that crosses the current scanbeam. */
internal class Active(val localMin: LocalMinima, val windDx: Int, var vertexTop: Vertex) {
    var bot: Point64 = localMin.vertex.pt
    var top: Point64 = vertexTop.pt

    /** The x at the current scanline. */
    var currX: Long = bot.x

    // bot and top again. In JS a Long is a BigInt, and far slower than a Double.
    var botXd = 0.0
        private set
    var botYd = 0.0
        private set
    var topXd = 0.0
        private set
    var topYd = 0.0
        private set

    /** The coordinates are so small that a Double holds them and their differences exactly. */
    var isSmall = false
        private set

    /** The inverted slope: 0 is vertical, -max points right and +max left. */
    var dx = 0.0
        private set
    var isHorizontal = false
        private set
    var windCount = 0

    /** The winding count of the opposite polytype. */
    var windCount2 = 0
    var outrec: OutRec? = null

    // AEL: the 'active edge list' (Vatti's AET - active edge table) links all edges of the current scanbeam from left to
    // right. A scanbeam is a horizontal beam that sweeps from bottom to top over the paths.
    var prevInAEL: Active? = null
    var nextInAEL: Active? = null

    /** The next horizontal waiting to be processed. */
    var nextInSEL: Active? = null

    /** The next edge that ends at the top of the scanbeam. */
    var nextAtTop: Active? = null
    var isLeftBound = false
    var joinWith = JoinWith.None

    val isOpen: Boolean get() = localMin.isOpen
    val polytype: PathType get() = localMin.polytype
    val isHot: Boolean get() = outrec != null
    val isFront: Boolean get() = this === outrec!!.frontEdge
    val isJoined: Boolean get() = joinWith != JoinWith.None
    val isOpenEnd: Boolean get() = vertexTop.isOpenEnd
    val isMaxima: Boolean get() = vertexTop.isMaxima
    val isHeadingRightHorz: Boolean get() = dx == -Double.MAX_VALUE
    val isHeadingLeftHorz: Boolean get() = dx == Double.MAX_VALUE
    val nextVertex: Vertex get() = if (windDx > 0) vertexTop.next else vertexTop.prev

    /** The top of the alternate edge (ie left or right bound) during edge insertion. */
    val prevPrevVertex: Vertex get() = if (windDx > 0) vertexTop.prev.prev else vertexTop.next.next

    init {
        updateDx()
    }

    /** To be called after every change of [bot] or [top]. */
    fun updateDx() {
        botXd = bot.x.toDouble()
        botYd = bot.y.toDouble()
        topXd = top.x.toDouble()
        topYd = top.y.toDouble()
        isSmall = abs(botXd) <= SMALL && abs(botYd) <= SMALL && abs(topXd) <= SMALL && abs(topYd) <= SMALL
        val width = if (isSmall) topXd - botXd else (top.x - bot.x).toDouble()
        val height = if (isSmall) topYd - botYd else (top.y - bot.y).toDouble()
        isHorizontal = height == 0.0
        dx = when {
            !isHorizontal -> width / height
            width > 0 -> -Double.MAX_VALUE
            else -> Double.MAX_VALUE
        }
    }

    fun topX(y: Long): Long = when {
        y == top.y || top.x == bot.x -> top.x
        y == bot.y -> bot.x
        else -> bot.x + roundHalfEven(dx * (y - bot.y).toDouble())
    }

    /** As [topX], which can round past the edge's top at a y more than 2^50 above its bottom. */
    fun topXWithinEdge(y: Long): Long = topX(y).coerceIn(min(bot.x, top.x), max(bot.x, top.x))

    /**
     * As [topX], but beyond the edge's ends, where x can leave the range of a Long. Coordinates differ by less than 2^62,
     * so a displacement saturated there still compares with any coordinate the same way.
     */
    fun extrapolateX(y: Long): Long =
        bot.x + roundHalfEven((dx * (y - bot.y).toDouble()).coerceIn(-SATURATED, SATURATED))

    private companion object {
        const val SATURATED = 4611686018427387904.0 // 2^62

        /** With this limit, no scanbeam lies 2^50 above an edge's bottom either. */
        const val SMALL = 281474976710656.0 // 2^48
    }
}

/** Where two edges cross. */
internal class IntersectNode(val pt: Point64, val edge1: Active, val edge2: Active) {
    val isAdjacent: Boolean get() = edge1.nextInAEL === edge2 || edge1.prevInAEL === edge2
}

internal class HorzSegment(var leftOp: OutPt) {
    var rightOp: OutPt? = null
    var leftToRight = true
}

internal class HorzJoin(val op1: OutPt, val op2: OutPt)

/** AEL positions lo until hi, starting at the edge first, whose order of currX is broken. */
internal class SelWindow(val lo: Int, val hi: Int, val maxX: Long, val first: Active)
