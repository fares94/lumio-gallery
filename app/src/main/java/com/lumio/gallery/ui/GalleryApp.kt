package com.lumio.gallery.ui

import android.app.Activity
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
import androidx.compose.foundation.layout.fillMaxSize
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
import com.lumio.gallery.ui.screens.PeopleScreen
import com.lumio.gallery.ui.theme.Appearance
import com.lumio.gallery.ui.theme.ThemeColor

private val TAB_ROUTES = setOf("pictures", "albums", "collections")

@OptIn(ExperimentalSharedTransitionApi::class)
@Composable
fun GalleryApp(vm: GalleryViewModel) {
    val nav = rememberNavController()
    var navHidden by remember { mutableStateOf(false) }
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
    val overlay = collage != null || slideshow != null || visibleViewer != null
    val showNav = route in TAB_ROUTES && !navHidden && collage == null && slideshow == null
    val context = LocalContext.current
    var lastBack by remember(route) { mutableStateOf<Long?>(null) }
    var exitToast by remember { mutableStateOf<Toast?>(null) }
    var tabSelecting by remember { mutableStateOf(false) }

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
                    modifier = if (!overlay) Modifier else Modifier.clearAndSetSemantics {},
                    startDestination = "pictures",
                    enterTransition = { fadeIn(tween(220)) + scaleIn(initialScale = 0.96f, animationSpec = tween(220)) },
                    exitTransition = { fadeOut(tween(150)) },
                    popEnterTransition = { fadeIn(tween(220)) + scaleIn(initialScale = 0.96f, animationSpec = tween(220)) },
                    popExitTransition = { fadeOut(tween(150)) }
                ) {
                    composable("pictures") { e ->
                        CompositionLocalProvider(LocalViewerGrid provides e.id) {
                            ScopeScreen(vm, "all", true, { navHidden = it }, {}, { openViewer("displayed:all", it) }, onSearch = { nav.navigate("search") }, onSelectionChange = { tabSelecting = it }, onCollage = ::openCollage, onSlideshow = ::openSlideshow)
                        }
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
                        if (item != null) if(item.isVideo) com.lumio.gallery.ui.screens.VideoEditorScreen(item,{nav.popBackStack()},{vm.refresh()}) else com.lumio.gallery.ui.screens.PhotoEditorScreen(vm, item, { nav.popBackStack() }, { vm.refresh() }, ::openSlideshow)
                    }
                    composable("people") { e ->
                        CompositionLocalProvider(LocalViewerGrid provides e.id) {
                            PeopleFilterScreen(vm, { nav.popBackStack() }, { nav.navigate("people-groups") },
                                { openViewer("displayed:people", it) })
                        }
                    }
                    composable("people-groups") {
                        PeopleScreen(vm, null, { nav.popBackStack() }, { nav.navigate("person/$it") }, {})
                    }
                    composable("person/{personId}", arguments = listOf(navArgument("personId") { type = NavType.LongType })) { e ->
                        val id = e.arguments?.getLong("personId")
                        PeopleScreen(vm, id, { nav.popBackStack() }, {}, { openViewer("displayed:person_$id", it) })
                    }
                    composable("shots") { ShotTypesScreen(vm, { openScope(it) }) { nav.popBackStack() } }
                    composable("trash") { TrashScreen(vm) { nav.popBackStack() } }
                    composable("private") { com.lumio.gallery.ui.screens.PrivateAlbumScreen({ nav.popBackStack() }, { vm.refresh() }) }
                }

                AnimatedVisibility(
                    visible = showNav,
                    modifier = Modifier.align(Alignment.BottomCenter),
                    enter = slideInVertically { it } + fadeIn(),
                    exit = slideOutVertically { it } + fadeOut()
                ) {
                    Box {
                        var menuOpen by remember { mutableStateOf(false) }
                        val active = if (menuOpen && Appearance.color == ThemeColor.BLACK) "menu" else route
                        BottomNav(active, onSelect = { destination ->
                            nav.navigate(destination) {
                                popUpTo(nav.graph.findStartDestination().id) { saveState = true }
                                launchSingleTop = true
                                restoreState = true
                            }
                        }, onMenu = { menuOpen = true })
                        MenuPopup(menuOpen, { menuOpen = false }) { destination ->
                            when (destination) {
                                "videos", "fav", "recent" -> openScope(destination)
                                else -> nav.navigate(destination)
                            }
                        }
                    }
                }
                visibleViewer?.let { session ->
                    androidx.compose.runtime.key(session) {
                        GalleryViewerOverlay(session, tiles, vm, onEdit = { nav.navigate("edit/${it.id}") }) { viewer = null }
                    }
                }
                collage?.let { CollageScreen(it, { collage = null }, { vm.refresh() }) }
                slideshow?.let { (photos, start) -> AlbumSlideshow(photos, start) { slideshow = null } }
            }
        }
    }
    BackHandler(route in TAB_ROUTES && !tabSelecting && !overlay) {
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
