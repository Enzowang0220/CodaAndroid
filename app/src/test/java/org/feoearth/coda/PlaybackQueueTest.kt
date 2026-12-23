// SPDX-License-Identifier: AGPL-3.0-or-later
package org.feoearth.coda

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Test

class PlaybackQueueTest {
    private val repeated = Track("1", "重复歌曲", "歌手")
    private val other = Track("2", "另一首歌", "歌手")
    private val queue = PlaybackQueue(4, listOf(
        QueueSlot("first", repeated), QueueSlot("middle", other), QueueSlot("last", repeated),
    ), "first")

    @Test
    fun reordersTheDraggedOccurrenceEvenWhenSongsAreIdentical() {
        assertEquals(listOf("last", "first", "middle"), queue.preview(2, 0).map(QueueSlot::id))
        assertEquals(listOf("middle", "last", "first"), queue.preview(0, 2).map(QueueSlot::id))
        assertEquals(listOf("first", "middle", "last"), queue.slots.map(QueueSlot::id))
        assertEquals(QueueMove(4, "last", "middle"), queue.move(2, 1))
    }

    @Test
    fun everyDragPreviewMatchesTheCommittedMoveWithoutScanningHiddenRows() {
        val rows = List(30) { QueueSlot("slot-$it", repeated) }
        val snapshot = PlaybackQueue(slots = rows)
        for (from in rows.indices) for (to in rows.indices) {
            assertEquals(rows.moving(from, to), snapshot.preview(from, to))
        }
        assertSame(rows, snapshot.preview(-1, 0))
        assertSame(rows, snapshot.preview(0, rows.size))
        var reads = 0
        val large = object : AbstractList<QueueSlot>() {
            override val size = 10_000
            override fun get(index: Int): QueueSlot {
                reads++
                return QueueSlot("slot-$index", repeated)
            }
        }
        val preview = PlaybackQueue(slots = large).preview(5678, 4)
        assertEquals(0, reads)
        assertEquals("slot-5678", preview[4].id)
        assertEquals("slot-4", preview[5].id)
        assertEquals("slot-5677", preview[5678].id)
        assertEquals(3, reads)
    }

    @Test
    fun advanceAndResourceUpdatesDoNotInvalidateAReorderOfTheSameSlots() {
        val move = requireNotNull(queue.move(0, 2))
        val advanced = queue.updated(queue.slots, "last")
        assertEquals(2, advanced.currentIndex)
        assertEquals(4L, advanced.generation)
        assertEquals(0 to 2, advanced.indicesFor(move))
    }

    @Test
    fun cursorAndShuffleSnapshotsReuseOnlyUnchangedRows() {
        val shuffled = QueueArrangement(queue.slots, listOf(1, 2, 0), true)
        assertSame(shuffled.playbackSlots, shuffled.playbackSlots)
        assertEquals(listOf("middle", "last", "first"), shuffled.playbackSlots.map { it.id })
        val native = shuffled.copy(shuffled = false)
        assertSame(queue.slots, native.playbackSlots)
        assertSame(queue, queue.updated(queue.slots, "first"))
        val advanced = queue.updated(queue.slots, "last")
        assertSame(queue.slots, advanced.slots)
        assertSame(queue.slots.last(), advanced.slot("last"))
        assertSame(queue.slots.first(), advanced.slot("first"))
        val updated = advanced.updated(queue.slots.map { it.copy(measuredDuration = 44_000L) }, "last")
        assertEquals(advanced.generation, updated.generation)
        assertEquals(44_000L, updated.slot("last")?.measuredDuration)
        assertEquals(-1, updated.updated(updated.slots, null).currentIndex)
    }

    @Test
    fun cancelledOrStaleDropsDoNotMoveThePlaybackQueue() {
        val move = requireNotNull(queue.move(0, 2))
        val reordered = queue.updated(queue.preview(1, 2), "first")
        assertEquals(5L, reordered.generation)
        assertNull(reordered.indicesFor(move))
        assertNull(queue.move(0, 0))
        assertNull(queue.move(2, 3))
    }
}
