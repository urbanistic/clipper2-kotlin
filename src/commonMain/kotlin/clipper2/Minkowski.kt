package clipper2

import clipper2.core.FillRule
import clipper2.core.Path64
import clipper2.core.PathD
import clipper2.core.Paths64
import clipper2.core.PathsD
import clipper2.core.Point64
import kotlin.math.pow

object Minkowski {
    fun sum(pattern: Path64, path: Path64, isClosed: Boolean): Paths64 = minkowski(pattern, path, true, isClosed)

    fun sum(pattern: PathD, path: PathD, isClosed: Boolean): PathsD = sum(pattern, path, isClosed, 2)

    fun sum(pattern: PathD, path: PathD, isClosed: Boolean, decimalPlaces: Int): PathsD =
        minkowski(pattern, path, true, isClosed, decimalPlaces)

    fun diff(pattern: Path64, path: Path64, isClosed: Boolean): Paths64 = minkowski(pattern, path, false, isClosed)

    fun diff(pattern: PathD, path: PathD, isClosed: Boolean): PathsD = diff(pattern, path, isClosed, 2)

    fun diff(pattern: PathD, path: PathD, isClosed: Boolean, decimalPlaces: Int): PathsD =
        minkowski(pattern, path, false, isClosed, decimalPlaces)

    private fun minkowski(
        pattern: PathD,
        path: PathD,
        isSum: Boolean,
        isClosed: Boolean,
        decimalPlaces: Int
    ): PathsD {
        val scale = 10.0.pow(decimalPlaces)
        val solution =
            minkowski(Clipper.scalePath64(pattern, scale), Clipper.scalePath64(path, scale), isSum, isClosed)
        return Clipper.scalePathsD(solution, 1 / scale)
    }

    private fun minkowski(pattern: Path64, path: Path64, isSum: Boolean, isClosed: Boolean): Paths64 {
        if (pattern.isEmpty() || path.isEmpty()) return Paths64()
        // the pattern at every vertex of the path
        val moved = path.map { pt ->
            pattern.map { if (isSum) Point64.opAdd(pt, it) else Point64.opSubtract(pt, it) }
        }
        // and the areas that its edges cover on the way from one vertex to the next
        val quads = Paths64()
        var g = if (isClosed) path.lastIndex else 0
        var h = pattern.lastIndex
        for (i in (if (isClosed) 0 else 1) until path.size) {
            for (j in pattern.indices) {
                val quad = Path64.of(moved[g][h], moved[i][h], moved[i][j], moved[g][j])
                if (!Clipper.isPositive(quad)) quad.reverse()
                quads.add(quad)
                h = j
            }
            g = i
        }
        return Clipper.union(quads, FillRule.NonZero)
    }
}
