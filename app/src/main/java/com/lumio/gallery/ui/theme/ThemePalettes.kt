package com.lumio.gallery.ui.theme

import android.content.Context
import android.os.Build
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp

private fun rgb(value: Int) = Color(0xff000000L or value.toLong())

// Material 3 assigns these tones to accent and container roles in light and dark mode.
private data class Accent(val t10: Int, val t20: Int, val t30: Int, val t40: Int, val t80: Int, val t90: Int) {
    fun color(dark: Boolean) = rgb(if (dark) t80 else t40)
    fun content(dark: Boolean) = if (dark) rgb(t20) else Color.White
    fun container(dark: Boolean) = rgb(if (dark) t30 else t90)
    fun containerContent(dark: Boolean) = rgb(if (dark) t90 else t10)
}

private data class Palette(val primary: Accent, val secondary: Accent, val tertiary: Accent, val tint: Int) {
    fun scheme(dark: Boolean): ColorScheme {
        fun tone(level: Int) = lerp(Color(level / 100f, level / 100f, level / 100f), rgb(tint), .08f)
        // Keep the standard error and scrim roles. Use coordinated neutral tones for surfaces.
        return if (dark) darkColorScheme(
            primary = primary.color(true), onPrimary = primary.content(true),
            primaryContainer = primary.container(true), onPrimaryContainer = primary.containerContent(true),
            inversePrimary = primary.color(false),
            secondary = secondary.color(true), onSecondary = secondary.content(true),
            secondaryContainer = secondary.container(true), onSecondaryContainer = secondary.containerContent(true),
            tertiary = tertiary.color(true), onTertiary = tertiary.content(true),
            tertiaryContainer = tertiary.container(true), onTertiaryContainer = tertiary.containerContent(true),
            background = tone(6), onBackground = tone(90), surface = tone(6), onSurface = tone(90),
            surfaceVariant = tone(30), onSurfaceVariant = tone(80), surfaceTint = primary.color(true),
            inverseSurface = tone(90), inverseOnSurface = tone(20), outline = tone(60), outlineVariant = tone(30),
            surfaceDim = tone(6), surfaceBright = tone(24), surfaceContainerLowest = tone(4),
            surfaceContainerLow = tone(10), surfaceContainer = tone(12),
            surfaceContainerHigh = tone(17), surfaceContainerHighest = tone(22)
        ) else lightColorScheme(
            primary = primary.color(false), onPrimary = primary.content(false),
            primaryContainer = primary.container(false), onPrimaryContainer = primary.containerContent(false),
            inversePrimary = primary.color(true),
            secondary = secondary.color(false), onSecondary = secondary.content(false),
            secondaryContainer = secondary.container(false), onSecondaryContainer = secondary.containerContent(false),
            tertiary = tertiary.color(false), onTertiary = tertiary.content(false),
            tertiaryContainer = tertiary.container(false), onTertiaryContainer = tertiary.containerContent(false),
            background = tone(99), onBackground = tone(10), surface = tone(99), onSurface = tone(10),
            surfaceVariant = tone(90), onSurfaceVariant = tone(30), surfaceTint = primary.color(false),
            inverseSurface = tone(20), inverseOnSurface = tone(95), outline = tone(46), outlineVariant = tone(80),
            surfaceDim = tone(87), surfaceBright = tone(99), surfaceContainerLowest = Color.White,
            surfaceContainerLow = tone(97), surfaceContainer = tone(95),
            surfaceContainerHigh = tone(93), surfaceContainerHighest = tone(91)
        )
    }
}

private val palettes = mapOf(
    ThemeColor.BLUE to Palette(
        Accent(0x001747, 0x002b72, 0x00409f, 0x1e6bff, 0xabc6ff, 0xdbe6ff),
        Accent(0x121b30, 0x263149, 0x3c4760, 0x535f78, 0xbbc7e3, 0xd7e3ff),
        Accent(0x071d37, 0x1c324d, 0x334964, 0x4a607d, 0xb2c8e9, 0xd2e4ff), 0x627ca6
    ),
    ThemeColor.GREEN to Palette(
        Accent(0x092100, 0x173807, 0x29501a, 0x41672f, 0xacd492, 0xc8f1ad),
        Accent(0x151e10, 0x293423, 0x3f4b38, 0x58644e, 0xbecbb1, 0xdae7cc),
        Accent(0x05201f, 0x1e3635, 0x344d4b, 0x4c6563, 0xb0ccc9, 0xcce8e5), 0x7c8b69
    ),
    ThemeColor.RED to Palette(
        Accent(0x360b0d, 0x512023, 0x6d3437, 0x8a4a4d, 0xffb1b3, 0xffdadb),
        Accent(0x2b1515, 0x422a2a, 0x5b3f3f, 0x755655, 0xe5bcba, 0xffdad8),
        Accent(0x291800, 0x422c0b, 0x5b4220, 0x765930, 0xe7c18c, 0xffddb1), 0x936e71
    ),
    ThemeColor.BLACK to Palette(
        Accent(0x101010, 0x212121, 0x292929, 0x333333, 0xe8e8e8, 0xf3f3f3),
        Accent(0x161616, 0x2b2b2b, 0x383838, 0x4a4a4a, 0xc6c6c6, 0xe4e4e4),
        Accent(0x161616, 0x272727, 0x3a3a3a, 0x505050, 0xd2d2d2, 0xe8e8e8), 0x525252
    ),
    ThemeColor.GRAY to Palette(
        Accent(0x191919, 0x303030, 0x474747, 0x595959, 0xc4c4c4, 0xe1e1e1),
        Accent(0x161616, 0x2c2c2c, 0x424242, 0x5b5b5b, 0xc6c6c6, 0xe2e2e2),
        Accent(0x131313, 0x292929, 0x404040, 0x575757, 0xbfbfbf, 0xdadada), 0x909090
    ),
    ThemeColor.PURPLE to Palette(
        Accent(0x2a103e, 0x402553, 0x573c6b, 0x705482, 0xdcb8ee, 0xf3d9ff),
        Accent(0x24172d, 0x392d43, 0x51435a, 0x695b73, 0xd5c0de, 0xf1dcfa),
        Accent(0x301421, 0x482938, 0x623f4e, 0x7c5666, 0xeeb9cc, 0xffd9e7), 0x8f749c
    )
)

private val fixedSchemes = palettes.mapValues { (_, palette) -> palette.scheme(false) to palette.scheme(true) }

internal fun resolveColorScheme(context: Context, theme: ThemeColor, dark: Boolean): ColorScheme {
    if (theme == ThemeColor.DYNAMIC && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
        return if (dark) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)
    }
    val fixed = fixedSchemes[if (theme == ThemeColor.DYNAMIC) ThemeColor.BLUE else theme]!!
    return if (dark) fixed.second else fixed.first
}
