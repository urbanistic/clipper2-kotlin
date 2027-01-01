package clipper2.engine

import clipper2.core.PathType
import clipper2.core.Paths64

/** Paths that are prepared once and then used by several [Clipper64] objects, see [ClipperBase.addReuseableData]. */
class ReuseableDataContainer64 {
    internal val minimaList = mutableListOf<LocalMinima>()
    internal val vertexList = mutableListOf<Vertex>()

    fun clear() {
        minimaList.clear()
        vertexList.clear()
    }

    fun addPaths(paths: Paths64, pt: PathType, isOpen: Boolean) {
        addPathsToVertexList(paths, pt, isOpen, minimaList, vertexList)
    }
}
