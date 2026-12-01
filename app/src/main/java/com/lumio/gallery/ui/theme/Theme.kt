package com.lumio.gallery.ui.theme

import android.os.Build
import android.content.Context
import androidx.annotation.StringRes
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import com.lumio.gallery.R
import com.lumio.gallery.data.Prefs

internal enum class ThemeColor(@StringRes val label: Int) {
    BLUE(R.string.theme_color_blue),
    GREEN(R.string.theme_color_green),
    RED(R.string.theme_color_red),
    BLACK(R.string.theme_color_black),
    GRAY(R.string.theme_color_gray),
    PURPLE(R.string.theme_color_purple),
    DYNAMIC(R.string.theme_color_dynamic)
}

object Appearance {
    var mode by mutableStateOf("system")
        private set
    internal var color by mutableStateOf(ThemeColor.BLUE)
        private set

    fun load(context: Context) {
        val prefs = Prefs(context)
        mode = prefs.appearanceMode
        val saved = prefs.themeColor
        color = ThemeColor.entries.firstOrNull { it.name == saved } ?: run {
            // Previous versions always used the system palette on Android 12+.
            val updated = if (saved == null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                @Suppress("DEPRECATION")
                val info = context.packageManager.getPackageInfo(context.packageName, 0)
                info.lastUpdateTime > info.firstInstallTime
            } else false
            (if (updated) ThemeColor.DYNAMIC else ThemeColor.BLUE).also { prefs.themeColor = it.name }
        }
    }

    fun set(context: Context, value: String) {
        mode = value
        Prefs(context).appearanceMode = value
    }

    internal fun setColor(context: Context, value: ThemeColor) {
        color = value
        Prefs(context).themeColor = value.name
    }
}

internal fun useDarkColors(mode: String, systemDark: Boolean) =
    when (mode) { "dark" -> true; "light" -> false; else -> systemDark }

internal object LumioDimensions {
    val Small = 8.dp
    val Medium = 12.dp
    val ScreenPadding = 16.dp
    val Icon = 24.dp
    val TouchTarget = 48.dp
}

private val LumioTypography = Typography()

private val LumioShapes = Shapes(
    extraSmall = RoundedCornerShape(8.dp),
    small = RoundedCornerShape(14.dp),
    medium = RoundedCornerShape(22.dp),
    large = RoundedCornerShape(30.dp),
    extraLarge = RoundedCornerShape(40.dp)
)

@Composable
fun LumioTheme(content: @Composable () -> Unit) {
    val dark = useDarkColors(Appearance.mode, isSystemInDarkTheme())
    val scheme = colorSchemeFor(Appearance.color, dark)
    androidx.compose.runtime.CompositionLocalProvider(androidx.compose.ui.platform.LocalHapticFeedback provides SilentHaptics) {
        MaterialTheme(colorScheme = scheme, shapes = LumioShapes, typography = LumioTypography, content = content)
    }
}

@Composable
internal fun colorSchemeFor(theme: ThemeColor, dark: Boolean): androidx.compose.material3.ColorScheme {
    val context = LocalContext.current
    if (theme != ThemeColor.DYNAMIC || Build.VERSION.SDK_INT < Build.VERSION_CODES.S) {
        return remember(theme, dark) { resolveColorScheme(context, theme, dark) }
    }
    val configuration = LocalConfiguration.current
    var resumed by remember { mutableIntStateOf(0) }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { resumed++ }
    return remember(context, configuration, resumed, dark) { resolveColorScheme(context, theme, dark) }
}


private object SilentHaptics : androidx.compose.ui.hapticfeedback.HapticFeedback {
    override fun performHapticFeedback(hapticFeedbackType: androidx.compose.ui.hapticfeedback.HapticFeedbackType) = Unit
}
