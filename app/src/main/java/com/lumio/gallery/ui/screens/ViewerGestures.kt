package com.lumio.gallery.ui.screens

import android.content.Context
import android.media.AudioManager
import android.provider.Settings
import android.view.Window
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.dp
import kotlin.math.abs
import kotlin.math.roundToInt

internal enum class ViewerSwipe { NAVIGATE, BRIGHTNESS, VOLUME }

internal fun viewerSwipe(horizontalFraction: Float, video: Boolean, details: Boolean): ViewerSwipe? =
    when {
        horizontalFraction in 0.25f..0.75f -> ViewerSwipe.NAVIGATE
        !video || details -> null
        horizontalFraction < .25f -> ViewerSwipe.BRIGHTNESS
        else -> ViewerSwipe.VOLUME
    }

internal fun Modifier.viewerVerticalSwipes(
    zoomed: Boolean,
    details: Boolean,
    video: Boolean,
    adjustments: ViewerAdjustments,
    onNavigate: (up: Boolean) -> Unit,
    onLevel: (ViewerSwipe, Float) -> Unit,
    onPanelDrag: (Float) -> Unit = {},
    onPanelDragCancelled: () -> Unit = {},
    onDismissDrag: ((Float, Float) -> Unit)? = null,
    onDismissCancelled: () -> Unit = {}
): Modifier = pointerInput(zoomed, details, video, adjustments) {
    if (zoomed) return@pointerInput
    awaitEachGesture {
        val down = awaitFirstDown(requireUnconsumed = false)
        if (size.width == 0 || size.height == 0) return@awaitEachGesture
        val action = viewerSwipe(down.position.x / size.width, video, details) ?: return@awaitEachGesture
        var vertical = false
        var startLevel = 0f
        var distance = 0f
        var panelDragging = false
        var dismissDragging = false
        try {
            while (true) {
                val event = awaitPointerEvent(PointerEventPass.Initial)
                if (event.changes.any { it.id != down.id && it.pressed }) return@awaitEachGesture
                val change = event.changes.firstOrNull { it.id == down.id } ?: return@awaitEachGesture
                if (!change.pressed) break
                if (change.isConsumed) return@awaitEachGesture
                val delta = change.position - down.position
                if (!vertical) {
                    val slop = viewConfiguration.touchSlop
                    if (abs(delta.x) > slop && abs(delta.x) >= abs(delta.y)) return@awaitEachGesture
                    if (abs(delta.y) <= slop) continue
                    vertical = true
                    if (action != ViewerSwipe.NAVIGATE) {
                        startLevel = adjustments.level(action)
                    } else if (!details && delta.y > 0f && onDismissDrag != null) {
                        dismissDragging = true
                    } else {
                        panelDragging = if (details) delta.y > 0f else delta.y < 0f
                    }
                }
                change.consume()
                distance = delta.y
                if (action == ViewerSwipe.NAVIGATE) {
                    if (dismissDragging) onDismissDrag?.invoke(delta.x, distance.coerceAtLeast(0f))
                    else if (panelDragging) onPanelDrag(distance)
                } else {
                    val level = adjustments.apply(action, startLevel - distance / (size.height * .65f))
                    if (action == ViewerSwipe.VOLUME && level > startLevel) VideoPlaybackKeys.unmute?.invoke()
                    onLevel(action, level)
                }
            }
            if (dismissDragging) {
                if (distance >= maxOf(75.dp.toPx(), size.height * .13f)) {
                    dismissDragging = false
                    onNavigate(false)
                }
            } else if (vertical && action == ViewerSwipe.NAVIGATE && abs(distance) >= 60.dp.toPx() &&
                (!panelDragging || if (details) distance > 0f else distance < 0f)) {
                panelDragging = false
                onNavigate(distance < 0)
            }
        } finally {
            if (panelDragging) onPanelDragCancelled()
            if (dismissDragging) onDismissCancelled()
        }
    }
}

internal class ViewerAdjustments(private val context: Context, private val window: Window?) {
    private val audio = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
    private val stream = AudioManager.STREAM_MUSIC
    private var previousBrightness: Float? = null

    fun level(action: ViewerSwipe): Float = when (action) {
        ViewerSwipe.BRIGHTNESS -> window?.attributes?.screenBrightness?.takeIf { it >= 0f }
            ?: (Settings.System.getInt(context.contentResolver, Settings.System.SCREEN_BRIGHTNESS, 128) / 255f).coerceIn(0f, 1f)
        ViewerSwipe.VOLUME -> {
            val min = audio.getStreamMinVolume(stream)
            val range = (audio.getStreamMaxVolume(stream) - min).coerceAtLeast(1)
            (audio.getStreamVolume(stream) - min).toFloat() / range
        }
        ViewerSwipe.NAVIGATE -> 0f
    }

    fun apply(action: ViewerSwipe, value: Float): Float {
        val fraction = value.coerceIn(0f, 1f)
        when (action) {
            ViewerSwipe.BRIGHTNESS -> window?.let {
                val params = it.attributes
                if (previousBrightness == null) previousBrightness = params.screenBrightness
                params.screenBrightness = fraction.coerceAtLeast(.02f)
                it.attributes = params
            }
            ViewerSwipe.VOLUME -> {
                val min = audio.getStreamMinVolume(stream)
                val range = audio.getStreamMaxVolume(stream) - min
                val target = min + (fraction * range).roundToInt()
                if (target != audio.getStreamVolume(stream)) {
                    try { audio.setStreamVolume(stream, target, 0) } catch (_: SecurityException) { }
                }
            }
            ViewerSwipe.NAVIGATE -> Unit
        }
        return level(action)
    }

    fun restoreBrightness() {
        val original = previousBrightness ?: return
        window?.let { it.attributes = it.attributes.apply { screenBrightness = original } }
        previousBrightness = null
    }
}
