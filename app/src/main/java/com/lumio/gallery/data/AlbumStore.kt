package com.lumio.gallery.data

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

data class LocalAlbum(val id: String, val name: String, val kind: String, val query: String = "", val members: Set<String> = emptySet())
class AlbumStore(context: Context) {
    private val prefs = context.getSharedPreferences("lumio", Context.MODE_PRIVATE)
    fun albums(): List<LocalAlbum> = runCatching {
        val a = JSONArray(prefs.getString("local_albums", "[]"))
        (0 until a.length()).map { i -> a.getJSONObject(i).let { o ->
            val m = o.optJSONArray("members") ?: JSONArray()
            LocalAlbum(o.getString("id"), o.getString("name"), o.getString("kind"), o.optString("query"), (0 until m.length()).map { m.getString(it) }.toSet())
        } }
    }.getOrDefault(emptyList())
    fun save(albums: List<LocalAlbum>) {
        val a = JSONArray(); albums.forEach { x -> a.put(JSONObject().put("id", x.id).put("name", x.name).put("kind", x.kind).put("query", x.query).put("members", JSONArray(x.members.toList()))) }
        prefs.edit().putString("local_albums", a.toString()).apply()
    }
    fun create(name: String, kind: String, query: String, members: Set<String>): LocalAlbum = LocalAlbum("local_${UUID.randomUUID()}", name.trim(), kind, query.trim(), members)
    fun covers(): Map<String, String> = runCatching {
        val stored = JSONObject(prefs.getString("album_covers", "{}") ?: "{}")
        stored.keys().asSequence().associateWith { stored.getString(it) }
    }.getOrDefault(emptyMap())

    fun setCovers(covers: Map<String, String>) {
        prefs.edit().putString("album_covers", JSONObject(covers).toString()).apply()
    }

    fun hidden(): Set<String> = prefs.getStringSet("hidden_albums", emptySet())?.toSet().orEmpty()
    fun essentials(): Set<String>? = prefs.getStringSet("essential_albums", null)?.toSet()
    fun setHidden(ids: Set<String>) { prefs.edit().putStringSet("hidden_albums", ids).apply() }
    fun setEssentials(ids: Set<String>) { prefs.edit().putStringSet("essential_albums", ids).apply() }
}
