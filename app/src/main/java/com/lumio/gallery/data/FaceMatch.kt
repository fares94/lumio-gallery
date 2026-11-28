package com.lumio.gallery.data

internal fun matchPerson(
    vector: FloatArray, representatives: Map<Long, List<FloatArray>>, used: Set<Long>
): Long? {
    var winner: Long? = null
    var best = -1f
    var other = -1f
    for ((id, samples) in representatives) {
        if (id in used) continue
        var peak = -1f
        var second = -1f
        for (sample in samples) {
            if (sample.size != vector.size) continue
            var similarity = 0f
            for (i in vector.indices) similarity += sample[i] * vector[i]
            if (similarity > peak) {
                second = peak
                peak = similarity
            } else if (similarity > second) {
                second = similarity
            }
        }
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
