package com.lumio.gallery

import androidx.activity.ComponentActivity
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import com.lumio.gallery.ui.screens.CollageScreen
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class CollageInsetsTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    @Test fun lightToolbarFits() = verifyToolbar(dark = false)
    @Test fun darkToolbarFits() = verifyToolbar(dark = true)

    private fun verifyToolbar(dark: Boolean) {
        compose.activityRule.scenario.onActivity { it.enableEdgeToEdge() }
        compose.setContent {
            MaterialTheme(colorScheme = if (dark) darkColorScheme() else lightColorScheme()) {
                Box(Modifier.fillMaxSize().testTag("window").padding(top = 240.dp)) {
                    CollageScreen(emptyList(), onClose = {}, onSaved = {})
                }
            }
        }
        val border = compose.onNodeWithText("Border")
        border.performClick()
        compose.onNodeWithText("Corner radius").assertIsDisplayed()
        val activity = compose.activity
        val navBottom = compose.runOnIdle {
            val view = activity.window.decorView
            val insets = ViewCompat.getRootWindowInsets(view)!!.getInsets(WindowInsetsCompat.Type.navigationBars())
            insets.bottom / view.resources.displayMetrics.density
        }
        val safeBottom = compose.onNodeWithTag("window").getUnclippedBoundsInRoot().bottom.value - navBottom
        listOf("Layout", "Background", "Border", "Aspect ratio").forEach { label ->
            val button = compose.onNodeWithText(label).assertIsDisplayed()
            assertTrue("$label overlaps the navigation bar", button.getUnclippedBoundsInRoot().bottom.value <= safeBottom + 1f)
        }
    }
}
