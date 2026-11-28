package com.lumio.gallery.ui.screens

import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable

@Composable
internal fun DeleteMediaDialog(onCancel: () -> Unit, onDelete: () -> Unit) {
    AlertDialog(
        onDismissRequest = onCancel,
        title = { Text("Delete?") },
        text = { Text("Are you sure you want to delete?") },
        dismissButton = { TextButton(onClick = onCancel) { Text("Cancel") } },
        confirmButton = { TextButton(onClick = onDelete) { Text("Delete") } }
    )
}
