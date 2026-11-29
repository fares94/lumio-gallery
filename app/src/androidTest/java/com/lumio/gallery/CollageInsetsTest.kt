package com.lumio.gallery

import android.content.res.Configuration
import android.view.KeyEvent
import androidx.activity.ComponentActivity
import androidx.activity.compose.LocalActivityResultRegistryOwner
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.test.platform.app.InstrumentationRegistry
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import com.lumio.gallery.ui.screens.CollageScreen
import com.lumio.gallery.ui.screens.CollageLayout
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import java.util.Locale

class CollageInsetsTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    @Test fun lightToolbarFits() = verifyToolbar(dark = false)
    @Test fun darkToolbarFits() = verifyToolbar(dark = true)

    @Test fun everyLayoutCardCanBeSelected() {
        compose.setContent {
            MaterialTheme(colorScheme = lightColorScheme()) {
                CollageScreen(emptyList(), onClose = {}, onSaved = {})
            }
        }
        compose.onNodeWithText("Layout").performClick()
        CollageLayout.entries.forEach { layout ->
            val card = compose.onNodeWithText(compose.activity.getString(layout.labelRes))
            card.performScrollTo().performClick().assertIsSelected()
        }
    }

    @Test fun layoutCardsUseArabicLabelsAndRtlOrderInDarkTheme() {
        val activity = compose.activity
        val config = Configuration(activity.resources.configuration).apply { setLocale(Locale("ar")) }
        val arabic = activity.createConfigurationContext(config)
        compose.setContent {
            CompositionLocalProvider(
                LocalActivityResultRegistryOwner provides activity,
                LocalContext provides arabic,
                LocalConfiguration provides config,
                LocalLayoutDirection provides LayoutDirection.Rtl
            ) {
                MaterialTheme(colorScheme = darkColorScheme()) {
                    CollageScreen(emptyList(), onClose = {}, onSaved = {})
                }
            }
        }
        compose.onNodeWithText("التخطيط").performClick()
        val split = compose.onNodeWithText("تقسيم قابل للتعديل").assertIsDisplayed()
        val freeform = compose.onNodeWithText("تخطيط حر").assertIsDisplayed()
        assertTrue(split.getUnclippedBoundsInRoot().left > freeform.getUnclippedBoundsInRoot().left)
        freeform.performClick().assertIsSelected()
    }

    @Test fun overlayToolbarStaysReachableAndSystemBackAsksBeforeDiscarding() {
        compose.activityRule.scenario.onActivity { it.enableEdgeToEdge() }
        val exited = mutableStateOf(false)
        compose.setContent {
            MaterialTheme(colorScheme = darkColorScheme()) {
                Box(Modifier.fillMaxSize()) {
                    Text("Gallery")
                    if (!exited.value) CollageScreen(emptyList(), onClose = { exited.value = true }, onSaved = {})
                }
            }
        }
        val labels = listOf("Layout", "Background", "Border", "Aspect ratio")
        labels.forEach { compose.onNodeWithText(it).assertIsDisplayed() }
        compose.onNodeWithText("Layout").performClick()
        compose.onNodeWithText("Freeform").performClick()
        InstrumentationRegistry.getInstrumentation().sendKeyDownUpSync(KeyEvent.KEYCODE_BACK)
        compose.onNodeWithText("Are you sure you want to discard your changes?").assertIsDisplayed()
        compose.onNodeWithText("Cancel").performClick()
        compose.onNodeWithText("Freeform").assertIsSelected()
        InstrumentationRegistry.getInstrumentation().sendKeyDownUpSync(KeyEvent.KEYCODE_BACK)
        compose.onNodeWithText("Discard").performClick()
        compose.runOnIdle { assertTrue(exited.value) }
    }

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
