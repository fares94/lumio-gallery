package com.lumio.gallery.data
import android.content.Context
import android.provider.MediaStore

object TrashRetention {
    private const val DAYS=15L*24*60*60*1000
    @Synchronized fun review(context:Context,trash:List<MediaItem>):List<MediaItem> {
        fun key(item:MediaItem)=item.uri.toString()+":"+item.expiresSeconds
        val prefs=context.getSharedPreferences("lumio_trash_seen",0);val now=System.currentTimeMillis();val live=trash.map{key(it)}.toSet();val edit=prefs.edit();prefs.all.keys.filter{it !in live}.forEach{edit.remove(it)}
        val expired=mutableListOf<MediaItem>()
        trash.forEach{m->val key=key(m);val since=prefs.getLong(key,0);if(since==0L)edit.putLong(key,now)else if(now-since>=DAYS){val owned=runCatching{context.contentResolver.query(m.uri,arrayOf(MediaStore.MediaColumns.OWNER_PACKAGE_NAME,MediaStore.MediaColumns.IS_TRASHED,MediaStore.MediaColumns.DATE_EXPIRES),null,null,null)?.use{it.moveToFirst()&&it.getString(0)==context.packageName&&it.getInt(1)==1&&it.getLong(2)==m.expiresSeconds&&m.expiresSeconds>0}==true}.getOrDefault(false);val deleted=owned&&runCatching{context.contentResolver.delete(m.uri,"is_trashed=? AND date_expires=?",arrayOf("1",m.expiresSeconds.toString()))>0}.getOrDefault(false);if(deleted)edit.remove(key)else expired.add(m)}};edit.apply();return expired
    }
}
