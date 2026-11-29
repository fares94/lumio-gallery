package com.lumio.gallery

import com.lumio.gallery.data.StrokePoint
import com.lumio.gallery.data.StrokeShape
import com.lumio.gallery.data.recognizeStroke
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class StrokeShapeTest {
    private fun point(x: Int, y: Int) = StrokePoint(x.toDouble(), y.toDouble())

    private fun rotate(points: List<StrokePoint>): List<StrokePoint> = points.map { p ->
        StrokePoint(150 + p.x * cos(.61) - p.y * sin(.61), 200 + p.x * sin(.61) + p.y * cos(.61))
    }

    private fun oval(a: Double, b: Double) = List(97) {
        val angle = it * 2 * PI / 96
        val noise = 1 + .02 * sin(angle * 5)
        StrokePoint(a * cos(angle) * noise, b * sin(angle) * noise)
    }

    @Test fun allSupportedShapesCanBeFittedAtAnAngle() {
        val examples = mapOf(
            StrokeShape.LINE to listOf(point(0, 0), point(20, 1), point(80, -2), point(105, 0)),
            StrokeShape.TRIANGLE to listOf(point(0, 0), point(94, 6), point(45, 82), point(0, 0)),
            StrokeShape.SQUARE to listOf(point(0, 0), point(89, 3), point(89, 88), point(-2, 86), point(0, 0)),
            StrokeShape.RECTANGLE to listOf(point(0, 0), point(115, 2), point(117, 62), point(0, 60), point(0, 0)),
            StrokeShape.CIRCLE to oval(46.0, 45.0),
            StrokeShape.ELLIPSE to oval(74.0, 34.0),
            StrokeShape.ARROW to listOf(point(0, 0), point(110, 2), point(82, 23), point(109, 3), point(82, -18))
        )
        for ((shape, raw) in examples) {
            val points = rotate(raw)
            assertEquals(shape.name, shape, recognizeStroke(points, 24.0)?.shape)
            assertEquals("reverse " + shape.name, shape, recognizeStroke(points.asReversed(), 24.0)?.shape)
        }
    }

    @Test fun rejectsHandwritingCurvesTinyMarksAndRepeatedLoops() {
        val handwriting = listOf(point(0, 0), point(8, 40), point(19, 11), point(30, 31), point(40, 3), point(48, 6))
        val arc = oval(70.0, 48.0).take(40)
        val scribble = listOf(point(0, 0), point(80, 80), point(0, 60), point(80, 0), point(0, 0))
        val tinyLine = listOf(point(2, 4), point(5, 5))
        val loop = oval(50.0, 50.0)
        val jaggedLoop = List(11) {
            val angle = it * PI / 5
            val radius = if (it % 2 == 0) 70.0 else 27.0
            StrokePoint(radius * cos(angle), radius * sin(angle))
        }
        for (raw in listOf(handwriting, arc, scribble, tinyLine, loop + loop, jaggedLoop)) {
            assertNull(recognizeStroke(rotate(raw), 24.0))
        }
    }

    @Test fun imperfectPolygonsWithAnOpenSeamAreStillRecognized() {
        val examples = mapOf(
            StrokeShape.TRIANGLE to listOf(
                point(36, 4), point(76, 0), point(104, 5), point(82, 42),
                point(54, 92), point(48, 91), point(23, 48), point(2, 5), point(15, 3)
            ),
            StrokeShape.SQUARE to listOf(
                point(37, 2), point(69, -2), point(99, 4), point(104, 45), point(99, 96),
                point(54, 102), point(4, 96), point(-3, 55), point(2, 4), point(13, 0)
            ),
            StrokeShape.RECTANGLE to listOf(
                point(48, 1), point(92, -3), point(142, 3), point(148, 30), point(143, 72),
                point(79, 77), point(4, 70), point(-4, 36), point(2, 3), point(23, 2)
            )
        )
        for ((shape, points) in examples) {
            val fit = recognizeStroke(rotate(points), 24.0)
            assertEquals(shape.name, shape, fit?.shape)
            assertEquals(fit?.points?.first(), fit?.points?.last())
        }
    }

    @Test fun roughOvalsWithAnOpenSeamAreStillRecognized() {
        fun roughOval(a: Double, b: Double) = List(89) {
            val angle = 1.0 + it * 2 * PI / 96
            val noise = 1 + .061 * sin(angle * 5) + .021 * cos(angle * 3)
            StrokePoint(a * cos(angle) * noise, b * sin(angle) * noise)
        }
        assertEquals(StrokeShape.CIRCLE, recognizeStroke(rotate(roughOval(50.0, 49.0)), 24.0)?.shape)
        assertEquals(StrokeShape.ELLIPSE, recognizeStroke(rotate(roughOval(79.0, 34.0)), 24.0)?.shape)
    }
}
