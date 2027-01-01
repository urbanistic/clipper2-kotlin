package clipper2.engine

/**
 * The y coordinates the sweep still has to visit, highest first and each one only once.
 *
 * A binary max-heap of plain longs. The Java port uses a `TreeSet` and C++ a `std::priority_queue`;
 * Kotlin common has neither. Duplicates are stored and then dropped by [popMax], as in C++. The local minima aren't in it.
 */
internal class ScanlineQueue {
    private var heap = LongArray(INITIAL_CAPACITY)
    private var size = 0

    fun isEmpty(): Boolean = size == 0

    /** The highest y. The queue must not be empty. */
    val max: Long get() = heap[0]

    fun clear() {
        size = 0
    }

    fun add(y: Long) {
        if (size == heap.size) heap = heap.copyOf(size * 2)
        var i = size++
        while (i > 0) {
            val parent = (i - 1) ushr 1
            if (heap[parent] >= y) break
            heap[i] = heap[parent]
            i = parent
        }
        heap[i] = y
    }

    /** Removes the highest y together with its duplicates and returns it. */
    fun popMax(): Long {
        if (size == 0) throw NoSuchElementException("The scanline queue is empty.")
        val max = heap[0]
        do removeTop() while (size > 0 && heap[0] == max)
        return max
    }

    private fun removeTop() {
        val last = heap[--size]
        var i = 0
        while (true) {
            var child = 2 * i + 1
            if (child >= size) break
            if (child + 1 < size && heap[child + 1] > heap[child]) child++
            if (heap[child] <= last) break
            heap[i] = heap[child]
            i = child
        }
        heap[i] = last
    }

    private companion object {
        const val INITIAL_CAPACITY = 64
    }
}
