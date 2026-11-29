package com.lumio.gallery.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.lumio.gallery.R
import com.lumio.gallery.data.MediaItem

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
internal fun DeleteMediaSheet(
    items: List<MediaItem>, permanent: Boolean = false, onCancel: () -> Unit, onDelete: () -> Unit
) {
    var submitted by remember(items, permanent) { mutableStateOf(false) }
    val videos = remember(items) { items.count { it.isVideo } }
    val kind = when {
        videos == 0 -> R.plurals.delete_photos
        videos == items.size -> R.plurals.delete_videos
        else -> R.plurals.delete_mixed
    }
    val target = pluralStringResource(kind, items.size, items.size)
    ModalBottomSheet(
        onDismissRequest = onCancel,
        shape = MaterialTheme.shapes.extraLarge.copy(bottomStart = androidx.compose.foundation.shape.CornerSize(0.dp),
            bottomEnd = androidx.compose.foundation.shape.CornerSize(0.dp)),
        contentWindowInsets = { WindowInsets(0, 0, 0, 0) }
    ) {
        Column(
            Modifier.fillMaxWidth().navigationBarsPadding().padding(start = 24.dp, end = 24.dp, bottom = 18.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Text(
                stringResource(if (permanent) R.string.delete_permanent_title else R.string.delete_recycle_title, target),
                style = MaterialTheme.typography.titleLarge
            )
            Text(stringResource(if (permanent) R.string.delete_permanent_description else R.string.delete_recycle_description))
            FlowRow(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp, androidx.compose.ui.Alignment.End),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                TextButton(onClick = onCancel) { Text(stringResource(R.string.delete_cancel)) }
                Button(
                    enabled = !submitted,
                    onClick = {
                        if (!submitted) {
                            submitted = true
                            onDelete()
                        }
                    },
                    colors = if (permanent) ButtonDefaults.buttonColors(
                        containerColor = MaterialTheme.colorScheme.error,
                        contentColor = MaterialTheme.colorScheme.onError
                    ) else ButtonDefaults.buttonColors()
                ) {
                    Text(stringResource(if (permanent) R.string.delete_permanent_action else R.string.delete_recycle_action))
                }
            }
        }
    }
}
