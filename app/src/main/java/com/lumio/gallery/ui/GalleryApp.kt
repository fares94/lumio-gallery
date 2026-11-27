package com.lumio.gallery.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import com.lumio.gallery.ui.screens.AlbumsScreen
import com.lumio.gallery.ui.screens.CollectionsScreen
import com.lumio.gallery.ui.screens.MenuScreen
import com.lumio.gallery.ui.screens.ScopeScreen
import com.lumio.gallery.ui.screens.ShotTypesScreen
import com.lumio.gallery.ui.screens.TrashScreen
import com.lumio.gallery.ui.screens.ViewerScreen
import com.lumio.gallery.ui.screens.SearchScreen

private val TAB_ROUTES = setOf("pictures", "albums", "collections", "menu")

@Composable
fun GalleryApp(vm: GalleryViewModel) {
    val nav = rememberNavController()
    var navHidden by remember { mutableStateOf(false) }
    val entry by nav.currentBackStackEntryAsState()
    val route = entry?.destination?.route
    val showNav = route in TAB_ROUTES && !navHidden

    fun openScope(s: String) { nav.navigate("grid/$s") }
    fun openViewer(scope: String, id: Long) { nav.navigate("viewer/$scope/$id") }

    Box(Modifier.fillMaxSize()) {
        NavHost(
            navController = nav,
            startDestination = "pictures",
            enterTransition = { fadeIn(tween(220)) + scaleIn(initialScale = 0.96f, animationSpec = tween(220)) },
            exitTransition = { fadeOut(tween(150)) },
            popEnterTransition = { fadeIn(tween(220)) + scaleIn(initialScale = 0.96f, animationSpec = tween(220)) },
            popExitTransition = { fadeOut(tween(150)) }
        ) {
            composable("pictures") {
                ScopeScreen(vm, "all", true, { navHidden = it }, {}, { openViewer("all", it.id) }, onSearch = { nav.navigate("search") })
            }
            composable("albums") { AlbumsScreen(vm, { nav.navigate("search") }) { openScope(it) } }
            composable("collections") { CollectionsScreen(vm, { nav.navigate("search") }) { openScope(it) } }
            composable("search") { SearchScreen(vm, { nav.popBackStack() }) { openViewer("search", it.id) } }
            composable("menu") {
                MenuScreen(
                    vm,
                    onScope = { openScope(it) },
                    onShots = { nav.navigate("shots") },
                    onTrash = { nav.navigate("trash") }
                )
            }
            composable(
                "grid/{scope}",
                arguments = listOf(navArgument("scope") { type = NavType.StringType })
            ) { e ->
                val s = e.arguments?.getString("scope") ?: "all"
                ScopeScreen(vm, s, false, { navHidden = it }, { nav.popBackStack() }, { openViewer(s, it.id) }, onSearch = { nav.navigate("search") })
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
                ViewerScreen(vm, s, id) { nav.popBackStack() }
            }
            composable("shots") { ShotTypesScreen(vm, { openScope(it) }) { nav.popBackStack() } }
            composable("trash") { TrashScreen(vm) { nav.popBackStack() } }
        }

        AnimatedVisibility(
            visible = showNav,
            modifier = Modifier.align(Alignment.BottomCenter),
            enter = slideInVertically { it } + fadeIn(),
            exit = slideOutVertically { it } + fadeOut()
        ) {
            BottomNav(route) { r ->
                nav.navigate(r) {
                    popUpTo(nav.graph.findStartDestination().id) { saveState = true }
                    launchSingleTop = true
                    restoreState = true
                }
            }
        }
    }
}
