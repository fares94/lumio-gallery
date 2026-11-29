package com.lumio.gallery

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.RectF
import androidx.exifinterface.media.ExifInterface
import androidx.test.platform.app.InstrumentationRegistry
import com.lumio.gallery.data.imageFormats
import com.lumio.gallery.data.readBitmap
import com.lumio.gallery.data.savePhotoCopy
import com.lumio.gallery.ui.screens.CollageBackground
import com.lumio.gallery.ui.screens.CollageDraft
import com.lumio.gallery.ui.screens.CollageGeometry
import com.lumio.gallery.ui.screens.CollageLayout
import com.lumio.gallery.ui.screens.collagePhoto
import com.lumio.gallery.ui.screens.drawCollage
import com.lumio.gallery.ui.screens.exportCollage
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CollageExportTest {
    @Test fun splitDividerCannotLeakIntoFullWidthCellOrExport() {
        val width = 300
        val height = 280
        val photos = List(3) { collagePhoto(it, android.net.Uri.EMPTY) }
        val draft = CollageDraft(photos, layout = CollageLayout.SPLIT, rowCuts = mapOf(1 to .04f), margin = 0f, spacing = 0f)
        val geometry = CollageGeometry(draft, width.toFloat(), height.toFloat())
        val vertical = geometry.dividers().single { it.vertical }
        val horizontal = geometry.dividers().single { !it.vertical }
        val dividerX = geometry.position(vertical)
        val boundary = geometry.position(horizontal)
        assertEquals(0f, geometry.tile(2).left, .001f)
        assertEquals(width.toFloat(), geometry.tile(2).right, .001f)
        assertEquals(boundary, geometry.along(vertical, vertical.end), .001f)
        assertEquals(vertical, geometry.dividerAt(dividerX, geometry.along(vertical, vertical.grip), 20f))
        assertEquals(horizontal, geometry.dividerAt(dividerX, boundary + 1, 20f))
        assertEquals(null, geometry.dividerAt(dividerX, height / 2f, 20f))
        val edit = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        val clean = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        val source = Bitmap.createBitmap(2, 2, Bitmap.Config.ARGB_8888).apply { eraseColor(Color.RED) }
        try {
            drawCollage(Canvas(edit), geometry, null, accent = Color.BLUE, showDividerHandles = true) { _, _, draw -> draw(source) }
            drawCollage(Canvas(clean), geometry, null) { _, _, draw -> draw(source) }
            assertEquals(Color.BLUE, edit.getPixel(dividerX.toInt(), geometry.along(vertical, vertical.grip).toInt()))
            assertEquals(Color.RED, edit.getPixel(dividerX.toInt(), height / 2))
            assertEquals(Color.RED, edit.getPixel(0, height / 2))
            drawCollage(Canvas(edit), geometry, null, selected = 2, accent = Color.BLUE, showDividerHandles = true) { _, _, draw -> draw(source) }
            assertEquals(Color.BLUE, edit.getPixel(0, height / 2))
            assertEquals(Color.RED, edit.getPixel(0, (boundary / 2).toInt()))
            assertEquals(Color.RED, clean.getPixel(0, height / 2))
            assertEquals(Color.RED, clean.getPixel(dividerX.toInt(), geometry.along(vertical, vertical.grip).toInt()))
            // A blue pixel already in the bottom photo belongs in both the preview and the output.
            source.eraseColor(Color.BLUE)
            drawCollage(Canvas(clean), geometry, null) { photo, _, draw -> if (photo.id == 2) draw(source) }
            assertEquals(Color.BLUE, clean.getPixel(dividerX.toInt(), height / 2))
        } finally {
            source.recycle()
            edit.recycle()
            clean.recycle()
        }
        for (layout in listOf(CollageLayout.LARGE_TOP, CollageLayout.LARGE_LEFT)) {
            val rotated = CollageGeometry(draft.copy(layout = layout, rowCuts = emptyMap()), width.toFloat(), height.toFloat())
            val branch = rotated.dividers().single { it.start > 0f }
            val axis = rotated.position(branch)
            val cross = rotated.along(branch, branch.start) - 25f
            assertEquals(null, if (branch.vertical) rotated.dividerAt(axis, cross, 12f) else rotated.dividerAt(cross, axis, 12f))
        }
    }

    @Test fun threePhotoSplitHitsBeyondItsGripWithoutExtendingIntoTheBottomRow() {
        val photos = List(3) { collagePhoto(it, android.net.Uri.EMPTY) }
        val geometry = CollageGeometry(CollageDraft(photos, layout = CollageLayout.SPLIT), 360f, 480f)
        val vertical = geometry.dividers().single { it.vertical }
        val horizontal = geometry.dividers().single { !it.vertical }
        val x = geometry.position(vertical)
        val top = geometry.along(vertical, .10f)
        assertEquals(vertical, geometry.dividerAt(x - 17f, top, 18f))
        assertEquals(vertical, geometry.dividerAt(x + 17f, top, 18f))
        assertEquals(null, geometry.dividerAt(x + 19f, top, 18f))
        assertEquals(horizontal, geometry.dividerAt(x, geometry.position(horizontal), 18f))
        assertEquals(null, geometry.dividerAt(x, 300f, 18f))
    }

    @Test fun adjustableLayoutsMatchPreviewAfterMovingEveryDivider() = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val png = imageFormats.first { it.mime == "image/png" }
        val colors = listOf(Color.RED, Color.GREEN, Color.BLUE, Color.YELLOW)
        val bitmaps = colors.map { color ->
            Bitmap.createBitmap(32, 32, Bitmap.Config.ARGB_8888).apply { eraseColor(color) }
        }
        val inputs = bitmaps.mapIndexed { index, bitmap -> savePhotoCopy(context, bitmap, png, 100, "Collage_input_$index") }
        val layouts = CollageLayout.entries.filter { it.photoCount != null } + CollageLayout.SPLIT
        try {
            for (layout in layouts) {
                val photos = inputs.take(layout.photoCount ?: 2).mapIndexed(::collagePhoto)
                var draft = CollageDraft(photos, layout = layout, ratio = .75f, spacing = 0f)
                val starting = CollageGeometry(draft, 180f, 240f)
                for (divider in starting.dividers()) {
                    val geometry = CollageGeometry(draft, 180f, 240f)
                    val current = geometry.dividers().first { it.vertical == divider.vertical && it.index == divider.index }
                    val axis = geometry.position(current)
                    val cross = geometry.along(current, current.grip)
                    val found = if (current.vertical) geometry.dividerAt(axis, cross, 1f) else geometry.dividerAt(cross, axis, 1f)
                    assertEquals(layout.name, current, found)
                    for (end in listOf(-2f, 2f)) {
                        val extreme = CollageGeometry(geometry.moveDivider(current, end), 180f, 240f)
                        val cells = photos.indices.map(extreme::tile)
                        cells.forEachIndexed { index, rect ->
                            assertTrue(layout.name, rect.width() >= extreme.contentWidth * .149f)
                            assertTrue(layout.name, rect.height() >= extreme.contentHeight * .149f)
                            assertTrue(layout.name, cells.drop(index + 1).none { other -> RectF.intersects(rect, other) })
                        }
                        val reset = CollageGeometry(extreme.moveDivider(current, current.equalPosition), 180f, 240f)
                        assertEquals(current.equalPosition, reset.fraction(current), .0001f)
                        extreme.dividers().filterNot { it.vertical == current.vertical && it.index == current.index }.forEach {
                            assertEquals(extreme.fraction(it), reset.fraction(it), .0001f)
                        }
                    }
                    draft = geometry.moveDivider(current, current.equalPosition + .09f)
                    assertFalse(layout.name, draft == geometry.draft)
                }
                val geometry = CollageGeometry(draft, 180f, 240f)
                val preview = Bitmap.createBitmap(180, 240, Bitmap.Config.ARGB_8888)
                try {
                    drawCollage(Canvas(preview), geometry, background = null) { photo, _, draw -> draw(bitmaps[photo.id]) }
                    val exported = exportCollage(context, draft, png, share = false)
                    try {
                        val decoded = readBitmap(context, exported, 240)
                        try {
                            assertEquals(preview.width, decoded.width)
                            assertEquals(preview.height, decoded.height)
                            for (index in photos.indices) {
                                val cell = geometry.tile(index)
                                for (x in listOf(.12f, .5f, .88f)) for (y in listOf(.12f, .5f, .88f)) {
                                    val px = (cell.left + x * cell.width()).toInt()
                                    val py = (cell.top + y * cell.height()).toInt()
                                    assertEquals(layout.name, colors[index], preview.getPixel(px, py))
                                    assertEquals(layout.name, preview.getPixel(px, py), decoded.getPixel(px, py))
                                }
                            }
                        } finally {
                            decoded.recycle()
                        }
                    } finally {
                        context.contentResolver.delete(exported, null, null)
                    }
                } finally {
                    preview.recycle()
                }
            }
        } finally {
            inputs.forEach { context.contentResolver.delete(it, null, null) }
            bitmaps.forEach(Bitmap::recycle)
        }
    }

    @Test fun shuffleAndResetKeepPhotosAndSettings() {
        val photos = List(4) { collagePhoto(it, android.net.Uri.parse("content://collage/photo/$it")) }
        val draft = CollageDraft(
            photos, layout = CollageLayout.GRID_2X2, rowCuts = mapOf(1 to .4f), columnCuts = mapOf(1 to .6f),
            ratio = .75f, background = CollageBackground.BLUR, backgroundUri = photos[2].uri,
            borderColor = Color.CYAN, spacing = .04f, radius = .08f, margin = .12f
        )
        val shuffled = draft.shufflePhotos()
        assertNotEquals(photos.map { it.uri }, shuffled.photos.map { it.uri })
        assertEquals(photos.size, shuffled.photos.size)
        assertEquals(photos.map { it.uri }.toSet(), shuffled.photos.map { it.uri }.toSet())
        assertEquals(draft, shuffled.copy(photos = photos))
        val removedId = shuffled.photos[1].sourceOrder
        val remaining = shuffled.withPhotos(shuffled.photos.filterIndexed { index, _ -> index != 1 })
        assertEquals(photos.filterNot { it.id == removedId }.map { it.uri }, remaining.resetLayout().photos.map { it.uri })
        assertEquals(draft.copy(rowCuts = emptyMap(), columnCuts = emptyMap()), shuffled.resetLayout())
    }

    @Test fun adjustedSplitExportsBothFormatsWithoutChangingSource() = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val input = Bitmap.createBitmap(48, 48, Bitmap.Config.ARGB_8888).apply { eraseColor(Color.RED) }
        val png = imageFormats.first { it.mime == "image/png" }
        val jpeg = imageFormats.first { it.mime == "image/jpeg" }
        val source = try { savePhotoCopy(context, input, png, 100, "Collage_test_source") }
            finally { input.recycle() }
        try {
            val original = context.contentResolver.openInputStream(source)!!.use { it.readBytes() }
            val draft = CollageDraft(
                photos = listOf(collagePhoto(0, source), collagePhoto(1, source)),
                layout = CollageLayout.SPLIT, split = .3f, ratio = .75f,
                background = CollageBackground.NONE, radius = .025f, margin = .1f
            )
            val geometry = CollageGeometry(draft, 300f, 400f)
            assertEquals(102f, geometry.dividerX(), .1f)
            val saved = exportCollage(context, draft, png, share = false)
            try {
                assertNotEquals(source, saved)
                val bitmap = readBitmap(context, saved, 160)
                try {
                    assertEquals(120, bitmap.width)
                    assertEquals(160, bitmap.height)
                    assertEquals(Color.TRANSPARENT, bitmap.getPixel(0, 0))
                    assertEquals(Color.RED, bitmap.getPixel(25, 80))
                } finally {
                    bitmap.recycle()
                }
                val shared = exportCollage(context, draft, jpeg, share = true)
                try {
                    assertEquals("image/jpeg", context.contentResolver.getType(shared))
                    context.contentResolver.openInputStream(shared)!!.use { assertNull(ExifInterface(it).latLong) }
                } finally {
                    context.contentResolver.delete(shared, null, null)
                }
                assertEquals(original.toList(), context.contentResolver.openInputStream(source)!!.use { it.readBytes().toList() })
            } finally {
                context.contentResolver.delete(saved, null, null)
            }
        } finally {
            context.contentResolver.delete(source, null, null)
        }
        Unit
    }
}
