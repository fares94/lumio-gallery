package com.lumio.gallery.ui

import android.app.Activity
import android.content.Intent
import androidx.compose.runtime.LaunchedEffect
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import com.lumio.gallery.widget.WidgetPhotos
import com.lumio.gallery.R
import android.net.Uri
import android.os.SystemClock
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.ExperimentalSharedTransitionApi
import androidx.compose.animation.SharedTransitionLayout
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.ui.unit.dp
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import com.lumio.gallery.data.MediaItem
import com.lumio.gallery.ui.screens.AlbumSlideshow
import com.lumio.gallery.ui.screens.AlbumsScreen
import com.lumio.gallery.ui.screens.CollectionsScreen
import com.lumio.gallery.ui.screens.MenuPopup
import com.lumio.gallery.ui.screens.SettingsScreen
import com.lumio.gallery.ui.screens.CollageScreen
import com.lumio.gallery.ui.screens.ScopeScreen
import com.lumio.gallery.ui.screens.ShotTypesScreen
import com.lumio.gallery.ui.screens.TrashScreen
import com.lumio.gallery.ui.screens.ViewerScreen
import com.lumio.gallery.ui.screens.SearchScreen
import com.lumio.gallery.ui.screens.PeopleFilterScreen
import com.lumio.gallery.ui.theme.Appearance
import com.lumio.gallery.ui.theme.ThemeColor

private const val BACKUP_ROUTE = "backup"

private val GALLERY_TABS = setOf("pictures", "albums", "collections")
private val SHORTCUT_SCOPES = setOf("videos", "fav", "recent")

@OptIn(ExperimentalSharedTransitionApi::class)
@Composable
fun GalleryApp(vm: GalleryViewModel, widgetRequest: Intent? = null, onWidgetRequestHandled: () -> Unit = {}, backupRequest: Intent? = null, onBackupRequestHandled: () -> Unit = {}) {
    val nav = rememberNavController()
    var navHidden by remember { mutableStateOf(false) }
    var tabSelecting by remember { mutableStateOf(false) }
    val entry by nav.currentBackStackEntryAsState()
    val route = entry?.destination?.route
    var collage by remember { mutableStateOf<List<Uri>?>(null) }
    var slideshow by remember { mutableStateOf<Pair<List<MediaItem>, Long?>?>(null) }
    val focus = LocalFocusManager.current
    fun openCollage(photos: List<Uri>) {
        focus.clearFocus()
        collage = photos
    }
    fun openSlideshow(photos: List<MediaItem>, start: Long?) {
        if (photos.isEmpty()) return
        focus.clearFocus()
        slideshow = photos to start
    }
    val tiles = remember { ViewerTiles() }
    var viewer by remember { mutableStateOf<ViewerSession?>(null) }
    val visibleViewer = viewer?.takeIf { it.grid == entry?.id }
    var widgetPhoto by remember { mutableStateOf<MediaItem?>(null) }
    val overlay = collage != null || slideshow != null || visibleViewer != null || widgetPhoto != null
    val context = LocalContext.current
    var navigation by remember(context) { mutableStateOf(NavigationShortcuts.load(context)) }
    val scopeArgument = entry?.arguments?.getString("scope")
    val destination = if (route == "grid/{scope}" && scopeArgument in SHORTCUT_SCOPES) scopeArgument else route
    var menuOpen by remember { mutableStateOf(false) }
    val drag = remember { ShortcutDrag() }
    val showNav = (destination in GALLERY_TABS || destination in navigation.tabs) && !navHidden && !overlay
    LaunchedEffect(destination) { navHidden = false; tabSelecting = false; menuOpen = false; drag.editing = false }
    fun openShortcut(shortcut: String, asTab: Boolean) {
        val target = if (shortcut in SHORTCUT_SCOPES) "grid/$shortcut" else shortcut
        nav.navigate(target) {
            if (asTab || shortcut in GALLERY_TABS) {
                popUpTo(nav.graph.findStartDestination().id) { saveState = true }
                restoreState = shortcut in GALLERY_TABS
            }
            launchSingleTop = true
        }
    }
    LaunchedEffect(backupRequest, entry != null) {
        if (backupRequest != null && entry != null) {
            collage = null
            slideshow = null
            viewer = null
            widgetPhoto = null
            nav.navigate(BACKUP_ROUTE) { launchSingleTop = true }
            onBackupRequestHandled()
        }
    }
    LaunchedEffect(widgetRequest) {
        val requested = widgetRequest?.let(WidgetPhotos::requestedPhoto) ?: return@LaunchedEffect
        val photo = withContext(Dispatchers.IO) {
            try { WidgetPhotos.resolvePhoto(context, requested) } catch (_: SecurityException) { null }
        }
        if (photo != null) {
            collage = null
            slideshow = null
            viewer = null
            widgetPhoto = photo
        } else {
            widgetPhoto = null
            Toast.makeText(context, R.string.widget_empty, Toast.LENGTH_SHORT).show()
        }
        onWidgetRequestHandled()
    }
    var lastBack by remember(route) { mutableStateOf<Long?>(null) }
    var exitToast by remember { mutableStateOf<Toast?>(null) }

    fun openScope(s: String) { nav.navigate(if (vm.localAlbums.value.firstOrNull { it.id == s }?.kind == "group") "group/$s" else "grid/$s") }
    fun openViewer(scope: String, item: MediaItem) {
        val grid = entry?.id ?: return
        focus.clearFocus()
        viewer = ViewerSession(grid, scope, tiles.visible(ViewerTileKey(grid, item.id)), item)
    }

    SharedTransitionLayout(Modifier.fillMaxSize()) {
        CompositionLocalProvider(LocalViewerTiles provides tiles) {
            Box(Modifier.fillMaxSize()) {
                NavHost(
                    navController = nav,
                    modifier = Modifier
                        .then(if (showNav && destination !in GALLERY_TABS && destination !in SHORTCUT_SCOPES)
                            Modifier.padding(bottom = 84.dp) else Modifier)
                        .then(if (overlay) Modifier.clearAndSetSemantics {} else Modifier),
                    startDestination = "pictures",
                    enterTransition = { fadeIn(tween(220)) + scaleIn(initialScale = 0.96f, animationSpec = tween(220)) },
                    exitTransition = { fadeOut(tween(150)) },
                    popEnterTransition = { fadeIn(tween(220)) + scaleIn(initialScale = 0.96f, animationSpec = tween(220)) },
                    popExitTransition = { fadeOut(tween(150)) }
                ) {
                    composable("pictures") { e ->
                        CompositionLocalProvider(LocalViewerGrid provides e.id) {
                            ScopeScreen(vm, "all", true, { navHidden = it }, {}, { openViewer("displayed:all", it) }, onSearch = { nav.navigate("search") }, onBackup = { nav.navigate(BACKUP_ROUTE) }, onSelectionChange = { tabSelecting = it }, onCollage = ::openCollage, onSlideshow = ::openSlideshow)
                        }
                    }
                    composable(BACKUP_ROUTE) {
                        com.lumio.gallery.backup.BackupScreen { nav.popBackStack() }
                    }
                    composable("albums") { AlbumsScreen(vm, { nav.navigate("search") }, { tabSelecting = it }) { openScope(it) } }
                    composable("collections") { CollectionsScreen(vm, { nav.navigate("search") }, { nav.navigate("people") }) { openScope(it) } }
                    composable("search") { e ->
                        CompositionLocalProvider(LocalViewerGrid provides e.id) {
                            SearchScreen(vm, { nav.popBackStack() }) { openViewer("search", it) }
                        }
                    }
                    composable("group/{scope}") { e -> com.lumio.gallery.ui.screens.GroupScreen(vm, e.arguments?.getString("scope").orEmpty(), { nav.popBackStack() }) { openScope(it) } }
                    composable("settings") { SettingsScreen { nav.popBackStack() } }
                    composable("studio") { CollageScreen(emptyList(), { nav.popBackStack() }, { vm.refresh() }) }
                    composable(
                        "grid/{scope}",
                        arguments = listOf(navArgument("scope") { type = NavType.StringType })
                    ) { e ->
                        val s = e.arguments?.getString("scope") ?: "all"
                        CompositionLocalProvider(LocalViewerGrid provides e.id) {
                            ScopeScreen(vm, s, false, { navHidden = it }, { nav.popBackStack() }, { openViewer("displayed:$s", it) }, onSearch = { nav.navigate("search") }, onCollage = ::openCollage, onSlideshow = ::openSlideshow)
                        }
                    }
                    composable(
                        "viewer/{scope}/{id}",
                        arguments = listOf(
                            navArgument("scope") { type = NavType.StringType },
                            navArgument("id") { type = NavType.LongType }
                        )
                    ) { e ->
                        val s = e.arguments?.getString("scope") ?: "all"
                        val id = e.arguments?.getLong("id") ?: 0L
                        ViewerScreen(vm, s, id, { nav.navigate("edit/${it.id}") }, onBack = { nav.popBackStack() })
                    }
                    composable("edit/{id}", arguments = listOf(navArgument("id") { type = NavType.LongType })) { e ->
                        val id = e.arguments?.getLong("id") ?: 0L
                        val item = vm.items.value.firstOrNull { it.id == id }
                        if (item != null) if(item.isVideo) com.lumio.gallery.ui.screens.VideoEditorScreen(item,{nav.popBackStack()},{vm.refresh()}) else com.lumio.gallery.ui.screens.PhotoEditorScreen(item, { nav.popBackStack() }, { vm.refresh() })
                    }
                    composable("people") { e ->
                        CompositionLocalProvider(LocalViewerGrid provides e.id) {
                            PeopleFilterScreen(vm, { nav.popBackStack() },
                                { openViewer("displayed:people", it) })
                        }
                    }
                    composable("find-duplicates") {
                        com.lumio.gallery.ui.screens.DuplicateScreen(vm) { nav.popBackStack() }
                    }
                    composable("memories") { e ->
                        CompositionLocalProvider(LocalViewerGrid provides e.id) {
                            com.lumio.gallery.ui.screens.OnThisDay(vm, { nav.popBackStack() }) { openViewer("displayed:memories", it) }
                        }
                    }
                    composable("shots") { ShotTypesScreen(vm, { openScope(it) }) { nav.popBackStack() } }
                    composable("trash") { TrashScreen(vm) { nav.popBackStack() } }
                    composable("private") { com.lumio.gallery.ui.screens.PrivateAlbumScreen({ nav.popBackStack() }, { vm.refresh() }) }
                }

                if (menuOpen && showNav) {
                    Box(Modifier.matchParentSize().clickable(onClick = { menuOpen = false }).clearAndSetSemantics {})
                }
                AnimatedVisibility(
                    visible = showNav,
                    modifier = Modifier.align(Alignment.BottomCenter),
                    enter = slideInVertically { it } + fadeIn(),
                    exit = slideOutVertically { it } + fadeOut()
                ) {
                    androidx.compose.foundation.layout.Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        val active = if (menuOpen && Appearance.color == ThemeColor.BLACK) "menu" else destination
                        val update: (NavigationShortcuts) -> Unit = { updated -> navigation = updated; updated.save(context) }
                        MenuPopup(menuOpen, { menuOpen = false }, navigation, update, drag) {
                            openShortcut(it, asTab = false)
                        }
                        if (drag.editing && !menuOpen) {
                            androidx.compose.material3.Surface(Modifier.padding(horizontal = 20.dp), shape = androidx.compose.material3.MaterialTheme.shapes.large) {
                                androidx.compose.foundation.layout.Row(
                                    Modifier.padding(start = 12.dp, end = 4.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    androidx.compose.material3.Text(
                                        androidx.compose.ui.res.stringResource(R.string.nav_customize_hint),
                                        Modifier.weight(1f),
                                        style = androidx.compose.material3.MaterialTheme.typography.bodySmall
                                    )
                                    androidx.compose.material3.TextButton(onClick = { drag.editing = false }) {
                                        androidx.compose.material3.Text(androidx.compose.ui.res.stringResource(R.string.label_done))
                                    }
                                }
                            }
                        }
                        BottomNav(active, onSelect = { if (!drag.editing) { menuOpen = false; openShortcut(it, asTab = true) } },
                            onMenu = { menuOpen = !menuOpen }, tabs = navigation.tabs, drag = drag,
                            targets = navigation.tabs + navigation.menu, onDragAbove = { menuOpen = true },
                            onDrop = { from, to -> update(navigation.drop(from, to)) })
                    }
                }
                visibleViewer?.let { session ->
                    androidx.compose.runtime.key(session) {
                        GalleryViewerOverlay(session, tiles, vm, onEdit = { nav.navigate("edit/${it.id}") }) { viewer = null }
                    }
                }
                widgetPhoto?.let { photo ->
                    androidx.compose.runtime.key(photo.uri) {
                        ViewerScreen(vm, "widget", photo.id,
                            onEdit = {
                                if (vm.items.value.any { item -> item.uri == photo.uri }) {
                                    widgetPhoto = null
                                    nav.navigate("edit/${it.id}")
                                }
                            },
                            onBack = { widgetPhoto = null }, standalonePhoto = photo)
                    }
                }
                collage?.let { CollageScreen(it, { collage = null }, { vm.refresh() }) }
                slideshow?.let { (photos, start) -> AlbumSlideshow(photos, start) { slideshow = null } }
            }
        }
    }
    BackHandler(showNav && (menuOpen || drag.editing)) {
        menuOpen = false
        drag.editing = false
    }
    BackHandler(route in GALLERY_TABS && !tabSelecting && !overlay && !menuOpen && !drag.editing) {
        val now = SystemClock.elapsedRealtime()
        val previous = lastBack
        exitToast?.cancel()
        if (previous != null && now - previous <= 2000L) {
            (context as? Activity)?.finish()
        } else {
            lastBack = now
            exitToast = Toast.makeText(context, "Press back again to exit", Toast.LENGTH_SHORT).also { it.show() }
        }
    }
}
