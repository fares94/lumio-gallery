package com.lumio.gallery.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.MoreVert
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp

/** One shared spec for every header in the app. Change values here only. */
object HeaderSpec {
    val Height = 80.dp          // same height on every screen
    val StartPadding = 20.dp    // title left edge
    val EndPadding = 4.dp       // right edge of the last action
    val ActionSize = 48.dp      // touch target of every action
    val IconSize = 24.dp        // icon size of every action
}

/** Shared tab and subpage header. Tabs reserve a menu target next to Search. */
@Composable
fun TabHeader(
    title: String,
    subtitle: String,
    onSearch: (() -> Unit)? = null,
    modifier: Modifier = Modifier,
    onBack: (() -> Unit)? = null,
    onAdd: (() -> Unit)? = null,
    menu: (@Composable ColumnScope.(dismiss: () -> Unit) -> Unit)? = null,
    trailing: @Composable RowScope.() -> Unit = {}
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .height(HeaderSpec.Height)
            .padding(
                start = if (onBack == null) HeaderSpec.StartPadding else 4.dp,
                end = if (onSearch == null) HeaderSpec.EndPadding else 28.dp
            ),
        verticalAlignment = Alignment.CenterVertically
    ) {
        if (onBack != null) {
            HeaderAction(Icons.AutoMirrored.Outlined.ArrowBack, "Back", onBack)
        }
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.Center
        ) {
            Text(
                title,
                style = MaterialTheme.typography.headlineSmall,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                subtitle.ifBlank { " " }, // keep the line so height never changes
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }

        trailing()
        if (onAdd != null) HeaderAction(Icons.Outlined.Add, "Add", onAdd)

        if (menu != null || onSearch != null) {
            Box(Modifier.size(HeaderSpec.ActionSize)) {
                if (menu != null) {
                    var open by remember { mutableStateOf(false) }
                    HeaderAction(Icons.Outlined.MoreVert, "More") { open = true }
                    DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
                        menu(this) { open = false }
                    }
                }
            }
        }
        if (onSearch != null) HeaderAction(Icons.Outlined.Search, "Search", onSearch)
    }
}

@Composable
private fun HeaderAction(icon: ImageVector, label: String, onClick: () -> Unit) {
    IconButton(onClick = onClick, modifier = Modifier.size(HeaderSpec.ActionSize)) {
        Icon(icon, contentDescription = label, modifier = Modifier.size(HeaderSpec.IconSize))
    }
}


@Composable
internal fun AlphabeticalMenu(options: List<Pair<String, () -> Unit>>, dismiss: () -> Unit) {
    val locale = androidx.compose.ui.platform.LocalConfiguration.current.locales[0]
    val collator = remember(locale) { java.text.Collator.getInstance(locale) }
    for ((label, action) in options.sortedWith(compareBy(collator) { it.first })) {
        androidx.compose.material3.DropdownMenuItem(text = { Text(label) }, onClick = { dismiss(); action() })
    }
}
