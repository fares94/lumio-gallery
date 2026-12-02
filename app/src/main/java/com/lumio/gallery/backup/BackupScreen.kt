package com.lumio.gallery.backup

import android.Manifest
import android.app.Activity
import android.content.*
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.net.Uri
import android.os.Build
import android.os.CancellationSignal
import android.os.storage.StorageManager
import android.os.storage.StorageVolume
import android.provider.MediaStore
import android.util.LruCache
import android.util.Size
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.material3.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.FileDownload
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.History
import androidx.compose.material.icons.rounded.Usb
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.lumio.gallery.R
import com.lumio.gallery.ui.ScreenHeader
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import kotlinx.coroutines.*
import kotlin.coroutines.resume
import org.json.JSONArray
import java.text.DateFormat
import java.util.Date
import java.util.Locale

private fun sizeStr(ctx: Context, n: Long?): String {
    if (n == null) return ctx.getString(R.string.backup_unavailable)
    return when {
        n >= 1_000_000_000 -> String.format(Locale.US, "%.2f GB", n / 1e9)
        n >= 1_000_000 -> String.format(Locale.US, "%.1f MB", n / 1e6)
        n >= 1000 -> String.format(Locale.US, "%.1f KB", n / 1e3)
        else -> "$n B"
    }
}
private fun dateStr(ctx: Context, n: Long) = if (n > 0) DateFormat.getDateTimeInstance().format(Date(n)) else ctx.getString(R.string.backup_never)
private fun permissions(video: Boolean): Array<String> {
    val p = mutableListOf<String>()
    if (Build.VERSION.SDK_INT >= 33) {
        p += Manifest.permission.READ_MEDIA_IMAGES
        if (video) p += Manifest.permission.READ_MEDIA_VIDEO
        if (Build.VERSION.SDK_INT >= 34) p += Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED
    } else p += Manifest.permission.READ_EXTERNAL_STORAGE
    p += Manifest.permission.ACCESS_MEDIA_LOCATION
    return p.toTypedArray()
}
fun mediaGranted(c: Context, video: Boolean): Boolean = permissions(video).filter { it != Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED }.all { c.checkSelfPermission(it) == PackageManager.PERMISSION_GRANTED }
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun BackupScreen(onBack: () -> Unit) {
    val ctx = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val thumbnails = remember { ThumbnailCache() }
    val accent = MaterialTheme.colorScheme.primary
    val e = remember { BackupEngine(ctx) }
    val prefs = e.prefs
    val scope = rememberCoroutineScope()
    var videos by remember { mutableStateOf(prefs.getBoolean("videos", false)) }
    var screenshots by remember { mutableStateOf(prefs.getBoolean("screenshots", false)) }
    var organize by remember { mutableStateOf(prefs.getBoolean("organize", true)) }
    var auto by remember { mutableStateOf(prefs.getBoolean("auto", true)) }
    var reminder by remember { mutableIntStateOf(prefs.getInt("reminder", 0)) }
    var foreground by remember { mutableStateOf(lifecycleOwner.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) }
    var screen by rememberSaveable { mutableStateOf(if (Transfer.busy.value) "progress" else "home") }
    var drive by remember { mutableStateOf<Drive?>(null) }
    var stats by remember { mutableStateOf<Stats?>(null) }
    var refresh by remember { mutableIntStateOf(0) }
    var driveRefresh by remember { mutableIntStateOf(-1) }
    var loading by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var pendingBackup by rememberSaveable { mutableStateOf<ArrayList<Uri>?>(null) }
    var files by remember { mutableStateOf(emptyList<Media>()) }
    var verified by remember { mutableStateOf(emptyList<Verified>()) }
    var selected by remember { mutableStateOf(emptySet<Uri>()) }
    var deletionRequested by rememberSaveable { mutableStateOf(arrayListOf<Uri>()) }
    val busy by Transfer.busy.collectAsState()
    var autoSeen by rememberSaveable { mutableStateOf<String?>(null) }
    val notificationPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {}
    fun requestBackupNotifications() {
        if (Build.VERSION.SDK_INT >= 33 &&
            ctx.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) notificationPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
    }
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { refresh++ }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri != null) scope.launch {
            try {
                withContext(Dispatchers.IO) { e.authorize(uri) }
                autoSeen = null
                refresh++
                if (auto) requestBackupNotifications()
            } catch (ex: CancellationException) {
                throw ex
            } catch (ex: Exception) {
                error = ex.message
            }
        }
    }
    val deleteLauncher = rememberLauncherForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) { result ->
        scope.launch {
            val remaining = withContext(Dispatchers.IO) { runCatching { e.phone(true).map { it.uri }.toSet() }.getOrNull() }
            error = if (result.resultCode != Activity.RESULT_OK) ctx.getString(R.string.backup_delete_cancelled) else if (remaining == null) ctx.getString(R.string.backup_delete_unknown) else ctx.getString(R.string.backup_deleted_count, deletionRequested.count { it !in remaining }, deletionRequested.size)
            deletionRequested = arrayListOf(); screen = "home"; refresh++
        }
    }
    fun start(mode: String, approved: Boolean = false, documents: List<Uri> = emptyList()) {
        if (busy || loading) return
        if (drive == null) {
            if (mode == "manual") error = ctx.getString(R.string.backup_select_writable)
            return
        }
        val backup = mode == "sync" || mode == "manual"
        if (backup && drive?.writable != true) { error = ctx.getString(R.string.backup_selected_read_only); return }
        if (mode != "manual" && !mediaGranted(ctx, videos || mode != "sync")) { permission.launch(permissions(videos || mode != "sync")); return }
        if (backup && battery(ctx) in 0..29 && !approved) { pendingBackup = ArrayList(documents); return }
        val request = Intent(ctx, TransferService::class.java).putExtra("mode", mode).putExtra("approved", approved)
        if (documents.isNotEmpty()) {
            request.clipData = ClipData.newRawUri("Selected files", documents.first()).apply {
                documents.drop(1).forEach { addItem(ClipData.Item(it)) }
            }
            request.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        screen = "progress"
        runCatching { ctx.startForegroundService(request) }.onFailure { error = it.message; screen = "home" }
    }
    val filePicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        if (uris.isNotEmpty()) start("manual", documents = uris.distinct())
    }
    val folderPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri != null) start("manual", documents = listOf(uri))
    }
    fun browse(delete: Boolean) {
        if (!mediaGranted(ctx, true)) { permission.launch(permissions(true)); return }
        screen = if (delete) "delete" else "restore"
    }
    LaunchedEffect(screen) {
        if (screen != "delete" && screen != "restore") return@LaunchedEffect
        loading = true
        files = emptyList()
        selected = emptySet()
        thumbnails.evictAll()
        try {
            if (screen == "delete") {
                verified = withContext(Dispatchers.IO) { e.eligible(true) { ensureActive() } }
                files = verified.map { it.phone }
            } else {
                files = withContext(Dispatchers.IO) { e.usb(checkpoint = { ensureActive() }) }
            }
        } catch (ex: CancellationException) {
            throw ex
        } catch (ex: Exception) {
            error = ex.message
            screen = "home"
        } finally {
            loading = false
        }
    }
    DisposableEffect(ctx, lifecycleOwner) {
        val storage = ctx.getSystemService(StorageManager::class.java)
        val volumes = object : StorageManager.StorageVolumeCallback() {
            override fun onStateChanged(volume: StorageVolume) {
                if (volume.isRemovable) refresh++
            }
        }
        val lifecycle = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_RESUME -> {
                    foreground = true
                    refresh++
                }
                Lifecycle.Event.ON_PAUSE -> foreground = false
                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(lifecycle)
        storage.registerStorageVolumeCallback(ctx.mainExecutor, volumes)
        onDispose {
            storage.unregisterStorageVolumeCallback(volumes)
            lifecycleOwner.lifecycle.removeObserver(lifecycle)
            thumbnails.evictAll()
        }
    }
    LaunchedEffect(refresh, foreground, busy) {
        if (!foreground || busy) return@LaunchedEffect
        drive = withContext(Dispatchers.IO) {
            runCatching { e.selectConnected() }.getOrNull()
        }
        driveRefresh = refresh
        if (drive == null) autoSeen = null
    }
    LaunchedEffect(refresh, driveRefresh, drive, screen, videos, screenshots, foreground, auto, busy) {
        val target = drive
        if (!foreground || busy || driveRefresh != refresh || screen != "home" || target == null || !mediaGranted(ctx, videos)) {
            stats = null
            return@LaunchedEffect
        }
        if (auto && target.writable && autoSeen != e.tree.toString()) {
            autoSeen = e.tree.toString()
            if (battery(ctx) !in 0..29) { start("sync"); return@LaunchedEffect }
            pendingBackup = arrayListOf()
        }
        stats = null
        stats = withContext(Dispatchers.IO) {
            try {
                e.stats { ensureActive() }
            } catch (ex: CancellationException) {
                throw ex
            } catch (_: Exception) {
                null
            }
        }
    }
    BackHandler(screen != "home") { screen = "home" }
    Column(Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding()) {
        ScreenHeader(
            title = stringResource(when (screen) {
                "home" -> R.string.backup_title
                "settings" -> R.string.menu_settings
                "history" -> R.string.backup_history
                "delete" -> R.string.backup_free_storage
                "restore" -> R.string.backup_restore
                else -> R.string.backup_transfer
            }),
            onBack = { if (screen == "home") onBack() else screen = "home" }
        ) {
            if (screen == "home") {
                IconButton(onClick = { screen = "history" }) {
                    Icon(Icons.Rounded.History, stringResource(R.string.backup_history))
                }
                IconButton(onClick = { screen = "settings" }) {
                    Icon(Icons.Rounded.Settings, stringResource(R.string.menu_settings))
                }
            }
        }
        val mod = Modifier.weight(1f).fillMaxWidth().padding(horizontal = 16.dp)
        when (screen) {
            "home" -> LazyColumn(mod, verticalArrangement = Arrangement.spacedBy(12.dp), contentPadding = PaddingValues(bottom = 22.dp)) {
                item {
                    Panel {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(Icons.Rounded.Usb, null, modifier = Modifier.padding(end = 12.dp))
                            Column(Modifier.weight(1f)) {
                                Text(drive?.name ?: stringResource(R.string.backup_usb), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                                Text(if (drive != null) stringResource(R.string.backup_connected) else stringResource(R.string.backup_disconnected), color = if (drive != null) accent else MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                            TextButton(onClick = { picker.launch(null) }, enabled = !busy) { Text(if (drive != null) stringResource(R.string.backup_change) else stringResource(R.string.backup_connect)) }
                        }
                        if (drive != null) {
                            val d = drive!!
                            if (!d.writable) Text(stringResource(R.string.backup_read_only), color = MaterialTheme.colorScheme.error)
                            Spacer(Modifier.height(12.dp))
                            if (d.total != null && d.free != null) {
                                LinearProgressIndicator(progress = { ((d.total - d.free).toFloat() / d.total).coerceIn(0f,1f) }, modifier = Modifier.fillMaxWidth(), color = accent)
                                Spacer(Modifier.height(8.dp))
                                Text(stringResource(R.string.backup_usage, sizeStr(ctx, d.total - d.free), sizeStr(ctx, d.free)))
                                Text(stringResource(R.string.backup_total, sizeStr(ctx, d.total)), style = MaterialTheme.typography.bodySmall)
                            } else Text(stringResource(R.string.backup_capacity))
                        } else Text(stringResource(R.string.backup_connect_hint))
                    }
                }
                item { Text(stringResource(R.string.backup_photos), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold) }
                item {
                    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        Box(Modifier.weight(1f)) { Stat(stringResource(R.string.backup_backed), stats?.backedPhotos, accent) }
                        Box(Modifier.weight(1f)) { Stat(stringResource(R.string.backup_new), stats?.newPhotos, MaterialTheme.colorScheme.onSurface) }
                    }
                }
                if (videos) item { Panel { Text(stringResource(R.string.backup_videos), fontWeight = FontWeight.SemiBold); Text(stringResource(R.string.backup_videos_counts, stats?.backedVideos?.toString() ?: "—", stats?.newVideos?.toString() ?: "—")) } }
                item {
                    Button(onClick = { if (busy) screen = "progress" else start("sync") }, enabled = drive?.writable == true || busy, modifier = Modifier.fillMaxWidth()) { Text(if (busy) stringResource(R.string.backup_view_transfer) else stringResource(R.string.backup_sync)) }
                    Text(stringResource(R.string.backup_last, dateStr(ctx, prefs.getLong("last", 0))), modifier = Modifier.padding(top = 8.dp), style = MaterialTheme.typography.bodySmall)
                }
                item {
                    Panel {
                        Action(Icons.Rounded.Check, stringResource(R.string.backup_verify), stringResource(R.string.backup_verify_hint), drive != null && !busy && !loading) { start("verify") }
                        HorizontalDivider()
                        Action(Icons.Rounded.FileDownload, stringResource(R.string.backup_restore), stringResource(R.string.backup_restore_hint), drive != null && !busy && !loading) { browse(false) }
                        HorizontalDivider()
                        Action(Icons.Rounded.Delete, stringResource(R.string.backup_free_storage), stringResource(R.string.backup_free_hint), drive != null && !busy && !loading, MaterialTheme.colorScheme.error) { browse(true) }
                    }
                }
                if (drive != null && stats == null && !busy && mediaGranted(ctx, videos)) item { Text(stringResource(R.string.backup_checking), style = MaterialTheme.typography.bodySmall) }
            }
            "settings" -> LazyColumn(mod, verticalArrangement = Arrangement.spacedBy(12.dp), contentPadding = PaddingValues(bottom = 20.dp)) {
                item { Text(stringResource(R.string.backup_settings), fontWeight = FontWeight.SemiBold); Panel {
                    Toggle(stringResource(R.string.backup_include_videos), videos, !busy) { videos = it; prefs.edit().putBoolean("videos", it).apply(); if (it && !mediaGranted(ctx,true)) permission.launch(permissions(true)); refresh++ }
                    HorizontalDivider()
                    Toggle(stringResource(R.string.backup_include_screenshots), screenshots, !busy) {
                        screenshots = it
                        prefs.edit().putBoolean("screenshots", it).apply()
                    }
                    HorizontalDivider()
                    Action(Icons.Rounded.Add, stringResource(R.string.backup_select_files), stringResource(R.string.backup_select_files_hint), drive?.writable == true && !busy && !loading) {
                        filePicker.launch(arrayOf("*/*"))
                    }
                    HorizontalDivider()
                    Action(Icons.Rounded.Add, stringResource(R.string.backup_select_folder), stringResource(R.string.backup_select_folder_hint), drive?.writable == true && !busy && !loading) {
                        folderPicker.launch(null)
                    }
                    HorizontalDivider()
                    Toggle(stringResource(R.string.backup_organize), organize, !busy) { organize = it; prefs.edit().putBoolean("organize", it).apply() }
                    HorizontalDivider()
                    Toggle(stringResource(R.string.backup_auto), auto, !busy) { auto = it; prefs.edit().putBoolean("auto", it).apply(); if (it) requestBackupNotifications() }
                } }
                item { Text(stringResource(R.string.backup_notifications), fontWeight = FontWeight.SemiBold); Panel {
                    val off = stringResource(R.string.backup_reminder_off)
                    val options = linkedMapOf(off to 0, stringResource(R.string.backup_reminder_weekly) to 7,
                        stringResource(R.string.backup_reminder_fortnightly) to 14, stringResource(R.string.backup_reminder_monthly) to 30)
                    Choice(stringResource(R.string.backup_reminder), options.entries.firstOrNull { it.value == reminder }?.key ?: off, options.keys.toList()) { reminder = options.getValue(it); prefs.edit().putInt("reminder", reminder).apply(); scheduleReminder(ctx); if (reminder > 0) requestBackupNotifications() }
                } }
            }
            "history" -> {
                val history by produceState<JSONArray?>(null, busy) {
                    value = withContext(Dispatchers.IO) {
                        runCatching { JSONArray(prefs.getString("history", "[]")) }.getOrElse { JSONArray() }
                    }
                }
                val a = history
                LazyColumn(mod, verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    if (a?.length() == 0) item { Text(stringResource(R.string.backup_empty_history)) }
                    if (a != null) items(a.length()) { i ->
                        val r = a.getJSONObject(a.length() - i - 1)
                        Panel {
                            Text(backupText(ctx, r.optString("status")), fontWeight = FontWeight.SemiBold, color = if (r.optString("status") == "Completed") accent else MaterialTheme.colorScheme.error)
                            Text(dateStr(ctx, r.optLong("start")) + " · " + r.optString("drive"))
                            Text(stringResource(R.string.backup_history_media, r.optInt("photos"), r.optInt("videos"), sizeStr(ctx, r.optLong("bytes"))))
                            if (r.optInt("otherFiles") > 0) Text(stringResource(R.string.backup_history_other, r.optInt("otherFiles")))
                            Text(stringResource(R.string.backup_history_results, r.optInt("success"), r.optInt("failed"), r.optLong("duration") / 1000))
                            val errors = r.optJSONArray("errors")
                            if (errors != null && errors.length() > 0) { var expanded by remember { mutableStateOf(false) }; TextButton(onClick = { expanded = !expanded }) { Text(stringResource(R.string.backup_failed_details)) }; if (expanded) for (j in 0 until errors.length()) Text(backupText(ctx, errors.getString(j)), style = MaterialTheme.typography.bodySmall) }
                        }
                    }
                }
            }
            "progress" -> {
                val progress by Transfer.progress.collectAsState()
                val paused by Transfer.paused.collectAsState()
                LazyColumn(mod, verticalArrangement = Arrangement.spacedBy(16.dp)) {
                    val p = progress ?: if (busy) Progress("Preparing") else Progress("Transfer", status = "Interrupted")
                    val fraction = if (p.total > 0) p.done.toFloat()/p.total else 0f
                    val seconds = ((System.currentTimeMillis() - p.started) / 1000.0).coerceAtLeast(1.0)
                    val speed = p.bytes / seconds
                    item { Panel {
                        Text(backupText(ctx, p.title), style = MaterialTheme.typography.titleLarge)
                        Text(if (busy && paused) stringResource(R.string.backup_paused) else backupText(ctx, p.status))
                        Text("${(fraction * 100).toInt()}%", style = MaterialTheme.typography.displaySmall)
                        LinearProgressIndicator(progress = { fraction.coerceIn(0f, 1f) }, modifier = Modifier.fillMaxWidth(), color = accent)
                        Text(stringResource(R.string.backup_progress_counts, p.done, p.total, p.verified, p.failed))
                        if (p.title != "Verifying backup") Text(stringResource(R.string.backup_copied, p.copied))
                        Text(p.current, maxLines = 2, overflow = TextOverflow.Ellipsis)
                        Text("${sizeStr(ctx, p.bytes)} / ${sizeStr(ctx, p.totalBytes)}")
                        Text(String.format(Locale.US, "%.2f MB/s", speed / 1e6))
                        if (speed > 0 && busy) Text(stringResource(R.string.backup_eta, ((p.totalBytes - p.bytes).coerceAtLeast(0) / speed).toLong()))
                    } }
                    item { if (busy) Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) { OutlinedButton(onClick = { Transfer.paused.value = !paused }, modifier = Modifier.weight(1f)) { Text(if (paused) stringResource(R.string.backup_resume) else stringResource(R.string.backup_pause)) }; OutlinedButton(onClick = { Transfer.cancelled.value = true }, modifier = Modifier.weight(1f)) { Text(stringResource(R.string.label_cancel)) } } else Button(onClick = { screen = "home"; refresh++ }, modifier = Modifier.fillMaxWidth()) { Text(stringResource(R.string.label_done)) } }
                    items(p.errors) { Text(backupText(ctx, it), color = MaterialTheme.colorScheme.error) }
                }
            }
            "delete", "restore" -> Column(mod) {
                val delete = screen == "delete"
                if (delete) Text(stringResource(R.string.backup_delete_warning), color = MaterialTheme.colorScheme.error, modifier = Modifier.padding(vertical = 8.dp))
                if (loading) { LinearProgressIndicator(Modifier.fillMaxWidth()); Text(stringResource(R.string.backup_reading)) }
                else {
                    Row { TextButton(onClick = { selected = files.map { it.uri }.toSet() }) { Text(stringResource(R.string.backup_select_all)) }; TextButton(onClick = { selected = emptySet() }) { Text(stringResource(R.string.backup_deselect_all)) } }
                    Text(stringResource(R.string.backup_selected_count, selected.size, sizeStr(ctx, files.filter { it.uri in selected }.sumOf { it.size })))
                    if (files.isEmpty()) Text(stringResource(R.string.backup_empty_files))
                    LazyVerticalGrid(columns = GridCells.Adaptive(112.dp), modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        items(files, key = { it.uri.toString() }) { m ->
                            val checked = m.uri in selected
                            Column(Modifier.clickable { selected = if (checked) selected - m.uri else selected + m.uri }) {
                                Box { Thumb(m, thumbnails); Checkbox(checked, onCheckedChange = { selected = if (it) selected + m.uri else selected - m.uri }, modifier = Modifier.align(Alignment.TopEnd)) }
                                Text(m.name, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.labelSmall)
                            }
                        }
                    }
                    Button(onClick = {
                        if (delete) {
                            loading = true
                            scope.launch {
                                try {
                                    val requested = verified.filter { it.phone.uri in selected }
                                    val (safe, request) = withContext(Dispatchers.IO) {
                                        val safe = e.recheck(requested) { ensureActive() }
                                        check(safe.isNotEmpty() && e.connected()) { "No selected files remain safely verified." }
                                        check(safe.size <= 2000) { "Select at most 2,000 files per deletion request." }
                                        val request = MediaStore.createDeleteRequest(ctx.contentResolver, safe)
                                        check(e.connected()) { "USB disconnected" }
                                        safe to request
                                    }
                                    deletionRequested = ArrayList(safe)
                                    deleteLauncher.launch(IntentSenderRequest.Builder(request.intentSender).build())
                                } catch (ex: CancellationException) {
                                    throw ex
                                } catch (ex: Exception) { error = ex.message }
                                finally { loading = false }
                            }
                        } else { Transfer.restoreSelection = files.filter { it.uri in selected }; start("restore") }
                    }, enabled = selected.isNotEmpty() && drive != null && !busy, modifier = Modifier.fillMaxWidth().padding(vertical = 12.dp), colors = if (delete) ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error) else ButtonDefaults.buttonColors()) { Text(if (delete) stringResource(R.string.backup_delete_selected) else stringResource(R.string.backup_restore_selected)) }
                }
            }
        }
        pendingBackup?.let { documents ->
            AlertDialog(
                onDismissRequest = { pendingBackup = null },
                title = { Text(stringResource(R.string.backup_low_battery)) },
                text = { Text(stringResource(R.string.backup_battery_warning)) },
                confirmButton = { TextButton(onClick = {
                    pendingBackup = null
                    start(if (documents.isEmpty()) "sync" else "manual", approved = true, documents = documents)
                }) { Text(stringResource(R.string.backup_continue)) } },
                dismissButton = { TextButton(onClick = { pendingBackup = null }) { Text(stringResource(R.string.label_cancel)) } },
            )
        }
        error?.let { msg -> AlertDialog(onDismissRequest = { error = null }, title = { Text(stringResource(R.string.backup_title)) }, text = { Text(backupText(ctx, msg)) }, confirmButton = { TextButton(onClick = { error = null }) { Text(stringResource(R.string.backup_ok)) } }) }
    }
}
@Composable private fun Panel(content: @Composable ColumnScope.() -> Unit) {
    OutlinedCard(modifier = Modifier.fillMaxWidth(), shape = MaterialTheme.shapes.medium, colors = CardDefaults.outlinedCardColors(containerColor = MaterialTheme.colorScheme.surface), border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline)) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp), content = content)
    }
}
@Composable private fun Stat(label: String, value: Int?, color: Color) {
    Panel { Text(label, style = MaterialTheme.typography.bodyMedium); Text(value?.toString() ?: "—", style = MaterialTheme.typography.displaySmall, color = color, fontWeight = FontWeight.SemiBold) }
}
@Composable private fun Action(icon: ImageVector, title: String, subtitle: String, enabled: Boolean, color: Color = MaterialTheme.colorScheme.onSurface, click: () -> Unit) {
    Row(Modifier.fillMaxWidth().clickable(enabled = enabled, onClick = click).padding(vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
        Icon(icon, contentDescription = null, tint = if (enabled) color else MaterialTheme.colorScheme.outline)
        Column(Modifier.weight(1f)) { Text(title, fontWeight = FontWeight.Medium, color = if (enabled) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.outline); Text(subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
        Text("›", fontSize = 22.sp)
    }
}
@Composable private fun Toggle(label: String, value: Boolean, enabled: Boolean, change: (Boolean)->Unit) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) { Text(label, modifier = Modifier.weight(1f)); Switch(value, change, enabled = enabled) }
}
@Composable private fun Choice(label: String, current: String, options: List<String>, change: (String)->Unit) {
    var expanded by remember { mutableStateOf(false) }
    Box { Row(Modifier.fillMaxWidth().clickable { expanded = true }.padding(vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) { Text(label, Modifier.weight(1f)); Text(current + " ▾") }; DropdownMenu(expanded, { expanded = false }) { options.forEach { value -> DropdownMenuItem(text = { Text(value) }, onClick = { change(value); expanded = false }) } } }
}
private data class ThumbnailKey(val uri: Uri, val modified: Long, val bytes: Long, val pixels: Int)

private class ThumbnailCache : LruCache<ThumbnailKey, Bitmap>(
    (Runtime.getRuntime().maxMemory() / 64).coerceIn(512 * 1024, 4 * 1024 * 1024).toInt()
) {
    override fun sizeOf(key: ThumbnailKey, value: Bitmap): Int = value.allocationByteCount
}

@OptIn(ExperimentalCoroutinesApi::class)
private val thumbnailDispatcher = Dispatchers.IO.limitedParallelism(2)

@Composable private fun Thumb(media: Media, cache: ThumbnailCache) {
    val resolver = LocalContext.current.contentResolver
    BoxWithConstraints(
        Modifier.fillMaxWidth().aspectRatio(1f).background(MaterialTheme.colorScheme.surfaceVariant, MaterialTheme.shapes.small),
        contentAlignment = Alignment.Center,
    ) {
        val pixels = with(LocalDensity.current) { maxWidth.roundToPx() }.coerceIn(64, 384)
        val key = ThumbnailKey(media.uri, media.date, media.size, pixels)
        val bitmap by produceState<Bitmap?>(cache.get(key), key) {
            value = cache.get(key) ?: withContext(thumbnailDispatcher) {
                suspendCancellableCoroutine { continuation ->
                    val signal = CancellationSignal()
                    continuation.invokeOnCancellation { signal.cancel() }
                    val result = runCatching { resolver.loadThumbnail(media.uri, Size(pixels, pixels), signal) }.getOrNull()
                    if (continuation.isActive) {
                        if (result != null) cache.put(key, result)
                        continuation.resume(result)
                    }
                }
            }
        }
        bitmap?.let { Image(it.asImageBitmap(), media.name, Modifier.fillMaxSize(), contentScale = ContentScale.Crop) }
            ?: Text(if (media.video) "▶" else stringResource(R.string.backup_photo))
    }
}
