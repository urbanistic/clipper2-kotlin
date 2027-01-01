package clipper2.offset

import clipper2.core.JsClassExport
import clipper2.core.Path64
import clipper2.core.PathD

/**
 * Computes the delta for each vertex, for offsets that vary along a path. See [ClipperOffset.deltaCallback].
 *
 * In JavaScript, pass an object with a function `calculate`.
 */
@JsClassExport
fun interface DeltaCallback64 {
    /**
     * Returns the delta at the vertex [currentIndex] of [path].
     *
     * @param path          the path being offset, without duplicate vertices. Don't change it.
     * @param normals       the unit normals of the edges of [path]. Edge `i` starts at vertex `i`.
     * @param previousIndex the vertex before [currentIndex] in the direction of travel. At the ends of an open path and
     * for a single point it equals [currentIndex].
     */
    fun calculate(path: Path64, normals: PathD, currentIndex: Int, previousIndex: Int): Double
}
