package com.lumio.gallery.data

internal fun faceSimilarity(a: FloatArray, b: FloatArray): Float {
    if (a.size != b.size || a.isEmpty()) return -1f
    var score = 0f
    for (i in a.indices) score += a[i] * b[i]
    return score.takeIf { it.isFinite() } ?: -1f
}

internal fun matchPerson(
    vector: FloatArray, representatives: Map<Long, List<FloatArray>>, used: Set<Long>,
    allowRepeatedIdentity: Boolean = false
): Long? {
    var winner: Long? = null
    var best = -1f
    var other = -1f
    for ((id, samples) in representatives) {
        val alreadyInPhoto = id in used
        if (alreadyInPhoto && !allowRepeatedIdentity) continue
        var peak = -1f
        var second = -1f
        for (sample in samples) {
            val similarity = faceSimilarity(sample, vector)
            if (similarity > peak) {
                second = peak
                peak = similarity
            } else if (similarity > second) {
                second = similarity
            }
        }
        if (alreadyInPhoto && (peak < 0.82f || second < 0.60f)) continue
        if (peak < 0.53f && (peak < 0.45f || second < 0.39f)) continue
        val score = if (second >= 0.39f) 0.8f * peak + 0.2f * second else peak
        if (score > best) {
            other = best
            best = score
            winner = id
        } else if (score > other) {
            other = score
        }
    }
    return winner.takeIf { best - other >= 0.045f }
}

internal fun groupMatchScore(
    a: List<FloatArray>, b: List<FloatArray>, minimum: Float = .68f,
    scores: FloatArray = FloatArray(a.size * b.size)
): Float {
    if (a.size < 2 || b.size < 2) return -1f
    // Require independent image pairs rather than a single unusually similar pair.
    var pairs = 0
    for (i in a.indices) for (j in b.indices) {
        val score = faceSimilarity(a[i], b[j])
        scores[i * b.size + j] = score
        if (score >= minimum) pairs++
    }
    if (pairs < 2) return -1f
    var supported = -1f
    for (first in a.indices) for (second in first + 1 until a.size) {
        for (left in b.indices) for (right in b.indices) if (left != right) {
            supported = maxOf(supported, minOf(scores[first * b.size + left], scores[second * b.size + right]))
        }
    }
    return supported
}


internal fun secondStrongestMatch(vector: FloatArray, samples: List<FloatArray>): Float {
    var best = -1f
    var second = -1f
    for (sample in samples) {
        val score = faceSimilarity(vector, sample)
        if (score > best) {
            second = best
            best = score
        } else if (score > second) {
            second = score
        }
    }
    return second
}
