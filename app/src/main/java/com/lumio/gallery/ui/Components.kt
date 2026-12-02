package com.lumio.gallery.ui

import android.graphics.Bitmap
import android.graphics.drawable.BitmapDrawable
import android.content.Context
import android.content.Intent
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.outlined.KeyboardArrowUp
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.snapshotFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.delay
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.FavoriteBorder
import androidx.compose.material.icons.outlined.PhotoLibrary
import androidx.compose.material.icons.outlined.PlayArrow
import androidx.compose.material.icons.outlined.RadioButtonUnchecked
import androidx.compose.material.icons.outlined.Share
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.MoreVert
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.semantics.onLongClick as longClickSemantics
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.material3.LocalContentColor
import com.lumio.gallery.ui.theme.Appearance
import com.lumio.gallery.ui.theme.ThemeColor
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import com.lumio.gallery.R
import com.lumio.gallery.ui.theme.LumioDimensions
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import coil.request.ImageRequest
import com.lumio.gallery.data.MediaItem
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

/* ---------- pinch to change grid columns ---------- */

@Composable
fun Modifier.pinchColumns(columns: Int, min: Int, max: Int, onChange: (Int) -> Unit): Modifier {
    val cols by rememberUpdatedState(columns)
    val callback by rememberUpdatedState(onChange)
    return this.pointerInput(Unit) {
        awaitEachGesture {
            awaitFirstDown(requireUnconsumed = false)
            var acc = 1f
            do {
                val event = awaitPointerEvent(PointerEventPass.Initial)
                if (event.changes.count { it.pressed } >= 2) {
                    acc *= event.calculateZoom()
                    if (acc > 1.25f) { // spread = bigger thumbnails = fewer columns
                        val n = (cols - 1).coerceAtLeast(min)
                        if (n != cols) callback(n)
                        acc = 1f
                    } else if (acc < 0.8f) { // pinch = more columns
                        val n = (cols + 1).coerceAtMost(max)
                        if (n != cols) callback(n)
                        acc = 1f
                    }
                    event.changes.forEach { it.consume() }
                }
            } while (event.changes.any { it.pressed })
        }
    }
}

/* ---------- helpers ---------- */

private fun dayOf(ms: Long): LocalDate =
    Instant.ofEpochMilli(ms).atZone(ZoneId.systemDefault()).toLocalDate()

private fun dayLabel(d: LocalDate): String {
    val today = LocalDate.now()
    return when (d) {
        today -> "Today"
        today.minusDays(1) -> "Yesterday"
        else -> d.format(
            DateTimeFormatter.ofPattern(
                if (d.year == today.year) "EEE, d MMM" else "EEE, d MMM yyyy",
                Locale.getDefault()
            )
        )
    }
}

fun formatDuration(ms: Long): String {
    val s = ms / 1000
    return "%d:%02d".format(s / 60, s % 60)
}

fun shareItems(ctx: Context, list: List<MediaItem>) {
    if (list.isEmpty()) return
    kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.Main).launch {
    try {
    android.widget.Toast.makeText(ctx,"Preparing location-free copies…",android.widget.Toast.LENGTH_SHORT).show()
    val uris = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { ArrayList(list.map { com.lumio.gallery.data.ShareTools.sanitized(ctx,it) }) }
    val intent = Intent(if (uris.size == 1) Intent.ACTION_SEND else Intent.ACTION_SEND_MULTIPLE).apply {
        type = when {
            list.all { !it.isVideo } -> "image/*"
            list.all { it.isVideo } -> "video/*"
            else -> "*/*"
        }
        if (uris.size == 1) putExtra(Intent.EXTRA_STREAM, uris[0])
        else putParcelableArrayListExtra(Intent.EXTRA_STREAM, uris)
        clipData = android.content.ClipData.newRawUri(null, uris[0]).apply {
            uris.drop(1).forEach { addItem(android.content.ClipData.Item(it)) }
        }
        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    }
    ctx.startActivity(Intent.createChooser(intent, null))
    } catch (_:Exception) { android.widget.Toast.makeText(ctx,"Could not remove location metadata; original not shared",android.widget.Toast.LENGTH_LONG).show() }
    }
}

/* ---------- headers / empty ---------- */

@Composable
fun ScreenHeader(
    title: String,
    subtitle: String? = null,
    onBack: (() -> Unit)? = null,
    trailing: @Composable RowScope.() -> Unit = {}
) {
    TabHeader(title, subtitle.orEmpty(), onBack = onBack, trailing = trailing)
}

@Composable
fun EmptyState(text: String = "Nothing here yet") {
    Column(
        modifier = Modifier.fillMaxSize().padding(32.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Icon(
            Icons.Outlined.PhotoLibrary, contentDescription = null,
            modifier = Modifier.size(56.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Text(
            text, modifier = Modifier.padding(top = 12.dp), textAlign = TextAlign.Center,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}

/* ---------- thumbnails + grid ---------- */

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun Thumb(
    item: MediaItem,
    selecting: Boolean,
    selected: Boolean,
    favorite: Boolean,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
    badge: String? = null,
    gridHandlesLongPress: Boolean = false,
    viewerAnchor: Boolean = false
) {
    val ctx = LocalContext.current
    val request = remember(item.uri) { ImageRequest.Builder(ctx).data(item.uri).size(320).build() }
    var thumbnail by remember(item.uri) { mutableStateOf<Bitmap?>(null) }
    val imageAnchor = if (viewerAnchor) Modifier.viewerTile(item.id, thumbnail) else Modifier
    val inset by animateDpAsState(if (selected) 10.dp else 0.dp, label = "inset")
    Box(
        Modifier.aspectRatio(1f)
            .then(if (gridHandlesLongPress) Modifier.semantics {
                longClickSemantics { onLongClick(); true }
            } else Modifier)
            .combinedClickable(onClick = onClick, onLongClick = if (gridHandlesLongPress) null else onLongClick)
    ) {
        AsyncImage(
            model = request,
            contentDescription = null,
            contentScale = ContentScale.Crop,
            onSuccess = { if (viewerAnchor) thumbnail = (it.result.drawable as? BitmapDrawable)?.bitmap },
            onError = { thumbnail = null },
            modifier = Modifier.fillMaxSize().padding(inset)
                .clip(RoundedCornerShape(if (selected) 12.dp else 0.dp)).then(imageAnchor)
        )
        if (item.isVideo) {
            Row(
                Modifier.align(Alignment.BottomStart).padding(6.dp)
                    .clip(RoundedCornerShape(10.dp)).background(Color(0x66000000))
                    .padding(horizontal = 6.dp, vertical = 2.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(Icons.Outlined.PlayArrow, null, tint = Color.White, modifier = Modifier.size(14.dp))
                Text(formatDuration(item.durationMs), color = Color.White, fontSize = 11.sp)
            }
        }
        if (badge != null) Text(
            badge, color = Color.White, fontSize = 10.sp, maxLines = 1,
            modifier = Modifier.align(Alignment.TopEnd).padding(4.dp)
                .background(Color(0xAA000000), RoundedCornerShape(6.dp)).padding(horizontal = 4.dp, vertical = 2.dp)
        )
        if (favorite) {
            Icon(
                Icons.Filled.Favorite, null, tint = Color.White,
                modifier = Modifier.align(Alignment.BottomEnd).padding(6.dp).size(16.dp)
            )
        }
        if (selecting) {
            Icon(
                if (selected) Icons.Filled.CheckCircle else Icons.Outlined.RadioButtonUnchecked,
                contentDescription = null,
                tint = if (selected) MaterialTheme.colorScheme.primary else Color.White,
                modifier = Modifier.align(Alignment.TopStart).padding(8.dp).size(24.dp)
            )
        }
    }
}

@Composable
fun MediaGrid(
    items: List<MediaItem>,
    favs: Set<Long>,
    prefsKey: String,
    vm: GalleryViewModel,
    selecting: Boolean,
    selected: Set<Long>,
    onClick: (MediaItem) -> Unit,
    onLongClick: (MediaItem) -> Unit,
    modifier: Modifier = Modifier,
    bottomPadding: Dp = 120.dp,
    onScrollDirection: (Boolean) -> Unit = {},
    cover: MediaItem? = null,
    groupByDate: Boolean = true,
    yearHeadings: Boolean = false,
    onDragSelect: ((Set<Long>) -> Unit)? = null,
    header: (@Composable () -> Unit)? = null,
    badge: (MediaItem) -> String? = { null },
    state: LazyGridState = rememberLazyGridState(),
    viewerAnchors: Boolean = false
) {
    var cols by remember { mutableIntStateOf(vm.columns(prefsKey, 4)) }
    val groups = remember(items,groupByDate) { if(groupByDate) items.groupBy { dayOf(it.dateMs) } else mapOf(java.time.LocalDate.now() to items) }
    val dragSelect by rememberUpdatedState(onDragSelect)
    val scrollDirection by rememberUpdatedState(onScrollDirection)
    val displayedIds = remember(groups) { groups.values.flatMap { group -> group.map { it.id } } }
    val currentSelection by rememberUpdatedState(selected)
    val coroutine = rememberCoroutineScope()
    var upward by remember { mutableStateOf(false) }
    var visible by remember { mutableStateOf(false) }
    var dragging by remember { mutableStateOf(false) }
    val dates = remember(groups, cover, groupByDate, header != null) {
        val leading = listOfNotNull(items.firstOrNull()?.takeIf { header != null }, cover).map { dayOf(it.dateMs) }
        leading + groups.flatMap { (d,l) -> (if(groupByDate)listOf(d)else emptyList())+l.map{dayOf(it.dateMs)} } }
    LaunchedEffect(state) { var last=0; var offset=0; snapshotFlow { state.firstVisibleItemIndex to state.firstVisibleItemScrollOffset }.collect { (i,o) -> if(i!=last||o!=offset){upward=i<last||(i==last&&o<offset);scrollDirection(!upward);visible=true;last=i;offset=o} } }
    LaunchedEffect(state.isScrollInProgress,dragging) { if(!state.isScrollInProgress&&!dragging){delay(1200);visible=false} }
    BoxWithConstraints(modifier.fillMaxSize()) {
    val gridHeight = maxHeight
    LazyVerticalGrid(
        state = state,
        columns = GridCells.Fixed(cols),
        modifier = Modifier.fillMaxSize().then(
            if (onDragSelect != null) Modifier.dragSelectGrid(state, coroutine, displayedIds, { currentSelection }) { dragSelect?.invoke(it) }
            else Modifier
        ).pinchColumns(cols, 2, 7) {
            cols = it
            vm.setColumns(prefsKey, it)
        },
        contentPadding = PaddingValues(bottom = bottomPadding),
        horizontalArrangement = Arrangement.spacedBy(2.dp),
        verticalArrangement = Arrangement.spacedBy(2.dp)
    ) {
        if (header != null) item(key = "album-header", span = { GridItemSpan(maxLineSpan) }) { header() }
        if(cover!=null) item(key="album-cover",span={GridItemSpan(maxLineSpan)}) { AsyncImage(cover.uri,null,Modifier.fillMaxWidth().height(160.dp),contentScale=ContentScale.Crop) }
        groups.forEach { (day, list) ->
            if(groupByDate) item(key = "h_$day", span = { GridItemSpan(maxLineSpan) }) {
                Text(
                    if (yearHeadings) day.year.toString() else dayLabel(day),
                    style = MaterialTheme.typography.titleSmall,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp)
                )
            }
            items(list, key = { it.id }) { m ->
                Thumb(
                    item = m,
                    selecting = selecting,
                    selected = m.id in selected,
                    favorite = m.id in favs,
                    onClick = { onClick(m) },
                    onLongClick = { onLongClick(m) },
                    badge = badge(m),
                    gridHandlesLongPress = onDragSelect != null,
                    viewerAnchor = viewerAnchors
                )
            }
        }
    }
    if (upward && state.firstVisibleItemIndex>0 && !selecting) Surface(modifier=Modifier.align(Alignment.BottomCenter).padding(bottom=bottomPadding+8.dp).size(44.dp).clickable { coroutine.launch { state.animateScrollToItem(0) } },shape=CircleShape,color=MaterialTheme.colorScheme.surfaceContainerHigh) { Box(contentAlignment=Alignment.Center){Icon(Icons.Outlined.KeyboardArrowUp,"Scroll to top")} }
    if ((visible||dragging) && dates.size>10 && !selecting) {
        val fraction=state.firstVisibleItemIndex.toFloat()/(dates.size-1)
        val y=(maxHeight-72.dp)*fraction
        Row(Modifier.align(Alignment.TopEnd).offset(y=y).padding(end=3.dp),verticalAlignment=Alignment.CenterVertically) {
            if(dragging) Surface(shape=RoundedCornerShape(14.dp),color=MaterialTheme.colorScheme.surfaceContainerHigh){Text(dates.getOrNull(state.firstVisibleItemIndex)?.format(DateTimeFormatter.ofPattern(if(prefsKey=="pictures")"MMMM yyyy" else "d MMM yyyy",Locale.getDefault())).orEmpty(),modifier=Modifier.padding(8.dp))}
            Box(Modifier.width(24.dp).height(64.dp).pointerInput(dates.size,gridHeight) { var f=0f;detectDragGestures(onDragStart={dragging=true;f=state.firstVisibleItemIndex.toFloat()/(dates.size-1)},onDrag={c,d->c.consume();f=(f+d.y/(gridHeight.toPx()-72.dp.toPx()).coerceAtLeast(1f)).coerceIn(0f,1f);coroutine.launch{state.scrollToItem((f*(dates.size-1)).toInt())}},onDragEnd={dragging=false},onDragCancel={dragging=false}) },contentAlignment=Alignment.Center) { Box(Modifier.width(10.dp).height(54.dp).clip(RoundedCornerShape(8.dp)).background(if(dragging)MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.secondary)) }
        }
    }
    }
}

/* ---------- selection UI ---------- */

@Composable
fun SelectionTopBar(count: Int, allSelected: Boolean, onToggleAll: () -> Unit, onCancel: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Surface(shape = MaterialTheme.shapes.large, color = MaterialTheme.colorScheme.surfaceContainerHigh) {
            Row(
                Modifier.clickable(onClick = onToggleAll).padding(horizontal = 14.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(
                    if (allSelected) Icons.Filled.CheckCircle else Icons.Outlined.RadioButtonUnchecked,
                    contentDescription = "Select all",
                    tint = if (allSelected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface
                )
                Text("  $count selected", style = MaterialTheme.typography.titleMedium)
            }
        }
        Box(Modifier.weight(1f))
        TextButton(onClick = onCancel) { Text(stringResource(R.string.label_cancel)) }
    }
}

@Composable
private fun ActionButton(icon: ImageVector, label: String, enabled: Boolean, modifier: Modifier, onClick: () -> Unit) {
    val tint = if (enabled) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurface.copy(alpha = 0.38f)
    Column(
        modifier.heightIn(min = LumioDimensions.TouchTarget).clip(MaterialTheme.shapes.medium)
            .clickable(enabled = enabled, onClick = onClick).padding(vertical = LumioDimensions.Small),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Icon(icon, contentDescription = label, tint = tint)
        Text(label, style = MaterialTheme.typography.labelSmall, color = tint, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
fun SelectionBar(
    modifier: Modifier,
    enabled: Boolean,
    onShare: () -> Unit,
    onFavorite: () -> Unit,
    onDelete: () -> Unit,
    onCreate: (() -> Unit)? = null,
    onMore: (() -> Unit)? = null
) {
    Surface(
        modifier = modifier.navigationBarsPadding().padding(LumioDimensions.ScreenPadding),
        shape = MaterialTheme.shapes.large,
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        shadowElevation = 8.dp
    ) {
        Row(Modifier.widthIn(max = 440.dp).padding(6.dp), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            if (onCreate != null) ActionButton(Icons.Outlined.Add, stringResource(R.string.label_create), enabled, Modifier.weight(1f), onCreate)
            ActionButton(Icons.Outlined.Share, stringResource(R.string.ui_share), enabled, Modifier.weight(1f), onShare)
            ActionButton(Icons.Outlined.FavoriteBorder, stringResource(R.string.ui_favourite), enabled, Modifier.weight(1f), onFavorite)
            ActionButton(Icons.Outlined.Delete, stringResource(R.string.ui_delete), enabled, Modifier.weight(1f), onDelete)
            if (onMore != null) ActionButton(Icons.Outlined.MoreVert, stringResource(R.string.ui_more), enabled, Modifier.weight(1f), onMore)
        }
    }
}

/* ---------- floating bottom navigation ---------- */

@Composable
internal fun BottomNav(
    current: String?, onSelect: (String) -> Unit, onMenu: () -> Unit, tabs: List<String> = NavigationShortcuts.defaults.tabs,
    drag: ShortcutDrag? = null, targets: List<String> = tabs, onDragAbove: () -> Unit = {},
    onDrop: (String, String) -> Unit = { _, _ -> }
) {
    val colors = MaterialTheme.colorScheme
    val monochrome = Appearance.color == ThemeColor.BLACK
    Surface(
        modifier = Modifier.navigationBarsPadding().padding(horizontal = 20.dp, vertical = 12.dp),
        shape = MaterialTheme.shapes.extraLarge,
        color = MaterialTheme.colorScheme.surfaceContainer,
        shadowElevation = 10.dp,
        tonalElevation = 6.dp
    ) {
        Row(Modifier.padding(6.dp), horizontalArrangement = Arrangement.spacedBy(2.dp)) {
            (tabs + "menu").forEach { route ->
                val shortcut = if (route == "menu") Shortcut(R.string.ui_menu, R.drawable.symbol_menu)
                    else shortcuts.getValue(route)
                val sel = current == route || drag?.target == route
                val bg by animateColorAsState(
                    if (!sel) Color.Transparent else if (monochrome) colors.secondary else colors.secondaryContainer,
                    label = "tabBg"
                )
                Column(
                    modifier = Modifier.weight(1f).testTag("bottom-nav-${route}").then(if (route == "menu") Modifier else Modifier.shortcutDrag(route, drag, targets, onDragAbove, onDrop)).clip(MaterialTheme.shapes.large).background(bg)
                        .clickable { if (route == "menu") onMenu() else onSelect(route) }.padding(vertical = 9.dp),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    val foreground = if (!monochrome) LocalContentColor.current
                        else if (sel) colors.onSecondary else colors.onSurfaceVariant
                    val label = stringResource(shortcut.tabLabel)
                    ShortcutIcon(shortcut, label, foreground)
                    Text(
                        label, style = MaterialTheme.typography.labelSmall, maxLines = 1, overflow = TextOverflow.Ellipsis,
                        color = if (monochrome) foreground else Color.Unspecified,
                        fontWeight = if (sel) androidx.compose.ui.text.font.FontWeight.Bold else null
                    )
                }
            }
        }
    }
}
