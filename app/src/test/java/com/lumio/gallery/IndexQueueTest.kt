package com.lumio.gallery

import com.lumio.gallery.data.indexNextItem
import com.lumio.gallery.data.isIndexable
import com.lumio.gallery.data.runIndexBatch
import com.lumio.gallery.data.INDEX_FAILURE_LIMIT
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class IndexQueueTest {
    @Test fun laterImagesAreIndexedAfterAnErrorAt231() = runBlocking {
        val pending = ArrayDeque((1..240).toList())
        val indexed = mutableListOf<Int>()
        var deferred = 0
        while (pending.isNotEmpty()) {
            if (!indexNextItem(pending) {
                if (it == 231) error("Unreadable image")
                indexed.add(it)
                true
            }) deferred++
        }
        assertEquals(1, deferred)
        assertEquals((1..240).filter { it != 231 }, indexed)
    }

    @Test fun timeoutDefersOnlyTheCurrentPhoto() = runBlocking {
        val pending = ArrayDeque(listOf(231, 232))
        assertFalse(indexNextItem(pending, timeoutMillis = 25) { awaitCancellation() })
        assertEquals(232, pending.first())
        assertTrue(indexNextItem(pending) { true })
    }

    @Test fun cancellationKeepsTheCurrentPhotoPending() = runBlocking {
        val pending = ArrayDeque(listOf(231, 232))
        try {
            indexNextItem(pending) { throw CancellationException("Charging stopped") }
            fail("Cancellation must propagate")
        } catch (_: CancellationException) {
            assertEquals(listOf(231, 232), pending.toList())
        }
    }

    @Test fun onlyCameraAndScreenshotsAreEligible() {
        assertTrue(isIndexable("CAMERA", "SD/", false))
        assertTrue(isIndexable("screenshot 2026", "", false))
        for (path in listOf("DCIM/Camera/", "DCIM/Screenshots/", "Pictures/Screenshots/")) {
            assertTrue(isIndexable("", path, false))
            assertFalse(isIndexable("", path, true))
        }
        for (path in listOf("Download/", "Pictures/WhatsApp/", "Telegram/", "Pictures/CameraBackups/")) {
            assertFalse(isIndexable("", path, false))
        }
    }

    @Test fun tenThousandPhotosResumeByBudgetWithoutRetryingSkippedPhoto() = runBlocking {
        val started = System.nanoTime()
        val library = (1..10500).filter { isIndexable(if (it <= 10000) "Camera" else "Download", "", false) }
        val indexed = mutableSetOf<Int>()
        val failures = mutableMapOf<Int, Int>()
        val sizes = mutableListOf<Int>()
        var clock = 0L
        while (true) {
            // Reconstruct the queue from persisted results when each simulated worker starts.
            val queue = ArrayDeque(library.filter { it !in indexed && (failures[it] ?: 0) < INDEX_FAILURE_LIMIT })
            if (queue.isEmpty()) break
            val before = queue.size
            runIndexBatch(queue, clock + 420_000, { clock }) { id ->
                clock += 1000
                if (indexNextItem(queue) { it != 231 && (it != 577 || failures.containsKey(it)) }) {
                    indexed.add(id)
                } else {
                    failures[id] = (failures[id] ?: 0) + 1
                }
            }
            sizes.add(before - queue.size)
        }
        assertEquals(9999, indexed.size)
        assertFalse(indexed.any { it > 10000 })
        assertEquals(mapOf(231 to 2, 577 to 1), failures)
        assertEquals(420, sizes.maxOrNull())
        println("INDEX_SIMULATION: ${sizes.size} runs, ${sizes.maxOrNull()} max attempts/run, ${indexed.size} indexed, 1 skipped after 2 failures, 1 recovered, 500 outside scope; ${(System.nanoTime() - started) / 1_000_000}ms wall time")
    }
}
