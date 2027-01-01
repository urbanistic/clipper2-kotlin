package clipper2.engine

internal fun <T : Any> MutableList<T>.swap(i: Int, j: Int) {
    if (i == j) return
    val oi = this[i]
    this[i] = this[j]
    this[j] = oi
}
