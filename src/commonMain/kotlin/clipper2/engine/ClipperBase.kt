@file:Suppress("unused")

package clipper2.engine

import Clipper
import Clipper.perpendicDistFromLineSqrd
import clipper2.core.ClipType
import clipper2.core.FillRule
import clipper2.core.InternalClipper.crossProductSign
import clipper2.core.InternalClipper.dotProduct
import clipper2.core.InternalClipper.getClosestPtOnSegment
import clipper2.core.InternalClipper.getLineIntersectPt
import clipper2.core.InternalClipper.isCollinear
import clipper2.core.InternalClipper.rint
import clipper2.core.InternalClipper.roundHalfEven
import clipper2.core.InternalClipper.segsIntersect
import clipper2.core.Path64
import clipper2.core.PathType
import clipper2.core.Paths64
import clipper2.core.Point64
import clipper2.core.Rect64
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/**
 * Subject and Clip paths are passed to a Clipper object via AddSubject,
 * AddOpenSubject and AddClip methods. Clipping operations are then initiated by
 * calling Execute. And Execute can be called multiple times (ie with different
 * ClipTypes & FillRules) without having to reload these paths.
 */
abstract class ClipperBase internal constructor() {
    private var clipType = ClipType.None
    private var fillRule = FillRule.EvenOdd
    private var usingPolytree = false

    /** The bottom of the scanbeam. */
    private var botY = 0L

    /** Scanbeams at or below this y lie within 2^50 of every edge's bottom, where topX stays within the edge. */
    private var deepY = 0L

    /** [Active.isSmall] for all edges so far. */
    private var isSmall = true

    /** Every active edge's currX is at the top of the scanbeam already. Only valid right after [doIntersections]. */
    private var isCurrXAtTop = false

    /** The first edge of the AEL. */
    private var actives: Active? = null

    /** The first horizontal waiting to be processed. */
    private var horizontals: Active? = null

    /** The first edge ending at the top of the scanbeam, if [isCurrXAtTop]. */
    private var topEdges: Active? = null
    private val minimaList = mutableListOf<LocalMinima>()
    private var isMinimaListSorted = false
    private var currentLocMin = 0
    private val vertexList = mutableListOf<Vertex>()
    private val scanlines = ScanlineQueue()
    private val intersectList = mutableListOf<IntersectNode>()

    /** Indexed by AEL position, though only the slots of [selWindows] are used. */
    private var selOrder = arrayOfNulls<Active>(0)
    private val selWindows = mutableListOf<SelWindow>()
    private val outrecList = mutableListOf<OutRec>()
    private val horzSegList = mutableListOf<HorzSegment>()
    private val horzJoinList = mutableListOf<HorzJoin>()
    private var hasOpenPaths = false

    /** For tests: 0 always uses the [StripeIndex], Int.MAX_VALUE never does. */
    internal var pipIndexThreshold = 64

    /** Whether the last operation succeeded. */
    var succeeded = true
        internal set

    /**
     * When adjacent edges are collinear in closed path solutions, the common vertex
     * can safely be removed to simplify the solution without altering path shape.
     * However, because some users prefer to retain these common vertices, this
     * feature is optional. Nevertheless, when adjacent edges in solutions are
     * collinear and also create a 'spike' by overlapping, the vertex creating the
     * spike will be removed irrespective of the PreserveCollinear setting. This
     * property is enabled by default.
     */
    var preserveCollinear = true
    var reverseSolution = false

    // ---------------------------------------------------------------------------------------------------------------
    // Input
    // ---------------------------------------------------------------------------------------------------------------

    fun addSubject(path: Path64) {
        addPath(path, PathType.Subject)
    }

    /**
     * Adds one or more closed subject paths (polygons) to the Clipper object.
     */
    open fun addSubjects(paths: Paths64) {
        addPaths(paths, PathType.Subject)
    }

    /**
     * Adds one or more open subject paths (polylines) to the Clipper object.
     */
    fun addOpenSubject(path: Path64) {
        addPath(path, PathType.Subject, true)
    }

    open fun addOpenSubjects(paths: Paths64) {
        addPaths(paths, PathType.Subject, true)
    }

    /**
     * Adds one or more clip polygons to the Clipper object.
     */
    fun addClip(path: Path64) {
        addPath(path, PathType.Clip)
    }

    fun addClips(paths: Paths64) {
        addPaths(paths, PathType.Clip)
    }

    open fun addPath(path: Path64, polytype: PathType, isOpen: Boolean = false) {
        addPaths(Paths64.of(path), polytype, isOpen)
    }

    open fun addPaths(paths: Paths64, polytype: PathType, isOpen: Boolean = false) {
        if (isOpen) hasOpenPaths = true
        isMinimaListSorted = false
        addPathsToVertexList(paths, polytype, isOpen, minimaList, vertexList)
    }

    fun addReuseableData(reuseableData: ReuseableDataContainer64) {
        isMinimaListSorted = false
        minimaList.addAll(reuseableData.minimaList)
        vertexList.addAll(reuseableData.vertexList)
        if (reuseableData.minimaList.any { it.isOpen }) hasOpenPaths = true
    }

    /** The bounds of all paths that were added. */
    fun getBounds(): Rect64 {
        if (vertexList.isEmpty()) return Rect64()
        return Rect64(
            vertexList.minOf { it.pt.x },
            vertexList.minOf { it.pt.y },
            vertexList.maxOf { it.pt.x },
            vertexList.maxOf { it.pt.y }
        )
    }

    /** Removes all paths. */
    fun clear() {
        cleanUp()
        minimaList.clear()
        vertexList.clear()
        currentLocMin = 0
        isMinimaListSorted = false
        hasOpenPaths = false
    }

    /** Drops what an operation leaves behind, but keeps the added paths. */
    private fun cleanUp() {
        actives = null
        horizontals = null
        topEdges = null
        scanlines.clear()
        intersectList.clear()
        selOrder = arrayOfNulls(0)
        selWindows.clear()
        outrecList.clear()
        horzSegList.clear()
        horzJoinList.clear()
    }

    // ---------------------------------------------------------------------------------------------------------------
    // Execution
    // ---------------------------------------------------------------------------------------------------------------

    /** Runs the operation and, if it succeeds, [build] to collect the solution. */
    internal fun execute(clipType: ClipType, fillRule: FillRule, usingPolytree: Boolean, build: () -> Unit): Boolean {
        this.clipType = clipType
        this.fillRule = fillRule
        this.usingPolytree = usingPolytree
        try {
            sweep()
            if (succeeded) build()
        } catch (e: Exception) {
            succeeded = false
        } finally {
            cleanUp()
        }
        return succeeded
    }

    private fun sweep() {
        reset()
        if (clipType == ClipType.None || !hasScanline()) return
        var y = popScanline()
        deepY = y - (1L shl 50)
        while (succeeded) {
            insertLocalMinimaIntoAEL(y)
            doHorizontals()
            if (horzSegList.isNotEmpty()) {
                convertHorzSegsToJoins()
                horzSegList.clear()
            }
            botY = y
            if (!hasScanline()) break
            y = popScanline() // the top of the scanbeam
            doIntersections(y)
            doTopOfScanbeam(y)
            doHorizontals()
        }
        if (succeeded) processHorzJoins()
    }

    private fun reset() {
        if (!isMinimaListSorted) {
            // the order of equal ones matters, and sortWith is stable (#594)
            minimaList.sortWith { a, b ->
                val order = b.vertex.pt.y.compareTo(a.vertex.pt.y)
                if (order != 0) order else a.vertex.pt.x.compareTo(b.vertex.pt.x)
            }
            isMinimaListSorted = true
        }
        currentLocMin = 0
        actives = null
        horizontals = null
        isSmall = true
        succeeded = true
    }

    private fun hasScanline(): Boolean = currentLocMin < minimaList.size || !scanlines.isEmpty()

    /**
     * Returns the next scanline: the top of the queue or the y of the next local minimum, which is never in the queue. That
     * minimum stays pending until [insertLocalMinimaIntoAEL].
     */
    private fun popScanline(): Long {
        if (currentLocMin < minimaList.size) {
            val y = minimaList[currentLocMin].vertex.pt.y
            if (scanlines.isEmpty() || scanlines.max < y) return y
        }
        return scanlines.popMax()
    }

    private fun popLocalMinima(y: Long): LocalMinima? {
        if (currentLocMin == minimaList.size || minimaList[currentLocMin].vertex.pt.y != y) return null
        return minimaList[currentLocMin++]
    }

    // ---------------------------------------------------------------------------------------------------------------
    // Winding counts
    // ---------------------------------------------------------------------------------------------------------------

    /** The winding count as if the fill rule were positive. */
    private fun normalize(windCount: Int): Int = when (fillRule) {
        FillRule.EvenOdd, FillRule.NonZero -> abs(windCount)
        FillRule.Positive -> windCount
        FillRule.Negative -> -windCount
    }

    private fun isContributingClosed(e: Active): Boolean {
        if (fillRule != FillRule.EvenOdd && normalize(e.windCount) != 1) return false
        val isInOther = normalize(e.windCount2) > 0
        return when (clipType) {
            ClipType.Intersection -> isInOther
            ClipType.Union -> !isInOther
            ClipType.Difference -> isInOther != (e.polytype == PathType.Subject)
            ClipType.Xor -> true
            ClipType.None -> false
        }
    }

    private fun isContributingOpen(e: Active): Boolean {
        val isInClip = normalize(e.windCount2) > 0
        val isInSubject = normalize(e.windCount) > 0
        return when (clipType) {
            ClipType.Intersection -> isInClip
            ClipType.Union -> !isInSubject && !isInClip
            else -> !isInClip
        }
    }

    /**
     * Wind counts refer to polygon regions not edges, so here an edge's windCount indicates the higher of the wind counts
     * for the two regions touching the edge. (NB Adjacent regions can only ever have their wind counts differ by one. Also,
     * open paths have no meaningful wind directions or counts.)
     */
    private fun setWindCountForClosedPathEdge(e: Active) {
        // find the nearest closed path edge of the same PolyType in AEL (heading left)
        val polytype = e.polytype
        var e2 = e.prevInAEL
        while (e2 != null && (e2.polytype != polytype || e2.isOpen)) e2 = e2.prevInAEL

        if (e2 == null) {
            e.windCount = e.windDx
            e2 = actives
        } else {
            e.windCount = when {
                fillRule == FillRule.EvenOdd -> e.windDx
                // NonZero, positive, or negative filling from here on. If an edge's windCount is in the same direction as
                // its windDx, then the polygon filling is on its right. Neither is ever 0.
                e2.windCount * e2.windDx < 0 -> when { // opposite directions so e is outside e2
                    // now outside all polys of same polytype so set own count
                    abs(e2.windCount) <= 1 -> e.windDx
                    // outside the previous poly but still inside another. When reversing direction use the same count,
                    // otherwise keep reducing it by 1 (ie towards 0)
                    e2.windDx * e.windDx < 0 -> e2.windCount
                    else -> e2.windCount + e.windDx
                }
                // e must be inside e2. When reversing direction use the same count, otherwise increase it by 1 (ie away
                // from 0)
                e2.windDx * e.windDx < 0 -> e2.windCount
                else -> e2.windCount + e.windDx
            }
            e.windCount2 = e2.windCount2
            e2 = e2.nextInAEL // ie get ready to calc windCount2
        }

        while (e2 !== e) {
            if (e2!!.polytype != polytype && !e2.isOpen) {
                if (fillRule == FillRule.EvenOdd) {
                    e.windCount2 = if (e.windCount2 == 0) 1 else 0
                } else {
                    e.windCount2 += e2.windDx
                }
            }
            e2 = e2.nextInAEL
        }
    }

    private fun setWindCountForOpenPathEdge(e: Active) {
        var e2 = actives
        while (e2 !== e) {
            val count = if (fillRule == FillRule.EvenOdd) 1 else e2!!.windDx
            if (e2!!.polytype == PathType.Clip) {
                e.windCount2 += count
            } else if (!e2.isOpen) {
                e.windCount += count
            }
            e2 = e2.nextInAEL
        }
        if (fillRule == FillRule.EvenOdd) {
            e.windCount = e.windCount and 1
            e.windCount2 = e.windCount2 and 1
        }
    }

    // ---------------------------------------------------------------------------------------------------------------
    // The active edge list
    // ---------------------------------------------------------------------------------------------------------------

    private fun isValidAelOrder(resident: Active, newcomer: Active): Boolean {
        if (newcomer.currX != resident.currX) return newcomer.currX > resident.currX

        // get the turning direction resident.top, newcomer.bot, newcomer.top
        var d = crossProductSign(resident.top, newcomer.bot, newcomer.top)
        if (d != 0) return d < 0

        // the resident's top is on the newcomer's line, so the resident stays on its bot's side of that line, and that
        // side gives their order where the rounded currX hides it
        d = crossProductSign(resident.bot, newcomer.bot, newcomer.top)
        if (d != 0) return d < 0

        // edges must be collinear to get here. For starting open paths, place them according to the direction they're
        // about to turn
        if (!resident.isMaxima && resident.top.y > newcomer.top.y) {
            return crossProductSign(newcomer.bot, resident.top, resident.nextVertex.pt) <= 0
        }
        if (!newcomer.isMaxima && newcomer.top.y > resident.top.y) {
            return crossProductSign(newcomer.bot, newcomer.top, newcomer.nextVertex.pt) >= 0
        }

        val y = newcomer.bot.y
        val newcomerIsLeft = newcomer.isLeftBound
        if (resident.bot.y != y || resident.localMin.vertex.pt.y != y) return newcomerIsLeft
        // resident must also have just been inserted
        if (resident.isLeftBound != newcomerIsLeft) return newcomerIsLeft
        if (isCollinear(resident.prevPrevVertex.pt, resident.bot, resident.top)) return true
        // compare turning direction of the alternate bound
        val turn = crossProductSign(resident.prevPrevVertex.pt, newcomer.bot, newcomer.prevPrevVertex.pt)
        return (turn > 0) == newcomerIsLeft
    }

    /**
     * @param finger the left bound inserted just before e at the same y. The scan resumes there when it and its predecessor
     * lie strictly left of e, since only a skipped join partner can precede the finger with a larger currX.
     */
    private fun insertLeftEdge(e: Active, finger: Active?) {
        val first = actives
        if (first == null || !isValidAelOrder(first, e)) {
            e.prevInAEL = null
            e.nextInAEL = first
            first?.prevInAEL = e
            actives = e
            return
        }
        var e2: Active = first
        if (finger != null && finger.currX < e.currX && finger.prevInAEL.let { it == null || it.currX < e.currX }) {
            e2 = finger
        }
        while (true) {
            val next = e2.nextInAEL
            if (next == null || !isValidAelOrder(next, e)) break
            e2 = next
        }
        if (e2.joinWith == JoinWith.Right) e2 = e2.nextInAEL!!
        insertRightEdge(e2, e)
    }

    /** Inserts e2 after e. */
    private fun insertRightEdge(e: Active, e2: Active) {
        e2.nextInAEL = e.nextInAEL
        e.nextInAEL?.prevInAEL = e2
        e2.prevInAEL = e
        e.nextInAEL = e2
    }

    /** e1 must be immediately to the left of e2. */
    private fun swapPositionsInAEL(e1: Active, e2: Active) {
        val next = e2.nextInAEL
        next?.prevInAEL = e1
        val prev = e1.prevInAEL
        prev?.nextInAEL = e2
        e2.prevInAEL = prev
        e2.nextInAEL = e1
        e1.prevInAEL = e2
        e1.nextInAEL = next
        if (prev == null) actives = e2
    }

    private fun isDeleted(e: Active): Boolean = e.prevInAEL == null && e.nextInAEL == null && e !== actives

    private fun deleteFromAEL(e: Active) {
        if (isDeleted(e)) return
        val prev = e.prevInAEL
        val next = e.nextInAEL
        if (prev != null) prev.nextInAEL = next else actives = next
        next?.prevInAEL = prev
        e.prevInAEL = null // so that a repeat call still sees the edge as deleted
        e.nextInAEL = null
    }

    /**
     * True when a local minimum's right bound belongs on its left. Bounds with equal dx share topX until one ends. If both
     * are narrower than 2^49, the other's topX there is within 1/4 of exact before it rounds to nearest, so their exact
     * order also holds in x there.
     */
    private fun areBoundsSwapped(left: Active, right: Active): Boolean {
        if (left.dx != right.dx) return left.dx < right.dx
        val wide = 1L shl 49
        return abs(left.top.x - left.bot.x) < wide &&
            abs(right.top.x - right.bot.x) < wide &&
            crossProductSign(left.top, left.bot, right.top) > 0
    }

    /** Checks separation at the first top the sweep reaches. Allows a common top. */
    private fun staysApart(r: Active, b: Active, side: Int): Boolean = r.top == b.top ||
        if (b.top.y > r.top.y) {
            crossProductSign(r.bot, r.top, b.top) == side
        } else {
            crossProductSign(r.top, b.bot, b.top) == -side
        }

    /**
     * Crossing a rounded tie can cut off a tip when a resident returns to the nearer bound's maximum. Among residents the
     * right bound would pass, this trims a disjoint left prefix or right suffix. Shared starts keep their order.
     *
     * @return the edge that the right bound must not pass
     */
    private fun trimTiedCrossings(left: Active, right: Active): Active? {
        if (left.isOpen || left.isHorizontal || right.isHorizontal) return null
        var first: Active? = null
        var last = left
        var side = 0
        var isPaired = false
        var next = left.nextInAEL
        while (next != null && isValidAelOrder(next, right)) {
            val r: Active = next
            next = r.nextInAEL
            if (r.currX != left.currX || r.isJoined || r.isOpen || r.isHorizontal) return null
            if (r.bot == left.bot && side >= 0) continue

            val d = crossProductSign(r.bot, r.top, left.bot)
            if (d == 0 ||
                (side != 0 && side != d) ||
                (d > 0 && r.prevInAEL !== last) ||
                !staysApart(r, left, d) ||
                !staysApart(r, right, d)
            ) {
                return null
            }
            if (first == null) first = r
            last = r
            side = d
            val b = if (d > 0) left else right
            if (r.isMaxima && r.vertexTop === (if (b.isMaxima) b.vertexTop else b.nextVertex)) isPaired = true
        }
        if (!isPaired) return null
        if (side < 0) return first
        while (left.prevInAEL !== last) swapPositionsInAEL(left, left.nextInAEL!!)
        return null
    }

    private fun insertLocalMinimaIntoAEL(y: Long) {
        var finger: Active? = null
        while (true) {
            val localMin = popLocalMinima(y) ?: break
            val vertex = localMin.vertex
            // just the descending and the ascending bound at first
            var left = if (vertex.flags and VertexFlags.OPEN_START != 0) null else Active(localMin, -1, vertex.prev)
            var right = if (vertex.flags and VertexFlags.OPEN_END != 0) null else Active(localMin, 1, vertex.next)

            if (left == null ||
                (
                    right != null &&
                        when {
                            left.isHorizontal -> left.isHeadingRightHorz
                            right.isHorizontal -> right.isHeadingLeftHorz
                            else -> areBoundsSwapped(left, right)
                        }
                    )
            ) {
                val bound = left
                left = right
                right = bound
            }

            left!!.isLeftBound = true
            if (!left.isSmall || right?.isSmall == false) isSmall = false
            insertLeftEdge(left, finger)
            finger = left
            val stop = if (right != null &&
                left.nextInAEL?.currX == left.currX
            ) {
                trimTiedCrossings(left, right)
            } else {
                null
            }

            val isContributing = if (left.isOpen) {
                setWindCountForOpenPathEdge(left)
                isContributingOpen(left)
            } else {
                setWindCountForClosedPathEdge(left)
                isContributingClosed(left)
            }

            if (right != null) {
                right.windCount = left.windCount
                right.windCount2 = left.windCount2
                insertRightEdge(left, right)
                if (isContributing) {
                    addLocalMinPoly(left, right, left.bot, true)
                    if (!left.isHorizontal) checkJoinLeft(left, left.bot)
                }
                while (true) {
                    val next = right.nextInAEL
                    if (next == null || next === stop || !isValidAelOrder(next, right)) break
                    intersectEdges(right, next, right.bot)
                    swapPositionsInAEL(right, next)
                }
                if (right.isHorizontal) {
                    pushHorz(right)
                } else {
                    checkJoinRight(right, right.bot)
                    scanlines.add(right.top.y)
                }
            } else if (isContributing) {
                startOpenPath(left, left.bot)
            }

            if (left.isHorizontal) pushHorz(left) else scanlines.add(left.top.y)
        }
    }

    private fun updateEdgeIntoAEL(e: Active) {
        e.bot = e.top
        e.vertexTop = e.nextVertex
        e.top = e.vertexTop.pt
        e.currX = e.bot.x
        e.updateDx()
        if (!e.isSmall) isSmall = false

        if (e.isJoined) split(e, e.bot)
        if (e.isHorizontal) {
            if (!e.isOpen) trimHorz(e)
            return
        }
        scanlines.add(e.top.y)

        // rounded topX values can hide a wrong order between edges leaving a shared vertex, so restore their order here
        // rather than crossing them further on
        while (true) {
            val prev = e.prevInAEL
            if (prev == null ||
                prev.bot != e.bot ||
                prev.isHorizontal ||
                crossProductSign(prev.top, e.bot, e.top) <= 0
            ) {
                break
            }
            intersectEdges(prev, e, e.bot)
            swapPositionsInAEL(prev, e)
        }
        while (true) {
            val next = e.nextInAEL
            if (next == null ||
                next.bot != e.bot ||
                next.isHorizontal ||
                crossProductSign(next.top, e.bot, e.top) >= 0
            ) {
                break
            }
            intersectEdges(e, next, e.bot)
            swapPositionsInAEL(e, next)
        }

        checkJoinLeft(e, e.bot)
        checkJoinRight(e, e.bot, true) // (#500)
    }

    // ---------------------------------------------------------------------------------------------------------------
    // Solution rings
    // ---------------------------------------------------------------------------------------------------------------

    private fun newOutRec(): OutRec {
        val result = OutRec(outrecList.size)
        outrecList.add(result)
        return result
    }

    private fun startOpenPath(e: Active, pt: Point64) {
        val outrec = newOutRec()
        outrec.isOpen = true
        if (e.windDx > 0) outrec.frontEdge = e else outrec.backEdge = e
        e.outrec = outrec
        outrec.pts = OutPt(pt, outrec)
    }

    /** Ends the open path at this edge. */
    private fun endOpenPath(e: Active) {
        if (e.isFront) e.outrec!!.frontEdge = null else e.outrec!!.backEdge = null
        e.outrec = null
    }

    private fun addLocalMinPoly(e1: Active, e2: Active, pt: Point64, isNew: Boolean = false) {
        val outrec = newOutRec()
        e1.outrec = outrec
        e2.outrec = outrec
        // windDx is the winding direction of the **input** paths and unrelated to the winding direction of output
        // polygons. Output orientation is determined by outrec.frontEdge which is the ascending edge.
        val isE1Front = if (e1.isOpen) {
            outrec.isOpen = true
            e1.windDx > 0
        } else {
            val prevHotEdge = getPrevHotEdge(e1)
            if (prevHotEdge != null && usingPolytree) setOwner(outrec, prevHotEdge.outrec!!, true)
            if (prevHotEdge != null) prevHotEdge.isFront != isNew else isNew
        }
        if (isE1Front) outrec.setSides(e1, e2) else outrec.setSides(e2, e1)
        outrec.pts = OutPt(pt, outrec)
    }

    private fun addLocalMaxPoly(e1: Active, e2: Active, pt: Point64) {
        if (e1.isJoined) split(e1, pt)
        if (e2.isJoined) split(e2, pt)

        if (e1.isFront == e2.isFront) {
            if (e1.isOpenEnd) {
                e1.outrec!!.swapFrontBackSides()
            } else if (e2.isOpenEnd) {
                e2.outrec!!.swapFrontBackSides()
            } else {
                succeeded = false
                return
            }
        }

        val result = addOutPt(e1, pt)
        val outrec = e1.outrec!!
        if (outrec === e2.outrec) {
            outrec.pts = result
            if (usingPolytree) {
                val prevHotEdge = getPrevHotEdge(e1)
                outrec.isSweepRing = true
                outrec.isSweepOuter = e1.isFront
                // nb: this is likely not the real owner, but TreeNesting will check it
                if (prevHotEdge == null) outrec.owner = null else setOwner(outrec, prevHotEdge.outrec!!)
            }
            outrec.frontEdge!!.outrec = null
            outrec.backEdge!!.outrec = null
            outrec.frontEdge = null
            outrec.backEdge = null
            val owner = outrec.owner
            if (owner != null && owner.frontEdge == null) outrec.owner = getRealOutRec(owner)
        } else if (if (e1.isOpen) e1.windDx < 0 else outrec.idx < e2.outrec!!.idx) {
            // to preserve the winding orientation
            joinOutrecPaths(e1, e2)
        } else {
            joinOutrecPaths(e2, e1)
        }
    }

    /**
     * Joins e2's outrec path onto e1's and then deletes the pointers of e2's. (NB Only very rarely do the joining ends share
     * the same coords.)
     */
    private fun joinOutrecPaths(e1: Active, e2: Active) {
        val outrec1 = e1.outrec!!
        val outrec2 = e2.outrec!!
        val start1 = outrec1.pts!!
        val start2 = outrec2.pts!!
        val end1 = start1.next
        val end2 = start2.next
        end2.prev = start1
        start1.next = end2
        start2.next = end1
        end1.prev = start2
        if (e1.isFront) {
            outrec1.pts = start2
            outrec1.frontEdge = outrec2.frontEdge
            outrec1.frontEdge?.outrec = outrec1
        } else {
            outrec1.backEdge = outrec2.backEdge
            outrec1.backEdge?.outrec = outrec1
        }

        outrec2.frontEdge = null
        outrec2.backEdge = null
        outrec2.pts = null
        if (e1.isOpenEnd) {
            outrec2.pts = outrec1.pts
            outrec1.pts = null
        } else {
            setOwner(outrec2, outrec1)
            outrec2.isJoined = !outrec2.isOpen
        }

        // and e1 and e2 are maxima and are about to be dropped from the Actives list.
        e1.outrec = null
        e2.outrec = null
    }

    private fun addOutPt(e: Active, pt: Point64): OutPt {
        // outrec.pts is a ring with front.prev ~~~> back and back == front.next
        val outrec = e.outrec!!
        val toFront = e.isFront
        val front = outrec.pts!!
        val back = front.next
        if (toFront) {
            if (pt == front.pt) return front
        } else if (pt == back.pt) {
            return back
        }
        val result = OutPt(pt, outrec)
        back.prev = result
        result.prev = front
        result.next = back
        front.next = result
        if (toFront) outrec.pts = result
        return result
    }

    /** @param isNew no owner chain can reach a new outrec, so the climb, as long as the input nests deep, is skipped */
    private fun setOwner(outrec: OutRec, newOwner: OutRec, isNew: Boolean = false) {
        val owner = getRealOutRec(newOwner.owner)
        if (owner !== newOwner.owner) {
            newOwner.owner = owner
            newOwner.isSweepRing = false
        }
        if (!isNew && !isValidOwner(outrec, newOwner)) {
            newOwner.owner = outrec.owner
            newOwner.isSweepRing = false
        }
        outrec.owner = newOwner
    }

    private fun swapOutrecs(e1: Active, e2: Active) {
        val outrec1 = e1.outrec
        val outrec2 = e2.outrec
        if (outrec1 === outrec2) {
            val front = outrec1!!.frontEdge
            outrec1.frontEdge = outrec1.backEdge
            outrec1.backEdge = front
            return
        }
        if (outrec1 != null) if (e1 === outrec1.frontEdge) outrec1.frontEdge = e2 else outrec1.backEdge = e2
        if (outrec2 != null) if (e2 === outrec2.frontEdge) outrec2.frontEdge = e1 else outrec2.backEdge = e1
        e1.outrec = outrec2
        e2.outrec = outrec1
    }

    // ---------------------------------------------------------------------------------------------------------------
    // Intersections
    // ---------------------------------------------------------------------------------------------------------------

    private fun intersectEdges(e1: Active, e2: Active, pt: Point64) {
        if (hasOpenPaths && (e1.isOpen || e2.isOpen)) {
            if (e1.isOpen != e2.isOpen) {
                if (e1.isOpen) intersectOpenEdge(e1, e2, pt) else intersectOpenEdge(e2, e1, pt)
            }
            return
        }

        if (e1.isJoined) split(e1, pt)
        if (e2.isJoined) split(e2, pt)

        // update winding counts
        val isSamePolytype = e1.polytype == e2.polytype
        if (isSamePolytype) {
            if (fillRule == FillRule.EvenOdd) {
                val windCount = e1.windCount
                e1.windCount = e2.windCount
                e2.windCount = windCount
            } else {
                e1.windCount = if (e1.windCount + e2.windDx == 0) -e1.windCount else e1.windCount + e2.windDx
                e2.windCount = if (e2.windCount - e1.windDx == 0) -e2.windCount else e2.windCount - e1.windDx
            }
        } else if (fillRule == FillRule.EvenOdd) {
            e1.windCount2 = if (e1.windCount2 == 0) 1 else 0
            e2.windCount2 = if (e2.windCount2 == 0) 1 else 0
        } else {
            e1.windCount2 += e2.windDx
            e2.windCount2 -= e1.windDx
        }

        val windCount1 = normalize(e1.windCount)
        val windCount2 = normalize(e2.windCount)
        val is1In01 = windCount1 == 0 || windCount1 == 1
        val is2In01 = windCount2 == 0 || windCount2 == 1
        if ((!e1.isHot && !is1In01) || (!e2.isHot && !is2In01)) return

        // now process the intersection
        if (e1.isHot && e2.isHot) {
            if (!is1In01 || !is2In01 || (!isSamePolytype && clipType != ClipType.Xor)) {
                addLocalMaxPoly(e1, e2, pt)
            } else if (e1.isFront || e1.outrec === e2.outrec) {
                // this condition isn't strictly needed but it's sensible to split polygons that only touch at a common
                // vertex (not at common edges)
                addLocalMaxPoly(e1, e2, pt)
                addLocalMinPoly(e1, e2, pt)
            } else {
                addOutPt(e1, pt)
                addOutPt(e2, pt)
                swapOutrecs(e1, e2)
            }
        } else if (e1.isHot) {
            addOutPt(e1, pt)
            swapOutrecs(e1, e2)
        } else if (e2.isHot) {
            addOutPt(e2, pt)
            swapOutrecs(e1, e2)
        } else if (!isSamePolytype) {
            addLocalMinPoly(e1, e2, pt)
        } else if (windCount1 == 1 && windCount2 == 1) {
            val isInOther1 = normalize(e1.windCount2) > 0
            val isInOther2 = normalize(e2.windCount2) > 0
            val isContributing = when (clipType) {
                ClipType.Union -> !isInOther1 && !isInOther2
                ClipType.Difference ->
                    if (e1.polytype == PathType.Clip) isInOther1 && isInOther2 else !isInOther1 && !isInOther2
                ClipType.Xor -> true
                else -> isInOther1 && isInOther2
            }
            if (isContributing) addLocalMinPoly(e1, e2, pt)
        }
    }

    private fun intersectOpenEdge(open: Active, closed: Active, pt: Point64) {
        if (closed.isJoined) split(closed, pt) // needed for safety
        if (normalize(closed.windCount) != 1) return
        if (if (clipType == ClipType.Union) !closed.isHot else closed.polytype == PathType.Subject) return

        // toggle contribution
        if (open.isHot) {
            addOutPt(open, pt)
            endOpenPath(open)
            return
        }
        // horizontal edges can pass under open paths at a local minimum
        if (pt == open.localMin.vertex.pt && !open.localMin.vertex.isOpenEnd) {
            // find the other side of the local minimum and if it's hot join up with it
            val other = findEdgeWithMatchingLocMin(open)
            val outrec = other?.outrec
            if (other != null && outrec != null) {
                open.outrec = outrec
                if (open.windDx > 0) outrec.setSides(open, other) else outrec.setSides(other, open)
                return
            }
        }
        startOpenPath(open, pt)
    }

    private fun doIntersections(topY: Long) {
        isCurrXAtTop = false
        if (buildIntersectList(topY)) {
            processIntersectList()
            intersectList.clear()
        }
    }

    private fun addNewIntersectNode(e1: Active, e2: Active, topY: Long) {
        var ip = getLineIntersectPt(e1.bot, e1.top, e2.bot, e2.top) ?: Point64(e1.currX, topY) // parallel edges

        // rounding errors can occasionally place the calculated intersection point either below or above the scanbeam, so
        // check and correct
        if (ip.y > botY || ip.y < topY) {
            val absDx1 = abs(e1.dx)
            val absDx2 = abs(e2.dx)
            ip = if (absDx1 > 100 || absDx2 > 100) {
                // move onto the flatter edge, using only its part inside the scanbeam since near parallel edges can meet
                // far beyond it
                val e = if (absDx1 > absDx2) e1 else e2
                getClosestPtOnSegment(
                    ip,
                    Point64(e.topXWithinEdge(botY), botY),
                    Point64(e.topXWithinEdge(topY), topY)
                )
            } else {
                val y = if (ip.y < topY) topY else botY
                Point64((if (absDx1 < absDx2) e1 else e2).topXWithinEdge(y), y)
            }
        }
        intersectList.add(IntersectNode(ip, e1, e2))
    }

    /**
     * Handles e, at AEL position i, which is left of maxX, the largest currX before it. Grows or starts the window that ends
     * at e so that it holds every earlier edge further right, merging the windows it reaches.
     */
    private fun addToSelWindow(e: Active, i: Int, maxX: Long) {
        var lo = i
        var first = e
        while (true) {
            val last = selWindows.lastOrNull()
            val base = last?.hi ?: 0
            while (lo > base) {
                val prev = first.prevInAEL!!
                if (prev.currX <= e.currX) break
                first = prev
                lo--
            }
            if (lo > base || last == null || last.maxX <= e.currX) break
            lo = last.lo
            first = last.first
            selWindows.removeAt(selWindows.lastIndex)
        }
        selWindows.add(SelWindow(lo, i + 1, maxX, first))
    }

    /** Returns true when the edges are still sorted by currX (ie no intersections). */
    private fun adjustCurrXAndFindSelWindows(topY: Long): Boolean {
        selWindows.clear()
        topEdges = null
        var lastTopEdge: Active? = null
        var rightmost: Active? = null // the last edge with the largest currX so far
        var maxX = Double.NEGATIVE_INFINITY // its currX, if isSmall
        var i = 0
        val isDeep = topY < deepY
        val y = topY.toDouble()
        var e = actives
        while (e != null) {
            // It is safe to ignore joined edges here because if necessary they will be split in intersectEdges. Every edge
            // spans the scanbeam, so this matches topX with one test. A vertical edge has a dx of 0 and gets bot.x.
            val isAtTop = if (isSmall) y == e.topYd else topY == e.top.y
            if (isAtTop) {
                if (lastTopEdge == null) topEdges = e else lastTopEdge.nextAtTop = e
                lastTopEdge = e
            }
            val isInOrder: Boolean
            if (isSmall) {
                // the same as below, but without a Long until the end
                val x = if (isAtTop) e.topXd else e.botXd + rint(e.dx * (y - e.botYd))
                e.currX = if (isAtTop) e.top.x else x.toLong()
                isInOrder = x >= maxX
                if (isInOrder) maxX = x
            } else {
                e.currX = when {
                    isAtTop -> e.top.x
                    isDeep -> e.topXWithinEdge(topY)
                    else -> e.bot.x + roundHalfEven(e.dx * (topY - e.bot.y).toDouble())
                }
                isInOrder = rightmost == null || e.currX >= rightmost.currX
            }
            if (isInOrder) rightmost = e else addToSelWindow(e, i, rightmost!!.currX)
            e = e.nextInAEL
            i++
        }
        lastTopEdge?.nextAtTop = null
        return selWindows.isEmpty()
    }

    /**
     * Merges the sorted ranges [lo, mid) and [mid, hi) of [selOrder]. An edge taken from the right range intersects every
     * edge it passes, nearest first.
     */
    private fun mergeSelRange(from: Int, middle: Int, hi: Int, topY: Long) {
        val sel = selOrder
        if (sel[middle - 1]!!.currX <= sel[middle]!!.currX) return
        var lo = from
        var mid = middle
        while (lo < mid && mid < hi) {
            val right = sel[mid]!!
            if (right.currX < sel[lo]!!.currX) {
                for (i in mid downTo lo + 1) {
                    addNewIntersectNode(sel[i - 1]!!, right, topY)
                    sel[i] = sel[i - 1]
                }
                sel[lo] = right
                mid++
            }
            lo++
        }
    }

    private fun buildIntersectList(topY: Long): Boolean {
        if (actives?.nextInAEL == null) return false

        // Calculate edge positions at the top of the current scanbeam, and from this we will determine the intersections
        // required to reach these new positions. If the edges are still in order there are none.
        if (adjustCurrXAndFindSelWindows(topY)) {
            isCurrXAtTop = true
            return false
        }

        // A stable bottom-up merge sort by currX finds the intersections, and only edges inside a window ever move. Merge
        // blocks stay aligned to the AEL head and windows are visited left to right, which keeps the full sort's node order
        // for intersections at the same point.
        val size = selWindows.last().hi
        if (selOrder.size < size) selOrder = arrayOfNulls(max(size, selOrder.size * 2))
        for (w in selWindows) {
            var e: Active? = w.first
            for (k in w.lo until w.hi) {
                selOrder[k] = e
                e = e!!.nextInAEL
            }
        }

        var half = 1
        while (selWindows.isNotEmpty()) {
            val block = half * 2
            var kept = 0
            for (k in selWindows.indices) {
                val w = selWindows[k]
                var mid = w.lo / block * block + half
                if (mid <= w.lo) mid += block
                while (mid < w.hi) {
                    mergeSelRange(max(w.lo, mid - half), mid, min(w.hi, mid + half), topY)
                    mid += block
                }
                if (w.lo / block != (w.hi - 1) / block) selWindows[kept++] = w
            }
            while (selWindows.size > kept) selWindows.removeAt(selWindows.lastIndex)
            half = block
        }
        return intersectList.isNotEmpty()
    }

    private fun processIntersectList() {
        // We now have a list of intersections required so that edges will be correctly positioned at the top of the
        // scanbeam. However, it's important that edge intersections are processed from the bottom up, but it's also crucial
        // that intersections only occur between adjacent edges.

        // First sort so that they proceed in a bottom up order. The sort is stable, and that matters: the order of
        // intersections at the same point changes the output.
        if (intersectList.size > 1) {
            intersectList.sortWith { a, b ->
                val order = b.pt.y.compareTo(a.pt.y)
                if (order != 0) order else a.pt.x.compareTo(b.pt.x)
            }
        }

        // Now as we process these intersections, we must sometimes adjust the order to ensure that intersecting edges are
        // always adjacent
        for (i in intersectList.indices) {
            if (!intersectList[i].isAdjacent) {
                var j = i + 1
                while (!intersectList[j].isAdjacent) j++
                val node = intersectList[i]
                intersectList[i] = intersectList[j]
                intersectList[j] = node
            }
            val node = intersectList[i]
            val e1 = node.edge1
            val e2 = node.edge2
            intersectEdges(e1, e2, node.pt)
            swapPositionsInAEL(e1, e2)
            e1.currX = node.pt.x
            e2.currX = node.pt.x
            checkJoinLeft(e2, node.pt, true)
            checkJoinRight(e1, node.pt, true)
        }
    }

    // ---------------------------------------------------------------------------------------------------------------
    // Joined edges
    // ---------------------------------------------------------------------------------------------------------------

    private fun split(e: Active, pt: Point64) {
        val isLeft = e.joinWith == JoinWith.Right
        val left = if (isLeft) e else e.prevInAEL!!
        val right = if (isLeft) e.nextInAEL!! else e
        left.joinWith = JoinWith.None
        right.joinWith = JoinWith.None
        addLocalMinPoly(left, right, pt, true)
    }

    private fun checkJoinLeft(e: Active, pt: Point64, checkCurrX: Boolean = false) {
        val prev = e.prevInAEL ?: return
        if (!canJoin(e, prev, pt, checkCurrX, 0.25)) return
        // linking the ring ends without pt cuts off the region between the edges if it is filled or the ends lie apart
        if (e.outrec !== prev.outrec && (prev.isFront || !doRingEndsMeet(e, prev))) addOutPt(e, pt)
        join(e, prev, prev, e, pt)
    }

    private fun checkJoinRight(e: Active, pt: Point64, checkCurrX: Boolean = false) {
        val next = e.nextInAEL ?: return
        if (!canJoin(e, next, pt, checkCurrX, 0.35)) return
        if (e.outrec !== next.outrec && (e.isFront || !doRingEndsMeet(e, next))) addOutPt(e, pt)
        join(e, next, e, next, pt)
    }

    private fun canJoin(e: Active, other: Active, pt: Point64, checkCurrX: Boolean, maxDistSqrd: Double): Boolean {
        if (!e.isHot || !other.isHot || e.isHorizontal || other.isHorizontal || e.isOpen || other.isOpen) return false
        // avoid trivial joins
        if ((pt.y < e.top.y + 2 || pt.y < other.top.y + 2) && (e.bot.y > pt.y || other.bot.y > pt.y)) return false
        if (checkCurrX) {
            if (perpendicDistFromLineSqrd(pt, other.bot, other.top) > maxDistSqrd) return false
        } else if (e.currX != other.currX) {
            return false
        }
        return isCollinear(e.top, pt, other.top) &&
            // pt is exact at e's own vertex, where a rounded x match can hide a gap between the edges
            (pt != e.bot || isCollinear(other.bot, pt, other.top))
    }

    private fun join(e: Active, other: Active, left: Active, right: Active, pt: Point64) {
        val idx = e.outrec!!.idx
        val otherIdx = other.outrec!!.idx
        if (idx == otherIdx) {
            addLocalMaxPoly(left, right, pt)
        } else if (idx < otherIdx) {
            joinOutrecPaths(e, other)
        } else {
            joinOutrecPaths(other, e)
        }
        left.joinWith = JoinWith.Right
        right.joinWith = JoinWith.Left
    }

    /** The ring ends of edges joined at pt can be linked directly when each lies within rounding of the other edge. */
    private fun doRingEndsMeet(a: Active, b: Active): Boolean =
        perpendicDistFromLineSqrd(getLastOp(a).pt, b.bot, b.top) <= 1 &&
            perpendicDistFromLineSqrd(getLastOp(b).pt, a.bot, a.top) <= 1

    // ---------------------------------------------------------------------------------------------------------------
    // Horizontals and the top of the scanbeam
    // ---------------------------------------------------------------------------------------------------------------

    private fun pushHorz(e: Active) {
        e.nextInSEL = horizontals
        horizontals = e
    }

    private fun doHorizontals() {
        while (true) {
            val horz = horizontals ?: return
            horizontals = horz.nextInSEL
            doHorizontal(horz)
        }
    }

    private fun trimHorz(horz: Active) {
        var wasTrimmed = false
        var pt = horz.nextVertex.pt
        while (pt.y == horz.top.y) {
            // always trim 180 deg. spikes (in closed paths) but otherwise break if preserveCollinear = true
            if (preserveCollinear && (pt.x < horz.top.x) != (horz.bot.x < horz.top.x)) break
            horz.vertexTop = horz.nextVertex
            horz.top = pt
            wasTrimmed = true
            if (horz.isMaxima) break
            pt = horz.nextVertex.pt
        }
        if (wasTrimmed) horz.updateDx()
    }

    private fun addTrialHorzJoin(op: OutPt) {
        if (!op.outrec.isOpen) horzSegList.add(HorzSegment(op))
    }

    private fun isHorzLeftToRight(horz: Active, maxVertex: Vertex?): Boolean {
        if (horz.bot.x != horz.top.x) return horz.currX < horz.top.x
        // the horizontal edge is going nowhere
        var e = horz.nextInAEL
        while (e != null && e.vertexTop !== maxVertex) e = e.nextInAEL
        return e != null
    }

    /*
     * Notes: Horizontal edges (HEs) at scanline intersections (ie at the top or bottom of a scanbeam) are processed as if
     * layered. The order in which HEs are processed doesn't matter. HEs intersect with the bottom vertices of other HEs[#]
     * and with non-horizontal edges [*]. Once these intersections are completed, intermediate HEs are 'promoted' to the
     * next edge in their bounds, and they in turn may be intersected[%] by other HEs.
     *
     * eg: 3 horizontals at a scanline:    /   |                     /           /
     *              |                     /    |     (HE3)o ========%========== o
     *              o ======= o(HE2)     /     |         /         /
     *          o ============#=========*======*========#=========o (HE1)
     *         /              |        /       |       /
     */
    private fun doHorizontal(horz: Active) {
        val isOpen = horz.isOpen
        val maxVertex = if (isOpen) getCurrYMaximaVertexOpen(horz) else getCurrYMaximaVertex(horz)
        var isLeftToRight = isHorzLeftToRight(horz, maxVertex)
        if (horz.isHot) addTrialHorzJoin(addOutPt(horz, Point64(horz.currX, horz.bot.y)))

        while (true) { // loop through consec. horizontal edges
            // currX moves while crossing other edges, the end doesn't
            val endX = if (horz.bot.x == horz.top.x) horz.currX else horz.top.x
            while (true) {
                val e = (if (isLeftToRight) horz.nextInAEL else horz.prevInAEL) ?: break
                if (e.vertexTop === maxVertex) {
                    finishHorzAtMaxima(horz, e, maxVertex, isLeftToRight)
                    return
                }

                // if horz is a maxima, keep going until we reach its maxima pair, otherwise check for break conditions
                if ((maxVertex !== horz.vertexTop || horz.isOpenEnd) &&
                    isBeyondHorz(e, horz, endX, isLeftToRight)
                ) {
                    break
                }

                val pt = Point64(e.currX, horz.bot.y)
                if (isLeftToRight) {
                    intersectEdges(horz, e, pt)
                    swapPositionsInAEL(horz, e)
                    checkJoinLeft(e, pt)
                } else {
                    intersectEdges(e, horz, pt)
                    swapPositionsInAEL(e, horz)
                    checkJoinRight(e, pt)
                }
                horz.currX = e.currX

                // nb: horz may no longer belong to the outrec that got the new point
                if (horz.isHot) addTrialHorzJoin(getLastOp(horz))
            }

            // check if we've finished with (consecutive) horizontals
            if (isOpen && horz.isOpenEnd) { // ie open at top
                if (horz.isHot) {
                    addOutPt(horz, horz.top)
                    endOpenPath(horz)
                }
                deleteFromAEL(horz)
                return
            }
            if (horz.nextVertex.pt.y != horz.top.y) break

            // still more horizontals in bound to process
            if (horz.isHot) addOutPt(horz, horz.top)
            updateEdgeIntoAEL(horz)
            isLeftToRight = isHorzLeftToRight(horz, maxVertex)
        }

        if (horz.isHot) addTrialHorzJoin(addOutPt(horz, horz.top))
        updateEdgeIntoAEL(horz) // end of an intermediate horizontal
    }

    private fun finishHorzAtMaxima(horz: Active, e: Active, maxVertex: Vertex?, isLeftToRight: Boolean) {
        if (horz.isHot && e.isJoined) split(e, e.top)
        if (horz.isHot) {
            while (horz.vertexTop !== maxVertex) {
                addOutPt(horz, horz.top)
                updateEdgeIntoAEL(horz)
            }
            if (isLeftToRight) addLocalMaxPoly(horz, e, horz.top) else addLocalMaxPoly(e, horz, horz.top)
        }
        deleteFromAEL(e)
        deleteFromAEL(horz)
    }

    private fun isBeyondHorz(e: Active, horz: Active, endX: Long, isLeftToRight: Boolean): Boolean {
        if (if (isLeftToRight) e.currX > endX else e.currX < endX) return true
        if (e.currX != horz.top.x || e.isHorizontal) return false

        val pt = horz.nextVertex.pt
        // beyond e's ends this extrapolates its line, but within e it must stay within e
        val x = if (pt.y < e.top.y || pt.y > e.bot.y) e.extrapolateX(pt.y) else e.topXWithinEdge(pt.y)
        // otherwise we'll only break when horz's outslope is greater than e's. With open paths we'll only break once past
        // horz's end
        if (x == pt.x) return !(e.isOpen && e.polytype != horz.polytype && !e.isHot)
        return (x > pt.x) == isLeftToRight
    }

    private fun doTopOfScanbeam(y: Long) {
        if (isCurrXAtTop) {
            // On a sorted beam every currX is already at y and only the edges ending at y change. Nothing below reorders
            // the edges still to be visited, so visiting them in their AEL order matches the walk further down.
            var e = topEdges
            while (e != null) {
                // an earlier doMaxima may have deleted it as a partner
                if (!isDeleted(e)) if (e.isMaxima) doMaxima(e) else doIntermediateVertex(e)
                e = e.nextAtTop
            }
            return
        }

        val isDeep = y < deepY
        var e = actives
        while (e != null) { // nb: e will never be horizontal here
            if (e.top.y == y) {
                e.currX = e.top.x
                if (e.isMaxima) {
                    e = doMaxima(e)
                    continue
                }
                doIntermediateVertex(e)
            } else {
                e.currX = if (isDeep) e.topXWithinEdge(y) else e.topX(y)
            }
            e = e.nextInAEL
        }
    }

    private fun doIntermediateVertex(e: Active) {
        if (e.isHot) addOutPt(e, e.top)
        updateEdgeIntoAEL(e)
        if (e.isHorizontal) pushHorz(e) // horizontals are processed later
    }

    /** Returns the edge to go on with. */
    private fun doMaxima(e: Active): Active? {
        val prev = e.prevInAEL
        var next = e.nextInAEL
        if (e.isOpenEnd) {
            if (e.isHot) addOutPt(e, e.top)
            if (!e.isHorizontal) {
                if (e.isHot) endOpenPath(e)
                deleteFromAEL(e)
            }
            return next
        }

        val maxPair = getMaximaPair(e) ?: return next // the pair is horizontal
        if (e.isJoined) split(e, e.top)
        if (maxPair.isJoined) split(maxPair, maxPair.top)

        // only non-horizontal maxima here. Process any edges between the maxima pair
        while (next !== maxPair) {
            intersectEdges(e, next!!, e.top)
            swapPositionsInAEL(e, next)
            next = e.nextInAEL
        }
        if (e.isHot) addLocalMaxPoly(e, maxPair, e.top)
        deleteFromAEL(e)
        deleteFromAEL(maxPair)
        return if (prev != null) prev.nextInAEL else actives
    }

    // ---------------------------------------------------------------------------------------------------------------
    // Horizontal joins
    // ---------------------------------------------------------------------------------------------------------------

    /** Finds the ends of the segment. Returns false if it has no length or is known already. */
    private fun updateHorzSegment(hs: HorzSegment): Boolean {
        val op = hs.leftOp
        val outrec = getRealOutRec(op.outrec)!!
        val y = op.pt.y
        var opP = op
        var opN = op
        if (outrec.frontEdge != null) {
            val opA = outrec.pts!!
            val opZ = opA.next
            while (opP !== opZ && opP.prev.pt.y == y) opP = opP.prev
            while (opN !== opA && opN.next.pt.y == y) opN = opN.next
        } else {
            while (opP.prev !== opN && opP.prev.pt.y == y) opP = opP.prev
            while (opN.next !== opP && opN.next.pt.y == y) opN = opN.next
        }

        val hasLength = opP.pt.x != opN.pt.x
        if (hasLength) {
            hs.leftToRight = opP.pt.x < opN.pt.x
            hs.leftOp = if (hs.leftToRight) opP else opN
            hs.rightOp = if (hs.leftToRight) opN else opP
        }
        if (!hasLength || hs.leftOp.hasHorz) {
            hs.rightOp = null // (for sorting)
            return false
        }
        hs.leftOp.hasHorz = true
        return true
    }

    private fun convertHorzSegsToJoins() {
        val count = horzSegList.count { updateHorzSegment(it) }
        if (count < 2) return
        // the segments without a right end go last
        horzSegList.sortWith { a, b ->
            when {
                a.rightOp == null -> if (b.rightOp == null) 0 else 1
                b.rightOp == null -> -1
                else -> a.leftOp.pt.x.compareTo(b.leftOp.pt.x)
            }
        }

        // The segments after hs1 stay sorted by left end until a join moves an hs2's leftOp to another x. While they do,
        // once one starts at or past hs1's right end the rest do too.
        var isSorted = true
        for (i in 0 until count - 1) {
            val hs1 = horzSegList[i]
            for (j in i + 1 until count) {
                val hs2 = horzSegList[j]
                if (hs2.leftOp.pt.x >= hs1.rightOp!!.pt.x) {
                    if (isSorted) break
                    continue
                }
                if (hs2.leftToRight == hs1.leftToRight || hs2.rightOp!!.pt.x <= hs1.leftOp.pt.x) continue

                val leftX = hs2.leftOp.pt.x
                val y = hs1.leftOp.pt.y
                if (hs1.leftToRight) {
                    while (hs1.leftOp.next.pt.y == y && hs1.leftOp.next.pt.x <= hs2.leftOp.pt.x) {
                        hs1.leftOp = hs1.leftOp.next
                    }
                    while (hs2.leftOp.prev.pt.y == y && hs2.leftOp.prev.pt.x <= hs1.leftOp.pt.x) {
                        hs2.leftOp = hs2.leftOp.prev
                    }
                    horzJoinList.add(HorzJoin(hs1.leftOp.duplicate(true), hs2.leftOp.duplicate(false)))
                } else {
                    while (hs1.leftOp.prev.pt.y == y && hs1.leftOp.prev.pt.x <= hs2.leftOp.pt.x) {
                        hs1.leftOp = hs1.leftOp.prev
                    }
                    while (hs2.leftOp.next.pt.y == y && hs2.leftOp.next.pt.x <= hs1.leftOp.pt.x) {
                        hs2.leftOp = hs2.leftOp.next
                    }
                    horzJoinList.add(HorzJoin(hs2.leftOp.duplicate(true), hs1.leftOp.duplicate(false)))
                }
                isSorted = isSorted && hs2.leftOp.pt.x == leftX
            }
        }
    }

    private fun relabel(outrec: OutRec) {
        outrec.pts!!.forEachOp { it.outrec = outrec }
    }

    private fun relabelAndGetBounds(outrec: OutRec): Rect64 {
        val pt = outrec.pts!!.pt
        val bounds = Rect64(pt.x, pt.y, pt.x, pt.y)
        outrec.pts!!.forEachOp {
            it.outrec = outrec
            bounds.left = min(bounds.left, it.pt.x)
            bounds.right = max(bounds.right, it.pt.x)
            bounds.top = min(bounds.top, it.pt.y)
            bounds.bottom = max(bounds.bottom, it.pt.y)
        }
        return bounds
    }

    private fun processHorzJoins() {
        // A ring that splits off one piece after another leaves the long rest in the new outrec each time, then splits that
        // again. Bounds taken while relabelling the rest spare walking it for each of the piece's points.
        var lastSplit: OutRec? = null
        for (join in horzJoinList) {
            val outrec1 = getRealOutRec(join.op1.outrec)!!
            val outrec2 = getRealOutRec(join.op2.outrec)!!
            val op1b = join.op1.next
            val op2b = join.op2.prev
            join.op1.next = join.op2
            join.op2.prev = join.op1
            op1b.prev = op2b
            op2b.next = op1b

            if (outrec1 === outrec2) { // 'join' is really a split
                lastSplit = splitAtHorzJoin(outrec1, join.op1, op1b, outrec1 === lastSplit) ?: lastSplit
            } else { // joining, not splitting
                if (!outrec2.isSweepRing || outrec1.isSweepOuter != outrec2.isSweepOuter) outrec1.isSweepRing = false
                // the sweep's side tests against outrec2 say nothing about outrec1, so a chain through it must stop
                outrec2.isSweepRing = false
                outrec2.pts = null
                if (usingPolytree) {
                    setOwner(outrec2, outrec1)
                    val splits = outrec2.splits
                    if (splits != null) { // #618
                        for (split in splits) if (split !== outrec1) outrec1.addSplit(split) // #987
                        splits.clear()
                    }
                } else {
                    outrec2.owner = outrec1
                }
            }
        }
    }

    /** Puts the ring of op2 into a new outrec. Returns it if its owner matters. */
    private fun splitAtHorzJoin(outrec: OutRec, op1: OutPt, op2: OutPt, splitsAgain: Boolean): OutRec? {
        outrec.isSweepRing = false
        val newOutrec = newOutRec()
        newOutrec.pts = op2
        var newBounds: Rect64? = null
        if (usingPolytree && splitsAgain) newBounds = relabelAndGetBounds(newOutrec) else relabel(newOutrec)

        // if outrec.pts has moved to the new one then update it
        if (outrec.pts!!.outrec === newOutrec) {
            outrec.pts = op1
            op1.outrec = outrec
        }
        if (!usingPolytree) {
            newOutrec.owner = outrec
            return null
        }

        // #498, #520, #584, D#576, #618
        if (path2ContainsPath1(outrec.pts!!, newOutrec.pts!!, newBounds)) {
            val pts = outrec.pts
            outrec.pts = newOutrec.pts
            newOutrec.pts = pts
            relabel(outrec)
            relabel(newOutrec)
            newOutrec.owner = outrec // the new one is now inside
        } else if (path2ContainsPath1(newOutrec.pts!!, outrec.pts!!)) {
            newOutrec.owner = outrec
        } else {
            newOutrec.owner = outrec.owner
        }
        outrec.addSplit(newOutrec)
        return newOutrec
    }

    // ---------------------------------------------------------------------------------------------------------------
    // Cleaning
    // ---------------------------------------------------------------------------------------------------------------

    private fun cleanCollinear(ring: OutRec) {
        val outrec = getRealOutRec(ring) ?: return
        if (outrec.isOpen) return
        // rings split off while cleaning are triangles, which cleaning leaves as they are, so by a twist's turn every ring
        // but the pending twists has its final winding
        val isJudged = outrec.isPending
        val pts = outrec.pts!!
        if (pts.next === pts ||
            pts.next === pts.prev ||
            (isJudged && !twistLoop(outrec).isRegion(minimaList, outrecList, false))
        ) {
            outrec.dispose()
            return
        }
        outrec.isPending = false

        var startOp = pts
        var op = startOp
        while (true) {
            // NB if preserveCollinear == true, then only remove 180 deg. spikes
            if (isCollinear(op.prev.pt, op.pt, op.next.pt) &&
                (
                    op.pt == op.prev.pt ||
                        op.pt == op.next.pt ||
                        !preserveCollinear ||
                        dotProduct(op.prev.pt, op.pt, op.next.pt) < 0
                    )
            ) {
                if (op === outrec.pts) outrec.pts = op.prev
                op = op.unlink()
                if (op.next === op || op.next === op.prev) {
                    outrec.dispose()
                    return
                }
                startOp = op
                continue
            }
            op = op.next
            if (op === startOp) break
        }
        fixSelfIntersects(outrec)

        // a very small triangle, whether cleaning or splitting left it, stays only where the input shows it's a region. It
        // waits at the end of the list for a twist around it to be judged, and then lies inside it if it stays.
        val cleaned = outrec.pts
        if (isJudged || cleaned == null || !cleaned.isVerySmallTriangle()) return
        val loop = twistLoop(outrec)
        if (loop.isRegion(minimaList, outrecList, true)) return
        val twist = loop.waitsFor
        outrec.dispose()
        if (twist != null) {
            val later = newOutRec()
            later.owner = twist
            later.isPending = true
            later.pts = cleaned
            relabel(later)
        }
    }

    private fun twistLoop(outrec: OutRec) = TwistLoop(outrec, usingPolytree, clipType, fillRule)

    private fun fixSelfIntersects(outrec: OutRec) {
        var op = outrec.pts!!
        if (op.prev === op.next.next) return // because triangles can't self-intersect
        while (true) {
            if (segsIntersect(op.prev.pt, op.pt, op.next.pt, op.next.next.pt)) {
                if (op === outrec.pts || op.next === outrec.pts) outrec.pts = outrec.pts!!.prev
                doSplitOp(outrec, op)
                op = outrec.pts ?: break
                if (op.prev === op.next.next) break // again, because triangles can't self-intersect
                continue
            }
            op = op.next
            if (op === outrec.pts) break
        }
    }

    /** Splits off the loop at splitOp, where splitOp.prev -> splitOp and splitOp.next -> splitOp.next.next intersect. */
    private fun doSplitOp(outrec: OutRec, splitOp: OutPt) {
        val prevOp = splitOp.prev
        val splitNext = splitOp.next
        val nextNextOp = splitNext.next
        outrec.pts = prevOp
        val ip = getLineIntersectPt(prevOp.pt, splitOp.pt, splitNext.pt, nextNextOp.pt) ?: Point64()

        val area1 = prevOp.area()
        val absArea1 = abs(area1)
        if (absArea1 < 2) {
            outrec.dispose()
            return
        }
        val area2 = areaTriangle(ip, splitOp.pt, splitNext.pt)
        val absArea2 = abs(area2)

        // de-link splitOp and splitOp.next from the path while inserting the intersection point
        if (ip == prevOp.pt || ip == nextNextOp.pt) {
            nextNextOp.prev = prevOp
            prevOp.next = nextNextOp
        } else {
            val newOp = OutPt(ip, prevOp.outrec)
            newOp.prev = prevOp
            newOp.next = nextNextOp
            nextNextOp.prev = newOp
            prevOp.next = newOp
        }
        if (absArea2 < 1) return

        // area1 is the path's area *before* splitting, whereas area2 is the area of the triangle containing splitOp &
        // splitOp.next. So the only way for these areas to have the same sign is if the split triangle is larger than the
        // path containing prevOp or if there's more than one self-intersection. A smaller loop of the opposite sign is a
        // twist. It becomes a candidate hole (or island) of the ring, which cleanCollinear discards unless the input shows
        // it is a real region.
        val isTwist = absArea2 <= absArea1 && (area2 > 0) != (area1 > 0)
        val newOutrec = newOutRec()
        newOutrec.owner = if (isTwist) outrec else outrec.owner
        newOutrec.isTwist = isTwist
        newOutrec.isPending = isTwist
        splitOp.outrec = newOutrec
        splitNext.outrec = newOutrec
        val newOp = OutPt(ip, newOutrec)
        newOp.prev = splitNext
        newOp.next = splitOp
        newOutrec.pts = newOp
        splitOp.prev = newOp
        splitNext.next = newOp

        if (usingPolytree && !isTwist) {
            if (path2ContainsPath1(prevOp, newOp)) newOutrec.addSplit(outrec) else outrec.addSplit(newOutrec)
        }
    }

    // ---------------------------------------------------------------------------------------------------------------
    // Solutions
    // ---------------------------------------------------------------------------------------------------------------

    /** @param dropSmallOpen whether to drop open paths of three points that lie very close, as ClipperD does */
    internal fun buildPaths(solutionClosed: Paths64, solutionOpen: Paths64, dropSmallOpen: Boolean = false) {
        // nb: cleanCollinear can add to outrecList
        var i = 0
        while (i < outrecList.size) {
            val outrec = outrecList[i++]
            if (outrec.pts == null) continue
            if (outrec.isOpen) {
                buildOpenPath(outrec, solutionOpen, dropSmallOpen)
                continue
            }
            cleanCollinear(outrec)
            // closed paths should always return a Positive orientation except when reverseSolution == true
            val path = Path64()
            if (buildPath(outrec.pts, reverseSolution, false, path)) solutionClosed.add(path)
        }
    }

    internal fun buildTree(polytree: PolyPathBase, solutionOpen: Paths64, dropSmallOpen: Boolean = false) {
        val nesting = TreeNesting(polytree, minimaList, pipIndexThreshold, ::checkBounds)
        // nb: checkBounds can add to outrecList
        var i = 0
        while (i < outrecList.size) {
            val outrec = outrecList[i++]
            if (outrec.pts == null) continue
            if (outrec.isOpen) {
                buildOpenPath(outrec, solutionOpen, dropSmallOpen)
            } else if (checkBounds(outrec)) {
                nesting.place(outrec)
            }
        }
    }

    private fun buildOpenPath(outrec: OutRec, solution: Paths64, dropSmall: Boolean) {
        val path = Path64()
        if (!buildPath(outrec.pts, reverseSolution, true, path)) return
        if (!dropSmall || path.size != 3 || !outrec.pts!!.isVerySmallTriangle()) solution.add(path)
    }

    private fun checkBounds(outrec: OutRec): Boolean {
        if (outrec.pts == null) return false
        if (!outrec.bounds.isEmpty()) return true
        cleanCollinear(outrec)
        if (!buildPath(outrec.pts, reverseSolution, false, outrec.path)) return false
        outrec.bounds = Clipper.getBounds(outrec.path)
        return true
    }

    private companion object {
        fun getPrevHotEdge(e: Active): Active? {
            var prev = e.prevInAEL
            while (prev != null && (prev.isOpen || !prev.isHot)) prev = prev.prevInAEL
            return prev
        }

        fun getMaximaPair(e: Active): Active? {
            var e2 = e.nextInAEL
            while (e2 != null && e2.vertexTop !== e.vertexTop) e2 = e2.nextInAEL
            return e2
        }

        fun getLastOp(hotEdge: Active): OutPt {
            val pts = hotEdge.outrec!!.pts!!
            return if (hotEdge.isFront) pts else pts.next
        }

        /** The vertex at the end of the consecutive horizontals, or null if it isn't a maxima. */
        fun getCurrYMaximaVertex(e: Active): Vertex? {
            var result = e.vertexTop
            if (e.windDx > 0) {
                while (result.next.pt.y == result.pt.y) result = result.next
            } else {
                while (result.prev.pt.y == result.pt.y) result = result.prev
            }
            return if (result.isMaxima) result else null
        }

        fun getCurrYMaximaVertexOpen(e: Active): Vertex? {
            var result = e.vertexTop
            val end = VertexFlags.OPEN_END or VertexFlags.LOCAL_MAX
            if (e.windDx > 0) {
                while (result.next.pt.y == result.pt.y && result.flags and end == 0) result = result.next
            } else {
                while (result.prev.pt.y == result.pt.y && result.flags and end == 0) result = result.prev
            }
            return if (result.isMaxima) result else null
        }

        fun findEdgeWithMatchingLocMin(e: Active): Active? {
            var result = e.nextInAEL
            while (result != null) {
                if (result.localMin === e.localMin) return result
                result = if (!result.isHorizontal && e.bot != result.bot) null else result.nextInAEL
            }
            result = e.prevInAEL
            while (result != null) {
                if (result.localMin === e.localMin) return result
                result = if (!result.isHorizontal && e.bot != result.bot) null else result.prevInAEL
            }
            return null
        }
    }
}
