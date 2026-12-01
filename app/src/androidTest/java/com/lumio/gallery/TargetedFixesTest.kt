package com.lumio.gallery

import android.graphics.Bitmap
import androidx.compose.foundation.layout.Box
import androidx.compose.ui.geometry.Offset
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.*
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.test.platform.app.InstrumentationRegistry
import com.lumio.gallery.data.MediaRepository
import com.lumio.gallery.data.writeMedia
import com.lumio.gallery.ui.NavigationShortcuts
import com.lumio.gallery.ui.screens.MenuPopup
import com.lumio.gallery.ui.screens.PhotoEditorScreen
import com.lumio.gallery.ui.screens.SettingsScreen
import com.lumio.gallery.widget.WidgetPhotos
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test

class TargetedFixesTest {
    @get:Rule val compose = createComposeRule()
    private val context get() = InstrumentationRegistry.getInstrumentation().targetContext

    @Test fun allToolsKeepTheirDimensionsAndEditorViewport() {
        val bitmap = Bitmap.createBitmap(120, 80, Bitmap.Config.ARGB_8888)
        val uri = try {
            writeMedia(context, "layout_${System.nanoTime()}.png", "image/png", "Pictures/LumioTest") {
                check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, it))
            }
        } finally { bitmap.recycle() }
        try {
            val item = MediaRepository(context).load(false).single { it.uri.lastPathSegment == uri.lastPathSegment }
            var exited = false
            compose.setContent { MaterialTheme { PhotoEditorScreen(item, { exited = true }, {}) } }
            val preview = compose.onNodeWithContentDescription("Photo preview")
            compose.waitUntil(5000) {
                compose.onAllNodesWithContentDescription("Photo preview").fetchSemanticsNodes().isNotEmpty()
            }
            val panel = compose.onNodeWithTag("editor-tool-settings")
            val undo = compose.onNodeWithText("Undo", substring = false)
            val originalPreview = preview.getUnclippedBoundsInRoot()
            val panelBounds = panel.getUnclippedBoundsInRoot()
            val undoBounds = undo.getUnclippedBoundsInRoot()
            val toolbar = compose.onNodeWithContentDescription("Editing tools")
            val tools = listOf(
                R.drawable.symbol_crop, R.drawable.symbol_resize, R.drawable.symbol_filters, R.drawable.symbol_adjust,
                R.drawable.symbol_draw, R.drawable.symbol_blur, R.drawable.symbol_text, R.drawable.symbol_shapes
            )
            val cropBounds = compose.onNodeWithTag("editor-tool-${tools.first()}").getUnclippedBoundsInRoot()
            tools.forEachIndexed { index, icon ->
                toolbar.performScrollToIndex(index)
                val button = compose.onNodeWithTag("editor-tool-$icon")
                val bounds = button.getUnclippedBoundsInRoot()
                assertEquals(cropBounds.right - cropBounds.left, bounds.right - bounds.left)
                assertEquals(cropBounds.bottom - cropBounds.top, bounds.bottom - bounds.top)
                button.performClick().assertIsSelected()
                assertEquals(originalPreview, preview.getUnclippedBoundsInRoot())
                assertEquals(panelBounds, panel.getUnclippedBoundsInRoot())
                assertEquals(undoBounds, undo.getUnclippedBoundsInRoot())
            }
            compose.onNodeWithContentDescription("More").performClick()
            compose.onNodeWithText("Start slideshow").assertDoesNotExist()
            compose.onNodeWithText("Save as").assertExists()
            compose.onNodeWithText("Resize").performClick()
            compose.onNodeWithContentDescription("Back").performClick()
            compose.onNodeWithText("Discard changes?").assertDoesNotExist()
            compose.runOnIdle { assertTrue(exited) }
        } finally { context.contentResolver.delete(uri, null, null) }
    }

    @Test fun shortcutCustomizationMovesAndSwapsWithoutLosingDestinations() {
        val previous = NavigationShortcuts.load(context)
        try {
            compose.setContent {
                var navigation by remember { mutableStateOf(NavigationShortcuts.defaults) }
                MaterialTheme {
                    Box {
                        MenuPopup(true, {}, navigation, { navigation = it; it.save(context) }) {}
                    }
                }
            }
            compose.onNodeWithText("Videos").performTouchInput { longClick() }
            compose.onNodeWithText("Videos").performClick()
            compose.onNodeWithText("Move later").performClick()
            assertEquals("videos", NavigationShortcuts.load(context).menu[1])

            compose.onNodeWithText("Videos").performClick()
            compose.onNodeWithText("Swap with Pictures").performClick()
            val saved = NavigationShortcuts.load(context)
            assertEquals(listOf("videos", "albums", "collections"), saved.tabs)
            assertEquals("pictures", saved.menu[1])
            assertEquals(11, (saved.tabs + saved.menu).toSet().size)

            compose.onNodeWithText("Reset to default").performClick()
            assertEquals(NavigationShortcuts.defaults, NavigationShortcuts.load(context))

            val videos = compose.onNodeWithText("Videos")
            val origin = videos.getUnclippedBoundsInRoot()
            val end = compose.onNodeWithText("Favourites").getUnclippedBoundsInRoot()
            videos.performTouchInput {
                down(center)
                advanceEventTime(700)
                moveBy(Offset(((end.left + end.right - origin.left - origin.right) / 2).toPx(), 0f))
                up()
            }
            assertEquals("videos", NavigationShortcuts.load(context).menu[1])
        } finally { previous.save(context) }
    }

    @Test fun collectionsKeepPeopleAndRemoveDocuments() {
        compose.setContent {
            MaterialTheme {
                val vm: com.lumio.gallery.ui.GalleryViewModel = androidx.lifecycle.viewmodel.compose.viewModel()
                com.lumio.gallery.ui.screens.CollectionsScreen(vm, {}, {}, {})
            }
        }
        compose.onNodeWithText("People").assertExists()
        compose.onNodeWithText("Documents").assertDoesNotExist()
    }

    @Test fun widgetIntervalPersistsAndUnsupportedOptionsAreDisabled() {
        val previous = WidgetPhotos.interval(context)
        try {
            compose.setContent { MaterialTheme { SettingsScreen {} } }
            compose.onNodeWithText("1 minute", substring = false).performScrollTo().assertIsNotEnabled()
            compose.onNodeWithText("5 minutes", substring = false).performScrollTo().assertIsNotEnabled()
            compose.onNodeWithText("10 minutes", substring = false).performScrollTo().assertIsNotEnabled()
            compose.onNodeWithText("30 minutes", substring = false).performScrollTo().performClick().assertIsSelected()
            assertEquals(30, WidgetPhotos.interval(context))
            assertEquals(listOf(15, 30, 60), WidgetPhotos.supportedIntervals)
            assertEquals(30 * 60_000L, WidgetPhotos.periodicRequest(context, true).workSpec.intervalDuration)
            assertEquals(60 * 60_000L, WidgetPhotos.periodicRequest(context, false).workSpec.intervalDuration)
        } finally { WidgetPhotos.setInterval(context, previous) }
    }
}
