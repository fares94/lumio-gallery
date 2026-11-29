package com.lumio.gallery

import android.content.res.Configuration
import android.graphics.Bitmap
import android.net.Uri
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
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.hapticfeedback.HapticFeedback
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.doubleClick
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.test.platform.app.InstrumentationRegistry
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipe
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import com.lumio.gallery.ui.screens.CollageScreen
import com.lumio.gallery.ui.screens.CollageLayout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import java.io.File
import java.util.Locale
import java.util.concurrent.atomic.AtomicInteger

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
        CollageLayout.entries.filter { it.fits(0) }.forEach { layout ->
            val card = compose.onNodeWithText(compose.activity.getString(layout.labelRes))
            card.performScrollTo().performClick().assertIsSelected()
        }
    }

    @Test fun dividersDragSnapAndResetWithoutChangingTheOtherAxis() {
        val activity = compose.activity
        val colors = listOf(android.graphics.Color.RED, android.graphics.Color.GREEN, android.graphics.Color.BLUE, android.graphics.Color.YELLOW)
        val fixtures = colors.map { color ->
            File.createTempFile("collage-", ".png", activity.cacheDir).also { file ->
                val bitmap = Bitmap.createBitmap(32, 32, Bitmap.Config.ARGB_8888)
                try {
                    bitmap.eraseColor(color)
                    file.outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
                } finally {
                    bitmap.recycle()
                }
            }
        }
        val ticks = AtomicInteger()
        val haptics = object : HapticFeedback {
            override fun performHapticFeedback(hapticFeedbackType: HapticFeedbackType) {
                if (hapticFeedbackType == HapticFeedbackType.TextHandleMove) ticks.incrementAndGet()
            }
        }
        try {
            compose.setContent {
                CompositionLocalProvider(LocalHapticFeedback provides haptics) {
                    MaterialTheme { CollageScreen(fixtures.map { Uri.fromFile(it) }, onClose = {}, onSaved = {}) }
                }
            }
            compose.onNodeWithText("Layout").performClick()
            compose.onNodeWithText("Adjustable 2×2").performScrollTo().performClick().assertIsSelected()
            val preview = compose.onNodeWithTag("collage_preview")
            fun colorAt(x: Float, y: Float): Int {
                val image = preview.captureToImage().toPixelMap()
                return image[(x * image.width).toInt(), (y * image.height).toInt()].toArgb()
            }
            compose.waitUntil(5_000) { colorAt(.25f, .25f) == colors[0] }
            fun drag(vertical: Boolean, from: Float, to: Float) {
                preview.performTouchInput {
                    fun point(axis: Float) = if (vertical) Offset(width * axis, height * .25f)
                        else Offset(width * .25f, height * axis)
                    swipe(point(from), point(to))
                }
            }
            for (vertical in listOf(true, false)) {
                fun shiftedCellColor() = if (vertical) colorAt(.60f, .25f) else colorAt(.25f, .60f)
                val default = if (vertical) colors[1] else colors[2]
                assertEquals(default, shiftedCellColor())
                drag(vertical, .50f, .70f)
                assertEquals(colors[0], shiftedCellColor())
                val beforeSnap = ticks.get()
                drag(vertical, .70f, .51f)
                assertEquals(beforeSnap + 1, ticks.get())
                assertEquals(default, shiftedCellColor())
                drag(vertical, .50f, .70f)
                assertEquals(colors[0], shiftedCellColor())
                preview.performTouchInput {
                    val grip = if (vertical) Offset(width * .70f, height * .25f)
                        else Offset(width * .25f, height * .70f)
                    doubleClick(grip)
                }
                assertEquals(default, shiftedCellColor())
            }
        } finally {
            fixtures.forEach { it.delete() }
        }
    }

    @Test fun threePhotoSplitDragsAlongTopSegmentAndKeepsTheBottomWhole() {
        val colors = listOf(android.graphics.Color.RED, android.graphics.Color.GREEN, android.graphics.Color.YELLOW)
        val fixtures = colors.map { color ->
            File.createTempFile("collage-split-", ".png", compose.activity.cacheDir).also { file ->
                val bitmap = Bitmap.createBitmap(32, 32, Bitmap.Config.ARGB_8888).apply { eraseColor(color) }
                try { file.outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) } }
                finally { bitmap.recycle() }
            }
        }
        try {
            compose.setContent {
                MaterialTheme { CollageScreen(fixtures.map { Uri.fromFile(it) }, onClose = {}, onSaved = {}) }
            }
            compose.onNodeWithText("Layout").performClick()
            compose.onNodeWithText("Adjustable split").performScrollTo().performClick().assertIsSelected()
            val preview = compose.onNodeWithTag("collage_preview")
            fun colorAt(x: Float, y: Float): Int {
                val image = preview.captureToImage().toPixelMap()
                return image[(x * image.width).toInt(), (y * image.height).toInt()].toArgb()
            }
            compose.waitUntil(5_000) { colorAt(.2f, .2f) == colors[0] }
            preview.performTouchInput {
                swipe(Offset(width * .5f, height * .12f), Offset(width * .68f, height * .12f))
            }
            assertEquals(colors[0], colorAt(.58f, .23f))
            preview.performTouchInput {
                swipe(Offset(width * .68f, height * .12f), Offset(width * .36f, height * .12f))
            }
            assertEquals(colors[1], colorAt(.44f, .23f))
            assertEquals(colors[2], colorAt(.36f, .80f))
            preview.performTouchInput {
                swipe(Offset(width * .5f, height * .5f), Offset(width * .5f, height * .70f))
            }
            assertEquals(colors[0], colorAt(.20f, .60f))
            assertEquals(colors[2], colorAt(.36f, .80f))
        } finally {
            fixtures.forEach { it.delete() }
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
