package com.lumio.gallery.widget

import android.Manifest
import android.app.PendingIntent
import android.app.KeyguardManager
import android.content.ContentUris
import android.net.Uri
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.ImageDecoder
import android.os.Build
import android.os.Bundle
import android.provider.MediaStore
import android.util.Size
import android.view.View
import android.widget.RemoteViews
import androidx.core.content.ContextCompat
import androidx.work.*
import com.lumio.gallery.MainActivity
import com.lumio.gallery.R
import com.lumio.gallery.data.AlbumStore
import com.lumio.gallery.data.MediaItem
import com.lumio.gallery.data.MediaRepository
import com.lumio.gallery.data.OfflineSearchIndex
import com.lumio.gallery.data.Prefs
import com.lumio.gallery.ui.resolveAlbumItems
import java.time.Instant
import java.time.ZoneId
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

internal data class WidgetConfig(val source: String, val selected: Set<String>, val slideshow: Boolean)

internal object WidgetPhotos {
    private const val OPEN_PHOTO = "com.lumio.gallery.OPEN_WIDGET_PHOTO"
    val supportedIntervals = (15..60 step 5).toList()

    fun interval(context: Context): Int = store(context).getInt("slideshow_minutes", 15)
        .takeIf { it in supportedIntervals } ?: 15

    fun setInterval(context: Context, minutes: Int) {
        require(minutes in supportedIntervals)
        store(context).edit().putInt("slideshow_minutes", minutes).apply()
        refresh(context)
    }

    fun photoIntent(context: Context, item: MediaItem): Intent =
        Intent(context, MainActivity::class.java).setAction(OPEN_PHOTO)
            .setData(Uri.Builder().scheme("lumio").authority("widget-photo").appendPath(key(item)).build())
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)

    fun requestedPhoto(intent: Intent): String? =
        intent.data?.takeIf { intent.action == OPEN_PHOTO && it.scheme == "lumio" &&
            it.authority == "widget-photo" }?.pathSegments?.singleOrNull()

    fun resolvePhoto(context: Context, selected: String): MediaItem? {
        if (!canDisplay(context)) return null
        val id = runCatching { ContentUris.parseId(Uri.parse(selected.substringBeforeLast('#'))) }.getOrNull()
            ?: return null
        return publicPhotos(context, setOf(id)).singleOrNull { key(it) == selected }?.takeIf { item ->
            runCatching { context.contentResolver.openFileDescriptor(item.uri, "r")?.use { true } == true }
                .getOrDefault(false)
        }
    }

    private fun canDisplay(context: Context): Boolean =
        context.getSystemService(android.os.UserManager::class.java)?.isUserUnlocked == true &&
            context.getSystemService(KeyguardManager::class.java)?.isDeviceLocked == false && hasPhotoAccess(context)

    private const val PERIODIC = "lumio-widget-periodic"
    private const val REFRESH = "lumio-widget-refresh"
    private const val CHANGES = "lumio-widget-media-changes"
    private const val BLOCKED = "private_originals"
    private val privacyLock = Any()
    private fun store(context: Context) = context.getSharedPreferences("lumio_widgets", Context.MODE_PRIVATE)

    fun ids(context: Context, manager: AppWidgetManager = AppWidgetManager.getInstance(context)): IntArray =
        manager.getAppWidgetIds(ComponentName(context, PhotoWidgetProvider::class.java))

    fun read(context: Context, id: Int): WidgetConfig? {
        val prefs = store(context)
        return WidgetConfig(
            prefs.getString("source_$id", null) ?: return null,
            prefs.getStringSet("selected_$id", emptySet()).orEmpty().toSet(),
            prefs.getBoolean("slideshow_$id", false)
        )
    }

    fun save(context: Context, id: Int, config: WidgetConfig) {
        synchronized(privacyLock) {
            store(context).edit().putString("source_$id", config.source)
                .putStringSet("selected_$id", config.selected).putBoolean("slideshow_$id", config.slideshow).apply()
            AppWidgetManager.getInstance(context).updateAppWidget(id, views(context, id, null))
        }
        refresh(context)
    }

    fun remove(context: Context, deleted: IntArray) {
        val editor = store(context).edit()
        for (id in deleted) editor.remove("source_$id").remove("selected_$id").remove("slideshow_$id").remove("last_$id")
        editor.apply()
        refresh(context)
    }

    fun key(item: MediaItem) = "${item.uri}#${item.addedSeconds}"

    private fun hasPhotoAccess(context: Context): Boolean {
        val primary = if (Build.VERSION.SDK_INT >= 33) Manifest.permission.READ_MEDIA_IMAGES
        else Manifest.permission.READ_EXTERNAL_STORAGE
        return ContextCompat.checkSelfPermission(context, primary) == PackageManager.PERMISSION_GRANTED ||
            (Build.VERSION.SDK_INT >= 34 && ContextCompat.checkSelfPermission(
                context, Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED
            ) == PackageManager.PERMISSION_GRANTED)
    }

    fun publicPhotos(context: Context, ids: Set<Long>? = null): List<MediaItem> {
        if (!hasPhotoAccess(context)) return emptyList()
        val hidden = AlbumStore(context).hidden()
        val blocked = store(context).getStringSet(BLOCKED, emptySet()).orEmpty()
        // Only current, non-trashed MediaStore photos are eligible. Vault files never enter this list.
        return MediaRepository(context).load(false, ids, photosOnly = true).filter {
            key(it) !in blocked && "bucket_${it.bucketId}" !in hidden
        }
    }

    fun blockPrivateOriginals(context: Context, items: List<MediaItem>) {
        synchronized(privacyLock) {
            val preferences = store(context)
            val blocked = preferences.getStringSet(BLOCKED, emptySet()).orEmpty() + items.map(::key)
            check(preferences.edit().putStringSet(BLOCKED, blocked).commit())
            val manager = AppWidgetManager.getInstance(context)
            ids(context, manager).forEach { manager.updateAppWidget(it, views(context, it, null)) }
        }
        refresh(context)
    }

    fun clearAndRefresh(context: Context) {
        synchronized(privacyLock) {
            val manager = AppWidgetManager.getInstance(context)
            ids(context, manager).forEach { manager.updateAppWidget(it, views(context, it, null)) }
        }
        refresh(context)
    }

    fun periodicRequest(context: Context, slideshow: Boolean): PeriodicWorkRequest {
        val minutes = (if (slideshow) interval(context) else 60).toLong()
        return PeriodicWorkRequestBuilder<PhotoWidgetWorker>(minutes, TimeUnit.MINUTES)
            .setInitialDelay(minutes, TimeUnit.MINUTES)
            .setInputData(workDataOf("advance" to slideshow)).build()
    }

    fun refresh(context: Context) {
        if (ids(context).isEmpty()) return
        val manager = WorkManager.getInstance(context)
        manager.enqueueUniqueWork(REFRESH, ExistingWorkPolicy.REPLACE, OneTimeWorkRequestBuilder<PhotoWidgetWorker>().build())
        val slideshow = ids(context).any { read(context, it)?.slideshow == true }
        manager.enqueueUniquePeriodicWork(PERIODIC, ExistingPeriodicWorkPolicy.UPDATE,
            periodicRequest(context, slideshow))
        watchChanges(manager, ExistingWorkPolicy.KEEP)
    }

    private fun watchChanges(manager: WorkManager, policy: ExistingWorkPolicy) {
        val constraints = Constraints.Builder()
            .addContentUriTrigger(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, true)
            .addContentUriTrigger(MediaStore.Files.getContentUri("external"), true)
            .setTriggerContentUpdateDelay(1, TimeUnit.SECONDS)
            .setTriggerContentMaxDelay(5, TimeUnit.SECONDS)
            .build()
        manager.enqueueUniqueWork(CHANGES, policy, OneTimeWorkRequestBuilder<PhotoWidgetWorker>()
            .setConstraints(constraints).setInputData(workDataOf("watch" to true)).build())
    }

    fun rearm(context: Context) = watchChanges(WorkManager.getInstance(context), ExistingWorkPolicy.APPEND_OR_REPLACE)

    fun stop(context: Context) {
        WorkManager.getInstance(context).apply {
            cancelUniqueWork(REFRESH)
            cancelUniqueWork(PERIODIC)
            cancelUniqueWork(CHANGES)
        }
    }

    fun candidates(context: Context, config: WidgetConfig, photos: List<MediaItem>): List<MediaItem> {
        val source = config.source
        return when {
            source == "manual" -> photos.filter { key(it) in config.selected }
            source == "camera" -> photos.filter {
                it.bucketName.equals("Camera", true) || it.relativePath.trim('/').equals("DCIM/Camera", true)
            }
            source == "people" -> OfflineSearchIndex(context).let { index ->
                try { index.peoplePhotos(photos) } finally { index.close() }
            }
            source.startsWith("date:") -> photos.filter { period(it, source.length == 12) == source }
            else -> {
                val store = AlbumStore(context)
                val hidden = store.hidden()
                val albums = store.albums().filterNot { it.id in hidden }.map { album ->
                    if (album.kind == "group") album.copy(members = album.members - hidden) else album
                }
                if (source in hidden || (source.startsWith("local_") && albums.none { it.id == source })) return emptyList()
                val album = albums.firstOrNull { it.id == source }
                val needsSearch = source == "duplicates" || album?.kind == "auto" ||
                    (album?.kind == "group" && albums.any { it.id in album.members && it.kind == "auto" })
                val records = if (needsSearch) OfflineSearchIndex(context).let { index ->
                    try { index.snapshot(photos) } finally { index.close() }
                } else emptyMap()
                resolveAlbumItems(source, photos, Prefs(context).favorites(), records, albums)
            }
        }
    }

    fun period(item: MediaItem, month: Boolean): String {
        val date = Instant.ofEpochMilli(item.dateMs).atZone(ZoneId.systemDefault()).toLocalDate()
        return if (month) "date:${java.time.YearMonth.from(date)}" else "date:${date.year}"
    }

    fun previous(context: Context, id: Int): String? = store(context).getString("last_$id", null)

    fun publish(context: Context, manager: AppWidgetManager, id: Int, config: WidgetConfig?, item: MediaItem?, bitmap: Bitmap?) {
        synchronized(privacyLock) {
            if (read(context, id) != config || id !in ids(context, manager)) return
            val hidden = AlbumStore(context).hidden()
            val allowed = item != null && bitmap != null && canDisplay(context) &&
                key(item) !in store(context).getStringSet(BLOCKED, emptySet()).orEmpty() &&
                "bucket_${item.bucketId}" !in hidden && config?.source !in hidden
            manager.updateAppWidget(id, views(context, id, bitmap.takeIf { allowed }, item.takeIf { allowed }))
            store(context).edit().putString("last_$id", item?.takeIf { allowed }?.let(::key)).apply()
        }
    }

    private fun views(context: Context, id: Int, bitmap: Bitmap?, item: MediaItem? = null) =
        RemoteViews(context.packageName, R.layout.photo_widget).apply {
            setImageViewBitmap(R.id.widget_image, bitmap)
            setViewVisibility(R.id.widget_image, if (bitmap == null) View.GONE else View.VISIBLE)
            setViewVisibility(R.id.widget_placeholder, if (bitmap == null) View.VISIBLE else View.GONE)
            val target = when {
                item != null -> photoIntent(context, item)
                read(context, id) == null -> Intent(context, PhotoWidgetConfiguration::class.java)
                    .putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, id)
                else -> Intent(context, MainActivity::class.java)
            }
            setOnClickPendingIntent(R.id.widget_root, PendingIntent.getActivity(context, id, target,
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT))
        }
}

class PhotoWidgetProvider : AppWidgetProvider() {
    override fun onUpdate(context: Context, manager: AppWidgetManager, ids: IntArray) = WidgetPhotos.refresh(context)

    override fun onAppWidgetOptionsChanged(context: Context, manager: AppWidgetManager, id: Int, options: Bundle) =
        WidgetPhotos.refresh(context)

    override fun onDeleted(context: Context, ids: IntArray) = WidgetPhotos.remove(context, ids)

    override fun onDisabled(context: Context) = WidgetPhotos.stop(context)
}

class PhotoWidgetWorker(context: Context, parameters: WorkerParameters) : CoroutineWorker(context, parameters) {
    override suspend fun doWork(): Result = withContext(Dispatchers.IO) {
        val context = applicationContext
        val manager = AppWidgetManager.getInstance(context)
        val ids = WidgetPhotos.ids(context, manager)
        if (ids.isEmpty()) return@withContext Result.success()
        val photos = runCatching { WidgetPhotos.publicPhotos(context) }.getOrDefault(emptyList())
        val advance = inputData.getBoolean("advance", false)
        for (id in ids) {
            ensureActive()
            val config = WidgetPhotos.read(context, id)
            val candidates = config?.let { runCatching { WidgetPhotos.candidates(context, it, photos) }.getOrDefault(emptyList()) }.orEmpty()
            val last = WidgetPhotos.previous(context, id)
            val previous = candidates.indexOfFirst { WidgetPhotos.key(it) == last }
            val start = when {
                previous == -1 -> 0
                advance && config?.slideshow == true -> (previous + 1) % candidates.size
                else -> previous
            }
            val options = manager.getAppWidgetOptions(id)
            val shortSide = maxOf(options.getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_WIDTH),
                options.getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_HEIGHT))
            val pixels = (shortSide * context.resources.displayMetrics.density).toInt().coerceIn(192, 640)
            var shown: MediaItem? = null
            var bitmap: Bitmap? = null
            try {
                for (step in candidates.indices) {
                    ensureActive()
                    val item = candidates[(start + step) % candidates.size]
                    bitmap = thumbnail(context, item, pixels)
                    if (bitmap != null) {
                        shown = item
                        break
                    }
                }
                ensureActive()
                WidgetPhotos.publish(context, manager, id, config, shown, bitmap)
            } finally {
                bitmap?.recycle()
            }
        }
        if (inputData.getBoolean("watch", false)) WidgetPhotos.rearm(context)
        Result.success()
    }

    private fun thumbnail(context: Context, item: MediaItem, pixels: Int): Bitmap? = try {
        // ImageDecoder reads and scales directly from content, without writing a public cache copy.
        ImageDecoder.decodeBitmap(ImageDecoder.createSource(context.contentResolver, item.uri)) { decoder, info, _ ->
            val size: Size = info.size
            val scale = minOf(1f, pixels.toFloat() / maxOf(size.width, size.height))
            decoder.setTargetSize((size.width * scale).toInt().coerceAtLeast(1), (size.height * scale).toInt().coerceAtLeast(1))
            decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
        }
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (_: Exception) {
        null
    }
}
