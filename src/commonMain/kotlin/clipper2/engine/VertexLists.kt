package clipper2.engine

import clipper2.core.PathType
import clipper2.core.Paths64
import clipper2.core.Point64

private fun addLocMin(vertex: Vertex, polytype: PathType, isOpen: Boolean, minimaList: MutableList<LocalMinima>) {
    if (vertex.isMinima) return // make sure the vertex is added only once
    vertex.flags = vertex.flags or VertexFlags.LOCAL_MIN
    minimaList.add(LocalMinima(vertex, polytype, isOpen))
}

/** Copies the paths into rings of vertices and finds their local minima and maxima. */
internal fun addPathsToVertexList(
    paths: Paths64,
    polytype: PathType,
    isOpen: Boolean,
    minimaList: MutableList<LocalMinima>,
    vertexList: MutableList<Vertex>
) {
    for (path in paths) {
        if (path.isEmpty()) continue
        val v0 = Vertex(Point64(path[0]))
        vertexList.add(v0)
        var prev = v0
        var count = 1
        for (pt in path) {
            if (prev.pt == pt) continue // skips duplicates
            val curr = Vertex(Point64(pt))
            vertexList.add(curr)
            prev.next = curr
            curr.prev = prev
            prev = curr
            count++
        }
        if (count < 2 || (count == 2 && !isOpen)) continue
        if (!isOpen && prev.pt == v0.pt) prev = prev.prev
        prev.next = v0
        v0.prev = prev

        // now find and assign local minima
        var isGoingUp: Boolean
        if (isOpen) {
            var curr = v0.next
            while (curr !== v0 && curr.pt.y == v0.pt.y) curr = curr.next
            isGoingUp = curr.pt.y <= v0.pt.y
            v0.flags = VertexFlags.OPEN_START
            if (isGoingUp) {
                addLocMin(v0, polytype, true, minimaList)
            } else {
                v0.flags = v0.flags or VertexFlags.LOCAL_MAX
            }
        } else {
            prev = v0.prev
            while (prev !== v0 && prev.pt.y == v0.pt.y) prev = prev.prev
            if (prev === v0) continue // only open paths can be completely flat
            isGoingUp = prev.pt.y > v0.pt.y
        }

        val wasGoingUp = isGoingUp
        prev = v0
        var curr = v0.next
        while (curr !== v0) {
            if (curr.pt.y > prev.pt.y && isGoingUp) {
                prev.flags = prev.flags or VertexFlags.LOCAL_MAX
                isGoingUp = false
            } else if (curr.pt.y < prev.pt.y && !isGoingUp) {
                isGoingUp = true
                addLocMin(prev, polytype, isOpen, minimaList)
            }
            prev = curr
            curr = curr.next
        }

        if (isOpen) prev.flags = prev.flags or VertexFlags.OPEN_END
        if (isOpen || isGoingUp != wasGoingUp) {
            // an open path ends with a maximum when it goes up, and a closed one when it went down from v0
            if (if (isOpen) isGoingUp else !wasGoingUp) {
                prev.flags = prev.flags or VertexFlags.LOCAL_MAX
            } else {
                addLocMin(prev, polytype, isOpen, minimaList)
            }
        }
    }
}
