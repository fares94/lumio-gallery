package com.lumio.gallery.widget

import android.appwidget.AppWidgetManager
import android.content.Intent
import android.os.Bundle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.fragment.app.FragmentActivity
import coil.compose.AsyncImage
import com.lumio.gallery.R
import com.lumio.gallery.data.AlbumStore
import com.lumio.gallery.data.MediaItem
import com.lumio.gallery.ui.ScreenHeader
import com.lumio.gallery.ui.theme.Appearance
import com.lumio.gallery.ui.theme.LumioTheme
import java.time.YearMonth
import java.time.format.DateTimeFormatter
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

class PhotoWidgetConfiguration : FragmentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        val id = intent.getIntExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, AppWidgetManager.INVALID_APPWIDGET_ID)
        val result = Intent().putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, id)
        setResult(RESULT_CANCELED, result)
        val manager = AppWidgetManager.getInstance(this)
        if (manager.getAppWidgetInfo(id)?.provider?.className != PhotoWidgetProvider::class.java.name) {
            finish()
            return
        }
        Appearance.load(this)
        val initial = WidgetPhotos.read(this, id)
        setContent {
            LumioTheme {
                Surface {
                    WidgetSettings(initial, onBack = ::finish) { config ->
                        WidgetPhotos.save(this, id, config)
                        setResult(RESULT_OK, result)
                        finish()
                    }
                }
            }
        }
    }
}

@Composable
private fun WidgetSettings(initial: WidgetConfig?, onBack: () -> Unit, onSave: (WidgetConfig) -> Unit) {
    val context = LocalContext.current
    val locale = androidx.compose.ui.platform.LocalConfiguration.current.locales[0]
    val photos by produceState<List<MediaItem>?>(null, context) {
        value = withContext(Dispatchers.IO) { runCatching { WidgetPhotos.publicPhotos(context) }.getOrDefault(emptyList()) }
    }
    var source by rememberSaveable { mutableStateOf(initial?.source ?: "manual") }
    var selected by rememberSaveable { mutableStateOf(ArrayList(initial?.selected.orEmpty())) }
    var slideshow by rememberSaveable { mutableStateOf(initial?.slideshow ?: false) }
    var category by rememberSaveable {
        mutableStateOf(when {
            source.startsWith("date:") -> "dates"
            source.startsWith("bucket_") || source.startsWith("local_") -> "albums"
            source == "manual" || source == "camera" -> "sources"
            else -> "collections"
        })
    }
    val choices = remember(photos, locale) {
        val media = photos.orEmpty()
        val store = AlbumStore(context)
        val months = media.map { WidgetPhotos.period(it, true) }.distinct().sortedDescending()
        val years = media.map { WidgetPhotos.period(it, false) }.distinct().sortedDescending()
        val formatter = DateTimeFormatter.ofPattern("LLLL yyyy", locale)
        val albums = media.groupBy { it.bucketId }.map { (id, items) -> "bucket_$id" to items.first().bucketName }
        WidgetSources(
            albums.sortedBy { it.second } + store.albums().filter { it.id !in store.hidden() }.map { it.id to it.name },
            months.map { it to YearMonth.parse(it.removePrefix("date:")).format(formatter) },
            years.map { it to it.removePrefix("date:") }
        )
    }
    val manual = stringResource(R.string.widget_manual)
    val camera = stringResource(R.string.widget_camera)
    val tabs = listOf(
        "sources" to stringResource(R.string.widget_source),
        "albums" to stringResource(R.string.widget_albums),
        "collections" to stringResource(R.string.widget_collections),
        "dates" to stringResource(R.string.widget_dates)
    )
    val collections = listOf(
        "recent" to stringResource(R.string.widget_recent),
        "fav" to stringResource(R.string.widget_favourites),
        "screenshots" to stringResource(R.string.widget_screenshots),
        "gif" to stringResource(R.string.widget_gifs),
        "pano" to stringResource(R.string.widget_panoramas),
        "documents" to stringResource(R.string.widget_documents),
        "people" to stringResource(R.string.people_filter)
    )
    Column(Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding()) {
        ScreenHeader(stringResource(R.string.widget_title), onBack = onBack) {
            TextButton(
                enabled = photos != null && (source != "manual" || selected.isNotEmpty()),
                onClick = { onSave(WidgetConfig(source, selected.toSet(), slideshow)) }
            ) { Text(stringResource(R.string.photo_save)) }
        }
        androidx.compose.foundation.lazy.LazyRow(contentPadding = PaddingValues(horizontal = 12.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            items(tabs) { (key, label) ->
                FilterChip(selected = key == category, onClick = { category = key }, label = { Text(label) })
            }
        }
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 16.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(stringResource(R.string.widget_slideshow), Modifier.weight(1f))
            Switch(checked = slideshow, onCheckedChange = { slideshow = it })
        }
        if (photos == null) {
            LinearProgressIndicator(Modifier.fillMaxWidth())
        } else {
            val entries = when (category) {
                "albums" -> choices.albums
                "dates" -> choices.months + choices.years
                "collections" -> collections
                else -> listOf("manual" to manual, "camera" to camera)
            }
            LazyColumn {
                items(entries, key = { it.first }) { (key, label) ->
                    ListItem(headlineContent = { Text(label) }, trailingContent = {
                        RadioButton(selected = source == key, onClick = null)
                    }, modifier = Modifier.clickable { source = key })
                }
                if (category == "sources" && source == "manual") {
                    items(photos.orEmpty(), key = WidgetPhotos::key) { item ->
                        val key = WidgetPhotos.key(item)
                        ListItem(
                            headlineContent = { Text(item.name) },
                            leadingContent = {
                                AsyncImage(item.uri, null, Modifier.size(48.dp), contentScale = ContentScale.Crop)
                            },
                            trailingContent = { Checkbox(checked = key in selected, onCheckedChange = null) },
                            modifier = Modifier.clickable {
                                selected = ArrayList(if (key in selected) selected - key else selected + key)
                            }
                        )
                    }
                }
                if (entries.isEmpty() || (category == "sources" && photos.orEmpty().isEmpty())) {
                    item { Text(stringResource(R.string.widget_empty), Modifier.padding(16.dp)) }
                }
            }
        }
    }
}

private data class WidgetSources(
    val albums: List<Pair<String, String>>,
    val months: List<Pair<String, String>>,
    val years: List<Pair<String, String>>
)
