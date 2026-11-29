package com.lumio.gallery.ui

import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Velocity
import androidx.compose.ui.unit.dp

@Composable
internal fun rememberExpandableHeader(grid: LazyGridState, enabled: Boolean): Pair<Boolean, NestedScrollConnection> {
    var expanded by remember { mutableStateOf(false) }
    val active by rememberUpdatedState(enabled)
    val threshold = with(LocalDensity.current) { 40.dp.toPx() }
    val connection = remember(grid, threshold) {
        object : NestedScrollConnection {
            private var pull = 0f
            private var pushed = 0f

            private fun atTop(): Boolean = grid.layoutInfo.totalItemsCount > 0 &&
                grid.firstVisibleItemIndex == 0 && grid.firstVisibleItemScrollOffset == 0

            override fun onPreScroll(available: Offset, source: NestedScrollSource): Offset {
                if (source != NestedScrollSource.UserInput || !active || !atTop()) {
                    pull = 0f
                    pushed = 0f
                    return Offset.Zero
                }
                if (available.y >= 0f) {
                    pushed = 0f
                    return Offset.Zero
                }
                pull = 0f
                if (!expanded) return Offset.Zero
                val used = (-available.y).coerceAtMost(threshold - pushed)
                pushed += used
                if (pushed >= threshold) {
                    expanded = false
                    pushed = 0f
                }
                return Offset(0f, -used)
            }

            override fun onPostScroll(consumed: Offset, available: Offset, source: NestedScrollSource): Offset {
                if (source != NestedScrollSource.UserInput || !active || expanded ||
                    !atTop() || available.y <= 0f) return Offset.Zero
                pull += available.y
                if (pull >= threshold) {
                    expanded = true
                    pull = 0f
                }
                return Offset(0f, available.y)
            }

            override suspend fun onPreFling(available: Velocity): Velocity {
                pull = 0f
                pushed = 0f
                return Velocity.Zero
            }
        }
    }
    return expanded to connection
}
