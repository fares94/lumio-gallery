package com.lumio.gallery.ui.screens

import com.lumio.gallery.R
import androidx.compose.ui.res.stringResource
import android.view.WindowManager
import androidx.biometric.BiometricManager
import androidx.biometric.BiometricPrompt
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.SecureFlagPolicy
import androidx.core.content.ContextCompat
import androidx.fragment.app.FragmentActivity
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.lumio.gallery.data.PrivateVault
import com.lumio.gallery.data.VaultAccess
import com.lumio.gallery.data.VaultEntry
import com.lumio.gallery.ui.ScreenHeader
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import javax.crypto.Cipher

private fun promptBiometrics(
    activity: FragmentActivity, cipher: Cipher?, success: (Cipher?) -> Unit, failure: (String) -> Unit
) {
    val allowed = BiometricManager.Authenticators.BIOMETRIC_STRONG or
        if (cipher == null) BiometricManager.Authenticators.DEVICE_CREDENTIAL else 0
    if (BiometricManager.from(activity).canAuthenticate(allowed) != BiometricManager.BIOMETRIC_SUCCESS) {
        failure("Android authentication unavailable")
        return
    }
    val prompt = BiometricPrompt(activity, ContextCompat.getMainExecutor(activity),
        object : BiometricPrompt.AuthenticationCallback() {
            override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) {
                success(result.cryptoObject?.cipher)
            }
            override fun onAuthenticationError(errorCode: Int, errString: CharSequence) {
                failure(errString.toString())
            }
        })
    val info = BiometricPrompt.PromptInfo.Builder().setTitle(activity.getString(R.string.menu_private_album)).setAllowedAuthenticators(allowed)
    if (cipher == null) prompt.authenticate(info.build())
    else prompt.authenticate(info.setNegativeButtonText(activity.getString(R.string.label_cancel)).build(), BiometricPrompt.CryptoObject(cipher))
}

@Composable
internal fun VaultUnlockDialog(onClose: () -> Unit, onUnlocked: (PrivateVault) -> Unit) {
    val context = LocalContext.current
    val activity = context as? FragmentActivity
    val access = remember { VaultAccess(context) }
    val scope = rememberCoroutineScope()
    val create = !access.hasPin()
    var pin by remember { mutableStateOf("") }
    var confirmation by remember { mutableStateOf("") }
    var error by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }

    val lifecycle = LocalLifecycleOwner.current.lifecycle
    fun deliver(session: PrivateVault) {
        if (lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)) onUnlocked(session) else session.close()
    }
    LifecycleEventEffect(Lifecycle.Event.ON_STOP) {
        pin = ""; confirmation = ""
        onClose()
    }

    AlertDialog(
        onDismissRequest = { if (!busy) onClose() },
        properties = DialogProperties(securePolicy = SecureFlagPolicy.SecureOn),
        title = { Text(if (create) "Set private album PIN" else "Unlock private album") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (create) Text("Use 8–16 digits. You will need this PIN if device authentication changes.")
                PinField(pin, { pin = it }, "PIN")
                if (create) PinField(confirmation, { confirmation = it }, "Confirm PIN")
                if (!create && access.hasBiometrics() && activity != null) TextButton(enabled = !busy, onClick = {
                    busy = true
                    try {
                        promptBiometrics(activity, access.biometricCipher(), { cipher ->
                            try { deliver(access.openBiometrics(checkNotNull(cipher))) }
                            catch (_: Exception) { error = "Unlock with the album PIN"; busy = false }
                        }, { error = it; busy = false })
                    } catch (_: Exception) {
                        error = "Unlock with the album PIN"
                        busy = false
                    }
                }) { Text("Use fingerprint") }
                if (error.isNotBlank()) Text(error, color = MaterialTheme.colorScheme.error)
                if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
            }
        },
        confirmButton = {
            TextButton(enabled = !busy && pin.length >= 8 && (!create || pin == confirmation), onClick = {
                val value = pin
                pin = ""
                confirmation = ""
                busy = true
                scope.launch {
                    try { deliver(withContext(Dispatchers.IO) { access.unlock(value, create) }) }
                    catch (e: CancellationException) { throw e }
                    catch (e: Exception) { error = e.message ?: "Album unlock failed" }
                    finally { busy = false }
                }
            }) { Text(if (create) "Set PIN" else "Unlock") }
        },
        dismissButton = { TextButton(enabled = !busy, onClick = onClose) { Text(stringResource(R.string.label_cancel)) } }
    )
}

@Composable
private fun PinField(value: String, update: (String) -> Unit, label: String) {
    OutlinedTextField(
        value, { update(it.filter { digit -> digit in '0'..'9' }.take(16)) },
        label = { Text(label) }, singleLine = true, visualTransformation = PasswordVisualTransformation(),
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword)
    )
}

@Composable
fun PrivateAlbumScreen(onBack: () -> Unit, onChanged: () -> Unit) {
    val context = LocalContext.current
    val activity = context as? FragmentActivity
    val access = remember { VaultAccess(context) }
    val scope = rememberCoroutineScope()
    var vault by remember { mutableStateOf<PrivateVault?>(null) }
    var entries by remember { mutableStateOf(emptyList<VaultEntry>()) }
    var hasLegacy by remember { mutableStateOf(PrivateVault.hasLegacyEntries(context)) }
    var unlocking by remember { mutableStateOf(false) }
    var changePin by remember { mutableStateOf(false) }
    var selected by remember { mutableStateOf<VaultEntry?>(null) }
    var busy by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf("") }
    var bioEnabled by remember { mutableStateOf(access.hasBiometrics()) }

    fun lock() {
        vault?.close()
        vault = null
        entries = emptyList()
        selected = null
        changePin = false
    }
    fun load(session: PrivateVault) {
        busy = true
        scope.launch {
            try {
                val (legacy, items) = withContext(Dispatchers.IO) { session.migrateLegacy() to session.list() }
                if (vault === session) {
                    hasLegacy = legacy > 0
                    entries = items
                    message = if (hasLegacy) "Authenticate with the previous device lock to move the remaining encrypted files." else ""
                }
            } catch (e: CancellationException) { throw e }
            catch (_: Exception) { if (vault === session) message = "The encrypted album could not be opened." }
            finally { busy = false }
        }
    }

    DisposableEffect(activity) {
        activity?.window?.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        onDispose {
            vault?.close()
            activity?.window?.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)
        }
    }
    LifecycleEventEffect(Lifecycle.Event.ON_STOP) { lock() }

    val session = vault
    Column(Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding()) {
        ScreenHeader("Private album", if (session == null) "Locked" else "${entries.size} encrypted items", onBack)
        if (message.isNotEmpty()) Text(message, Modifier.padding(16.dp))
        if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
        if (session == null) Button(enabled = !busy, onClick = { unlocking = true }, modifier = Modifier.padding(16.dp)) { Text(stringResource(R.string.label_private_unlock)) }
        if (hasLegacy && activity != null) TextButton(enabled = !busy, onClick = {
            promptBiometrics(activity, null, {
                val live = vault
                if (live != null) load(live) else unlocking = true
            }, { message = it })
        }) { Text("Authenticate previous device lock") }

        if (session != null) {
            Row(Modifier.padding(horizontal = 8.dp)) {
                TextButton(enabled = !busy, onClick = { changePin = true }) { Text(stringResource(R.string.label_private_change_pin)) }
                TextButton(enabled = !busy && activity != null, onClick = {
                    if (bioEnabled) {
                        runCatching { access.disableBiometrics() }.onSuccess { bioEnabled = false }
                            .onFailure { message = "Could not remove fingerprint access" }
                    } else if (activity != null) {
                        try {
                            promptBiometrics(activity, access.enrollmentCipher(), { cipher ->
                                runCatching { access.enableBiometrics(session, checkNotNull(cipher)) }
                                    .onSuccess { bioEnabled = true }.onFailure { message = "Could not enable fingerprint access" }
                            }, { message = it })
                        } catch (_: Exception) { message = "Fingerprint access unavailable" }
                    }
                }) { Text(if (bioEnabled) "Disable fingerprint" else "Enable fingerprint") }
                TextButton(onClick = { lock() }) { Text(stringResource(R.string.label_private_lock)) }
            }
            LazyColumn(contentPadding = PaddingValues(16.dp)) {
                items(entries, key = { it.id }) { entry ->
                    ListItem(headlineContent = { Text(entry.name) }, supportingContent = { Text(entry.mime) },
                        modifier = Modifier.clickable(enabled = !busy) { selected = entry })
                }
            }
        }
    }
    if (unlocking) VaultUnlockDialog({ unlocking = false }) {
        unlocking = false
        vault = it
        load(it)
    }
    if (changePin && session != null) ChangeVaultPin(access) { changePin = false }

    val entry = selected
    if (entry != null && session != null) {
        val image by produceState<android.graphics.Bitmap?>(null, entry) {
            if (entry.mime.startsWith("image/")) value = withContext(Dispatchers.IO) { runCatching { session.image(entry) }.getOrNull() }
        }
        AlertDialog(
            onDismissRequest = { if (!busy) selected = null }, title = { Text(entry.name) },
            text = { image?.let { Image(it.asImageBitmap(), null, Modifier.fillMaxWidth().heightIn(max = 320.dp), contentScale = ContentScale.Fit) } },
            confirmButton = {
                TextButton(enabled = !busy, onClick = {
                    busy = true
                    scope.launch {
                        try {
                            withContext(Dispatchers.IO) { session.restore(entry) }
                            entries = entries.filter { it.id != entry.id }
                            selected = null
                            onChanged()
                            message = "Restored to Lumio folder"
                        } catch (e: CancellationException) { throw e }
                        catch (_: Exception) { message = "Restore failed; unlock again if needed" }
                        finally { busy = false }
                    }
                }) { Text(stringResource(R.string.label_restore)) }
            },
            dismissButton = { TextButton(enabled = !busy, onClick = { selected = null }) { Text(stringResource(R.string.label_close)) } }
        )
    }
}

@Composable
private fun ChangeVaultPin(access: VaultAccess, onClose: () -> Unit) {
    val scope = rememberCoroutineScope()
    var old by remember { mutableStateOf("") }
    var replacement by remember { mutableStateOf("") }
    var confirmation by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = { if (!busy) onClose() },
        properties = DialogProperties(securePolicy = SecureFlagPolicy.SecureOn),
        title = { Text(stringResource(R.string.label_private_change_pin)) },
        text = { Column {
            PinField(old, { old = it }, "Current PIN")
            PinField(replacement, { replacement = it }, "New PIN")
            PinField(confirmation, { confirmation = it }, "Confirm new PIN")
            if (message.isNotBlank()) Text(message, color = MaterialTheme.colorScheme.error)
        } },
        confirmButton = {
            TextButton(enabled = !busy && old.length >= 8 && replacement.length >= 8 && replacement == confirmation, onClick = {
                val current = old
                val next = replacement
                old = ""; replacement = ""; confirmation = ""
                busy = true
                scope.launch {
                    try { withContext(Dispatchers.IO) { access.change(current, next) }; onClose() }
                    catch (e: CancellationException) { throw e }
                    catch (e: Exception) { message = e.message ?: "Could not change PIN" }
                    finally { busy = false }
                }
            }) { Text("Save PIN") }
        },
        dismissButton = { TextButton(enabled = !busy, onClick = onClose) { Text(stringResource(R.string.label_cancel)) } }
    )
}
