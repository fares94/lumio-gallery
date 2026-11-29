package com.lumio.gallery

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import com.lumio.gallery.ui.TabHeader
import com.lumio.gallery.ui.rememberExpandableHeader
import com.lumio.gallery.ui.screens.PhotoViewport
import com.lumio.gallery.ui.screens.paintOrZoom
import kotlinx.coroutines.launch
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test

class ViewportAndHeaderTest {
    @get:Rule val compose = createComposeRule()

    @Test fun secondPointerCancelsTheStrokeAndZoomedStrokesUseImageCoordinates() {
        val viewport = mutableStateOf(PhotoViewport())
        val saved = mutableListOf<List<Pair<Float, Float>>>()
        compose.setContent {
            Box(
                Modifier.fillMaxSize().testTag("editor").paintOrZoom("Draw", true, true, {},
                    { viewport.value }, { viewport.value = it }, {}, { saved.add(it) })
            )
        }
        val editor = compose.onNodeWithTag("editor")
        editor.performTouchInput {
            down(0, center - Offset(width * .12f, height * .04f))
            moveTo(0, center - Offset(width * .10f, 0f))
            down(1, center + Offset(width * .1f, 0f))
            updatePointerTo(0, center - Offset(width * .25f, 0f))
            updatePointerTo(1, center + Offset(width * .15f, 0f))
            move()
            up(1)
            moveTo(0, center - Offset(width * .05f, height * .08f))
            up(0)
        }
        compose.runOnIdle { assertTrue(saved.isEmpty()); assertTrue(viewport.value.scale > 1.5f) }
        lateinit var wanted: Pair<Float, Float>
        editor.performTouchInput {
            val point = center + Offset(width * .1f, height * .03f)
            wanted = viewport.value.imagePoint(point, IntSize(width, height))
            click(point)
        }
        compose.runOnIdle {
            assertEquals(1, saved.size)
            assertEquals(wanted.first, saved.single().first().first, .01f)
            assertEquals(wanted.second, saved.single().first().second, .01f)
        }
    }

    @Test fun drawHoldRestartsAfterMovementAndQuickReleaseStaysFreehand() {
        val corrected = java.util.concurrent.atomic.AtomicInteger()
        val strokes = mutableListOf<List<Pair<Float, Float>>>()
        compose.setContent {
            Box(Modifier.fillMaxSize().testTag("ink").paintOrZoom(
                "Draw", true, true, { corrected.incrementAndGet() }, { PhotoViewport() },
                {}, {}, { strokes.add(it) }
            ))
        }
        val ink = compose.onNodeWithTag("ink")
        fun startStroke() {
            ink.performTouchInput {
                down(center - Offset(width * .35f, 0f))
                moveTo(0, center + Offset(0f, width * .018f))
            }
        }
        startStroke()
        ink.performTouchInput { moveTo(0, center + Offset(width * .35f, 0f)); up() }
        compose.runOnIdle { assertEquals(3, strokes.single().size); assertEquals(0, corrected.get()) }
        startStroke()
        android.os.SystemClock.sleep(260)
        ink.performTouchInput { moveTo(0, center + Offset(width * .35f, 0f)) }
        android.os.SystemClock.sleep(270)
        assertEquals(0, corrected.get())
        compose.waitUntil(3_000) { corrected.get() == 1 }
        ink.performTouchInput { up() }
        compose.runOnIdle {
            assertEquals(2, strokes.size)
            assertEquals(2, strokes.last().size)
        }
    }

    @Test fun pullExpandsOnlyAtTheStartAndSwipeUpCollapses() {
        lateinit var scrollDown: () -> Unit
        compose.setContent {
            MaterialTheme {
                val state = rememberLazyGridState()
                val (expanded, connection) = rememberExpandableHeader(state, true)
                val scope = rememberCoroutineScope()
                scrollDown = { scope.launch { state.scrollToItem(35) } }
                Column(Modifier.fillMaxSize().nestedScroll(connection)) {
                    TabHeader("Pictures", "Test", {}, modifier = Modifier.testTag("header"), expanded = expanded)
                    LazyVerticalGrid(GridCells.Fixed(3), Modifier.fillMaxSize().testTag("grid"), state = state) {
                        items(90) { Box(Modifier.fillMaxWidth().height(72.dp)) }
                    }
                }
            }
        }
        fun headerHeight() = compose.onNodeWithTag("header").getUnclippedBoundsInRoot().let { it.bottom - it.top }
        val grid = compose.onNodeWithTag("grid")
        val action = compose.onNodeWithContentDescription("Search")
        val compactY = action.getUnclippedBoundsInRoot().top
        assertEquals(80f, headerHeight().value, 1f)
        grid.performTouchInput { swipeDown() }
        assertTrue(headerHeight() > 120.dp)
        assertTrue(action.getUnclippedBoundsInRoot().top > compactY + 40.dp)
        grid.performTouchInput { swipeUp() }
        assertEquals(80f, headerHeight().value, 1f)
        compose.runOnIdle { scrollDown() }
        compose.waitForIdle()
        grid.performTouchInput { swipeDown(startY = height * .4f, endY = height * .58f, durationMillis = 350) }
        assertEquals(80f, headerHeight().value, 1f)
    }

    @Test fun shortCollectionsGridCanExpandWithoutScrolling() {
        lateinit var canScroll: () -> Boolean
        compose.setContent {
            MaterialTheme {
                val state = rememberLazyGridState()
                canScroll = { state.canScrollForward || state.canScrollBackward }
                val (expanded, connection) = rememberExpandableHeader(state, true)
                Column(Modifier.fillMaxSize().nestedScroll(connection)) {
                    TabHeader("Collections", "2 collections", {}, modifier = Modifier.testTag("header"), expanded = expanded)
                    LazyVerticalGrid(GridCells.Fixed(2), Modifier.fillMaxSize().testTag("short grid"), state = state) {
                        items(2) { Box(Modifier.fillMaxWidth().height(84.dp)) }
                    }
                }
            }
        }
        compose.runOnIdle { assertFalse(canScroll()) }
        val grid = compose.onNodeWithTag("short grid")
        grid.performTouchInput { swipeDown() }
        val header = compose.onNodeWithTag("header")
        val expanded = header.getUnclippedBoundsInRoot()
        assertTrue(expanded.bottom - expanded.top > 120.dp)
        grid.performTouchInput { swipeUp() }
        val compact = header.getUnclippedBoundsInRoot()
        assertEquals(80f, (compact.bottom - compact.top).value, 1f)
        compose.runOnIdle { assertFalse(canScroll()) }
    }

}
