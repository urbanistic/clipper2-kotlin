package clipper2.engine

import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class ScanlineQueueTest {
    private fun drain(queue: ScanlineQueue): List<Long> {
        val result = mutableListOf<Long>()
        while (!queue.isEmpty()) result.add(queue.popMax())
        return result
    }

    @Test
    fun popsInDescendingOrderWithoutDuplicates() {
        val queue = ScanlineQueue()
        for (y in listOf(5L, -3L, 9L, 5L, Long.MAX_VALUE, 0L, 9L, Long.MIN_VALUE, 5L)) queue.add(y)
        assertEquals(listOf(Long.MAX_VALUE, 9L, 5L, 0L, -3L, Long.MIN_VALUE), drain(queue))
    }

    @Test
    fun emptyQueue() {
        val queue = ScanlineQueue()
        assertTrue(queue.isEmpty())
        assertFailsWith<NoSuchElementException> { queue.popMax() }
        queue.add(1)
        assertFalse(queue.isEmpty())
        queue.clear()
        assertTrue(queue.isEmpty())
    }

    @Test
    fun aPoppedValueCanBeAddedAgain() {
        val queue = ScanlineQueue()
        queue.add(7)
        assertEquals(7, queue.popMax())
        queue.add(7)
        assertEquals(listOf(7L), drain(queue))
    }

    @Test
    fun behavesLikeASortedSet() {
        val random = Random(42)
        repeat(50) {
            val queue = ScanlineQueue()
            val expected = mutableSetOf<Long>()
            repeat(400) {
                if (expected.isNotEmpty() && random.nextInt(3) == 0) {
                    val max = expected.max()
                    expected.remove(max)
                    assertEquals(max, queue.popMax())
                } else {
                    val y = random.nextLong(-60, 60)
                    expected.add(y)
                    queue.add(y)
                }
                assertEquals(expected.isEmpty(), queue.isEmpty())
            }
            assertEquals(expected.sortedDescending(), drain(queue))
        }
    }
}
