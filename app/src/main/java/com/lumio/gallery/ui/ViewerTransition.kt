package com.lumio.gallery.ui

import android.animation.ValueAnimator
import android.graphics.Bitmap
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.ExperimentalSharedTransitionApi
import androidx.compose.animation.SharedTransitionScope
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.AbsoluteAlignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import com.lumio.gallery.data.MediaItem
import com.lumio.gallery.ui.screens.ViewerScreen
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

internal data class ViewerTileKey(val grid: String, val mediaId: Long)
internal data class ViewerTile(val key: ViewerTileKey, val bounds: Rect, val bitmap: Bitmap)
internal class ViewerTileSlot {
    var bounds: Rect? = null
    var bitmap: Bitmap? = null
}

internal class ViewerTiles {
    private val slots = mutableMapOf<ViewerTileKey, ViewerTileSlot>()
    var hidden by mutableStateOf<ViewerTileKey?>(null)

    fun attach(key: ViewerTileKey, slot: ViewerTileSlot) { slots[key] = slot }
    fun detach(key: ViewerTileKey, slot: ViewerTileSlot) {
        if (slots[key] === slot) slots.remove(key)
    }
    fun visible(key: ViewerTileKey): ViewerTile? {
        val slot = slots[key] ?: return null
        val bounds = slot.bounds ?: return null
        val bitmap = slot.bitmap?.takeUnless { it.isRecycled } ?: return null
        return ViewerTile(key, bounds, bitmap)
    }
}

internal val LocalViewerTiles = staticCompositionLocalOf<ViewerTiles?> { null }
internal val LocalViewerGrid = staticCompositionLocalOf<String?> { null }

@Composable
internal fun Modifier.viewerTile(mediaId: Long, bitmap: Bitmap?): Modifier {
    val tiles = LocalViewerTiles.current ?: return this
    val grid = LocalViewerGrid.current ?: return this
    val key = remember(grid, mediaId) { ViewerTileKey(grid, mediaId) }
    val slot = remember(tiles, key) { ViewerTileSlot() }
    SideEffect { slot.bitmap = bitmap }
    DisposableEffect(tiles, key, slot) {
        tiles.attach(key, slot)
        onDispose { tiles.detach(key, slot) }
    }
    return onGloballyPositioned { coordinates ->
        val bounds = coordinates.boundsInRoot()
        // A clipped or disposed tile cannot provide an honest destination rectangle.
        slot.bounds = bounds.takeIf {
            it.width >= coordinates.size.width - 2 && it.height >= coordinates.size.height - 2 &&
                it.width > 0 && it.height > 0
        }
    }.graphicsLayer { alpha = if (tiles.hidden == key) 0f else 1f }
}

internal class ViewerSession(
    val grid: String, val source: String, val openingTile: ViewerTile?, item: MediaItem
) {
    var item = item
    var entered = false
}

private const val FlightDuration = 240
internal data class ViewerFlight(val tile: ViewerTile, val from: Rect, val to: Rect)

internal fun fitViewerBounds(container: Rect, aspect: Float): Rect {
    if (container.width <= 0 || container.height <= 0 || aspect <= 0 || !aspect.isFinite()) return container
    val w = minOf(container.width, container.height * aspect)
    val h = w / aspect
    return Rect(container.center.x - w / 2, container.center.y - h / 2,
        container.center.x + w / 2, container.center.y + h / 2)
}

private fun viewerDragScale(distance: Float, height: Int) =
    (1f - distance / height.coerceAtLeast(1) * .54f).coerceIn(.62f, 1f)

private fun movedBounds(bounds: Rect, size: IntSize, scale: Float, offset: Offset): Rect {
    val center = Offset(size.width / 2f, size.height / 2f)
    val top = center + (bounds.topLeft - center) * scale + offset
    return Rect(top, androidx.compose.ui.geometry.Size(bounds.width * scale, bounds.height * scale))
}

@OptIn(ExperimentalSharedTransitionApi::class, ExperimentalLayoutApi::class)
@Composable
internal fun SharedTransitionScope.GalleryViewerOverlay(
    session: ViewerSession, tiles: ViewerTiles, vm: GalleryViewModel, onEdit: (MediaItem) -> Unit, onClose: () -> Unit
) {
    val coroutine = rememberCoroutineScope()
    val animations = remember { ValueAnimator.areAnimatorsEnabled() }
    val startingItem = remember { session.item }
    var size by remember { mutableStateOf(IntSize.Zero) }
    val density = LocalDensity.current
    val direction = LocalLayoutDirection.current
    val insets = WindowInsets.systemBarsIgnoringVisibility.union(WindowInsets.displayCutout)
    var flight by remember { mutableStateOf<ViewerFlight?>(null) }
    var progress by remember { mutableFloatStateOf(if (session.entered || !animations) 1f else 0f) }
    var closing by remember { mutableStateOf(false) }
    var drag by remember { mutableStateOf(Offset.Zero) }
    var cancelDrag by remember { mutableStateOf<Job?>(null) }

    fun tileFor(item: MediaItem): ViewerTile? = tiles.visible(ViewerTileKey(session.grid, item.id))
    fun mediaBounds(item: MediaItem, bitmap: Bitmap): Rect {
        val area = if (item.isVideo) Rect(
            insets.getLeft(density, direction).toFloat(), insets.getTop(density).toFloat(),
            size.width - insets.getRight(density, direction).toFloat(), size.height - insets.getBottom(density).toFloat()
        ) else Rect(0f, 0f, size.width.toFloat(), size.height.toFloat())
        return fitViewerBounds(area, bitmap.width.toFloat() / bitmap.height)
    }

    suspend fun play(from: Float, to: Float, anchor: ViewerFlight?) {
        flight = anchor
        tiles.hidden = anchor?.tile?.key
        try {
            // Lay out both the bitmap's starting rectangle and the viewer before advancing.
            if (anchor != null) withFrameNanos {}
            animate(from, to, animationSpec = tween(FlightDuration + 40)) { value, _ -> progress = value }
        } finally {
            if (tiles.hidden == anchor?.tile?.key) tiles.hidden = null
            flight = null
        }
    }

    LaunchedEffect(size) {
        if (size == IntSize.Zero || session.entered) return@LaunchedEffect
        if (animations) {
            val tile = session.openingTile
            play(0f, 1f, tile?.let { ViewerFlight(it, it.bounds, mediaBounds(startingItem, it.bitmap)) })
        }
        session.entered = true
    }

    fun close() {
        if (closing) return
        if (!animations || !session.entered) {
            onClose()
            return
        }
        closing = true
        cancelDrag?.cancel()
        val item = session.item
        val tile = tileFor(item)
        val anchor = tile?.let {
            ViewerFlight(it, movedBounds(mediaBounds(item, it.bitmap), size, viewerDragScale(drag.y, size.height), drag), it.bounds)
        }
        coroutine.launch {
            play(1f, 0f, anchor)
            onClose()
        }
    }

    Box(Modifier.fillMaxSize().onSizeChanged { size = it }) {
        Box(Modifier.matchParentSize().graphicsLayer {
            alpha = progress * (1f - drag.y / (size.height.coerceAtLeast(1) * .52f)).coerceIn(0f, 1f)
        }.background(Color.Black))
        Box(Modifier.matchParentSize().graphicsLayer {
            val draggedScale = viewerDragScale(drag.y, size.height)
            val scale = if (flight != null) draggedScale else draggedScale * (.93f + .07f * progress)
            scaleX = scale
            scaleY = scale
            translationX = drag.x
            translationY = drag.y
            alpha = if (flight != null) ((progress - .55f) / .45f).coerceIn(0f, 1f) else progress
        }) {
            ViewerScreen(vm, session.source, startingItem.id, onEdit, ::close,
                transparentBackground = true,
                thumbnail = { item -> (tileFor(item) ?: session.openingTile?.takeIf { it.key.mediaId == item.id })?.bitmap },
                onMediaChanged = { session.item = it },
                onDismissDrag = { x, y ->
                    if (!closing && session.entered && animations) {
                        cancelDrag?.cancel()
                        drag = Offset(x * .40f, y.coerceAtLeast(0f))
                    }
                },
                onDismissCancelled = {
                    if (!closing && drag != Offset.Zero) {
                        cancelDrag?.cancel()
                        val from = drag
                        cancelDrag = coroutine.launch {
                            animate(1f, 0f, animationSpec = spring()) { value, _ -> drag = from * value.coerceIn(0f, 1f) }
                        }
                    }
                }
            )
        }
        flight?.let { ViewerFlyingImage(it) }
        if (closing || (animations && progress == 0f)) {
            Box(Modifier.matchParentSize().pointerInput(Unit) { detectTapGestures {} })
        }
    }
}

@OptIn(ExperimentalSharedTransitionApi::class)
@Composable
internal fun SharedTransitionScope.ViewerFlyingImage(flight: ViewerFlight) {
    var arrived by remember(flight) { mutableStateOf(false) }
    val density = LocalDensity.current
    val image = remember(flight.tile.bitmap) { flight.tile.bitmap.asImageBitmap() }
    LaunchedEffect(flight) {
        withFrameNanos {}
        arrived = true
    }
    AnimatedContent(
        arrived,
        modifier = Modifier.fillMaxSize(),
        transitionSpec = { fadeIn(tween(FlightDuration)) togetherWith fadeOut(tween(FlightDuration)) },
        label = "viewer image"
    ) { atDestination ->
        val rect = if (atDestination) flight.to else flight.from
        Box(Modifier.fillMaxSize(), contentAlignment = AbsoluteAlignment.TopLeft) {
            Image(
                image, null,
                Modifier.absoluteOffset { IntOffset(rect.left.roundToInt(), rect.top.roundToInt()) }
                    .sharedBounds(rememberSharedContentState(flight), this@AnimatedContent,
                        enter = fadeIn(tween(FlightDuration)), exit = fadeOut(tween(FlightDuration)),
                        boundsTransform = { _, _ -> tween(FlightDuration) },
                        resizeMode = SharedTransitionScope.ResizeMode.RemeasureToBounds)
                    .size(with(density) { rect.width.toDp() }, with(density) { rect.height.toDp() }),
                contentScale = ContentScale.Crop
            )
        }
    }
}
