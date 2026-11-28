package com.lumio.gallery.data

internal fun faceSimilarity(a: FloatArray, b: FloatArray): Float {
    if (a.size != b.size || a.isEmpty()) return -1f
    var score = 0f
    for (i in a.indices) score += a[i] * b[i]
    return score.takeIf { it.isFinite() } ?: -1f
}

private object FaceConfidence {
    const val AUTO_PEAK = .53f
    const val SUPPORTED_PEAK = .45f
    const val SECOND_SAMPLE = .39f
    const val MARGIN = .045f
    const val MEDIUM_PEAK = .37f
    const val REPEATED_PEAK = .82f
    const val REPEATED_SECOND = .60f
    const val SUGGESTION_LIMIT = 3
}

internal data class FaceDecision(val person: Long?, val suggestions: List<Long> = emptyList())

internal fun matchPerson(
    vector: FloatArray, representatives: Map<Long, List<FloatArray>>, used: Set<Long>,
    allowRepeatedIdentity: Boolean = false
): Long? = decideFaceMatch(vector, representatives, used, allowRepeatedIdentity).person

internal fun decideFaceMatch(
    vector: FloatArray, representatives: Map<Long, List<FloatArray>>, used: Set<Long>,
    allowRepeatedIdentity: Boolean = false
): FaceDecision {
    var winner: Long? = null
    var best = -1f
    var other = -1f
    val suggestions = mutableListOf<Pair<Long, Float>>()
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
        if (alreadyInPhoto && (peak < FaceConfidence.REPEATED_PEAK || second < FaceConfidence.REPEATED_SECOND)) continue
        val score = if (second >= FaceConfidence.SECOND_SAMPLE) .8f * peak + .2f * second else peak
        if (!alreadyInPhoto && peak >= FaceConfidence.MEDIUM_PEAK) {
            val position = suggestions.indexOfFirst { score > it.second }.let { if (it < 0) suggestions.size else it }
            if (position < FaceConfidence.SUGGESTION_LIMIT) {
                suggestions.add(position, id to score)
                if (suggestions.size > FaceConfidence.SUGGESTION_LIMIT) suggestions.removeAt(suggestions.lastIndex)
            }
        }
        if (peak < FaceConfidence.AUTO_PEAK && (peak < FaceConfidence.SUPPORTED_PEAK || second < FaceConfidence.SECOND_SAMPLE)) continue
        if (score > best) {
            other = best
            best = score
            winner = id
        } else if (score > other) {
            other = score
        }
    }
    val confident = winner?.takeIf { best - other >= FaceConfidence.MARGIN }
    return FaceDecision(confident, if (confident == null) suggestions.map { it.first } else emptyList())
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
