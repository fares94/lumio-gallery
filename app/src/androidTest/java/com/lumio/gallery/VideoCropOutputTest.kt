package com.lumio.gallery

import android.media.MediaExtractor
import android.media.MediaFormat
import android.net.Uri
import androidx.media3.common.MediaItem
import androidx.media3.transformer.Composition
import androidx.media3.transformer.ExportException
import androidx.media3.transformer.ExportResult
import androidx.media3.transformer.Transformer
import androidx.test.platform.app.InstrumentationRegistry
import com.lumio.gallery.ui.screens.VideoCrop
import com.lumio.gallery.ui.screens.VideoEdit
import com.lumio.gallery.ui.screens.editedVideo
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import org.junit.Assert.*
import org.junit.Test

class VideoCropOutputTest {
    @Test fun croppedVideoKeepsAudioDurationAndOriginal() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        val source = File.createTempFile("crop-source", ".mp4", context.cacheDir)
        val output = File.createTempFile("crop-result", ".mp4", context.cacheDir)
        output.delete()
        var transformer: Transformer? = null
        try {
            instrumentation.context.assets.open("crop-source.mp4").use { input ->
                source.outputStream().use { input.copyTo(it) }
            }
            val original = source.readBytes()
            val finished = CountDownLatch(1)
            var failure: ExportException? = null
            instrumentation.runOnMainSync {
                transformer = Transformer.Builder(context).setVideoMimeType("video/avc")
                    .addListener(object : Transformer.Listener {
                        override fun onCompleted(composition: Composition, exportResult: ExportResult) {
                            finished.countDown()
                        }
                        override fun onError(composition: Composition, exportResult: ExportResult, exportException: ExportException) {
                            failure = exportException
                            finished.countDown()
                        }
                    }).build()
                val item = MediaItem.Builder().setUri(Uri.fromFile(source)).setClippingConfiguration(
                    MediaItem.ClippingConfiguration.Builder().setStartPositionMs(200).setEndPositionMs(1400).build()
                ).build()
                transformer!!.start(editedVideo(item, VideoEdit(200, 1400, crop = VideoCrop(.25f, .10f, .75f, .60f))),
                    output.absolutePath)
            }
            assertTrue("Media3 crop export timed out", finished.await(45, TimeUnit.SECONDS))
            assertNull(failure?.stackTraceToString(), failure)
            val extractor = MediaExtractor()
            try {
                extractor.setDataSource(output.absolutePath)
                val tracks = (0 until extractor.trackCount).map(extractor::getTrackFormat)
                val video = tracks.single { it.getString(MediaFormat.KEY_MIME)?.startsWith("video/") == true }
                val audio = tracks.single { it.getString(MediaFormat.KEY_MIME)?.startsWith("audio/") == true }
                assertEquals(160, video.getInteger(MediaFormat.KEY_WIDTH))
                assertEquals(120, video.getInteger(MediaFormat.KEY_HEIGHT))
                val videoDuration = video.getLong(MediaFormat.KEY_DURATION)
                val audioDuration = audio.getLong(MediaFormat.KEY_DURATION)
                assertTrue("video duration: $videoDuration", videoDuration in 1_100_000L..1_300_000L)
                assertTrue("audio duration: $audioDuration", audioDuration in 1_100_000L..1_300_000L)
            } finally {
                extractor.release()
            }
            assertArrayEquals(original, source.readBytes())
        } finally {
            instrumentation.runOnMainSync { transformer?.cancel() }
            output.delete()
            source.delete()
        }
    }
}
