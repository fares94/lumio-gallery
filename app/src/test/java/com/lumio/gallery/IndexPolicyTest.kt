package com.lumio.gallery

import com.lumio.gallery.data.TRASH_DAY_MS
import com.lumio.gallery.data.daysRemaining
import com.lumio.gallery.data.matchPerson
import org.junit.Assert.*
import org.junit.Test

class IndexPolicyTest {
    @Test fun multipleRepresentativesCanConfirmAWeakFirstMatch() {
        val query = floatArrayOf(1f, 0f)
        val samples = mapOf(1L to listOf(floatArrayOf(0.2f, 0.98f), floatArrayOf(0.47f, 0.88f), floatArrayOf(0.42f, 0.91f)))
        assertEquals(1L, matchPerson(query, samples, emptySet()))
        assertNull(matchPerson(query, samples, setOf(1L)))
    }

    @Test fun nearbyIdentitiesAreNotMerged() {
        val samples = mapOf(1L to listOf(floatArrayOf(0.60f, 0.8f)), 2L to listOf(floatArrayOf(0.59f, 0.81f)))
        assertNull(matchPerson(floatArrayOf(1f, 0f), samples, emptySet()))
    }

    @Test(timeout = 8000) fun comparesThousandsOfProfilesInOneBatch() {
        val query = FloatArray(128) { if (it == 0) 1f else 0f }
        val different = FloatArray(128) { if (it == 1) 1f else 0f }
        val samples = (1L..4000L).associateWith { listOf(different, different, different, different) }
            .plus(4001L to listOf(query))
        repeat(64) { assertEquals(4001L, matchPerson(query, samples, emptySet())) }
    }

    @Test fun trashCountdownRoundsUpUntilTheActualDeadline() {
        assertEquals(15, daysRemaining(1000L, 1000L))
        assertEquals(1, daysRemaining(1000L, 1000L + 15L * TRASH_DAY_MS - 1L))
        assertEquals(0, daysRemaining(1000L, 1000L + 15L * TRASH_DAY_MS))
    }
}
