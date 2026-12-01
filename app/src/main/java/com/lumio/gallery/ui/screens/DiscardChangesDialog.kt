package com.lumio.gallery.ui.screens

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import com.lumio.gallery.R

@Composable
internal fun DiscardChangesDialog(onCancel: () -> Unit, onDiscard: () -> Unit) {
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val progress = remember { Animatable(0f) }
    val discard by rememberUpdatedState(onDiscard)
    var accessibleConfirmation by remember { mutableStateOf(false) }

    LaunchedEffect(pressed, accessibleConfirmation) {
        progress.snapTo(0f)
        if (pressed && !accessibleConfirmation) {
            progress.animateTo(1f, tween(durationMillis = 900, easing = LinearEasing))
            discard()
        }
    }

    AlertDialog(
        onDismissRequest = onCancel,
        title = { Text(stringResource(R.string.discard_title)) },
        text = if (accessibleConfirmation) null else {
            {
                Column {
                    Text(stringResource(R.string.discard_instruction))
                    LinearProgressIndicator(progress = { progress.value }, modifier = Modifier.fillMaxWidth())
                    TextButton(onClick = { accessibleConfirmation = true }) {
                        Text(stringResource(R.string.discard_alternative))
                    }
                }
            }
        },
        dismissButton = { TextButton(onClick = onCancel) { Text(stringResource(R.string.discard_cancel)) } },
        confirmButton = {
            if (accessibleConfirmation) {
                Button(onClick = onDiscard) { Text(stringResource(R.string.discard_confirm)) }
            } else {
                Button(onClick = { accessibleConfirmation = true }, interactionSource = interaction) {
                    Text(stringResource(R.string.discard_hold))
                }
            }
        }
    )
}
