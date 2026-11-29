package com.lumio.gallery

import android.net.Uri
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.performClick
import androidx.test.platform.app.InstrumentationRegistry
import androidx.compose.ui.test.click
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performTouchInput
import com.lumio.gallery.data.MediaItem
import com.lumio.gallery.ui.dragSelectGrid
import com.lumio.gallery.ui.screens.AlbumSlideshow
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test

class GalleryGestureTest {
    @get:Rule val compose = createComposeRule()

    @Test fun dragFromRowOneToRowFiveSelectsFullRangeAndShrinksBackToRowThree() {
        val ids = (1L..24).toList()
        val baseline = setOf(1L, 23L)
        val selections = mutableListOf<Set<Long>>()
        compose.setContent {
            val state = rememberLazyGridState()
            val coroutine = rememberCoroutineScope()
            LazyVerticalGrid(
                GridCells.Fixed(4),
                Modifier.fillMaxSize().testTag("media").dragSelectGrid(state, coroutine, ids, { baseline }) {
                    selections.add(it)
                },
                state = state
            ) {
                items(ids, key = { it }) { Box(Modifier.aspectRatio(1f)) }
            }
        }
        compose.onNodeWithTag("media").performTouchInput {
            val halfCell = width / 8f
            down(Offset(3 * halfCell, halfCell))
            advanceEventTime(700L)
            moveTo(Offset(halfCell, 9 * halfCell))
            moveTo(Offset(halfCell, 5 * halfCell))
            up()
        }
        compose.runOnIdle {
            assertEquals(listOf(
                baseline + 2L,
                baseline + (2L..17L),
                baseline + (2L..9L)
            ), selections)
        }
    }

    @Test fun slideshowStartsCleanAndTapTogglesControls() {
        compose.setContent {
            MaterialTheme {
                Box(Modifier.fillMaxSize().testTag("slideshow")) {
                    AlbumSlideshow(listOf(fixture(1L)), 1L, onClose = {})
                }
            }
        }
        compose.onNodeWithText("Settings").assertDoesNotExist()
        val area = compose.onNodeWithTag("slideshow")
        area.performTouchInput { click(center) }
        compose.onNodeWithText("Settings").assertExists()
        compose.onNodeWithText("Pause").assertExists()
        area.performTouchInput { click(center) }
        compose.onNodeWithText("Settings").assertDoesNotExist()
    }

    @Test fun slideshowSideTapsNavigateWhilePausedAndControlsConsumeTheTap() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val prefs = context.getSharedPreferences("lumio", 0)
        val previous = prefs.getInt("slideshow_seconds", 3)
        prefs.edit().putInt("slideshow_seconds", 15).commit()
        try {
            compose.setContent {
                MaterialTheme {
                    Box(Modifier.fillMaxSize().testTag("slideshow")) {
                        AlbumSlideshow((1L..3).map(::fixture), 2L, onClose = {})
                    }
                }
            }
            fun assertPage(index: Int) {
                compose.onNode(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, "Photo $index of 3"))
                    .assertExists()
            }
            val area = compose.onNodeWithTag("slideshow")
            area.performTouchInput { click(center) }
            compose.onNodeWithText("Pause").performClick()
            assertPage(2)
            area.performTouchInput { click(Offset(width * .15f, height / 2f)) }
            assertPage(1)
            area.performTouchInput { click(Offset(width * .85f, height / 2f)) }
            assertPage(2)
            compose.onNodeWithText("Resume").assertExists()
            compose.onNodeWithText("Settings").performClick()
            compose.onNodeWithText("Slideshow settings").assertExists()
        } finally {
            prefs.edit().putInt("slideshow_seconds", previous).apply()
        }
    }

    private fun fixture(id: Long) = MediaItem(id, Uri.parse("content://media/photo/$id"), "photo.jpg", 10L, false,
        "image/jpeg", 1L, "Camera", 0, 100L, 30, 40, 20L)
}
