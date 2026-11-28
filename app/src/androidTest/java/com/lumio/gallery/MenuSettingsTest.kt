package com.lumio.gallery

import androidx.compose.foundation.layout.Box
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.platform.app.InstrumentationRegistry
import com.lumio.gallery.data.Prefs
import com.lumio.gallery.ui.screens.MenuPopup
import com.lumio.gallery.ui.screens.SettingsScreen
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class MenuSettingsTest {
    @get:Rule val compose = createComposeRule()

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
                            MenuPopup(popup, { popup = false }) { screen = it }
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
