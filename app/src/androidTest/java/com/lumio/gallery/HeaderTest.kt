package com.lumio.gallery

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.width
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.unit.dp
import com.lumio.gallery.ui.TabHeader
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test

class HeaderTest {
    @get:Rule val compose = createComposeRule()

    @Test fun lightModeTargetsAlign() = checkAlignment(false)
    @Test fun darkModeTargetsAlign() = checkAlignment(true)

    private fun checkAlignment(dark: Boolean) {
        compose.setContent {
            MaterialTheme(colorScheme = if (dark) darkColorScheme() else lightColorScheme()) {
                Column(Modifier.width(320.dp)) {
                    TabHeader("Pictures", "10 items", {}, Modifier.testTag("pictures"), menu = { close ->
                        DropdownMenuItem(text = { Text("Sort") }, onClick = close)
                    })
                    TabHeader("Albums", "2 albums", {}, Modifier.testTag("albums"), onAdd = {}, menu = { close ->
                        DropdownMenuItem(text = { Text("Sort") }, onClick = close)
                    })
                    TabHeader("Collections", "3 collections", {}, Modifier.testTag("collections"))
                }
            }
        }
        val searches = compose.onAllNodesWithContentDescription("Search")
        listOf("pictures", "albums", "collections").forEachIndexed { index, tag ->
            val header = compose.onNodeWithTag(tag).getUnclippedBoundsInRoot()
            val search = searches[index].getUnclippedBoundsInRoot()
            fun checkDp(expected: Float, actual: Float) = assertEquals(expected, actual, 1f)
            checkDp(80f, (header.bottom - header.top).value)
            checkDp(48f, (search.right - search.left).value)
            checkDp(48f, (search.bottom - search.top).value)
            checkDp(52f, header.right.value - (search.left.value + search.right.value) / 2)
        }
    }
}
