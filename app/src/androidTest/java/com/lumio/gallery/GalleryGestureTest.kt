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

    @Test fun heldDragSelectsAcrossColumnsAndRowsWithoutToggling() {
        val items = (1L..24).map(::fixture)
        val selected = mutableListOf<Long>()
        compose.setContent {
            val state = rememberLazyGridState()
            val coroutine = rememberCoroutineScope()
            LazyVerticalGrid(
                GridCells.Fixed(4),
                Modifier.fillMaxSize().testTag("media").dragSelectGrid(state, coroutine, items.associateBy { it.id }) {
                    selected.add(it.id)
                },
                state = state
            ) {
                items(items, key = { it.id }) { Box(Modifier.aspectRatio(1f)) }
            }
        }
        compose.onNodeWithTag("media").performTouchInput {
            val row = width / 8f
            down(Offset(row, row))
            advanceEventTime(700L)
            moveTo(Offset(7 * row, row))
            moveTo(Offset(7 * row, row * 3))
            moveTo(Offset(7 * row, row))
            up()
        }
        compose.runOnIdle { assertEquals(listOf(1L, 2L, 3L, 4L, 8L), selected) }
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

    private fun fixture(id: Long) = MediaItem(id, Uri.parse("content://media/photo/$id"), "photo.jpg", 10L, false,
        "image/jpeg", 1L, "Camera", 0, 100L, 30, 40, 20L)
}
