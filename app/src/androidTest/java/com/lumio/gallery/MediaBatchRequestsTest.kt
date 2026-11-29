package com.lumio.gallery

import android.app.Activity
import android.content.ContentUris
import android.graphics.Bitmap
import android.net.Uri
import android.os.Bundle
import android.os.ParcelFileDescriptor
import android.os.SystemClock
import android.provider.MediaStore
import android.util.Base64
import android.view.accessibility.AccessibilityNodeInfo
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.material3.Button
import androidx.compose.material3.Text
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.test.platform.app.InstrumentationRegistry
import com.lumio.gallery.data.MediaItem
import com.lumio.gallery.ui.GalleryViewModel
import java.io.ByteArrayOutputStream
import java.util.concurrent.atomic.AtomicInteger
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test

class MediaBatchRequestsTest {
    @get:Rule val compose = createComposeRule()

    @Test fun singleAndBatchRequestsPreserveOnCancelAndSupportTrashRestoreAndDelete() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val automation = instrumentation.uiAutomation
        val resolver = instrumentation.targetContext.contentResolver
        fun shell(command: String): String {
            val pipes = automation.executeShellCommandRw("sh")
            ParcelFileDescriptor.AutoCloseOutputStream(pipes[1]).bufferedWriter().use { it.appendLine(command) }
            return ParcelFileDescriptor.AutoCloseInputStream(pipes[0]).bufferedReader().use { it.readText() }
        }
        val bitmap = Bitmap.createBitmap(8, 8, Bitmap.Config.ARGB_8888)
        val png = try {
            ByteArrayOutputStream().use {
                check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, it))
                Base64.encodeToString(it.toByteArray(), Base64.NO_WRAP)
            }
        } finally { bitmap.recycle() }
        val video = instrumentation.context.assets.open("crop-source.mp4").use {
            Base64.encodeToString(it.readBytes(), Base64.NO_WRAP)
        }
        val stem = "lumio_batch_${SystemClock.uptimeMillis()}"
        val paths = listOf("/sdcard/Pictures/$stem.png", "/sdcard/Movies/$stem.mp4")
        val items = mutableListOf<MediaItem>()
        val result = AtomicInteger(Int.MIN_VALUE)
        var next = "Trash one"
        try {
            shell("mkdir -p /sdcard/Pictures /sdcard/Movies")
            for ((index, path) in paths.withIndex()) {
                val isVideo = index == 1
                val encoded = if (isVideo) video else png
                val scan = shell("echo $encoded | base64 -d > $path; content call --uri content://media --method scan_file --arg $path")
                val name = path.substringAfterLast('/')
                val collection = if (isVideo) MediaStore.Video.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
                    else MediaStore.Images.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
                val id = resolver.query(
                    collection, arrayOf(MediaStore.MediaColumns._ID), "${MediaStore.MediaColumns.DISPLAY_NAME}=?", arrayOf(name), null
                )?.use { if (it.moveToFirst()) it.getLong(0) else null }
                val uri = ContentUris.withAppendedId(collection, checkNotNull(id) { "Cannot find $name: $scan" })
                val mime = if (isVideo) "video/mp4" else "image/png"
                items.add(MediaItem(id, uri, name, 1, isVideo, mime, 1, "", 0, 1, 8, 8, 1))
            }
            compose.setContent {
                val vm: GalleryViewModel = viewModel()
                val launcher = rememberLauncherForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) {
                    result.set(it.resultCode)
                }
                Button(onClick = {
                    val request = when (next) {
                        "Trash one" -> vm.trashIntent(items.take(1))
                        "Trash both" -> vm.trashIntent(items + items.first())
                        "Restore one" -> vm.restoreIntent(items.take(1))
                        "Restore" -> vm.restoreIntent(items)
                        else -> vm.deleteForeverIntent(items)
                    }
                    launcher.launch(IntentSenderRequest.Builder(request).build())
                }) { Text("Request") }
            }
            fun trashed(item: MediaItem): Boolean? = resolver.query(
                item.uri, arrayOf(MediaStore.MediaColumns.IS_TRASHED),
                Bundle().apply { putInt(MediaStore.QUERY_ARG_MATCH_TRASHED, MediaStore.MATCH_INCLUDE) }, null
            )?.use { if (it.moveToFirst()) it.getInt(0) != 0 else null }
            fun request(action: String, approve: Boolean) {
                compose.runOnIdle { next = action; result.set(Int.MIN_VALUE) }
                compose.onNodeWithText("Request").performClick()
                val buttonId = if (approve) "android:id/button1" else "android:id/button2"
                var button: AccessibilityNodeInfo? = null
                compose.waitUntil(8_000) {
                    button = automation.rootInActiveWindow?.findAccessibilityNodeInfosByViewId(buttonId)?.firstOrNull()
                    button != null
                }
                assertTrue(checkNotNull(button).performAction(AccessibilityNodeInfo.ACTION_CLICK))
                compose.waitUntil(8_000) { result.get() != Int.MIN_VALUE }
                assertEquals(if (approve) Activity.RESULT_OK else Activity.RESULT_CANCELED, result.get())
            }
            request("Trash one", approve = false)
            assertEquals(listOf(false, false), items.map(::trashed))
            request("Trash one", approve = true)
            assertEquals(listOf(true, false), items.map(::trashed))
            request("Restore one", approve = true)
            assertEquals(listOf(false, false), items.map(::trashed))
            request("Trash both", approve = false)
            assertEquals(listOf(false, false), items.map(::trashed))
            request("Trash both", approve = true)
            assertEquals(listOf(true, true), items.map(::trashed))
            request("Restore", approve = true)
            assertEquals(listOf(false, false), items.map(::trashed))
            request("Trash both", approve = true)
            request("Delete both", approve = false)
            assertEquals(listOf(true, true), items.map(::trashed))
            request("Delete both", approve = true)
            assertEquals(listOf(null, null), items.map(::trashed))
        } finally {
            items.forEach { shell("content delete --uri ${it.uri}") }
            paths.forEach { shell("rm -f $it") }
        }
    }
}
