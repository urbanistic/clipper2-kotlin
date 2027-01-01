package clipper2.engine

import clipper2.core.Point64
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/**
 * Finds the owner of each ring of the solution and puts the ring into the PolyTree.
 *
 * @param checkBounds cleans a ring and sets its path and bounds. Returns false if nothing is left of it.
 * @param pipIndexThreshold rings with more points get a [StripeIndex]
 */
internal class TreeNesting(
    private val root: PolyPathBase,
    private val minima: List<LocalMinima>,
    private val pipIndexThreshold: Int,
    private val checkBounds: (OutRec) -> Boolean
) {
    /**
     * A ring's owner search, held until its owner is in the tree.
     *
     * @param sweepOwner the ring that the sweep puts this one into or beside
     * @param chainEnd the owner in which the search ended
     * @param sweepChain whether the search only passed rings that the sweep puts beside this one
     */
    private class OwnerClimb(
        val outrec: OutRec,
        val sweepOwner: OutRec?,
        val chainEnd: OutRec?,
        val sweepChain: Boolean
    )

    /** A y range of the input that the sweep crosses without the active edge list emptying. */
    private class SweepBand(val top: Long, var bottom: Long, var isSmall: Boolean)

    private val sweepBands by lazy(LazyThreadSafetyMode.NONE) { findSweepBands() }

    /** Puts the ring into the tree. Its bounds must be valid. */
    fun place(outrec: OutRec) {
        if (outrec.polypath != null || outrec.bounds.isEmpty()) return
        val climb = climbOwners(outrec)

        // An owner is placed before the rings inside it, so the climbs of owners not yet placed come first, then their
        // placements from the outermost in. That chain is as long as the input nests deep, hence no recursion.
        val owners = mutableListOf(climb)
        var owner = outrec.owner
        while (owner != null && owner.polypath == null && !owner.bounds.isEmpty()) {
            owners.add(climbOwners(owner))
            owner = owner.owner
        }
        for (i in owners.indices.reversed()) placeOutRec(owners[i])
    }

    private enum class Step { Next, Real, Contains }

    private class Search(val splits: List<OutRec>) {
        var index = 0
        var split: OutRec? = null
        var step = Step.Next

        fun next() {
            index++
            step = Step.Next
        }
    }

    /**
     * Looks for an owner of the ring among the splits. A split's own splits are searched before it is. A row of holes
     * split off one after another chains them as deep as the row is long, hence no recursion.
     */
    private fun checkSplitOwner(outrec: OutRec, splits: List<OutRec>, skipOwner: OutRec?): Boolean {
        val waiting = mutableListOf<Search>()
        var search = Search(splits)
        while (true) {
            if (search.step == Step.Next) {
                // nb: the splits can grow inside this loop (#1029)
                if (search.index >= search.splits.size) {
                    if (waiting.isEmpty()) return false
                    search = waiting.removeAt(waiting.lastIndex)
                    continue
                }
                val split = search.splits[search.index]
                search.split = split
                search.step = Step.Real

                val nested = split.splits
                if (split.pts == null && nested != null) {
                    if (split.recursiveSplit === outrec) {
                        search.next()
                        continue
                    }
                    split.recursiveSplit = outrec // emptied OutRecs can reference each other
                    waiting.add(search) // #942
                    search = Search(nested)
                    continue
                }
            }

            if (search.step == Step.Real) {
                val isDisposed = search.split!!.isDisposed
                val split = getRealOutRec(search.split)
                // a disposed split leads on to its source's owner, which is no piece of the source
                if (split == null ||
                    split === outrec ||
                    (isDisposed && split === skipOwner) ||
                    split.recursiveSplit === outrec
                ) {
                    search.next()
                    continue
                }
                split.recursiveSplit = outrec // prevent infinite loops
                search.split = split
                search.step = Step.Contains

                val nested = split.splits
                if (nested != null) {
                    waiting.add(search)
                    search = Search(nested)
                    continue
                }
            }

            val split = search.split!!
            search.next()
            if (!checkBounds(split) ||
                !split.bounds.contains(outrec.bounds) ||
                !path2ContainsPath1Indexed(outrec.pts!!, split, pipIndexThreshold)
            ) {
                continue
            }
            if (!isValidOwner(outrec, split)) { // split is owned by outrec! (#957)
                split.owner = outrec.owner
                split.isSweepRing = false
            }
            outrec.owner = split
            return true
        }
    }

    private fun climbOwners(outrec: OutRec): OwnerClimb {
        var sweepOwner = if (outrec.isSweepRing) outrec.owner else null
        while (sweepOwner != null && sweepOwner.isJoined) sweepOwner = sweepOwner.owner

        var sweepChain = outrec.isSweepRing
        var chainEnd: OutRec? = null
        // A disposed split leads past its source to the source's owner, which the search then skips. Once the ring lies
        // in an owner's bounds but not inside it, they may overlap by under a unit, and from there a disposed split
        // counts as before.
        var skipDisposed = true

        // a twist's owner was checked when it was kept, and its corners on the owner's boundary leave containment
        // ambiguous
        while (!outrec.isTwist) {
            val owner = outrec.owner ?: break
            val splits = owner.splits
            if (splits != null &&
                checkSplitOwner(outrec, splits, if (skipDisposed) getRealOutRec(owner.owner) else null)
            ) {
                break
            }
            if (owner.pts != null && checkBounds(owner) && owner.bounds.contains(outrec.bounds)) {
                if (path2ContainsPath1Indexed(outrec.pts!!, owner, pipIndexThreshold)) {
                    chainEnd = owner
                    break
                }
                skipDisposed = false
            }
            sweepChain = sweepChain && isSweepSibling(owner, outrec)
            outrec.owner = owner.owner
        }
        return OwnerClimb(outrec, sweepOwner, chainEnd, sweepChain)
    }

    /**
     * An unplaced sibling keeps its sweep owner, and one placed as the sweep has it holds the parent the sweep gives it, so
     * a sibling of the ring's sweep type adds no nesting level, and nor does a ring joined into its owner.
     */
    private fun isSweepSibling(owner: OutRec, outrec: OutRec): Boolean = owner.isJoined ||
        (
            owner.isSweepRing &&
                owner.isSweepOuter == outrec.isSweepOuter &&
                (owner.polypath == null || owner.nestsAsSweep)
            )

    private fun placeOutRec(climb: OwnerClimb) {
        val outrec = climb.outrec
        val chainEnd = climb.chainEnd
        val sweepEnd = if (climb.sweepChain && chainEnd != null && chainEnd.isSweepRing) chainEnd else null

        // the chain ends at the root or inside a ring of the other type, as the sweep has it if that ring nests so
        outrec.nestsAsSweep = climb.sweepChain &&
            (
                outrec.owner == null ||
                    (
                        sweepEnd != null &&
                            outrec.owner === sweepEnd &&
                            sweepEnd.isSweepOuter != outrec.isSweepOuter &&
                            sweepEnd.nestsAsSweep
                        )
                )

        // past same-type siblings, the ring the climb accepts is the one the sweep puts the ring beside
        val sweepOwner = if (sweepEnd != null && sweepEnd.isSweepOuter == outrec.isSweepOuter) {
            sweepEnd
        } else {
            climb.sweepOwner
        }
        if (sweepOwner != null) checkSweepOwner(outrec, sweepOwner)

        val parent = if (outrec.owner == null) root else outrec.owner!!.polypath!!
        outrec.polypath = parent.addChild(outrec.path)
    }

    /**
     * At a ring's close the region right of the previous hot edge is the ring's exterior, which settles containment exactly
     * where vertex tests can't, as when the rings overlap by under a unit (#15).
     */
    private fun checkSweepOwner(outrec: OutRec, sweepOwner: OutRec) {
        if (!sweepOwner.isSweepRing) return

        // an owner the sweep left unowned goes to the root unchanged, so it nests as the sweep has it before it's placed
        val atRoot = sweepOwner.polypath == null && sweepOwner.owner == null && checkBounds(sweepOwner)
        if (!atRoot && (sweepOwner.polypath == null || !sweepOwner.nestsAsSweep)) return

        val inside = sweepOwner.isSweepOuter != outrec.isSweepOuter
        val expected = if (inside) sweepOwner else sweepOwner.owner
        if (outrec.owner !== expected) {
            val otherSide = if (inside) PointInPolygonResult.IsOutside else PointInPolygonResult.IsInside
            if ((!inside && outrec.owner !== sweepOwner) ||
                !isInputSmall(outrec) ||
                hasVertexClearlyOn(outrec.pts!!, sweepOwner.pts!!, otherSide)
            ) {
                return
            }
            outrec.owner = expected
            // only an unowned sweep owner can still be unplaced here, and placing it climbs and nests no further
            if (expected != null && expected.polypath == null) place(expected)
        }
        outrec.nestsAsSweep = true
    }

    /** A vertex near the boundary can change sides after rounding, so this also tests the points around it. */
    private fun hasVertexClearlyOn(ring1: OutPt, ring2: OutPt, side: PointInPolygonResult): Boolean {
        fun isOn(x: Long, y: Long) = pointInOpPolygon(Point64(x, y), ring2) == side
        ring1.forEachOp {
            val (x, y) = it.pt.x to it.pt.y
            if (isOn(x, y) && isOn(x - 2, y - 2) && isOn(x + 2, y - 2) && isOn(x - 2, y + 2) && isOn(x + 2, y + 2)) {
                return true
            }
        }
        return false
    }

    /**
     * Beyond 2^44 the sweep's rounding has nested rings where they don't lie. Only edges in the ring's band can share a
     * scanline with it, so input elsewhere can't change where the sweep closes it.
     */
    private fun isInputSmall(outrec: OutRec): Boolean =
        sweepBands.lastOrNull { it.top <= outrec.bounds.top }?.isSmall ?: false

    private fun findSweepBands(): List<SweepBand> {
        val bands = minima.map { lm ->
            var v = lm.vertex
            var top = v.pt.y
            var bottom = v.pt.y
            var isSmall = true
            do {
                top = min(top, v.pt.y)
                bottom = max(bottom, v.pt.y)
                isSmall = isSmall && abs(v.pt.x) <= SMALL && abs(v.pt.y) <= SMALL
                v = v.next
            } while (!v.isMinima)
            // the edge into the next minimum spans up to it
            SweepBand(top, max(bottom, v.pt.y), isSmall)
        }
        val merged = mutableListOf<SweepBand>()
        for (band in bands.sortedBy { it.top }) {
            val last = merged.lastOrNull()
            if (last != null && band.top <= last.bottom) {
                last.bottom = max(last.bottom, band.bottom)
                last.isSmall = last.isSmall && band.isSmall
            } else {
                merged.add(band)
            }
        }
        return merged
    }

    private companion object {
        const val SMALL = 1L shl 44
    }
}

/** The ring itself, or the one it was joined into. */
internal fun getRealOutRec(outrec: OutRec?): OutRec? {
    var result = outrec
    while (result != null && result.pts == null) result = result.owner
    return result
}

/** Whether testOwner isn't owned by outrec, neither directly nor indirectly. */
internal fun isValidOwner(outrec: OutRec, testOwner: OutRec?): Boolean {
    var owner = testOwner
    while (owner != null && owner !== outrec) owner = owner.owner
    return owner == null
}
