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
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.test.platform.app.InstrumentationRegistry
import com.lumio.gallery.data.MediaItem
import com.lumio.gallery.ui.GalleryViewModel
import com.lumio.gallery.ui.screens.ScopeScreen
import com.lumio.gallery.ui.screens.ViewerScreen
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
        val paths = listOf("/sdcard/Pictures/$stem.png", "/sdcard/Movies/$stem.mp4", "/sdcard/Pictures/${stem}_second.png")
        val items = mutableListOf<MediaItem>()
        val result = AtomicInteger(Int.MIN_VALUE)
        val screen = mutableStateOf("viewer")
        var photoAlbum = 0L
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
                    collection, arrayOf(MediaStore.MediaColumns._ID, MediaStore.MediaColumns.BUCKET_ID),
                    "${MediaStore.MediaColumns.DISPLAY_NAME}=?", arrayOf(name), null
                )?.use {
                    if (!it.moveToFirst()) null else {
                        if (!isVideo) photoAlbum = it.getLong(1)
                        it.getLong(0)
                    }
                }
                val uri = ContentUris.withAppendedId(collection, checkNotNull(id) { "Cannot find $name: $scan" })
                val mime = if (isVideo) "video/mp4" else "image/png"
                items.add(MediaItem(id, uri, name, 1, isVideo, mime, 1, "", 0, 1, 8, 8, 1))
            }
            compose.setContent {
                val vm: GalleryViewModel = viewModel()
                LaunchedEffect(vm) { vm.refresh() }
                val launcher = rememberLauncherForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) {
                    result.set(it.resultCode)
                }
                MaterialTheme {
                    when (screen.value) {
                        "viewer" -> ViewerScreen(vm, "all", items.first().id, {}, {})
                        "scope" -> ScopeScreen(vm, "bucket_$photoAlbum", true, {}, {}, {}, onCollage = {}, onSlideshow = { _, _ -> })
                        else -> Button(onClick = {
                            val recent = items.take(2)
                            val request = when (next) {
                                "Trash one" -> vm.trashIntent(recent.take(1))
                                "Trash both" -> vm.trashIntent(recent + recent.first())
                                "Restore one" -> vm.restoreIntent(recent.take(1))
                                "Restore photos" -> vm.restoreIntent(listOf(items.first(), items.last()))
                                "Restore" -> vm.restoreIntent(recent)
                                else -> vm.deleteForeverIntent(recent)
                            }
                            launcher.launch(IntentSenderRequest.Builder(request).build())
                        }) { Text("Request") }
                    }
                }
            }
            fun trashed(item: MediaItem): Boolean? = resolver.query(
                item.uri, arrayOf(MediaStore.MediaColumns.IS_TRASHED),
                Bundle().apply { putInt(MediaStore.QUERY_ARG_MATCH_TRASHED, MediaStore.MATCH_INCLUDE) }, null
            )?.use { if (it.moveToFirst()) it.getInt(0) != 0 else null }
            fun answerSystemPrompt(approve: Boolean) {
                val buttonId = if (approve) "android:id/button1" else "android:id/button2"
                var button: AccessibilityNodeInfo? = null
                compose.waitUntil(8_000) {
                    val window = automation.rootInActiveWindow?.takeUnless { it.packageName == "com.lumio.gallery" }
                    button = window?.findAccessibilityNodeInfosByViewId(buttonId)?.firstOrNull()
                    button != null
                }
                assertTrue(checkNotNull(button).performAction(AccessibilityNodeInfo.ACTION_CLICK))
            }
            fun request(action: String, approve: Boolean) {
                compose.runOnIdle { next = action; result.set(Int.MIN_VALUE) }
                compose.onNodeWithText("Request").performClick()
                answerSystemPrompt(approve)
                compose.waitUntil(8_000) { result.get() != Int.MIN_VALUE }
                assertEquals(if (approve) Activity.RESULT_OK else Activity.RESULT_CANCELED, result.get())
            }
            val delete = compose.onNodeWithContentDescription("Delete")
            compose.waitUntil(8_000) { compose.onAllNodesWithContentDescription("Delete").fetchSemanticsNodes().isNotEmpty() }
            delete.performClick()
            answerSystemPrompt(approve = false)
            compose.waitUntil(8_000) { automation.rootInActiveWindow?.packageName == "com.lumio.gallery" }
            assertEquals(false, trashed(items.first()))

            compose.runOnIdle { screen.value = "scope" }
            val thumbnails = compose.onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsActions.OnLongClick))
            compose.waitUntil(8_000) { thumbnails.fetchSemanticsNodes().size == 2 }
            thumbnails[0].performSemanticsAction(SemanticsActions.OnLongClick) { it() }
            thumbnails[1].performClick()
            compose.onNodeWithText("2 selected", substring = true).assertExists()
            delete.performClick()
            answerSystemPrompt(approve = true)
            compose.waitUntil(8_000) { trashed(items.first()) == true && trashed(items.last()) == true }
            assertEquals(false, trashed(items[1]))
            compose.runOnIdle { screen.value = "requests" }
            request("Restore photos", approve = true)
            assertEquals(listOf(false, false, false), items.map(::trashed))

            val mixed = items.take(2)
            request("Trash one", approve = false)
            assertEquals(listOf(false, false), mixed.map(::trashed))
            request("Trash one", approve = true)
            assertEquals(listOf(true, false), mixed.map(::trashed))
            request("Restore one", approve = true)
            assertEquals(listOf(false, false), mixed.map(::trashed))
            request("Trash both", approve = false)
            assertEquals(listOf(false, false), mixed.map(::trashed))
            request("Trash both", approve = true)
            assertEquals(listOf(true, true), mixed.map(::trashed))
            request("Restore", approve = true)
            assertEquals(listOf(false, false), mixed.map(::trashed))
            request("Trash both", approve = true)
            request("Delete both", approve = false)
            assertEquals(listOf(true, true), mixed.map(::trashed))
            request("Delete both", approve = true)
            assertEquals(listOf(null, null), mixed.map(::trashed))
        } finally {
            items.forEach { shell("content delete --uri ${it.uri}") }
            paths.forEach { shell("rm -f $it") }
        }
    }
}
