package com.lumio.gallery.ui

import android.app.Application
import android.content.IntentSender
import android.database.ContentObserver
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.os.storage.StorageManager
import android.os.storage.StorageVolume
import android.provider.MediaStore
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.lumio.gallery.data.MediaItem
import com.lumio.gallery.data.MediaRepository
import com.lumio.gallery.data.Prefs
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import com.lumio.gallery.data.IndexWorker
import com.lumio.gallery.data.IndexProgress
import com.lumio.gallery.data.isIndexable
import com.lumio.gallery.data.containsSearchTerms
import com.lumio.gallery.data.IndexUpdates
import com.lumio.gallery.data.TrashWorker
import kotlinx.coroutines.flow.sample
import com.lumio.gallery.data.SearchRecord
import com.lumio.gallery.data.AlbumStore
import com.lumio.gallery.data.LocalAlbum
import com.lumio.gallery.data.matchesSearch
import com.lumio.gallery.data.Person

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
    private val _albumCovers = MutableStateFlow(albumStore.covers())
    val albumCovers = _albumCovers.asStateFlow()

    fun setAlbumCover(scope: String, photo: MediaItem?) {
        require(photo?.isVideo != true)
        val covers = if (photo == null) _albumCovers.value - scope
            else _albumCovers.value + (scope to photo.uri.toString())
        albumStore.setCovers(covers)
        _albumCovers.value = covers
    }
    fun createAlbum(name: String, kind: String, query: String = "", members: Set<String> = emptySet()) {
        if (name.isBlank()) return
        _localAlbums.value = _localAlbums.value + albumStore.create(name, kind, query, members)
        albumStore.save(_localAlbums.value)
    }
    fun addToAlbum(id: String, members: Set<String>) {
        _localAlbums.value = _localAlbums.value.map { if (it.id == id) it.copy(members = it.members + members) else it }
        albumStore.save(_localAlbums.value)
    }
    fun setHiddenAlbums(ids: Set<String>) {
        _hiddenAlbums.value = ids
        albumStore.setHidden(ids)
        com.lumio.gallery.widget.WidgetPhotos.clearAndRefresh(getApplication<Application>())
    }
    fun setEssentialAlbums(ids: Set<String>) { _essentialAlbums.value = ids; albumStore.setEssentials(ids) }
    fun albumItems(scope: String, items: List<MediaItem>, favs: Set<Long>, records: Map<Long, SearchRecord>, albums: List<LocalAlbum>): List<MediaItem> =
        resolveAlbumItems(scope, items, favs, records, albums)
    val searchIndex = com.lumio.gallery.data.OfflineSearchIndex(app)
    private val _searchResults = MutableStateFlow<List<Long>>(emptyList())
    val searchResults = _searchResults.asStateFlow()
    fun setSearchResults(items: List<MediaItem>) { _searchResults.value = items.map { it.id } }
    private var displayedScope: String? = null
    private var displayedIds = emptyList<Long>()

    fun setDisplayedItems(scope: String, items: List<MediaItem>) {
        displayedIds = items.map { it.id }
        displayedScope = scope
    }

    fun displayedItems(scope: String): List<Long>? = displayedIds.takeIf { displayedScope == scope }

    private val _searchRecords = MutableStateFlow<Map<Long, SearchRecord>>(emptyMap())
    val searchRecords = _searchRecords.asStateFlow()
    private val _indexProgress = MutableStateFlow(IndexProgress())
    internal val indexProgress = _indexProgress.asStateFlow()
    private var indexJob: Job? = null

    private fun indexPhotos(items: List<MediaItem>) {
        indexJob?.cancel()
        indexJob = viewModelScope.launch(Dispatchers.IO) {
            IndexWorker.schedule(getApplication<Application>())
            loadSearchCache(items)
        }
    }
    fun setLocalDate(item: MediaItem, date: Long) {
        getApplication<Application>().getSharedPreferences("lumio_media_dates", 0)
            .edit().putLong(item.uri.toString(), date).apply()
        IndexWorker.invalidate(getApplication<Application>())
        pendingIds.add(item.id)
        queueRefresh()
    }

    private val tagStore by lazy { com.lumio.gallery.data.IndexTags(getApplication<Application>()) }
    private val tagValues = MutableStateFlow<Map<Long, String>>(emptyMap())

    fun tags(item: MediaItem): String = tagValues.value[item.id].orEmpty()
    fun setTags(item: MediaItem, tags: String) {
        viewModelScope.launch(Dispatchers.IO) {
            tagStore.set(item, tags.trim())
            loadSearchCache(_items.value)
        }
    }
    private val _people = MutableStateFlow<List<Person>>(emptyList())
    val people = _people.asStateFlow()
    private val _peoplePhotos = MutableStateFlow<List<MediaItem>>(emptyList())
    val peoplePhotos = _peoplePhotos.asStateFlow()
    private val _suggestionCount = MutableStateFlow(0)
    val suggestionCount = _suggestionCount.asStateFlow()

    internal suspend fun peopleSuggestions(after: Long) = withContext(Dispatchers.IO) {
        searchIndex.peopleSuggestions(_items.value, after)
    }

    internal suspend fun answerSuggestion(face: Long, person: Long, yes: Boolean) = withContext(Dispatchers.IO) {
        searchIndex.answerSuggestion(face, person, yes)
        loadSearchCache(_items.value)
    }

    private fun loadSearchCache(items: List<MediaItem>) {
        val progress = try { searchIndex.progress(items) } catch (_: Exception) { return }
        if (items == _items.value) _indexProgress.value = progress
        val records = try { searchIndex.snapshot(items) } catch (_: Exception) { return }
        val tags = try { tagStore.snapshot(items) } catch (_: Exception) { emptyMap() }
        val people = try { searchIndex.people(items) } catch (_: Exception) { return }
        val names = mutableMapOf<Long, MutableSet<String>>()
        for (person in people) if (person.name.isNotBlank()) {
            for (face in person.faces) names.getOrPut(face.item.id) { mutableSetOf() }.add(person.name)
        }
        val peoplePhotos = try { searchIndex.peoplePhotos(items) } catch (_: Exception) { emptyList() }
        if (items != _items.value) return
        tagValues.value = tags
        _peoplePhotos.value = peoplePhotos
        _people.value = people
        _suggestionCount.value = try { searchIndex.suggestionCount(items) } catch (_: Exception) { 0 }
        _searchRecords.value = items.mapNotNull { item ->
            val record = records[item.id]
            val extra = (listOf(tags[item.id].orEmpty()) + names[item.id].orEmpty()).filter { it.isNotBlank() }
            if (record == null && extra.isEmpty()) null else item.id to (record ?: SearchRecord()).copy(
                text = (listOf(record?.text.orEmpty()) + extra).joinToString(" ").trim()
            )
        }.toMap()
    }

    fun namePerson(id: Long, name: String) {
        viewModelScope.launch(Dispatchers.IO) { searchIndex.namePerson(id, name) }
    }

    fun reassignPerson(from: Long, to: Long?, face: Long?) {
        viewModelScope.launch(Dispatchers.IO) { searchIndex.reassignPerson(from, to, face) }
    }

    fun forgetIndex(items: List<MediaItem>) { viewModelScope.launch(Dispatchers.IO) { searchIndex.forget(items); loadSearchCache(_items.value.filterNot { it in items }) } }

    private val _items = MutableStateFlow<List<MediaItem>>(emptyList())
    val items: StateFlow<List<MediaItem>> = _items.asStateFlow()

    private val _trash = MutableStateFlow<List<MediaItem>>(emptyList())
    val trash: StateFlow<List<MediaItem>> = _trash.asStateFlow()
    private val _expiredTrash=MutableStateFlow<List<MediaItem>>(emptyList())
    val expiredTrash=_expiredTrash.asStateFlow()
    private val _trashDays = MutableStateFlow<Map<Long, Int>>(emptyMap())
    val trashDays = _trashDays.asStateFlow()

    fun recordTrash(items: List<MediaItem>) {
        val now = System.currentTimeMillis()
        val ids = items.map { it.id }.toSet()
        viewModelScope.launch {
            withContext(Dispatchers.IO) {
                try {
                    val trashed = repo.load(true, ids)
                    com.lumio.gallery.data.TrashRetention.record(getApplication<Application>(), trashed, now)
                } catch (_: SecurityException) {
                    // Media access changed while the Android confirmation was displayed.
                }
            }
            pendingIds.addAll(ids)
            queueRefresh()
        }
    }

    private val _favs = MutableStateFlow(prefs.favorites())
    val favs: StateFlow<Set<Long>> = _favs.asStateFlow()

    private var refreshJob: Job? = null
    private var generation: Map<String, Pair<String, Long>>? = null
    private val pendingIds = mutableSetOf<Long>()
    private var collectionChanged = false
    private val storageManager = app.getSystemService(StorageManager::class.java)
    private val volumeCallback = object : StorageManager.StorageVolumeCallback() {
        override fun onStateChanged(volume: StorageVolume) {
            if (!volume.isPrimary) {
                collectionChanged = true
                queueRefresh()
            }
        }
    }
    private val observer = object : ContentObserver(Handler(Looper.getMainLooper())) {
        override fun onChange(selfChange: Boolean, uris: Collection<Uri>, flags: Int) {
            for (uri in uris) {
                val id = uri.lastPathSegment?.toLongOrNull()
                if (id == null) collectionChanged = true else pendingIds.add(id)
            }
            if (uris.isEmpty()) collectionChanged = true
            queueRefresh()
        }
    }

    init {
        app.contentResolver.registerContentObserver(MediaStore.Files.getContentUri("external"), true, observer)
        app.contentResolver.registerContentObserver(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, true, observer)
        app.contentResolver.registerContentObserver(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, true, observer)
        storageManager?.registerStorageVolumeCallback(app.mainExecutor, volumeCallback)
        TrashWorker.schedule(app)
        viewModelScope.launch(Dispatchers.IO) { IndexUpdates.revision.sample(4000).collect { loadSearchCache(_items.value) } }
    }

    private fun queueRefresh() {
        refreshJob?.cancel()
        refreshJob = viewModelScope.launch {
            delay(180)
            val ids = pendingIds.toSet()
            val broad = collectionChanged
            withContext(Dispatchers.IO) { loadMedia(if (broad || ids.isEmpty()) null else ids, broad) }
            pendingIds.removeAll(ids)
            if (broad) collectionChanged = false
        }
    }

    fun refresh(force: Boolean = false) {
        if (force) { collectionChanged = true; IndexWorker.invalidate(getApplication<Application>()) }
        queueRefresh()
    }

    private suspend fun loadMedia(changedIds: Set<Long>?, force: Boolean) {
        try {
            val latest = repo.generation()
            if (generation != latest || force || changedIds != null) {
                val ids = changedIds.takeIf { generation?.mapValues { it.value.first } == latest.mapValues { it.value.first } }
                val media = repo.load(false, ids)
                val trash = repo.load(true, ids)
                kotlinx.coroutines.currentCoroutineContext().ensureActive()
                fun merge(existing: List<MediaItem>, fresh: List<MediaItem>) =
                    if (ids == null) fresh else (existing.filterNot { it.id in ids } + fresh)
                        .sortedWith(compareByDescending<MediaItem> { it.dateMs }.thenByDescending { it.addedSeconds })
                _items.value = merge(_items.value, media)
                _trash.value = merge(_trash.value, trash)
                val review = com.lumio.gallery.data.TrashRetention.review(getApplication<Application>(), _trash.value)
                _expiredTrash.value = review.expired
                _trashDays.value = review.remainingDays
                if (review.deleted.isNotEmpty()) _trash.value = _trash.value.filterNot { it.id in review.deleted }
                generation = latest
                indexPhotos(_items.value)
            }
        } catch (_: SecurityException) {
            kotlinx.coroutines.currentCoroutineContext().ensureActive()
            generation = null
            _items.value = emptyList()
            _trash.value = emptyList()
            _expiredTrash.value = emptyList()
            _trashDays.value = emptyMap()
            indexPhotos(emptyList())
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

    private fun batchUris(list: List<MediaItem>) = list.map { it.uri }.distinct()

    fun trashIntent(list: List<MediaItem>): IntentSender =
        MediaStore.createTrashRequest(cr, batchUris(list), true).intentSender

    fun restoreIntent(list: List<MediaItem>): IntentSender =
        MediaStore.createTrashRequest(cr, batchUris(list), false).intentSender

    fun deleteForeverIntent(list: List<MediaItem>): IntentSender =
        MediaStore.createDeleteRequest(cr, batchUris(list)).intentSender

    override fun onCleared() {
        storageManager?.unregisterStorageVolumeCallback(volumeCallback)
        searchIndex.close()
        getApplication<Application>().contentResolver.unregisterContentObserver(observer)
    }
}

internal fun resolveAlbumItems(scope: String, items: List<MediaItem>, favs: Set<Long>, records: Map<Long, SearchRecord>, albums: List<LocalAlbum>): List<MediaItem> {
    if(scope=="similar_time") return items.filterNot{it.isVideo}.groupBy{it.bucketId to it.name.substringBeforeLast('.').replace(Regex("\\d+"),"#")}.values.flatMap{group->val ordered=group.sortedBy{it.dateMs};ordered.filterIndexed{i,m->(i>0&&m.dateMs-ordered[i-1].dateMs<=3000)||(i<ordered.lastIndex&&ordered[i+1].dateMs-m.dateMs<=3000)}}.sortedByDescending{it.dateMs}
    if (scope == "duplicates") return items.filter { it.isIndexable() && records[it.id]?.exactHash?.isNotEmpty() == true }.groupBy { records[it.id]!!.exactHash }.values.flatMap { it.drop(1) }
    if (scope == "documents") return items.filter {
        it.isIndexable() && records[it.id]?.text?.let { words -> containsSearchTerms(words, "document") } == true
    }
    val album = albums.firstOrNull { it.id == scope } ?: return scopeItems(scope, items, favs)
    return when (album.kind) {
        "auto" -> items.filter { matchesSearch(it, records[it.id], album.query, it.id in favs) }
        "album" -> items.filter { it.uri.toString() in album.members }
        "group" -> items.filter { item -> album.members.any { member ->
            val child = albums.firstOrNull { it.id == member }
            if (child?.kind == "group") false else resolveAlbumItems(member, listOf(item), favs, records, albums).isNotEmpty()
        } }
        else -> emptyList()
    }
}

/** scope: all | fav | videos | screenshots | gif | pano | bucket_<id> */
fun scopeItems(scope: String, items: List<MediaItem>, favs: Set<Long>): List<MediaItem> = when {
    scope == "all" -> items
    scope == "recent" -> items.sortedByDescending { it.addedSeconds }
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
    scope == "similar_time" -> "Similar by name and time"
    scope == "duplicates" -> "Duplicate photos"
    scope == "documents" -> "Documents"
    scope == "all" -> "Pictures"
    scope == "recent" -> "Recent"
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
