package com.lumio.gallery

import com.lumio.gallery.data.decideFaceMatch
import kotlin.math.sqrt
import org.junit.Assert.*
import org.junit.Test

class FaceConfidenceTest {
    @Test fun measuresAutomaticAndPendingDecisionsOnLabeledVectors() {
        val people = mapOf(
            1L to listOf(floatArrayOf(1f, 0f, 0f), floatArrayOf(1f, 0f, 0f)),
            2L to listOf(floatArrayOf(0f, 1f, 0f), floatArrayOf(0f, 1f, 0f))
        )
        fun sample(x: Float, y: Float) = floatArrayOf(x, y, sqrt(1 - x * x - y * y))
        val fixture = listOf(
            1L to sample(.88f, .12f),
            2L to sample(.10f, .79f),
            1L to sample(.42f, .08f),
            2L to sample(.09f, .43f),
            1L to sample(.62f, .60f),
            null to sample(.24f, .15f),
            null to sample(.15f, .21f)
        )
        var correctJoins = 0
        var falseMerges = 0
        var missed = 0
        var suggested = 0
        var correctNew = 0
        for ((expected, vector) in fixture) {
            val decision = decideFaceMatch(vector, people, emptySet())
            val automatic = decision.person
            when {
                automatic != null -> if (automatic == expected) correctJoins++ else falseMerges++
                decision.suggestions.isNotEmpty() -> {
                    suggested++
                    if (expected != null && expected !in decision.suggestions) missed++
                }
                expected != null -> missed++
                else -> correctNew++
            }
        }
        println("FACE_FIXTURE: cases=${fixture.size} correct_auto=$correctJoins false_merges=$falseMerges missed=$missed suggestions=$suggested new=$correctNew")
        assertEquals(2, correctJoins)
        assertEquals(0, falseMerges)
        assertEquals(0, missed)
        assertEquals(3, suggested)
        assertEquals(2, correctNew)
    }
}
