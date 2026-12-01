package com.lumio.gallery

import android.content.res.Configuration
import android.os.Build
import androidx.compose.foundation.layout.Box
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.LayoutDirection
import androidx.test.platform.app.InstrumentationRegistry
import com.lumio.gallery.data.Prefs
import com.lumio.gallery.ui.BottomNav
import com.lumio.gallery.ui.screens.MenuPopup
import com.lumio.gallery.ui.screens.SettingsScreen
import com.lumio.gallery.ui.theme.Appearance
import com.lumio.gallery.ui.theme.LumioTheme
import com.lumio.gallery.ui.theme.ThemeColor
import com.lumio.gallery.ui.theme.resolveColorScheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import java.util.Locale

class MenuSettingsTest {
    @get:Rule val compose = createComposeRule()

    @Test fun themeChoicesApplyImmediatelyAndReloadInEveryAppearanceMode() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val prefs = Prefs(context)
        val oldMode = prefs.appearanceMode
        val oldTheme = prefs.themeColor
        val systemDark = mutableStateOf(false)
        lateinit var observed: ColorScheme
        try {
            prefs.appearanceMode = "system"
            prefs.themeColor = ThemeColor.BLUE.name
            Appearance.load(context)
            compose.setContent {
                val base = LocalConfiguration.current
                val config = Configuration(base).apply {
                    uiMode = (uiMode and Configuration.UI_MODE_NIGHT_MASK.inv()) or
                        if (systemDark.value) Configuration.UI_MODE_NIGHT_YES else Configuration.UI_MODE_NIGHT_NO
                }
                CompositionLocalProvider(LocalConfiguration provides config) {
                    LumioTheme {
                        val current = MaterialTheme.colorScheme
                        SideEffect { observed = current }
                        SettingsScreen {}
                    }
                }
            }
            fun assertScheme(option: ThemeColor, dark: Boolean) {
                val expected = resolveColorScheme(context, option, dark)
                compose.runOnIdle {
                    assertEquals(expected.primary, observed.primary)
                    assertEquals(expected.surface, observed.surface)
                }
            }
            fun mode(label: Int) { compose.onNodeWithText(context.getString(label)).performScrollTo().performClick() }
            val title = context.getString(R.string.theme_color_title)
            val fallback = context.getString(R.string.theme_color_dynamic_fallback)
            for (option in ThemeColor.entries) {
                val label = context.getString(option.label)
                mode(R.string.settings_light)
                compose.onNodeWithText(title).performScrollTo().performClick()
                if (option == ThemeColor.DYNAMIC) {
                    val note = compose.onNodeWithText(fallback)
                    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) note.assertExists() else note.assertDoesNotExist()
                }
                val choice = compose.onNode(hasText(label) and hasAnyAncestor(isDialog()))
                choice.performScrollTo().performClick()
                assertEquals(option.name, Prefs(context).themeColor)
                assertEquals("light", prefs.appearanceMode)
                assertScheme(option, dark = false)
                mode(R.string.settings_dark)
                assertScheme(option, dark = true)
                mode(R.string.settings_follow_system)
                compose.runOnIdle { systemDark.value = true; Appearance.load(context) }
                assertScheme(option, dark = true)
                compose.runOnIdle { systemDark.value = false }
                assertScheme(option, dark = false)
            }
        } finally {
            prefs.appearanceMode = oldMode
            prefs.themeColor = oldTheme
            Appearance.load(context)
        }
    }

    @Test fun palettesHaveReadableContentAndPlatformDynamicFallback() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        fun contrast(foreground: Color, background: Color): Float {
            val first = foreground.luminance()
            val second = background.luminance()
            return (maxOf(first, second) + .05f) / (minOf(first, second) + .05f)
        }
        for (dark in listOf(false, true)) {
            val blue = resolveColorScheme(context, ThemeColor.BLUE, dark)
            assertEquals(if (dark) Color(0xffabc6ff) else Color(0xff1e6bff), blue.primary)
            assertTrue(blue.primary.blue > blue.primary.red)
            val dynamic = resolveColorScheme(context, ThemeColor.DYNAMIC, dark)
            val expected = if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) blue
                else if (dark) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)
            assertEquals(expected.primary, dynamic.primary)
            assertEquals(expected.surface, dynamic.surface)
            val fixed = ThemeColor.entries.filter { it != ThemeColor.DYNAMIC }
                .map { resolveColorScheme(context, it, dark).primary }.toSet()
            assertEquals(6, fixed.size)
            ThemeColor.entries.forEach { option ->
                val colors = resolveColorScheme(context, option, dark)
                val pairs = listOf(
                    colors.onPrimary to colors.primary, colors.onPrimaryContainer to colors.primaryContainer,
                    colors.onSecondary to colors.secondary, colors.onSecondaryContainer to colors.secondaryContainer,
                    colors.onTertiary to colors.tertiary, colors.onTertiaryContainer to colors.tertiaryContainer,
                    colors.onSurface to colors.surface, colors.onSurface to colors.surfaceContainerHighest,
                    colors.onSurfaceVariant to colors.surfaceVariant
                )
                pairs.forEach { (foreground, background) ->
                    assertTrue("$option dark=$dark contrast ${contrast(foreground, background)}",
                        contrast(foreground, background) >= 4.5f)
                }
            }
        }
    }

    @Test fun blueSwatchUsesItsOwnPaletteWhileOtherThemesAreActive() {
        val ctx = InstrumentationRegistry.getInstrumentation().targetContext
        val prefs = Prefs(ctx)
        val oldTheme = prefs.themeColor
        val oldMode = prefs.appearanceMode
        try {
            Appearance.setColor(ctx, ThemeColor.RED)
            compose.setContent { LumioTheme { SettingsScreen {} } }
            for (dark in listOf(false, true)) {
                compose.runOnIdle { Appearance.set(ctx, if (dark) "dark" else "light") }
                compose.onNodeWithText("Theme Color").performScrollTo().performClick()
                val image = compose.onNodeWithTag("theme-swatch-BLUE", useUnmergedTree = true).captureToImage().toPixelMap()
                assertEquals(resolveColorScheme(ctx, ThemeColor.BLUE, dark).primary.toArgb(), image[image.width / 2, image.height / 2].toArgb())
                compose.onNodeWithText("Close").performClick()
            }
        } finally {
            prefs.themeColor = oldTheme
            prefs.appearanceMode = oldMode
            Appearance.load(ctx)
        }
    }

    @Test fun blackNavigationUsesAVisibleIndicatorForEveryTabInBothModes() {
        val ctx = InstrumentationRegistry.getInstrumentation().targetContext
        val prefs = Prefs(ctx)
        val oldTheme = prefs.themeColor
        val oldMode = prefs.appearanceMode
        val active = mutableStateOf("pictures")
        val tabs = listOf("pictures", "albums", "collections", "menu")
        try {
            Appearance.setColor(ctx, ThemeColor.BLACK)
            compose.setContent { LumioTheme { BottomNav(active.value, {}, {}) } }
            for (dark in listOf(false, true)) {
                compose.runOnIdle { Appearance.set(ctx, if (dark) "dark" else "light") }
                val scheme = resolveColorScheme(ctx, ThemeColor.BLACK, dark)
                for (tab in tabs) {
                    compose.runOnIdle { active.value = tab }
                    fun containsIndicator(route: String): Boolean {
                        val image = compose.onNodeWithTag("bottom-nav-$route").captureToImage().toPixelMap()
                        return image[image.width / 3, image.height / 4].toArgb() == scheme.secondary.toArgb()
                    }
                    assertTrue("Missing indicator for $tab", containsIndicator(tab))
                    assertFalse(containsIndicator(tabs.first { it != tab }))
                }
            }
        } finally {
            prefs.themeColor = oldTheme
            prefs.appearanceMode = oldMode
            Appearance.load(ctx)
        }
    }

    @Test fun themeDialogUsesArabicRightToLeftLayout() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val prefs = Prefs(context)
        val previous = prefs.themeColor
        val config = Configuration(context.resources.configuration).apply { setLocale(Locale("ar")) }
        val arabic = context.createConfigurationContext(config)
        try {
            prefs.themeColor = ThemeColor.BLUE.name
            Appearance.load(context)
            compose.setContent {
                CompositionLocalProvider(
                    LocalContext provides arabic,
                    LocalConfiguration provides config,
                    LocalLayoutDirection provides LayoutDirection.Rtl
                ) {
                    LumioTheme { SettingsScreen {} }
                }
            }
            compose.onNodeWithText("لون المظهر").performClick()
            val dialog = compose.onNode(isDialog()).assertIsDisplayed()
            compose.onNode(hasText("أزرق") and hasAnyAncestor(isDialog())).assertIsSelected()
            val red = compose.onNodeWithText("أحمر", useUnmergedTree = true).assertIsDisplayed()
            val bounds = dialog.getUnclippedBoundsInRoot()
            assertTrue(red.getUnclippedBoundsInRoot().left > (bounds.left + bounds.right) / 2)
            compose.onNode(hasText("أحمر") and hasAnyAncestor(isDialog())).performClick()
            assertEquals(ThemeColor.RED.name, Prefs(context).themeColor)
        } finally {
            prefs.themeColor = previous
            Appearance.load(context)
        }
    }

    @Test fun menuOpensSettingsAndPlaybackTogglesPersistIndependently() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val prefs = Prefs(context)
        val previousAutoPlay = prefs.autoPlayVideos
        val previousMute = prefs.startVideosMuted
        prefs.autoPlayVideos = false
        prefs.startVideosMuted = true
        try {
            compose.setContent {
                var popup by remember { mutableStateOf(true) }
                var screen by remember { mutableStateOf("") }
                MaterialTheme {
                    if (screen == "settings") {
                        SettingsScreen { screen = "" }
                    } else {
                        Box {
                            Text("Gallery")
                            MenuPopup(popup, { popup = false }, com.lumio.gallery.ui.NavigationShortcuts.defaults, {}) { screen = it }
                        }
                    }
                }
            }
            compose.onNodeWithText("Settings").performClick()
            compose.onNodeWithText("Auto-play videos").assertIsOff().performClick().assertIsOn()
            compose.onNodeWithText("Start videos muted").assertIsOn().performClick().assertIsOff()
            compose.onNodeWithText("Auto-play videos").assertIsOn()
            assertTrue(Prefs(context).autoPlayVideos)
            assertFalse(Prefs(context).startVideosMuted)
        } finally {
            prefs.autoPlayVideos = previousAutoPlay
            prefs.startVideosMuted = previousMute
        }
    }
}
