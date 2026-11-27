package com.lumio.gallery.ui.screens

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
import androidx.compose.material.icons.outlined.Mic
import android.content.Intent
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.os.Bundle
import android.os.Build
import android.content.pm.PackageManager
import androidx.core.content.ContextCompat
import com.lumio.gallery.data.MediaItem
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
    val favs by vm.favs.collectAsState()
    var query by rememberSaveable { mutableStateOf("") }
    var reference by rememberSaveable { mutableStateOf<Long?>(null) }
    var error by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    var speaking by remember { mutableStateOf(false) }
    var voiceError by remember { mutableStateOf("") }
    var language by remember { mutableStateOf("en-US") }
    val recognizer = remember { if (Build.VERSION.SDK_INT >= 31 && SpeechRecognizer.isOnDeviceRecognitionAvailable(context)) SpeechRecognizer.createOnDeviceSpeechRecognizer(context) else null }
    DisposableEffect(recognizer) { onDispose { recognizer?.destroy() } }
    fun startVoice(lang: String) {
        if (recognizer == null) { voiceError = "Offline speech recognition is unavailable on this device"; return }
        voiceError = ""; speaking = true
        recognizer.setRecognitionListener(object : RecognitionListener {
            override fun onReadyForSpeech(params: Bundle?) {}
            override fun onBeginningOfSpeech() {}
            override fun onRmsChanged(rmsdB: Float) {}
            override fun onBufferReceived(buffer: ByteArray?) {}
            override fun onEndOfSpeech() {}
            override fun onError(error: Int) { speaking = false; voiceError = "Offline speech model unavailable or recognition failed ($error)" }
            override fun onResults(results: Bundle?) { speaking = false; results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull()?.let { query = it } }
            override fun onPartialResults(partialResults: Bundle?) {}
            override fun onEvent(eventType: Int, params: Bundle?) {}
        })
        try { recognizer.startListening(Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM).putExtra(RecognizerIntent.EXTRA_LANGUAGE, lang).putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, true)) }
        catch (_: Exception) { speaking = false; voiceError = "Offline speech recognition could not start" }
    }
    val micPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { if (it) startVoice(language) else voiceError = "Microphone access denied" }
    fun voice(lang: String) {
        language = lang
        if (speaking) { recognizer?.cancel(); speaking = false; return }
        if (ContextCompat.checkSelfPermission(context, android.Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) startVoice(lang)
        else micPermission.launch(android.Manifest.permission.RECORD_AUDIO)
    }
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
            if (ref == null) filtered else filtered.mapNotNull { item ->
                records[item.id]?.hash?.let { hash -> item to java.lang.Long.bitCount(hash xor ref) }
            }.filter { it.second <= 15 }.sortedBy { it.second }.map { it.first }
        }
    }
    Column(Modifier.fillMaxSize().statusBarsPadding()) {
        ScreenHeader("Smart search", "On-device only", onBack)
        OutlinedTextField(
            value = query, onValueChange = { query = it }, singleLine = true,
            placeholder = { Text("Search photos, dates, objects…") },
            shape = RoundedCornerShape(28.dp),
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp),
            trailingIcon = { if (query.isNotEmpty()) IconButton(onClick = { query = "" }) { Icon(Icons.Outlined.Close, "Clear") } }
        )
        LazyRow(contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            item { AssistChip(onClick = { voice("ar-KW") }, label = { Text(if (speaking) "Stop" else "عربي") }, leadingIcon = { Icon(Icons.Outlined.Mic, null) }) }
            item { AssistChip(onClick = { voice("en-US") }, label = { Text("English") }, leadingIcon = { Icon(Icons.Outlined.Mic, null) }) }
            item { AssistChip(onClick = { picker.launch("image/*") }, label = { Text("Similar image") }, leadingIcon = { Icon(Icons.Outlined.ImageSearch, null) }) }
            items(listOf("Today", "Yesterday", "Video", "Screenshot", "JPG", "PNG", "GPS", "Kuwait")) { label ->
                FilterChip(selected = query.split(" ").any { it.equals(label, true) }, onClick = {
                    query = if (query.split(" ").any { it.equals(label, true) }) query.split(" ").filterNot { it.equals(label, true) }.joinToString(" ") else "$query $label".trim()
                }, label = { Text(label) })
            }
        }
        if (reference != null) TextButton(onClick = { reference = null }, modifier = Modifier.padding(horizontal = 12.dp)) { Text("Clear similar image filter") }
        if (error) Text("Could not read reference image", modifier = Modifier.padding(16.dp), color = MaterialTheme.colorScheme.error)
        if (voiceError.isNotEmpty()) Text(voiceError, modifier = Modifier.padding(16.dp), color = MaterialTheme.colorScheme.error)
        if (progress < items.size) {
            LinearProgressIndicator(progress = { if (items.isEmpty()) 0f else progress.toFloat() / items.size }, modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp))
            Text("Indexed: $progress / ${items.size} · indexing only while charging", style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp))
        }
        Text("${result.size} results", style = MaterialTheme.typography.labelLarge, modifier = Modifier.padding(16.dp))
        if (result.isEmpty()) EmptyState("No matching media") else MediaGrid(
            items = result, favs = favs, prefsKey = "search", vm = vm, selecting = false, selected = emptySet(),
            onClick = { vm.setSearchResults(result); onOpen(it) }, onLongClick = { vm.setSearchResults(result); onOpen(it) }, bottomPadding = 24.dp
        )
    }
}
