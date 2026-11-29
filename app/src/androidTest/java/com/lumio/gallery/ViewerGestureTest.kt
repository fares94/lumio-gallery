package com.lumio.gallery

import android.graphics.Bitmap
import androidx.compose.animation.ExperimentalSharedTransitionApi
import androidx.compose.animation.SharedTransitionLayout
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.test.swipe
import org.junit.Assert.assertTrue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeDown
import androidx.compose.ui.test.swipeUp
import com.lumio.gallery.ui.ViewerFlight
import com.lumio.gallery.ui.ViewerTile
import com.lumio.gallery.ui.ViewerTileKey
import com.lumio.gallery.ui.ViewerFlyingImage
import com.lumio.gallery.ui.fitViewerBounds
import com.lumio.gallery.ui.screens.ViewerAdjustments
import java.util.concurrent.atomic.AtomicBoolean
import com.lumio.gallery.ui.screens.ViewerSwipe
import com.lumio.gallery.ui.screens.viewerSwipe
import com.lumio.gallery.ui.screens.viewerVerticalSwipes
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test

class ViewerGestureTest {
    @get:Rule val compose = createComposeRule()

    @Test fun detailsPullDownClosesBeforeLeavingViewer() {
        var opened = 0
        var closed = 0
        var left = 0
        var revealSamples = 0
        var dismissSamples = 0
        compose.setContent {
            val context = LocalContext.current
            val adjustments = remember { ViewerAdjustments(context, null) }
            var details by remember { mutableStateOf(false) }
            Box(
                Modifier.fillMaxSize().testTag("viewer").viewerVerticalSwipes(
                    zoomed = false, details = details, video = true, adjustments = adjustments,
                    onNavigate = { up ->
                        when {
                            up -> { details = true; opened++ }
                            details -> { details = false; closed++ }
                            else -> left++
                        }
                    },
                    onLevel = { _, _ -> },
                    onPanelDrag = { delta ->
                        if (delta < 0 && !details) revealSamples++
                        if (delta > 0 && details) dismissSamples++
                    }
                )
            )
        }
        val viewer = compose.onNodeWithTag("viewer")
        viewer.performTouchInput { swipeUp() }
        viewer.performTouchInput { swipeDown() }
        compose.runOnIdle {
            assertEquals(1, opened)
            assertEquals(1, closed)
            assertEquals(0, left)
            org.junit.Assert.assertTrue(revealSamples > 1)
            org.junit.Assert.assertTrue(dismissSamples > 1)
        }
        viewer.performTouchInput { swipeDown() }
        compose.runOnIdle { assertEquals(1, left) }
    }

    @Test fun videoSidesAreReservedForAdjustments() {
        assertEquals(ViewerSwipe.BRIGHTNESS, viewerSwipe(.15f, video = true, details = false))
        assertEquals(ViewerSwipe.VOLUME, viewerSwipe(.85f, video = true, details = false))
        assertEquals(ViewerSwipe.NAVIGATE, viewerSwipe(.5f, video = false, details = false))
        assertNull(viewerSwipe(.85f, video = false, details = false))
        assertNull(viewerSwipe(.15f, video = true, details = true))
    }

    @Test fun shortDragSpringsBackAndLongDragCommitsOnlyOnTheVerticalAxis() {
        var left = 0
        var cancelled = 0
        val positions = mutableListOf<Float>()
        compose.setContent {
            val context = LocalContext.current
            val adjustments = remember { ViewerAdjustments(context, null) }
            Box(Modifier.fillMaxSize().testTag("dismiss")
                .viewerVerticalSwipes(false, false, false, adjustments,
                    onNavigate = { if (!it) left++ }, onLevel = { _, _ -> },
                    onDismissDrag = { _, y -> positions.add(y) },
                    onDismissCancelled = { cancelled++ }))
        }
        val surface = compose.onNodeWithTag("dismiss")
        surface.performTouchInput { swipe(center, center + Offset(0f, height * .06f)) }
        compose.runOnIdle {
            assertEquals(0, left)
            assertEquals(1, cancelled)
            assertTrue(positions.size > 1)
        }
        surface.performTouchInput { swipe(center, center + Offset(width * .39f, height * .09f)) }
        compose.runOnIdle { assertEquals(1, cancelled); assertEquals(0, left) }
        surface.performTouchInput { swipeDown() }
        compose.runOnIdle { assertEquals(1, cancelled); assertEquals(1, left) }
    }


    @OptIn(ExperimentalSharedTransitionApi::class)
    @Test fun nativeSharedBoundsMatchesTheThumbnailToAnAspectFittedViewer() {
        val bitmap = Bitmap.createBitmap(160, 90, Bitmap.Config.ARGB_8888)
        val thumbnail = Rect(30f, 55f, 130f, 155f)
        val destination = fitViewerBounds(Rect(0f, 25f, 300f, 550f), 160f / 90f)
        assertEquals(160f / 90f, destination.width / destination.height, .001f)
        val matched = AtomicBoolean(false)
        try {
            compose.setContent {
                SharedTransitionLayout(Modifier.fillMaxSize()) {
                    LaunchedEffect(this) {
                        snapshotFlow { isTransitionActive }.collect { if (it) matched.set(true) }
                    }
                    ViewerFlyingImage(ViewerFlight(ViewerTile(ViewerTileKey("grid", 99), thumbnail, bitmap), thumbnail, destination))
                }
            }
            compose.waitUntil(5000) { matched.get() }
        } finally {
            compose.waitForIdle()
        }
    }

}
