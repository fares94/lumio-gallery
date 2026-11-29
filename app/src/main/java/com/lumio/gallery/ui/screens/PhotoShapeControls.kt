package com.lumio.gallery.ui.screens

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.lumio.gallery.R
import com.lumio.gallery.data.PhotoShape
import com.lumio.gallery.data.PhotoShapeLayout
import com.lumio.gallery.data.PhotoShapeOverlay
import com.lumio.gallery.data.PhotoOverlayTransform
import kotlin.math.roundToInt

private fun PhotoShape.label() = when (this) {
    PhotoShape.STAR -> R.string.photo_shape_star
    PhotoShape.CLOUD -> R.string.photo_shape_cloud
    PhotoShape.SQUARE -> R.string.photo_shape_square
    PhotoShape.ROUNDED_RECTANGLE -> R.string.photo_shape_rounded_rectangle
    PhotoShape.SPEECH_BUBBLE -> R.string.photo_shape_speech_bubble
    PhotoShape.CIRCLE -> R.string.photo_shape_circle
}

private val presets = listOf(
    0xffffffff.toInt() to R.string.photo_shape_white,
    0xffffe17d.toInt() to R.string.photo_shape_yellow,
    0xffa9d7ff.toInt() to R.string.photo_shape_light_blue,
    0xffbde9ac.toInt() to R.string.photo_shape_light_green
)

@Composable
internal fun PhotoShapeControls(
    shapes: List<PhotoShapeOverlay>, selected: PhotoShapeOverlay?, enabled: Boolean,
    onAdd: (PhotoShape) -> Unit, onSelect: (Long) -> Unit, onDelete: () -> Unit,
    onColor: (Int) -> Unit, onCustomColor: () -> Unit, onOpacity: (Float) -> Unit,
    onOpacityFinished: () -> Unit
) {
    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        PhotoShape.entries.forEach { shape ->
            val label = stringResource(shape.label())
            val color = MaterialTheme.colorScheme.primary.toArgb()
            val icon = remember(shape, color) {
                PhotoShapeLayout(PhotoShapeOverlay(0, shape, PhotoOverlayTransform(.5f, .5f, .84f), color), 100f, 100f)
            }
            FilterChip(
                selected = false, onClick = { onAdd(shape) }, enabled = enabled,
                label = { Text(label) },
                leadingIcon = {
                    Canvas(Modifier.size(22.dp)) {
                        drawIntoCanvas { wrapped ->
                            val canvas = wrapped.nativeCanvas
                            canvas.save()
                            canvas.scale(size.width / 100f, size.height / 100f)
                            icon.draw(canvas)
                            canvas.restore()
                        }
                    }
                }
            )
        }
    }
    if (selected == null) return
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Row(Modifier.weight(1f).horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            shapes.forEachIndexed { index, shape ->
                FilterChip(
                    selected = shape.id == selected.id, onClick = { onSelect(shape.id) }, enabled = enabled,
                    label = { Text(stringResource(R.string.photo_shape_layer, index + 1, stringResource(shape.shape.label()))) }
                )
            }
        }
        IconButton(onClick = onDelete, enabled = enabled) {
            Icon(Icons.Outlined.Delete, stringResource(R.string.photo_shape_delete))
        }
    }
    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        presets.forEach { (color, res) ->
            FilterChip(
                selected = selected.fill == color, onClick = { onColor(color) }, enabled = enabled,
                label = { Text(stringResource(res)) },
                leadingIcon = {
                    Box(Modifier.size(14.dp).background(Color(color), CircleShape)
                        .border(1.dp, MaterialTheme.colorScheme.outline, CircleShape))
                }
            )
        }
        TextButton(onClick = onCustomColor, enabled = enabled) { Text(stringResource(R.string.photo_shape_custom_color)) }
    }
    val opacityLabel = stringResource(R.string.photo_shape_opacity)
    Text(stringResource(R.string.photo_shape_opacity_percent, (selected.opacity * 100).roundToInt()))
    Slider(
        selected.opacity, onOpacity, enabled = enabled, onValueChangeFinished = onOpacityFinished,
        modifier = Modifier.semantics { contentDescription = opacityLabel }
    )
}
