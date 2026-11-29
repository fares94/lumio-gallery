package com.lumio.gallery.data

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin
import kotlin.math.sqrt

internal enum class StrokeShape { LINE, TRIANGLE, SQUARE, RECTANGLE, CIRCLE, ELLIPSE, ARROW }

internal data class StrokePoint(val x: Double, val y: Double) {
    operator fun plus(other: StrokePoint) = StrokePoint(x + other.x, y + other.y)
    operator fun minus(other: StrokePoint) = StrokePoint(x - other.x, y - other.y)
    operator fun times(factor: Double) = StrokePoint(x * factor, y * factor)
    fun dot(other: StrokePoint) = x * other.x + y * other.y
    fun cross(other: StrokePoint) = x * other.y - y * other.x
    fun length() = hypot(x, y)
}

internal data class FittedStroke(val shape: StrokeShape, val points: List<StrokePoint>)

internal fun recognizeStroke(input: List<StrokePoint>, minSize: Double): FittedStroke? {
    if (input.size < 2) return null
    val samples = resample(input)
    if (samples.size < 2) return null
    val diameter = hypot(samples.maxOf { it.x } - samples.minOf { it.x }, samples.maxOf { it.y } - samples.minOf { it.y })
    if (diameter < minSize) return null
    val length = pathLength(samples)
    val gap = (samples.last() - samples.first()).length()
    if (gap >= length * .91) {
        val deviations = samples.map { distanceToSegment(it, samples.first(), samples.last()) }
        if (deviations.average() <= gap * .022 && deviations.max() <= gap * .055) {
            return FittedStroke(StrokeShape.LINE, listOf(samples.first(), samples.last()))
        }
    }
    if (gap > diameter * .13) {
        val corners = simplify(samples, diameter * .035)
        val arrow = fitArrow(corners) ?: fitArrow(corners.asReversed())
        if (arrow != null) return arrow
    }
    val perimeter = length + gap
    if (perimeter < diameter * 1.95 || gap > minOf(diameter * .24, perimeter * .10)) return null
    val closed = resample(samples + samples.first()).dropLast(1)
    val first = closed.indices.maxBy { (closed[it] - closed.first()).length() }
    val opposite = closed.indices.maxBy { (closed[it] - closed[first]).length() }
    val ordered = closed.drop(first) + closed.take(first) + closed[first]
    val split = (opposite - first).mod(closed.size)
    // A rough corner or a gap at the seam may introduce a short extra edge.
    // Try a coarser fit, but always measure its error against the full stroke.
    for (tolerance in listOf(.05, .067, .082)) {
        val vertices = simplify(ordered.take(split + 1), diameter * tolerance).dropLast(1) +
            simplify(ordered.drop(split), diameter * tolerance).dropLast(1)
        fitPolygon(samples, vertices, diameter)?.let { return it }
    }
    return fitOval(closed, samples)
}

private fun resample(points: List<StrokePoint>): List<StrokePoint> {
    val distances = DoubleArray(points.size)
    for (i in 1 until points.size) distances[i] = distances[i - 1] + (points[i] - points[i - 1]).length()
    val total = distances.last()
    if (total <= 0) return emptyList()
    var segment = 1
    return List(73) { index ->
        val distance = total * index / 72
        while (segment < points.lastIndex && distances[segment] <= distance) segment++
        val length = distances[segment] - distances[segment - 1]
        val start = points[segment - 1]
        if (length == 0.0) start else start + (points[segment] - start) * ((distance - distances[segment - 1]) / length)
    }
}

private fun pathLength(points: List<StrokePoint>): Double =
    (1 until points.size).sumOf { (points[it] - points[it - 1]).length() }

private fun distanceToSegment(point: StrokePoint, start: StrokePoint, end: StrokePoint): Double {
    val edge = end - start
    val squared = edge.dot(edge)
    if (squared <= 0) return (point - start).length()
    val t = ((point - start).dot(edge) / squared).coerceIn(0.0, 1.0)
    return (point - (start + edge * t)).length()
}

private fun simplify(points: List<StrokePoint>, tolerance: Double): List<StrokePoint> {
    if (points.size <= 2) return points
    val index = (1 until points.lastIndex).maxBy { distanceToSegment(points[it], points.first(), points.last()) }
    if (distanceToSegment(points[index], points.first(), points.last()) <= tolerance) {
        return listOf(points.first(), points.last())
    }
    return simplify(points.subList(0, index + 1), tolerance).dropLast(1) +
        simplify(points.subList(index, points.size), tolerance)
}

private fun fitArrow(points: List<StrokePoint>): FittedStroke? {
    if (points.size != 5) return null
    val (tail, firstTip, firstWing, secondTip, secondWing) = points
    val tip = (firstTip + secondTip) * .5
    val direction = tip - tail
    val shaft = direction.length()
    if (shaft == 0.0 || (firstTip - secondTip).length() > shaft * .11) return null
    val back = direction * (-1.0 / shaft)
    val normal = StrokePoint(-back.y, back.x)
    val first = firstWing - tip
    val second = secondWing - tip
    val firstSide = first.dot(normal)
    val secondSide = second.dot(normal)
    val firstBack = first.dot(back)
    val secondBack = second.dot(back)
    if (firstSide * secondSide >= 0 || minOf(abs(firstSide), abs(secondSide)) < shaft * .055) return null
    if (minOf(firstBack, secondBack) < shaft * .07 || maxOf(first.length(), second.length()) > shaft * .48) return null
    if (first.length() / second.length() !in .55..1.82 || firstBack / secondBack !in .45..2.2) return null
    val wing = back * ((firstBack + secondBack) * .5)
    val side = normal * ((firstSide - secondSide) * .5)
    return FittedStroke(StrokeShape.ARROW, listOf(tail, tip, tip + wing + side, tip, tip + wing - side))
}

private fun fitPolygon(samples: List<StrokePoint>, corners: List<StrokePoint>, diameter: Double): FittedStroke? {
    val count = corners.size
    if (count !in 3..4) return null
    val edges = corners.indices.map { corners[(it + 1) % count] - corners[it] }
    val lengths = edges.map { it.length() }
    if (lengths.min() < diameter * .15) return null
    val turns = edges.indices.map { edges[it].cross(edges[(it + 1) % count]) }
    if (turns.any { it * turns.first() <= 0 }) return null
    val maxCornerCosine = edges.indices.maxOf {
        val next = (it + 1) % count
        abs(edges[it].dot(edges[next]) / (lengths[it] * lengths[next]))
    }
    val fitted = if (count == 3) {
        if (maxCornerCosine > .90) return null
        FittedStroke(StrokeShape.TRIANGLE, corners)
    } else {
        if (maxCornerCosine > .37 || lengths[0] / lengths[2] !in .66..1.52 || lengths[1] / lengths[3] !in .66..1.52) return null
        val heading = edges[0] - edges[2]
        val x = heading * (1.0 / heading.length())
        val perpendicular = StrokePoint(-x.y, x.x)
        val y = if (perpendicular.dot(edges[1]) > 0) perpendicular else perpendicular * -1.0
        val center = corners.reduce { a, b -> a + b } * .25
        val width = (lengths[0] + lengths[2]) / 2
        val height = (lengths[1] + lengths[3]) / 2
        val square = minOf(width, height) / maxOf(width, height) >= .83
        val u = x * (if (square) (width + height) / 4 else width / 2)
        val v = y * (if (square) (width + height) / 4 else height / 2)
        FittedStroke(if (square) StrokeShape.SQUARE else StrokeShape.RECTANGLE,
            listOf(center - u - v, center + u - v, center + u + v, center - u + v))
    }
    val closed = fitted.points + fitted.points.first()
    val residuals = samples.map { sample ->
        (1 until closed.size).minOf { distanceToSegment(sample, closed[it - 1], closed[it]) }
    }
    val lengthRatio = pathLength(samples + samples.first()) / pathLength(closed)
    return fitted.copy(points = closed).takeIf {
        residuals.average() <= diameter * .038 && residuals.max() <= diameter * .095 && lengthRatio in .86..1.16
    }
}

private fun fitOval(samples: List<StrokePoint>, traced: List<StrokePoint>): FittedStroke? {
    val midpoint = samples.reduce { a, b -> a + b } * (1.0 / samples.size)
    val relative = samples.map { it - midpoint }
    val angle = .5 * atan2(2 * relative.sumOf { it.x * it.y }, relative.sumOf { it.x * it.x - it.y * it.y })
    val major = StrokePoint(cos(angle), sin(angle))
    val minor = StrokePoint(-major.y, major.x)
    val x = relative.map { it.dot(major) }
    val y = relative.map { it.dot(minor) }
    val offsetX = (x.max() + x.min()) / 2
    val offsetY = (y.max() + y.min()) / 2
    val width = (x.max() - x.min()) / 2
    val height = (y.max() - y.min()) / 2
    val aspect = minOf(width, height) / maxOf(width, height)
    if (aspect < .24) return null
    val circle = aspect >= .88
    val a = if (circle) (width + height) / 2 else width
    val b = if (circle) a else height
    val normalized = x.indices.map { StrokePoint((x[it] - offsetX) / a, (y[it] - offsetY) / b) }
    val center = midpoint + major * offsetX + minor * offsetY
    val residual = traced.map {
        val point = it - center
        abs(hypot(point.dot(major) / a, point.dot(minor) / b) - 1)
    }
    if (sqrt(residual.sumOf { it * it } / residual.size) > .105 || residual.max() > .23) return null
    val steps = normalized.indices.map {
        val next = normalized[(it + 1) % normalized.size]
        atan2(normalized[it].cross(next), normalized[it].dot(next))
    }
    if (abs(steps.sum()) !in 5.9..6.7 || steps.sumOf { abs(it) } > 7.15) return null
    return FittedStroke(if (circle) StrokeShape.CIRCLE else StrokeShape.ELLIPSE, List(65) { i ->
        val t = 2 * PI * i / 64
        center + major * (a * cos(t)) + minor * (b * sin(t))
    })
}
