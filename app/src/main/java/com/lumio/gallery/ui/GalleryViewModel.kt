package com.lumio.gallery.ui

import android.app.Application
import android.content.IntentSender
import android.database.ContentObserver
import android.os.Handler
import android.os.Looper
import android.provider.MediaStore
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.lumio.gallery.data.MediaItem
import com.lumio.gallery.data.MediaRepository
import com.lumio.gallery.data.Prefs
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import com.lumio.gallery.data.IndexWorker
import com.lumio.gallery.data.IndexUpdates
import kotlinx.coroutines.flow.sample
import com.lumio.gallery.data.SearchRecord
import com.lumio.gallery.data.AlbumStore
import com.lumio.gallery.data.LocalAlbum
import com.lumio.gallery.data.matchesSearch

@OptIn(kotlinx.coroutines.FlowPreview::class)
class GalleryViewModel(app: Application) : AndroidViewModel(app) {
    private val repo = MediaRepository(app)
    private val prefs = Prefs(app)
    private val albumStore = AlbumStore(app)
    private val _localAlbums = MutableStateFlow(albumStore.albums())
    val localAlbums = _localAlbums.asStateFlow()
    private val _hiddenAlbums = MutableStateFlow(albumStore.hidden())
    val hiddenAlbums = _hiddenAlbums.asStateFlow()
    private val _essentialAlbums = MutableStateFlow(albumStore.essentials())
    val essentialAlbums = _essentialAlbums.asStateFlow()
    fun createAlbum(name: String, kind: String, query: String = "", members: Set<String> = emptySet()) {
        if (name.isBlank()) return
        _localAlbums.value = _localAlbums.value + albumStore.create(name, kind, query, members)
        albumStore.save(_localAlbums.value)
    }
    fun addToAlbum(id: String, members: Set<String>) {
        _localAlbums.value = _localAlbums.value.map { if (it.id == id) it.copy(members = it.members + members) else it }
        albumStore.save(_localAlbums.value)
    }
    fun setHiddenAlbums(ids: Set<String>) { _hiddenAlbums.value = ids; albumStore.setHidden(ids) }
    fun setEssentialAlbums(ids: Set<String>) { _essentialAlbums.value = ids; albumStore.setEssentials(ids) }
    fun albumItems(scope: String, items: List<MediaItem>, favs: Set<Long>, records: Map<Long, SearchRecord>, albums: List<LocalAlbum>): List<MediaItem> {
        if (scope == "duplicates") return items.filter { records[it.id]?.exactHash?.isNotEmpty() == true }.groupBy { records[it.id]!!.exactHash }.values.flatMap { it.drop(1) }
        val album = albums.firstOrNull { it.id == scope } ?: return scopeItems(scope, items, favs)
        return when (album.kind) {
            "auto" -> items.filter { matchesSearch(it, records[it.id], album.query, it.id in favs) }
            "album" -> items.filter { it.uri.toString() in album.members }
            "group" -> items.filter { item -> album.members.any { member ->
                val child = albums.firstOrNull { it.id == member }
                if (child?.kind == "group") false else albumItems(member, listOf(item), favs, records, albums).isNotEmpty()
            } }
            else -> emptyList()
        }
    }
    val searchIndex = com.lumio.gallery.data.OfflineSearchIndex(app)
    private val _searchResults = MutableStateFlow<List<Long>>(emptyList())
    val searchResults = _searchResults.asStateFlow()
    fun setSearchResults(items: List<MediaItem>) { _searchResults.value = items.map { it.id } }
    private val _searchRecords = MutableStateFlow<Map<Long, SearchRecord>>(emptyMap())
    val searchRecords = _searchRecords.asStateFlow()
    private val _indexProgress = MutableStateFlow(0)
    val indexProgress = _indexProgress.asStateFlow()
    private var indexJob: Job? = null

    private fun indexPhotos(items: List<MediaItem>) {
        indexJob?.cancel()
        indexJob = viewModelScope.launch(Dispatchers.IO) {
            IndexWorker.schedule(getApplication<Application>())
            loadSearchCache(items)
        }
    }
    private fun loadSearchCache(items: List<MediaItem>) { val records=searchIndex.snapshot(items);_searchRecords.value=records;_indexProgress.value=records.size }
    fun forgetIndex(items: List<MediaItem>) { viewModelScope.launch(Dispatchers.IO) { searchIndex.forget(items); loadSearchCache(_items.value.filterNot { it in items }) } }

    private val _items = MutableStateFlow<List<MediaItem>>(emptyList())
    val items: StateFlow<List<MediaItem>> = _items.asStateFlow()

    private val _trash = MutableStateFlow<List<MediaItem>>(emptyList())
    val trash: StateFlow<List<MediaItem>> = _trash.asStateFlow()

    private val _favs = MutableStateFlow(prefs.favorites())
    val favs: StateFlow<Set<Long>> = _favs.asStateFlow()

    private val observer = object : ContentObserver(Handler(Looper.getMainLooper())) {
        override fun onChange(selfChange: Boolean) { refresh() }
    }

    init {
        app.contentResolver.registerContentObserver(
            MediaStore.Files.getContentUri("external"), true, observer
        )
        viewModelScope.launch(Dispatchers.IO) { IndexUpdates.revision.sample(2000).collect { loadSearchCache(_items.value) } }
    }

    fun refresh() {
        viewModelScope.launch(Dispatchers.IO) {
            try {
                _items.value = repo.load(false)
                _trash.value = repo.load(true)
                indexPhotos(_items.value)
            } catch (_: SecurityException) {
                // permission not granted yet
            }
        }
    }

    fun toggleFav(ids: Collection<Long>) {
        val cur = _favs.value
        val allFav = ids.all { it in cur }
        val next = if (allFav) cur - ids.toSet() else cur + ids
        _favs.value = next
        prefs.setFavorites(next)
    }

    fun columns(key: String, def: Int) = prefs.columns(key, def)
    fun setColumns(key: String, v: Int) = prefs.setColumns(key, v)

    private val cr get() = getApplication<Application>().contentResolver

    fun trashIntent(list: List<MediaItem>): IntentSender =
        MediaStore.createTrashRequest(cr, list.map { it.uri }, true).intentSender

    fun restoreIntent(list: List<MediaItem>): IntentSender =
        MediaStore.createTrashRequest(cr, list.map { it.uri }, false).intentSender

    fun deleteForeverIntent(list: List<MediaItem>): IntentSender =
        MediaStore.createDeleteRequest(cr, list.map { it.uri }).intentSender

    override fun onCleared() {
        searchIndex.close()
        getApplication<Application>().contentResolver.unregisterContentObserver(observer)
    }
}

/** scope: all | fav | videos | screenshots | gif | pano | bucket_<id> */
fun scopeItems(scope: String, items: List<MediaItem>, favs: Set<Long>): List<MediaItem> = when {
    scope == "all" -> items
    scope == "fav" -> items.filter { it.id in favs }
    scope == "videos" -> items.filter { it.isVideo }
    scope == "screenshots" -> items.filter { it.bucketName.contains("screenshot", ignoreCase = true) }
    scope == "gif" -> items.filter { it.mime == "image/gif" }
    scope == "pano" -> items.filter { it.name.contains("pano", ignoreCase = true) }
    scope.startsWith("bucket_") -> {
        val id = scope.removePrefix("bucket_").toLongOrNull()
        items.filter { it.bucketId == id }
    }
    else -> emptyList()
}

fun scopeTitle(scope: String, items: List<MediaItem>): String = when {
    scope == "duplicates" -> "Duplicate photos"
    scope == "all" -> "Pictures"
    scope == "fav" -> "Favourites"
    scope == "videos" -> "Videos"
    scope == "screenshots" -> "Screenshots"
    scope == "gif" -> "GIFs"
    scope == "pano" -> "Panoramas"
    scope.startsWith("bucket_") -> {
        val id = scope.removePrefix("bucket_").toLongOrNull()
        items.firstOrNull { it.bucketId == id }?.bucketName ?: "Album"
    }
    else -> "Gallery"
}
