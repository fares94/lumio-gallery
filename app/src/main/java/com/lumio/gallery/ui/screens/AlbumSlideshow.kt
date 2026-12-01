package com.lumio.gallery.ui.screens

import android.app.Activity
import android.os.SystemClock
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.unit.LayoutDirection
import com.lumio.gallery.R
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.dp
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import coil.compose.AsyncImage
import com.lumio.gallery.data.MediaItem
import kotlinx.coroutines.delay
import kotlin.math.roundToInt

private enum class SlideEffect(val label: String) {
    FADE("Fade"), SLIDE("Slide"), ZOOM("Zoom"), NONE("None")
}

@Composable
@OptIn(ExperimentalLayoutApi::class)
internal fun AlbumSlideshow(photos: List<MediaItem>, startId: Long?, onClose: () -> Unit) {
    val context = LocalContext.current
    val prefs = remember(context) { context.getSharedPreferences("lumio", 0) }
    val window = (context as? Activity)?.window
    var page by remember { mutableIntStateOf(photos.indexOfFirst { it.id == startId }.coerceAtLeast(0)) }
    var seconds by remember { mutableIntStateOf(prefs.getInt("slideshow_seconds", 3).coerceIn(1, 15)) }
    var effect by remember {
        mutableStateOf(SlideEffect.entries.firstOrNull { it.name == prefs.getString("slideshow_effect", "FADE") } ?: SlideEffect.FADE)
    }
    var paused by remember { mutableStateOf(false) }
    var controls by remember { mutableStateOf(false) }
    var settings by remember { mutableStateOf(false) }
    var started by remember { mutableLongStateOf(SystemClock.elapsedRealtime()) }
    var spent by remember { mutableLongStateOf(0L) }
    var manualNavigation by remember { mutableIntStateOf(0) }
    fun advance(delta: Int) {
        if (photos.size < 2) return
        page = (page + delta).mod(photos.size)
        spent = 0
        started = SystemClock.elapsedRealtime()
    }
    BackHandler(onBack = onClose)

    DisposableEffect(window) {
        val bars = window?.let { WindowCompat.getInsetsController(it, it.decorView) }
        val previous = bars?.systemBarsBehavior
        val mask = WindowInsetsCompat.Type.systemBars()
        val visible = window?.let { target ->
            target.decorView.rootWindowInsets?.let { WindowInsetsCompat.toWindowInsetsCompat(it, target.decorView) }
        }
        bars?.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        bars?.hide(mask)
        onDispose {
            for (type in listOf(WindowInsetsCompat.Type.statusBars(), WindowInsetsCompat.Type.navigationBars())) {
                if (visible?.isVisible(type) != false) bars?.show(type) else bars?.hide(type)
            }
            if (previous != null) bars?.systemBarsBehavior = previous
        }
    }

    LaunchedEffect(page, seconds, paused, photos.size, manualNavigation) {
        if (!paused && photos.size > 1) {
            val elapsed = spent + SystemClock.elapsedRealtime() - started
            delay((seconds * 1000L - elapsed).coerceAtLeast(0L))
            advance(1)
        }
    }
    Box(Modifier.fillMaxSize().background(Color.Black)) {
        AnimatedContent(
            targetState = page,
            modifier = Modifier.fillMaxSize(),
            transitionSpec = {
                when (effect) {
                    SlideEffect.FADE -> fadeIn(tween(300)) togetherWith fadeOut(tween(300))
                    SlideEffect.SLIDE -> slideInHorizontally(tween(320)) { it } togetherWith slideOutHorizontally(tween(320)) { -it }
                    SlideEffect.ZOOM -> (scaleIn(tween(300), initialScale = .86f) + fadeIn(tween(300))) togetherWith
                        (scaleOut(tween(300), targetScale = 1.08f) + fadeOut(tween(300)))
                    SlideEffect.NONE -> EnterTransition.None togetherWith ExitTransition.None
                }
            },
            label = "slideshow"
        ) { index ->
            AsyncImage(photos.getOrNull(index)?.uri, null, Modifier.fillMaxSize(), contentScale = ContentScale.Fit)
        }
        val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl
        val position = stringResource(R.string.slideshow_position, page + 1, photos.size)
        val previous = stringResource(R.string.slideshow_previous)
        val next = stringResource(R.string.slideshow_next)
        val toggleControls = stringResource(R.string.slideshow_controls)
        Box(Modifier.matchParentSize().semantics {
            stateDescription = position
            onClick(toggleControls) { controls = !controls; true }
            if (photos.size > 1) customActions = listOf(
                CustomAccessibilityAction(previous) { advance(-1); manualNavigation++; true },
                CustomAccessibilityAction(next) { advance(1); manualNavigation++; true }
            )
        }.pointerInput(photos.size, rtl) {
            detectTapGestures { tap ->
                when {
                    tap.x < size.width / 3f -> { advance(if (rtl) 1 else -1); manualNavigation++ }
                    tap.x > size.width * 2 / 3f -> { advance(if (rtl) -1 else 1); manualNavigation++ }
                    else -> controls = !controls
                }
            }
        })
        if (controls) {
            Surface(
                Modifier.align(Alignment.BottomCenter).windowInsetsPadding(
                    WindowInsets.safeDrawing.union(WindowInsets.navigationBarsIgnoringVisibility)
                ).padding(16.dp).pointerInput(Unit) { detectTapGestures {} },
                shape = MaterialTheme.shapes.extraLarge
            ) {
                Row(Modifier.padding(horizontal = 8.dp)) {
                    TextButton(onClick = {
                        val now = SystemClock.elapsedRealtime()
                        if (paused) started = now else spent += now - started
                        paused = !paused
                    }) { Text(stringResource(if (paused) R.string.label_resume else R.string.label_pause)) }
                    TextButton(onClick = { settings = true }) { Text(stringResource(R.string.label_settings)) }
                    TextButton(onClick = onClose) { Text(stringResource(R.string.label_close)) }
                }
            }
        }
    }
    if (settings) AlertDialog(
        onDismissRequest = { settings = false },
        title = { Text(stringResource(R.string.label_slideshow_settings)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                Text(stringResource(R.string.label_transition))
                SlideEffect.entries.forEach { entry ->
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        RadioButton(effect == entry, onClick = {
                            effect = entry
                            prefs.edit().putString("slideshow_effect", entry.name).apply()
                        })
                        Text(entry.label)
                    }
                }
                Text("$seconds seconds per photo")
                Slider(seconds.toFloat(), { seconds = it.roundToInt() }, valueRange = 1f..15f, steps = 13,
                    onValueChangeFinished = { prefs.edit().putInt("slideshow_seconds", seconds).apply() })
            }
        },
        confirmButton = { TextButton(onClick = { settings = false }) { Text(stringResource(R.string.label_done)) } }
    )
}
