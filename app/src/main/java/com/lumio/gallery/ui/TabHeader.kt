package com.lumio.gallery.ui

import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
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
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import com.lumio.gallery.R
import com.lumio.gallery.ui.theme.LumioDimensions
import androidx.compose.ui.text.lerp
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp

/** One shared spec for every header in the app. Change values here only. */
object HeaderSpec {
    val Height = 80.dp
    val StartPadding = 20.dp    // title left edge
    val EndPadding = 4.dp       // right edge of the last action
    val ActionSize = LumioDimensions.TouchTarget      // touch target of every action
    val IconSize = LumioDimensions.Icon        // icon size of every action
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
    expanded: Boolean = false,
    trailing: @Composable RowScope.() -> Unit = {}
) {
    val extra = (LocalConfiguration.current.screenHeightDp * .19f).coerceIn(56f, 132f).dp
    val reach by animateDpAsState(if (expanded) extra else 0.dp, label = "header height")
    val titleProgress by animateFloatAsState(if (expanded) 1f else 0f, label = "header title")
    Row(
        modifier = modifier
            .fillMaxWidth()
            .padding(top = reach)
            .height(HeaderSpec.Height)
            .padding(
                start = if (onBack == null) HeaderSpec.StartPadding else 4.dp,
                end = HeaderSpec.EndPadding
            ),
        verticalAlignment = Alignment.CenterVertically
    ) {
        if (onBack != null) {
            HeaderAction(R.drawable.symbol_back, R.string.ui_back, onBack)
        }
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.Center
        ) {
            Text(
                title,
                style = lerp(MaterialTheme.typography.headlineSmall, MaterialTheme.typography.headlineLarge, titleProgress),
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
        if (onAdd != null) HeaderAction(R.drawable.symbol_add, R.string.ui_add, onAdd)

        if (onSearch != null) HeaderAction(R.drawable.symbol_search, R.string.ui_search, onSearch)

        if (menu != null || onSearch != null) {
            Box(Modifier.size(HeaderSpec.ActionSize)) {
                if (menu != null) {
                    var open by remember { mutableStateOf(false) }
                    HeaderAction(R.drawable.symbol_more, R.string.ui_more) { open = true }
                    DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
                        menu(this) { open = false }
                    }
                }
            }
        }
    }
}

@Composable
private fun HeaderAction(@DrawableRes icon: Int, @StringRes label: Int, onClick: () -> Unit) {
    IconButton(onClick = onClick, modifier = Modifier.size(HeaderSpec.ActionSize)) {
        Icon(painterResource(icon), contentDescription = stringResource(label), modifier = Modifier.size(HeaderSpec.IconSize))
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
