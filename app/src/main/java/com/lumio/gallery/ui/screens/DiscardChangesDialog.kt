package com.lumio.gallery.ui.screens

import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import com.lumio.gallery.R

@Composable
internal fun DiscardChangesDialog(onCancel: () -> Unit, onDiscard: () -> Unit) {
    AlertDialog(
        onDismissRequest = onCancel,
        title = { Text(stringResource(R.string.discard_title)) },
        text = { Text(stringResource(R.string.discard_message)) },
        dismissButton = { TextButton(onClick = onCancel) { Text(stringResource(R.string.discard_cancel)) } },
        confirmButton = { Button(onClick = onDiscard) { Text(stringResource(R.string.discard_confirm)) } }
    )
}
