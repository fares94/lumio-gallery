package com.lumio.gallery.data

import android.content.Context

class Prefs(ctx: Context) {
    private val sp = ctx.getSharedPreferences("lumio", Context.MODE_PRIVATE)

    var appearanceMode: String
        get() = sp.getString("appearance", "system") ?: "system"
        set(value) { sp.edit().putString("appearance", value).apply() }

    var themeColor: String?
        get() = sp.getString("theme_color", null)
        set(value) { sp.edit().putString("theme_color", value).apply() }

    var autoPlayVideos: Boolean
        get() = sp.getBoolean("video_autoplay", false)
        set(value) { sp.edit().putBoolean("video_autoplay", value).apply() }

    var startVideosMuted: Boolean
        get() = sp.getBoolean("video_start_muted", true)
        set(value) { sp.edit().putBoolean("video_start_muted", value).apply() }

    var photoBrushColor: Int
        get() = sp.getInt("photo_brush_color", android.graphics.Color.RED)
        set(value) { sp.edit().putInt("photo_brush_color", value).apply() }

    var photoBrushSize: Float
        get() = sp.getFloat("photo_brush_size", .018f).coerceIn(.005f, .12f)
        set(value) { sp.edit().putFloat("photo_brush_size", value).apply() }

    fun columns(key: String, def: Int): Int = sp.getInt("cols_$key", def)
    fun setColumns(key: String, value: Int) = sp.edit().putInt("cols_$key", value).apply()

    fun favorites(): Set<Long> =
        (sp.getStringSet("fav", emptySet()) ?: emptySet()).mapNotNull { it.toLongOrNull() }.toSet()

    fun setFavorites(ids: Set<Long>) =
        sp.edit().putStringSet("fav", ids.map { it.toString() }.toSet()).apply()
}
