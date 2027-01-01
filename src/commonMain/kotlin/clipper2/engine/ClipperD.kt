@file:Suppress("unused")

package clipper2.engine

import Clipper.scalePath64
import Clipper.scalePathsD
import clipper2.core.ClipType
import clipper2.core.FillRule
import clipper2.core.InternalClipper
import clipper2.core.JsClassExport
import clipper2.core.Path64
import clipper2.core.PathD
import clipper2.core.PathType
import clipper2.core.Paths64
import clipper2.core.PathsD
import kotlin.js.JsName
import kotlin.jvm.JvmOverloads
import kotlin.math.abs
import kotlin.math.pow

/**
 * The ClipperD class performs boolean 'clipping'. This class is very similar to
 * Clipper64 except that coordinates passed to ClipperD objects are of type
 * `double` instead of type `long`.
 */
@JsClassExport
class ClipperD constructor(roundingDecimalPrecision: Int = 2) : ClipperBase() {
    private val scale: Double
    private val invScale: Double

    init {
        if (roundingDecimalPrecision < -8 || roundingDecimalPrecision > 8) {
            throw IllegalArgumentException("Error - RoundingDecimalPrecision exceeds the allowed range.")
        }
        scale = scaleFor(roundingDecimalPrecision)
        invScale = 1 / scale
    }

    @JvmOverloads
    fun addPath(path: PathD?, polytype: PathType, isOpen: Boolean = false) {
        super.addPath(scaleIn(path!!), polytype, isOpen)
    }

    @JvmOverloads
    fun addPaths(paths: PathsD?, polytype: PathType, isOpen: Boolean = false) {
        val scaled = Paths64()
        for (path in paths!!) scaled.add(scaleIn(path))
        super.addPaths(scaled, polytype, isOpen)
    }

    fun addSubject(path: PathD?) {
        addPath(path, PathType.Subject)
    }

    fun addOpenSubject(path: PathD?) {
        addPath(path, PathType.Subject, true)
    }

    fun addClip(path: PathD?) {
        addPath(path, PathType.Clip)
    }

    fun addSubjects(paths: PathsD?) {
        addPaths(paths, PathType.Subject)
    }

    fun addOpenSubjects(paths: PathsD?) {
        addPaths(paths, PathType.Subject, true)
    }

    fun addClips(paths: PathsD?) {
        addPaths(paths, PathType.Clip)
    }

    @JvmOverloads
    fun execute(
        clipType: ClipType,
        fillRule: FillRule,
        solutionClosed: PathsD,
        solutionOpen: PathsD = PathsD()
    ): Boolean {
        solutionClosed.clear()
        solutionOpen.clear()
        val closed = Paths64()
        val open = Paths64()
        if (!execute(clipType, fillRule, false) { buildPaths(closed, open, true) }) return false
        solutionClosed.addAll(scalePathsD(closed, invScale))
        solutionOpen.addAll(scalePathsD(open, invScale))
        return true
    }

    @JvmOverloads
    @JsName("executePolytree")
    fun execute(clipType: ClipType, fillRule: FillRule, polytree: PolyTreeD, openPaths: PathsD = PathsD()): Boolean {
        polytree.clear()
        openPaths.clear()
        polytree.scale = scale
        val open = Paths64()
        if (!execute(clipType, fillRule, true) { buildTree(polytree, open, true) }) return false
        openPaths.addAll(scalePathsD(open, invScale))
        return true
    }

    private fun scaleIn(path: PathD): Path64 {
        for (pt in path) {
            // negated so that NaN fails too
            if (!(abs(pt.x * scale) <= MAX_COORD && abs(pt.y * scale) <= MAX_COORD)) {
                throw IllegalArgumentException("Error - Values exceed the permitted range.")
            }
        }
        return scalePath64(path, scale)
    }

    private companion object {
        val MAX_COORD = InternalClipper.MAX_COORD.toDouble()

        /** The next power of two above 10^precision, so that scaling is exact (#25). */
        fun scaleFor(precision: Int): Double {
            val atLeast = 10.0.pow(precision)
            var scale = 1.0
            while (scale <= atLeast) scale *= 2
            while (scale / 2 > atLeast) scale /= 2
            return scale
        }
    }
}
