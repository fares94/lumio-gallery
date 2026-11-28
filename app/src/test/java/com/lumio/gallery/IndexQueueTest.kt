package com.lumio.gallery

import com.lumio.gallery.data.indexNextItem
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
}
