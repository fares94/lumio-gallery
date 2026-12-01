package com.lumio.gallery.ui.screens

import com.lumio.gallery.R
import androidx.compose.ui.res.stringResource
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.ImageSearch
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.platform.LocalContext
import com.lumio.gallery.data.MediaItem
import com.lumio.gallery.data.IndexActivity
import com.lumio.gallery.data.IndexWorker
import com.lumio.gallery.data.isCharging
import com.lumio.gallery.data.isIndexable
import com.lumio.gallery.data.matchesSearch
import com.lumio.gallery.ui.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
fun SearchScreen(vm: GalleryViewModel, onBack: () -> Unit, onOpen: (MediaItem) -> Unit) {
    val items by vm.items.collectAsState()
    val records by vm.searchRecords.collectAsState()
    val progress by vm.indexProgress.collectAsState()
    val activity by IndexWorker.activity.collectAsState()
    val context = LocalContext.current
    var charging by remember(context) { mutableStateOf(isCharging(context)) }
    DisposableEffect(context) {
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) {
                charging = isCharging(context)
            }
        }
        val filter = IntentFilter(Intent.ACTION_BATTERY_CHANGED)
        androidx.core.content.ContextCompat.registerReceiver(
            context, receiver, filter, androidx.core.content.ContextCompat.RECEIVER_EXPORTED
        )
        onDispose { context.unregisterReceiver(receiver) }
    }
    val favs by vm.favs.collectAsState()
    var query by rememberSaveable { mutableStateOf("") }
    var reference by rememberSaveable { mutableStateOf<Long?>(null) }
    var error by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri != null) scope.launch {
            try { reference = withContext(Dispatchers.IO) { vm.searchIndex.referenceHash(uri) }; error = false }
            catch (_: Exception) { error = true }
        }
    }
    var result by remember { mutableStateOf<List<MediaItem>>(emptyList()) }
    LaunchedEffect(items, records, favs, query, reference) {
        result = withContext(Dispatchers.Default) {
            val filtered = items.filter { matchesSearch(it, records[it.id], query, it.id in favs) }
            val ref = reference
            if (ref == null) filtered else filtered.filter { it.isIndexable() }.mapNotNull { item ->
                records[item.id]?.hash?.let { hash -> item to java.lang.Long.bitCount(hash xor ref) }
            }.filter { it.second <= 15 }.sortedBy { it.second }.map { it.first }
        }
    }
    Column(Modifier.fillMaxSize().statusBarsPadding()) {
        ScreenHeader(stringResource(R.string.label_search), stringResource(R.string.label_index_scope), onBack)
        OutlinedTextField(
            value = query, onValueChange = { query = it }, singleLine = true,
            placeholder = { Text(stringResource(R.string.label_search_placeholder)) },
            shape = RoundedCornerShape(28.dp),
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp),
            trailingIcon = { if (query.isNotEmpty()) IconButton(onClick = { query = "" }) { Icon(Icons.Outlined.Close, "Clear") } }
        )
        LazyRow(contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            item { AssistChip(onClick = { picker.launch("image/*") }, label = { Text("Similar image") }, leadingIcon = { Icon(Icons.Outlined.ImageSearch, null) }) }
            items(listOf("Today", "Yesterday", "Video", "Screenshot", "JPG", "PNG", "GPS", "Kuwait")) { label ->
                FilterChip(selected = query.split(" ").any { it.equals(label, true) }, onClick = {
                    query = if (query.split(" ").any { it.equals(label, true) }) query.split(" ").filterNot { it.equals(label, true) }.joinToString(" ") else "$query $label".trim()
                }, label = { Text(label) })
            }
        }
        if (reference != null) TextButton(onClick = { reference = null }, modifier = Modifier.padding(horizontal = 12.dp)) { Text("Clear similar image filter") }
        if (error) Text("Could not read reference image", modifier = Modifier.padding(16.dp), color = MaterialTheme.colorScheme.error)
        val remaining = progress.total - progress.indexed - progress.skipped
        val state = when {
            activity is IndexActivity.Error -> "Error · ${(activity as IndexActivity.Error).reason}"
            remaining == 0 && progress.skipped > 0 -> "Error · ${progress.skipped} skipped until modified"
            remaining == 0 -> "Completed"
            !charging -> "Paused (not charging)"
            activity == IndexActivity.Cooling -> "Paused (cooling down)"
            activity == IndexActivity.Running -> "Running"
            else -> "Queued (waiting for Android)"
        }
        if (remaining > 0 && progress.total > 0) {
            LinearProgressIndicator(
                progress = { (progress.indexed + progress.skipped).toFloat() / progress.total },
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp)
            )
        }
        Text("Indexed ${progress.indexed} / ${progress.total} · $state",
            style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp))
        Text("${result.size} results", style = MaterialTheme.typography.labelLarge, modifier = Modifier.padding(16.dp))
        if (result.isEmpty()) EmptyState(stringResource(R.string.label_search_empty)) else MediaGrid(
            items = result, favs = favs, prefsKey = "search", vm = vm, selecting = false, selected = emptySet(),
            onClick = { vm.setSearchResults(result); onOpen(it) }, onLongClick = { vm.setSearchResults(result); onOpen(it) }, bottomPadding = 24.dp, viewerAnchors = true
        )
    }
}
