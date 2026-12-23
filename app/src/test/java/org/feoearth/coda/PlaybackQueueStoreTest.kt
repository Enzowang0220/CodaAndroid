// SPDX-License-Identifier: AGPL-3.0-or-later
package org.feoearth.coda

import android.content.SharedPreferences
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.lang.reflect.Proxy
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

class PlaybackQueueStoreTest {
    private val song = Track("123", "第一首", "歌手")
    private val another = Track("456", "第二首", "歌手")

    @Test
    fun migratesAnInvalidLegacyEntryWithoutShiftingSourceIntentOrPosition() {
        val preferences = QueuePreferences(mapOf(
            "queue" to JSONArray(listOf(song.toJson(), "invalid", another.toJson(), song.toJson())).toString(),
            "queue-index" to 2, "queue-position" to 54_000L,
            "queue-sources" to "3,66,20,41", "queue-intents" to "Normal,Normal,Aggregate,Version",
        ))
        val store = PlaybackQueueStore(preferences.shared)
        val migrated = store.load()
        val slots = migrated.arrangement.slots
        assertEquals(listOf("123", "456", "123"), slots.map { it.track.id })
        assertEquals(3, slots.map(QueueSlot::id).distinct().size)
        assertEquals(listOf(3L, 20L, 41L), slots.map(QueueSlot::source))
        assertEquals(listOf(PlaybackIntent.Normal, PlaybackIntent.Aggregate, PlaybackIntent.Version), slots.map(QueueSlot::intent))
        assertEquals(slots[1].id, migrated.currentId)
        assertEquals(54_000L, migrated.position)
        assertEquals(QueueRepeat.Off, migrated.repeat)
        store.save(migrated)
        store.awaitPendingWrites()
        assertEquals(migrated, PlaybackQueueStore(preferences.shared).load())
        assertFalse("queue" in preferences.values)
    }

    @Test
    fun restoresTheShuffledOccurrenceAndItsPositionWithoutRewritingRowsOnProgress() {
        val slots = listOf(QueueSlot(QueueSlot.newId(), song), QueueSlot(QueueSlot.newId(), another),
            QueueSlot(QueueSlot.newId(), song, source = 17, intent = PlaybackIntent.Version))
        val saved = QueueCheckpoint(QueueArrangement(slots, listOf(2, 0, 1), shuffled = true),
            slots[2].id, 28_000L, QueueRepeat.One)
        val preferences = QueuePreferences()
        val store = PlaybackQueueStore(preferences.shared)
        store.save(saved)
        store.awaitPendingWrites()
        val later = saved.copy(position = 43_000L)
        store.save(later)
        store.awaitPendingWrites()
        assertEquals(setOf("queue-slot", "queue-position", "queue-repeat", "queue-generation"), preferences.lastWrite)
        assertEquals(later, PlaybackQueueStore(preferences.shared).load())
    }

    @Test
    fun preparesRestoreOnBackgroundCallerAndAcceptsItsWriteBaselineSeparately() {
        val preferences = QueuePreferences()
        val slot = QueueSlot(QueueSlot.newId(), song)
        val checkpoint = QueueCheckpoint(
            QueueArrangement(listOf(slot), listOf(0), shuffled = false), slot.id, 12_000L, QueueRepeat.All,
        )
        PlaybackQueueStore(preferences.shared).apply {
            save(checkpoint)
            awaitPendingWrites()
        }

        val store = PlaybackQueueStore(preferences.shared)
        var prepared: QueueCheckpoint? = null
        Thread({ prepared = store.prepareRestore() }, "queue-restore-preparation").apply {
            start()
            join()
        }

        assertEquals(checkpoint, prepared)
        assertEquals("queue-restore-preparation", preferences.readThreads["queue-arrangement"])
        assertEquals("queue-restore-preparation", preferences.readThreads["queue-slot"])
        assertEquals("queue-restore-preparation", preferences.readThreads["queue-versions"])

        store.acceptPreparedRestore(requireNotNull(prepared))
        store.save(checkpoint.copy(position = 24_000L))
        store.awaitPendingWrites()
        assertEquals(setOf("queue-slot", "queue-position", "queue-repeat", "queue-generation"), preferences.lastWrite)
    }

    @Test
    fun largeQueuePayloadIsSerializedOnOneBackgroundWriterAndCursorSavesDoNotRepeatIt() {
        val preferences = QueuePreferences()
        val store = PlaybackQueueStore(preferences.shared)
        val slots = (0 until 512).map { index ->
            QueueSlot(QueueSlot.newId(), Track("large-$index", "Track $index", "Artist $index"),
                intent = PlaybackIntent.Aggregate)
        }
        val checkpoint = QueueCheckpoint(
            QueueArrangement(slots, slots.indices.toList(), shuffled = false),
            slots.first().id,
            0L,
            QueueRepeat.Off,
        )

        store.save(checkpoint)
        store.save(checkpoint.copy(position = 15_000L))
        store.awaitPendingWrites()

        assertEquals(1, preferences.writeCounts["queue-arrangement"])
        assertEquals(1, preferences.writeCounts["queue-versions"])
        assertEquals("coda-playback-queue-writer", preferences.writeThreads["queue-arrangement"])
        assertEquals("coda-playback-queue-writer", preferences.writeThreads["queue-position"])
        assertEquals(checkpoint.copy(position = 15_000L), PlaybackQueueStore(preferences.shared).load())
    }

    @Test
    fun aggregateVersionRestoreBoundsJsonParsingAndTrackWork() {
        assertNotNull(parseQueueVersionsForRestore("{}"))
        assertNull(parseQueueVersionsForRestore("x".repeat(1_048_577)))

        val slots = (0 until 300).map { index ->
            QueueSlot(QueueSlot.newId(), Track("aggregate-$index", "Track $index", "Artist"),
                intent = PlaybackIntent.Aggregate)
        }
        val arrangement = QueueArrangement(slots, slots.indices.toList(), shuffled = false)
        assertEquals(256, aggregateTracksForRestore(arrangement).count())
    }

    @Test
    fun writesOncePerRestorableAggregateTrackWithoutTruncatingTheQueue() {
        val slots = buildList {
            add(QueueSlot(QueueSlot.newId(), song))
            repeat(300) { index ->
                val track = song.copy(id = "id:\"/$index")
                repeat(2) { add(QueueSlot(QueueSlot.newId(), track, intent = PlaybackIntent.Aggregate)) }
            }
        }
        val arrangement = QueueArrangement(slots, slots.indices.toList(), shuffled = false)
        val visited = mutableListOf<Track>()
        val alternatives = listOf(another, another.copy(id = "third", title = "第三首"))
        val encoded = PlaybackQueueCodec.encodeVersions(arrangement) { track ->
            visited.add(track)
            if (track == slots[1].track || track == slots[512].track) alternatives else emptyList()
        }
        assertEquals((1..512 step 2).map { slots[it].track }, visited)
        assertEquals(aggregateTracksForRestore(arrangement).toList(), visited)
        val versions = requireNotNull(parseQueueVersionsForRestore(encoded))
        assertEquals(2, versions.length())
        for (id in listOf(visited.first().id, visited.last().id)) {
            assertEquals(alternatives, versions.getJSONArray(id).objects().map(Track::fromJson))
        }
        assertEquals("{}", PlaybackQueueCodec.encodeVersions(arrangement) { emptyList() })
        assertEquals(arrangement, PlaybackQueueCodec.decode(PlaybackQueueCodec.encode(arrangement)))
    }

    @Test
    fun failedPayloadWriteIsReportedAndRetriedByTheNextSave() {
        val preferences = QueuePreferences().apply { failApply = true }
        val store = PlaybackQueueStore(preferences.shared)
        val slot = QueueSlot(QueueSlot.newId(), song)
        val checkpoint = QueueCheckpoint(
            QueueArrangement(listOf(slot), listOf(0), shuffled = false),
            slot.id,
            0L,
            QueueRepeat.Off,
        )

        store.save(checkpoint)
        try {
            store.awaitPendingWrites()
            throw AssertionError("A failed persistence operation must be reported")
        } catch (error: IllegalStateException) {
            assertEquals("Playback queue payload persistence failed", error.message)
            assertEquals("injected apply failure", error.cause?.message)
        }

        preferences.failApply = false
        store.save(checkpoint)
        store.awaitPendingWrites()

        assertEquals(checkpoint, PlaybackQueueStore(preferences.shared).load())
        assertEquals(1, preferences.writeCounts["queue-arrangement"])
    }

    @Test
    fun finalSaveForcesCompleteCheckpointAndNewStoreSeesPendingSnapshot() {
        val enteredCommit = CountDownLatch(1)
        val releaseCommit = CountDownLatch(1)
        val preferences = QueuePreferences().apply { commitGate = enteredCommit to releaseCommit }
        val oldStore = PlaybackQueueStore(preferences.shared)
        val newStore = PlaybackQueueStore(preferences.shared)
        val first = checkpoint(song)
        val final = checkpoint(another)

        oldStore.save(first)
        assertTrue("writer should reach the injected commit gate", enteredCommit.await(3, TimeUnit.SECONDS))
        newStore.saveFinal(final)
        assertEquals("restoration must prefer an uncommitted newer snapshot", final, newStore.load())
        releaseCommit.countDown()

        oldStore.awaitPendingWrites()
        newStore.awaitPendingWrites()
        assertEquals(final, PlaybackQueueStore(preferences.shared).load())
        assertEquals(2, preferences.writeCounts["queue-arrangement"])
        assertEquals(2, preferences.writeCounts["queue-versions"])
        assertTrue((preferences.values["queue-generation"] as Long) >= 2L)
    }

    @Test
    fun cursorFromRecreatedServiceCannotSupersedeAnUnwrittenArrangement() {
        val entered = CountDownLatch(1)
        val release = CountDownLatch(1)
        val gate = PlaybackQueueStore(QueuePreferences().apply { commitGate = entered to release }.shared)
        val preferences = QueuePreferences()
        val old = PlaybackQueueStore(preferences.shared)
        val recreated = PlaybackQueueStore(preferences.shared)
        val initial = checkpoint(song)
        val progress = initial.copy(position = 5_000L)
        // Occupy the shared writer until both service instances have enqueued
        // their saves. The recreated service initially sees only the in-flight snapshot.
        gate.save(checkpoint(another))
        try {
            assertTrue(entered.await(3, TimeUnit.SECONDS))
            old.saveFinal(initial)
            val restored = recreated.prepareRestore()
            assertEquals(initial, restored)
            recreated.acceptPreparedRestore(restored)
            recreated.save(progress)
        } finally {
            release.countDown()
        }
        gate.awaitPendingWrites()
        old.awaitPendingWrites()
        recreated.awaitPendingWrites()
        assertEquals(progress, PlaybackQueueStore(preferences.shared).load())
        assertEquals(1, preferences.writeCounts["queue-arrangement"])
        assertEquals(1, preferences.writeCounts["queue-versions"])
    }

    @Test
    fun completedReplacementDuringRestoreDoesNotPairOldRowsWithTheNewCursor() {
        val preferences = QueuePreferences()
        val writer = PlaybackQueueStore(preferences.shared)
        writer.save(checkpoint(song))
        writer.awaitPendingWrites()
        val replacement = checkpoint(another).copy(position = 6_000L)
        preferences.afterArrangementRead = {
            preferences.afterArrangementRead = null
            writer.saveFinal(replacement)
            writer.awaitPendingWrites()
        }
        assertEquals(replacement, PlaybackQueueStore(preferences.shared).prepareRestore())
    }

    @Test
    fun streamedCheckpointsReadLegacyFieldOrderAndPreserveEscapedMetadata() {
        val track = song.copy(title = "Some \"text\" / }]\n\\", album = "同名专辑",
            artists = listOf(TrackArtist("A", 40, "mid", listOf("a", "别名"))), aliases = listOf("x", "y"),
            opaqueData = "{\"nested\":[{\"a\":\"},]\"}]}")
        val slot = QueueSlot(QueueSlot.newId(), track, 55, PlaybackIntent.Download, "scoped-01", measuredDuration = 87_000)
        val other = QueueSlot(QueueSlot.newId(), another)
        val saved = QueueArrangement(listOf(slot, other), listOf(1, 0), shuffled = true)
        // The previous writer used JSONObject and omitted null keys. Readers must
        // tolerate extra fields and any field order in app-private preferences.
        val legacy = JSONObject().put("order", JSONArray(saved.permutation)).put("shuffled", true)
            .put("extra", JSONArray("[{},1]")).put("slots", JSONArray(saved.slots.map { row ->
                JSONObject().put("id", row.id).put("track", row.track.toJson())
                    .put("source", row.source).put("intent", row.intent.name)
                    .put("offlineScope", row.offlineScope).put("measuredDuration", row.measuredDuration)
            })).put("version", 1)
        assertEquals(saved, PlaybackQueueCodec.decode("  " + legacy.toString(2) + "\n"))
        val current = PlaybackQueueCodec.encode(saved)
        assertEquals(saved, PlaybackQueueCodec.decode(current))
        val oldReader = JSONObject(current)
        assertEquals(1, oldReader.getInt("version"))
        assertTrue(oldReader.getBoolean("shuffled"))
        assertEquals("[1,0]", oldReader.getJSONArray("order").toString())
        val rows = oldReader.getJSONArray("slots")
        assertEquals(track, Track.fromJson(rows.getJSONObject(0).getJSONObject("track")))
        assertEquals(87_000L, rows.getJSONObject(0).getLong("measuredDuration"))
        assertFalse(rows.getJSONObject(1).has("offlineScope"))
        assertFalse(rows.getJSONObject(1).has("radio"))
        val empty = QueueArrangement(emptyList(), emptyList(), false)
        assertEquals(empty, PlaybackQueueCodec.decode(PlaybackQueueCodec.encode(empty)))
        for (invalid in listOf(current.dropLast(1), current + "{}", "{\"version\":1,\"slots\":[null],\"order\":[0]}",
            "{\"version\":1,\"slots\":[],\"slots\":[],\"order\":[]}", "{\"version\":2,\"slots\":[],\"order\":[]}")) {
            assertNull(PlaybackQueueCodec.decode(invalid))
        }
    }

    @Test
    fun rejectsCorruptPermutationsAndRepeatedOccurrenceIds() {
        val slot = QueueSlot(QueueSlot.newId(), song)
        val arrangement = QueueArrangement(listOf(slot, QueueSlot(QueueSlot.newId(), another)), listOf(1, 0), shuffled = true)
        val corrupt = JSONObject(PlaybackQueueCodec.encode(arrangement)).put("order", JSONArray("[1,1]"))
        assertNull(PlaybackQueueCodec.decode(corrupt.toString()))
        assertNull(PlaybackQueueCodec.decode(PlaybackQueueCodec.encode(arrangement.copy(slots = listOf(slot, slot)))))
    }

    private class QueuePreferences(initial: Map<String, Any> = emptyMap()) {
        val values = initial.toMutableMap()
        var failApply = false
        var afterArrangementRead: (() -> Unit)? = null
        @Volatile var commitGate: Pair<CountDownLatch, CountDownLatch>? = null
        var lastWrite = emptySet<String>()
            private set
        val writeCounts = mutableMapOf<String, Int>()
        val writeThreads = mutableMapOf<String, String>()
        val readThreads = mutableMapOf<String, String>()

        val shared = proxy(SharedPreferences::class.java) { method, args ->
            when (method) {
                "getString", "getInt", "getLong" -> synchronized(values) {
                    val key = args[0] as String
                    readThreads[key] = Thread.currentThread().name
                    values[key] ?: args[1]
                }.also { if (args[0] == "queue-arrangement") afterArrangementRead?.invoke() }
                "edit" -> editor()
                else -> error(method)
            }
        }

        private fun editor(): SharedPreferences.Editor {
            val changes = mutableMapOf<String, Any?>()
            val type = SharedPreferences.Editor::class.java
            return Proxy.newProxyInstance(type.classLoader, arrayOf(type)) { editor, method, args ->
                when (method.name) {
                    "putString", "putLong" -> editor.also { changes[args[0] as String] = args[1] }
                    "remove" -> editor.also { changes[args[0] as String] = null }
                    "commit" -> {
                        commitGate?.let { (entered, release) ->
                            commitGate = null
                            entered.countDown()
                            check(release.await(3, TimeUnit.SECONDS)) { "injected commit gate timed out" }
                        }
                        if (failApply) throw IllegalStateException("injected apply failure")
                        synchronized(values) {
                            lastWrite = changes.keys.toSet()
                            changes.forEach { (key, value) ->
                                if (value == null) values.remove(key) else values[key] = value
                                writeCounts[key] = (writeCounts[key] ?: 0) + 1
                                writeThreads[key] = Thread.currentThread().name
                            }
                        }
                        true
                    }
                    "apply" -> editor.also { (editor as SharedPreferences.Editor).commit() }
                    else -> error(method.name)
                }
            } as SharedPreferences.Editor
        }

        private fun <T> proxy(type: Class<T>, invoke: (String, Array<out Any?>) -> Any?): T =
            requireNotNull(type.cast(Proxy.newProxyInstance(type.classLoader, arrayOf(type)) { _, method, args ->
                invoke(method.name, args ?: emptyArray())
            }))
    }

    private fun checkpoint(track: Track): QueueCheckpoint {
        val slot = QueueSlot(QueueSlot.newId(), track)
        return QueueCheckpoint(QueueArrangement(listOf(slot), listOf(0), shuffled = false), slot.id, 0L, QueueRepeat.Off)
    }
}
