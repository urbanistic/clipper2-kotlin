package clipper2.engine

import clipper2.core.PathType

/** A vertex where a descending and an ascending bound of a path join at the bottom. */
internal class LocalMinima(val vertex: Vertex, val polytype: PathType, val isOpen: Boolean)
