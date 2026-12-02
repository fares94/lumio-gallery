package com.lumio.gallery

import android.net.Uri
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.click
import androidx.compose.ui.test.doubleClick
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performTouchInput
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import androidx.test.platform.app.InstrumentationRegistry
import com.lumio.gallery.ui.screens.ZoomVideo
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Rule
import org.junit.Test
import java.io.File
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

class VideoViewerZoomTest {
    @get:Rule val compose = createComposeRule()

    @Test fun timelineDecodesVisibleFramesAndScrubsBeforeRelease() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val file = File.createTempFile("video-strip", ".mp4", instrumentation.targetContext.cacheDir)
        try {
            instrumentation.context.assets.open("crop-source.mp4").use { source ->
                file.outputStream().use { source.copyTo(it) }
            }
            val frames = androidx.compose.runtime.mutableStateMapOf<Int, androidx.compose.ui.graphics.ImageBitmap?>()
            val position = androidx.compose.runtime.mutableLongStateOf(600)
            lateinit var player: ExoPlayer
            val starts = AtomicInteger()
            val ends = AtomicInteger()
            val seeks = AtomicInteger()
            compose.setContent {
                val context = LocalContext.current
                val exo = remember {
                    ExoPlayer.Builder(context).build().apply {
                        setMediaItem(MediaItem.fromUri(Uri.fromFile(file)), 600)
                        prepare()
                    }
                }
                DisposableEffect(exo) {
                    player = exo
                    onDispose { exo.release() }
                }
                com.lumio.gallery.ui.screens.VideoThumbnailTimeline(
                    Uri.fromFile(file), 1600, { position.longValue }, frames,
                    onScrubStart = { starts.incrementAndGet() },
                    onSeek = { exo.seekTo(it); position.longValue = it; seeks.incrementAndGet() },
                    onScrubEnd = { ends.incrementAndGet() }
                )
            }
            compose.waitUntil(10_000) { compose.runOnIdle {
                frames.values.any { it != null } && player.playbackState == Player.STATE_READY
            } }
            val timeline = compose.onNodeWithTag("video-thumbnail-timeline")
            timeline.performTouchInput {
                down(center)
                moveTo(center - androidx.compose.ui.geometry.Offset(width * .25f, 0f))
            }
            compose.waitUntil(3_000) { seeks.get() > 0 }
            assertEquals(1, starts.get())
            assertEquals(0, ends.get())
            compose.runOnIdle { assertEquals(position.longValue, player.currentPosition) }
            timeline.performTouchInput { up() }
            compose.runOnIdle {
                assertEquals(1, ends.get())
                org.junit.Assert.assertTrue(position.longValue > 600)
            }
        } finally { file.delete() }
    }

    @Test fun doubleTapZoomPreservesPlayerAndDoesNotToggleControls() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val video = File.createTempFile("viewer-zoom", ".mp4", instrumentation.targetContext.cacheDir)
        try {
            instrumentation.context.assets.open("crop-source.mp4").use { input ->
                video.outputStream().use { input.copyTo(it) }
            }
            lateinit var player: ExoPlayer
            val zoomed = AtomicBoolean()
            val taps = AtomicInteger()
            val rotation = mutableIntStateOf(0)
            compose.setContent {
                val context = LocalContext.current
                val exo = remember {
                    ExoPlayer.Builder(context).build().apply {
                        volume = .4f
                        setMediaItem(MediaItem.fromUri(Uri.fromFile(video)), 600L)
                        prepare()
                    }
                }
                DisposableEffect(exo) {
                    player = exo
                    onDispose { exo.release() }
                }
                Box(Modifier.fillMaxSize().testTag("video")) {
                    ZoomVideo(exo, active = true, keepScreenOn = false, allowZoom = true,
                        onTap = { taps.incrementAndGet() }, onZoomed = { zoomed.set(it) }, rotation = rotation.intValue)
                }
            }
            compose.waitUntil(12_000) { compose.runOnIdle { player.playbackState == Player.STATE_READY } }
            compose.runOnIdle { rotation.intValue = 90 }
            val surface = compose.onNodeWithTag("video")
            surface.performTouchInput { doubleClick(center) }
            compose.waitUntil(3_000) { zoomed.get() }
            surface.performTouchInput { doubleClick(center) }
            compose.waitUntil(3_000) { !zoomed.get() }
            assertEquals(0, taps.get())
            surface.performTouchInput { click(center) }
            compose.waitUntil(3_000) { taps.get() == 1 }
            compose.runOnIdle {
                assertEquals(600L, player.currentPosition)
                assertEquals(.4f, player.volume, 0f)
                assertFalse(player.playWhenReady)
            }
        } finally {
            video.delete()
        }
    }
}
