// SPDX-License-Identifier: AGPL-3.0-or-later
package org.feoearth.coda

import android.content.ContentResolver
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.net.Uri
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.io.File
import java.nio.file.Files
import kotlin.math.PI
import kotlin.math.sin

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class AuditRemediationRobolectricTest {
    @Test fun beatNetCachedWeightsMatchDirectWindowAndReuseBuffers() {
        val weightsFile = File("src/main/assets/beatnet.fp16")
        Assume.assumeTrue(weightsFile.isFile)
        val weights = weightsFile.readBytes()
        val samples = FloatArray(32 * 22050) { idx ->
            sin(2.0 * PI * 120.0 * idx / 22050.0).toFloat() * 0.5f
        }
        val expected = FloatArray(1600 * 8 + 5)
        BeatNetNative.window(weights, samples, expected)

        BeatNetNative.prepare(weights)
        val actual1 = FloatArray(1600 * 8 + 5)
        BeatNetNative.window(ByteArray(0), samples, actual1)
        val actual2 = FloatArray(1600 * 8 + 5)
        BeatNetNative.window(ByteArray(0), samples, actual2)

        assertTrue(expected.contentEquals(actual1))
        assertTrue(expected.contentEquals(actual2))
    }

    @Test fun sharedTreePermissionsOnlyReleasesUnusedFlagsAcrossAllFourOwners() {
        val app = RuntimeEnvironment.getApplication()
        val treeUri = Uri.parse("content://com.android.externalstorage.documents/tree/primary%3AMusic")
        val path = treeUri.toString()
        val releasedCalls = mutableListOf<Pair<Uri, Int>>()
        val recordingResolver = object : ContentResolver(app) {
            override fun releasePersistableUriPermission(toRelease: Uri, modeFlags: Int) {
                releasedCalls += toRelease to modeFlags
            }
        }
        val recordingContext = object : ContextWrapper(app) {
            override fun getContentResolver(): ContentResolver = recordingResolver
        }

        val common = app.getSharedPreferences("coda", Context.MODE_PRIVATE)
        val destinations = app.getSharedPreferences("download-destinations", Context.MODE_PRIVATE)
        val local = app.getSharedPreferences("local-sources", Context.MODE_PRIVATE)
        common.edit().clear().commit()
        destinations.edit().clear().commit()
        local.edit().clear().commit()

        val rw = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION

        // When sync + local music both own the tree, releasing from download-destinations keeps both READ and WRITE.
        common.edit().putString("sync-directory", path).commit()
        local.edit().putStringSet("trees", setOf(path)).commit()
        assertEquals(0, SharedTreePermissions.unusedReleaseFlags(recordingContext, treeUri, rw))
        SharedTreePermissions.releaseUnused(recordingContext, treeUri, rw)
        assertTrue(releasedCalls.isEmpty())

        // Once sync disconnects while local music remains, only WRITE may be released.
        common.edit().remove("sync-directory").commit()
        assertEquals(
            Intent.FLAG_GRANT_WRITE_URI_PERMISSION,
            SharedTreePermissions.unusedReleaseFlags(recordingContext, treeUri, rw),
        )
        SharedTreePermissions.releaseUnused(recordingContext, treeUri, rw)
        assertEquals(listOf(treeUri to Intent.FLAG_GRANT_WRITE_URI_PERMISSION), releasedCalls)

        // When LyricsStore clears sidecar folder while LocalMusic still holds READ, nothing is released.
        releasedCalls.clear()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            val resolver = object : LyricResolver {
                override suspend fun resolve(request: LyricRequest, refresh: Boolean, update: (LyricSelection) -> Unit) =
                    LyricResolution()

                override suspend fun manualSearch(track: Track, source: LyricSource, query: String): List<LyricHit> =
                    emptyList()
            }
            val lyrics = LyricsStore(scope, resolver, AndroidLyricPreferences(common), recordingContext)
            lyrics.changeFolder(treeUri)
            lyrics.changeFolder(null)
            assertTrue(releasedCalls.isEmpty())

            // Dropping the last owner (LocalMusic) releases READ completely via ContextWrapper ContentResolver.
            local.edit().remove("trees").commit()
            lyrics.changeFolder(treeUri)
            lyrics.changeFolder(null)
            assertEquals(listOf(treeUri to Intent.FLAG_GRANT_READ_URI_PERMISSION), releasedCalls)
        } finally {
            scope.cancel()
        }
    }

    @Test fun suspendedDownloadTaskFreesSlotClearsAttemptAndPreservesMaxProgress() {
        val track = Track("suspend-1", "Suspend Song", "Artist", duration = 180_000L)
        val taskId = DownloadTaskRecord.taskId("manual", track.id)
        val dir = Files.createTempDirectory("coda-suspend-queue").toFile()
        try {
            val initial = DownloadTaskRecord(
                id = taskId,
                scope = "manual",
                track = track,
                requestedQuality = AudioQuality.Standard,
                alwaysHighest = false,
                status = DownloadStatus.Downloading,
                receivedBytes = 50_000L,
                expectedBytes = 200_000L,
                attemptId = "att-suspend-1",
            )
            val queue = DownloadQueue(DownloadCatalogStore(dir))
            queue.catalog = DownloadCatalog(tasks = listOf(initial))
            assertTrue(initial.occupiesDownloadSlot)
            val updated = queue.update(taskId, "att-suspend-1") { task ->
                task.copy(
                    status = DownloadStatus.Queued,
                    receivedBytes = maxOf(0L, task.receivedBytes),
                    speedBytesPerSec = 0L,
                    attemptId = null,
                    updatedAt = 1L,
                )
            }
            assertTrue(updated)
            val result = queue.catalog.tasks.single()
            assertEquals(DownloadStatus.Queued, result.status)
            assertNull(result.attemptId)
            assertEquals(50_000L, result.receivedBytes)
            assertFalse(result.occupiesDownloadSlot)
            assertTrue(result.isDispatchable(setOf("manual"), DownloadNetworkState(connected = true, metered = false)))
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test fun offlineMetadataPeekIndexedArtworkFileReturnsHitAfterWarmingAndNullOnMiss() {
        val dir = Files.createTempDirectory("coda-meta-peek").toFile()
        try {
            val lister = java.util.concurrent.Executor { it.run() }
            val store = OfflineMetadataStore(dir, artworkIndexExecutor = lister)
            val url = "https://p1.music.126.net/test-cover.jpg?param=300y300"
            val missingUrl = "https://p1.music.126.net/missing.jpg"
            val pngBytes = byteArrayOf(
                0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A,
                0, 0, 0, 1, 0, 0, 0, 1, 8, 2, 0, 0,
            )
            val saved = store.saveArtwork(url, pngBytes)
            assertTrue(store.isArtworkIndexReady)
            assertEquals(saved?.absolutePath, store.peekIndexedArtworkFile(url)?.absolutePath)
            assertNull(store.peekIndexedArtworkFile(missingUrl))
        } finally {
            dir.deleteRecursively()
        }
    }
}
