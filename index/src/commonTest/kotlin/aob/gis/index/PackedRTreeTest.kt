package aob.gis.index

import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class PackedRTreeTest {
    private fun PackedRTree.find(minX: Double, minY: Double, maxX: Double, maxY: Double): List<Int> {
        val found = ArrayList<Int>()
        search(minX, minY, maxX, maxY) { found.add(it) }
        return found
    }

    @Test
    fun findsTheSameItemsAsCheckingEveryBox() {
        val random = Random(1)
        // The sizes sit on both sides of a full node and of a full second level.
        for (count in listOf(1, 2, 15, 16, 17, 255, 256, 257, 5000)) {
            val boxes = DoubleArray(count * 4)
            for (i in 0 until count) {
                val x = random.nextDouble(-180.0, 180.0)
                val y = random.nextDouble(-90.0, 90.0)
                boxes[i * 4] = x
                boxes[i * 4 + 1] = y
                boxes[i * 4 + 2] = x + random.nextDouble(5.0)
                boxes[i * 4 + 3] = y + random.nextDouble(5.0)
            }
            val tree = PackedRTree.build(boxes)
            repeat(50) {
                val x = random.nextDouble(-200.0, 200.0)
                val y = random.nextDouble(-100.0, 100.0)
                val size = random.nextDouble(100.0)
                val expected = (0 until count).filter {
                    boxes[it * 4] <= x + size && boxes[it * 4 + 1] <= y + size &&
                        boxes[it * 4 + 2] >= x && boxes[it * 4 + 3] >= y
                }
                assertEquals(expected, tree.find(x, y, x + size, y + size).sorted(), "$count items")
            }
        }
    }

    @Test
    fun skipsEmptyBoxesAndKeepsIds() {
        val nan = Double.NaN
        val tree = PackedRTree.build(doubleArrayOf(1.0, 1.0, 0.0, 0.0, nan, nan, nan, nan, 5.0, 5.0, 5.0, 5.0))
        assertEquals(3, tree.size)
        assertEquals(listOf(2), tree.find(-10.0, -10.0, 10.0, 10.0))
    }

    @Test
    fun handlesNoItemsAndIdenticalItems() {
        assertTrue(PackedRTree.build(DoubleArray(0)).find(-1.0, -1.0, 1.0, 1.0).isEmpty())
        val same = PackedRTree.build(DoubleArray(400) { 3.0 })
        assertEquals((0 until 100).toList(), same.find(3.0, 3.0, 3.0, 3.0).sorted())
    }

    @Test
    fun stopsWhenTheVisitorSaysSo() {
        val tree = PackedRTree.build(DoubleArray(400) { 3.0 })
        var visited = 0
        tree.search(3.0, 3.0, 3.0, 3.0) { ++visited < 5 }
        assertEquals(5, visited)
    }
}
