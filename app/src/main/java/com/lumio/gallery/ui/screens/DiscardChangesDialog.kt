package com.lumio.gallery.ui.screens

import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable

@Composable
internal fun DiscardChangesDialog(onCancel: () -> Unit, onDiscard: () -> Unit) {
    AlertDialog(
        onDismissRequest = onCancel,
        title = { Text("Discard changes?") },
        text = { Text("Are you sure you want to discard your changes?") },
        dismissButton = { TextButton(onClick = onCancel) { Text("Cancel") } },
        confirmButton = { TextButton(onClick = onDiscard) { Text("Discard") } }
    )
}
