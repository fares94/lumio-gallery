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
