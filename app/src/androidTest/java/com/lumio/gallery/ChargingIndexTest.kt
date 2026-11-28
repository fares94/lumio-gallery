package com.lumio.gallery

import android.graphics.Bitmap
import android.os.ParcelFileDescriptor
import android.os.PowerManager
import android.os.SystemClock
import androidx.test.platform.app.InstrumentationRegistry
import com.lumio.gallery.data.IndexWorker
import com.lumio.gallery.data.MediaRepository
import com.lumio.gallery.data.OfflineSearchIndex
import com.lumio.gallery.data.isCharging
import com.lumio.gallery.data.writeMedia
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test

class ChargingIndexTest {
    @Test fun indexesOnlyEligiblePhotosWhileChargingWithScreenOff() {
        assumeTrue(InstrumentationRegistry.getArguments().getString("screenOffIndex") == "yes")
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        fun shell(command: String) = ParcelFileDescriptor.AutoCloseInputStream(
            instrumentation.uiAutomation.executeShellCommand(command)
        ).bufferedReader().use { it.readText() }
        val power = context.getSystemService(PowerManager::class.java)!!
        fun photo(path: String) = writeMedia(context, "lumio-index-test.jpg", "image/jpeg", path) {
            val bitmap = Bitmap.createBitmap(64, 64, Bitmap.Config.ARGB_8888)
            try { assertTrue(bitmap.compress(Bitmap.CompressFormat.JPEG, 90, it)) }
            finally { bitmap.recycle() }
        }
        val camera = photo("DCIM/Camera")
        val other = photo("Pictures/LumioIndexTest")
        val index = OfflineSearchIndex(context)
        try {
            val items = MediaRepository(context).load(false).filter {
                it.uri.lastPathSegment in setOf(camera.lastPathSegment, other.lastPathSegment)
            }
            assertEquals(2, items.size)
            val cameraItem = items.single { it.uri.lastPathSegment == camera.lastPathSegment }
            shell("dumpsys battery unplug")
            shell("dumpsys battery set status 3")
            val unplugDeadline = SystemClock.elapsedRealtime() + 5_000
            while (isCharging(context) && SystemClock.elapsedRealtime() < unplugDeadline) SystemClock.sleep(100)
            assertFalse(isCharging(context))
            IndexWorker.invalidate(context)
            IndexWorker.schedule(context)
            SystemClock.sleep(3000)
            assertEquals(0, index.progress(items).indexed)
            shell("input keyevent 223")
            shell("dumpsys battery set ac 1")
            shell("dumpsys battery set status 2")
            val deadline = SystemClock.elapsedRealtime() + 45_000
            while (index.progress(items).indexed == 0 && SystemClock.elapsedRealtime() < deadline) SystemClock.sleep(500)
            assertTrue(isCharging(context))
            assertFalse(power.isInteractive)
            assertFalse(power.isDeviceIdleMode)
            assertEquals(1, index.progress(items).total)
            assertEquals(setOf(cameraItem.id), index.snapshot(items).keys)
        } finally {
            shell("dumpsys battery reset")
            shell("input keyevent 224")
            index.close()
            context.contentResolver.delete(camera, null, null)
            context.contentResolver.delete(other, null, null)
        }
    }
}
