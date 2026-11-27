package com.lumio.gallery.data

import android.content.Context

class Prefs(ctx: Context) {
    private val sp = ctx.getSharedPreferences("lumio", Context.MODE_PRIVATE)

    fun columns(key: String, def: Int): Int = sp.getInt("cols_$key", def)
    fun setColumns(key: String, value: Int) = sp.edit().putInt("cols_$key", value).apply()

    fun favorites(): Set<Long> =
        (sp.getStringSet("fav", emptySet()) ?: emptySet()).mapNotNull { it.toLongOrNull() }.toSet()

    fun setFavorites(ids: Set<Long>) =
        sp.edit().putStringSet("fav", ids.map { it.toString() }.toSet()).apply()
}
