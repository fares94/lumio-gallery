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
            val root = compose.onRoot().getUnclippedBoundsInRoot()
            assertTrue(kotlin.math.abs(((originalPreview.left + originalPreview.right) -
                (root.left + root.right)).value) < 2f)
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
            compose.onNodeWithText("Save as PNG").assertExists()
            compose.onNodeWithText("Resize").performClick()
            compose.onNodeWithContentDescription("Back").performClick()
            compose.onNodeWithText("Discard changes?").assertDoesNotExist()
            compose.runOnIdle { assertTrue(exited) }
        } finally { context.contentResolver.delete(uri, null, null) }
    }

    @Test fun duplicateScanHashesOnlySizeCandidatesAndMatchesFullBytes() = kotlinx.coroutines.runBlocking {
        val contents = listOf("alpha", "alpha", "bravo", "unique length")
        val items = contents.mapIndexed { index, text ->
            com.lumio.gallery.data.MediaItem(
                index.toLong(), android.net.Uri.parse("content://fixture/$index"), "$index.jpg",
                0, false, "image/jpeg", 0, "", 0, text.length.toLong(), 0, 0
            )
        }
        val opened = mutableListOf<Long>()
        val groups = com.lumio.gallery.data.findDuplicateGroups(items) {
            opened.add(it.id)
            contents[it.id.toInt()].byteInputStream()
        }
        assertEquals(listOf(0L, 1L, 2L), opened)
        assertEquals(listOf(items.take(2)), groups)
    }

    @Test fun nativePdfKeepsPageOrderAndAspectRatios() = kotlinx.coroutines.runBlocking {
        val file = java.io.File.createTempFile("pages", ".pdf", context.cacheDir)
        try {
            com.lumio.gallery.data.writePhotoPdf(context, android.net.Uri.fromFile(file), 2) { index, _ ->
                if (index == 0) Bitmap.createBitmap(200, 100, Bitmap.Config.ARGB_8888)
                else Bitmap.createBitmap(100, 200, Bitmap.Config.ARGB_8888)
            }
            val descriptor = android.os.ParcelFileDescriptor.open(file, android.os.ParcelFileDescriptor.MODE_READ_ONLY)
            android.graphics.pdf.PdfRenderer(descriptor).use { document ->
                assertEquals(2, document.pageCount)
                document.openPage(0).use { assertTrue(it.width > it.height) }
                document.openPage(1).use { assertTrue(it.height > it.width) }
            }
        } finally { file.delete() }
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
            fun move(label: String, destination: String) {
                val actions = compose.onNodeWithText(label).fetchSemanticsNode().config[androidx.compose.ui.semantics.SemanticsActions.CustomActions]
                compose.runOnIdle { check(actions.single { it.label == "Move to $destination" }.action()) }
            }
            move("Videos", "Favourites")
            assertEquals("videos", NavigationShortcuts.load(context).menu[1])
            move("Videos", "Pictures")
            val saved = NavigationShortcuts.load(context)
            assertEquals(listOf("videos", "albums", "collections"), saved.tabs)
            assertEquals("pictures", saved.menu[1])
            assertEquals(saved.tabs.size + saved.menu.size, (saved.tabs + saved.menu).toSet().size)
            compose.onNodeWithText("Reset to default").performClick()
            assertEquals(NavigationShortcuts.defaults, NavigationShortcuts.load(context))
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
            compose.onNodeWithText("1 minute", substring = false).assertDoesNotExist()
            compose.onNodeWithTag("widget-interval").performScrollTo()
                .performSemanticsAction(androidx.compose.ui.semantics.SemanticsActions.SetProgress) { it(35f) }
            compose.onNodeWithText("35 minutes").assertExists()
            assertEquals(35, WidgetPhotos.interval(context))
            assertEquals((15..60 step 5).toList(), WidgetPhotos.supportedIntervals)
            assertEquals(35 * 60_000L, WidgetPhotos.periodicRequest(context, true).workSpec.intervalDuration)
            assertEquals(60 * 60_000L, WidgetPhotos.periodicRequest(context, false).workSpec.intervalDuration)
        } finally { WidgetPhotos.setInterval(context, previous) }
    }
}
