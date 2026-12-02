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

    @Test fun clipboardCopyUsesProviderAndKeepsTheImageBytes() = kotlinx.coroutines.runBlocking {
        val pixel = Bitmap.createBitmap(25, 15, Bitmap.Config.ARGB_8888)
        val original = try {
            writeMedia(context, "clipboard_${System.nanoTime()}.png", "image/png", "Pictures/LumioTest") {
                check(pixel.compress(Bitmap.CompressFormat.PNG, 100, it))
            }
        } finally { pixel.recycle() }
        val resolver = context.contentResolver
        try {
            val item = MediaRepository(context).load(false, photosOnly = true).single {
                it.uri.lastPathSegment == original.lastPathSegment
            }
            val copy = com.lumio.gallery.data.ShareTools.clipboardImage(context, item)
            try {
                assertEquals("content", copy.scheme)
                assertEquals(context.packageName + ".share", copy.authority)
                val clip = android.content.ClipData.newUri(resolver, "Image", copy)
                assertTrue(clip.description.hasMimeType("image/png"))
                assertArrayEquals(
                    resolver.openInputStream(original)!!.use { it.readBytes() },
                    resolver.openInputStream(clip.getItemAt(0).uri)!!.use { it.readBytes() }
                )
            } finally { resolver.delete(copy, null, null) }
        } finally { resolver.delete(original, null, null) }
    }

    @Test fun privatePhotoCopyRemovesLocationAndKeepsUprightPixels() {
        val file = java.io.File.createTempFile("private_share", ".jpg", context.cacheDir)
        val bitmap = Bitmap.createBitmap(100, 40, Bitmap.Config.ARGB_8888)
        try {
            file.outputStream().use { check(bitmap.compress(Bitmap.CompressFormat.JPEG, 97, it)) }
            val exif = androidx.exifinterface.media.ExifInterface(file)
            exif.setLatLong(29.38, 47.98)
            exif.setAttribute(androidx.exifinterface.media.ExifInterface.TAG_ORIENTATION,
                androidx.exifinterface.media.ExifInterface.ORIENTATION_ROTATE_90.toString())
            exif.saveAttributes()
            val item = com.lumio.gallery.data.MediaItem(1, android.net.Uri.fromFile(file), "private.jpg",
                0, false, "image/jpeg", 0, "", 0, file.length(), 100, 40)
            val copy = com.lumio.gallery.data.ShareTools.sanitized(context, item)
            try {
                context.contentResolver.openInputStream(copy)!!.use {
                    assertNull(androidx.exifinterface.media.ExifInterface(it).latLong)
                }
                val upright = com.lumio.gallery.data.readBitmap(context, copy)
                try { assertEquals(40, upright.width); assertEquals(100, upright.height) }
                finally { upright.recycle() }
                assertNotNull(androidx.exifinterface.media.ExifInterface(file).latLong)
            } finally { context.contentResolver.delete(copy, null, null) }
        } finally { bitmap.recycle(); file.delete() }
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
            compose.onNodeWithText("Reset to default").assertDoesNotExist()
            compose.onNodeWithText("Edit navigation bar").performClick()
            compose.onNodeWithTag("navigation-tab-count-2").performClick().assertIsSelected()
            assertEquals(2, NavigationShortcuts.load(context).tabs.size)
            compose.onNodeWithTag("navigation-tab-count-4").performClick().assertIsSelected()
            assertEquals(listOf("pictures", "albums", "collections", "videos"), NavigationShortcuts.load(context).tabs)
            compose.onNodeWithTag("navigation-tab-count-3").performClick()
            move("Videos", "Favourites")
            assertEquals("videos", NavigationShortcuts.load(context).menu[1])
            move("Videos", "Pictures")
            val rearranged = NavigationShortcuts.load(context)
            assertEquals(listOf("videos", "albums", "collections"), rearranged.tabs)
            assertEquals("pictures", rearranged.menu[1])
            move("Backup to USB device", "Videos")
            val saved = NavigationShortcuts.load(context)
            assertEquals(listOf("backup", "albums", "collections"), saved.tabs)
            assertFalse("backup" in saved.menu)
            assertEquals(saved.tabs.size + saved.menu.size, (saved.tabs + saved.menu).toSet().size)
            compose.onNodeWithText("Done").performClick()
            compose.onNodeWithText("Edit navigation bar").assertExists()
            compose.onNodeWithText("Reset to default").assertDoesNotExist()
            compose.onNodeWithText("Edit navigation bar").performClick()
            compose.onNodeWithText("Reset to default").performClick()
            compose.onNodeWithText("Reset layout?").assertExists()
            compose.onNodeWithText("Cancel").performClick()
            assertEquals(saved, NavigationShortcuts.load(context))
            compose.onNodeWithText("Reset to default").performClick()
            compose.onNodeWithText("Reset").performClick()
            assertEquals(NavigationShortcuts.defaults, NavigationShortcuts.load(context))
        } finally { previous.save(context) }
    }

    @Test fun existingNavigationPreferencesKeepTheirOrderWhenBackupIsAdded() {
        val previous = NavigationShortcuts.load(context)
        val legacy = NavigationShortcuts(
            tabs = listOf("videos", "pictures"),
            menu = listOf("collections", "albums", "fav", "recent", "shots", "private", "trash",
                "settings", "studio", "find-duplicates", "memories")
        )
        try {
            legacy.save(context)
            assertEquals(legacy.copy(menu = legacy.menu + "backup"), NavigationShortcuts.load(context))
        } finally {
            previous.save(context)
        }
    }

    @Test fun savedBackupTabOpensBackupAndKeepsMenuAvailableInRtl() {
        val previous = NavigationShortcuts.load(context)
        try {
            val defaults = NavigationShortcuts.defaults
            defaults.drop("backup", "albums").save(context)
            val backupPreferences = context.getSharedPreferences("backup", android.content.Context.MODE_PRIVATE)
            val previousBackupPreferences = backupPreferences.all
            val arabic = context.createConfigurationContext(
                android.content.res.Configuration(context.resources.configuration).apply {
                    setLocale(java.util.Locale.forLanguageTag("ar"))
                }
            )
            assertEquals("تعديل شريط التنقل", arabic.getString(R.string.nav_edit_layout))
            compose.setContent {
                com.lumio.gallery.ui.theme.LumioTheme {
                    CompositionLocalProvider(
                        androidx.compose.ui.platform.LocalLayoutDirection provides androidx.compose.ui.unit.LayoutDirection.Rtl
                    ) {
                        val gallery: com.lumio.gallery.ui.GalleryViewModel = androidx.lifecycle.viewmodel.compose.viewModel()
                        com.lumio.gallery.ui.GalleryApp(gallery)
                    }
                }
            }
            compose.onNodeWithTag("bottom-nav-backup").performClick()
            compose.onNodeWithText("Camera Backup").assertIsDisplayed()
            compose.onNodeWithTag("bottom-nav-menu").assertIsDisplayed()
            compose.onNodeWithContentDescription("Back").performClick()
            compose.onNodeWithTag("bottom-nav-backup").assertIsDisplayed()
            assertEquals(previousBackupPreferences, backupPreferences.all)
        } finally {
            previous.save(context)
        }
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
