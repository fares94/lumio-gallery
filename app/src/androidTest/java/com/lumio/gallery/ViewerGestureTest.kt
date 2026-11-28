package com.lumio.gallery

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeDown
import androidx.compose.ui.test.swipeUp
import com.lumio.gallery.ui.screens.ViewerAdjustments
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
}
