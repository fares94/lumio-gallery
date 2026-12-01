package com.lumio.gallery.data
import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.graphics.Bitmap
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaMuxer
import androidx.core.content.FileProvider
import java.io.File
import kotlinx.coroutines.ensureActive
import java.nio.ByteBuffer

object ShareTools {
    private fun shareDirectory(context: Context): File {
        val directory = File(context.cacheDir, "sanitized-share").apply { mkdirs() }
        val cutoff = System.currentTimeMillis() - 24 * 60 * 60 * 1000L
        directory.listFiles()?.filter { it.lastModified() < cutoff }?.forEach { it.delete() }
        return directory
    }

    suspend fun clipboardImage(context: Context, item: MediaItem): Uri {
        require(!item.isVideo)
        val extension = android.webkit.MimeTypeMap.getSingleton().getExtensionFromMimeType(item.mime)
        val file = File.createTempFile("clipboard_", ".${extension ?: "png"}", shareDirectory(context))
        try {
            if (extension == null) {
                val bitmap = readBitmap(context, item.uri, 8192)
                try { file.outputStream().use { check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, it)) } }
                finally { bitmap.recycle() }
            } else {
                val cancellation = kotlinx.coroutines.currentCoroutineContext()
                checkNotNull(context.contentResolver.openInputStream(item.uri)).use { input ->
                    file.outputStream().use { output ->
                        val buffer = ByteArray(128 * 1024)
                        while (true) {
                            cancellation.ensureActive()
                            val count = input.read(buffer)
                            if (count == -1) break
                            output.write(buffer, 0, count)
                        }
                    }
                }
            }
            return FileProvider.getUriForFile(context, context.packageName + ".share", file)
        } catch (failure: Throwable) {
            file.delete()
            throw failure
        }
    }

    fun image(context: Context, bitmap: Bitmap, format: ImageFormat, quality: Int, prefix: String): Uri {
        val directory = shareDirectory(context)
        val file = File.createTempFile(prefix, ".${format.extension}", directory)
        try {
            file.outputStream().use { check(bitmap.compress(format.compress, quality, it)) }
            return FileProvider.getUriForFile(context, context.packageName + ".share", file)
        } catch (failure: Throwable) {
            file.delete()
            throw failure
        }
    }

    fun send(context: Context, uri: Uri, mime: String, title: String) {
        val send = Intent(Intent.ACTION_SEND).apply {
            type = mime
            putExtra(Intent.EXTRA_STREAM, uri)
            clipData = ClipData.newRawUri(title, uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        context.startActivity(Intent.createChooser(send, title))
    }

    fun sanitized(context:Context,item:MediaItem):android.net.Uri {
        val dir=shareDirectory(context);val file=File.createTempFile("media_",if(item.isVideo)".mp4" else ".jpg",dir)
        try {if(item.isVideo)stripVideo(context,item,file)else{val b=readBitmap(context,item.uri,8192);try{file.outputStream().use{check(b.compress(Bitmap.CompressFormat.JPEG,95,it))}}finally{b.recycle()}};return FileProvider.getUriForFile(context,context.packageName+".share",file)}catch(e:Throwable){file.delete();throw e}
    }
    private fun stripVideo(context:Context,item:MediaItem,file:File){
        val extractor=MediaExtractor();var muxer:MediaMuxer?=null;var started=false
        try{extractor.setDataSource(context,item.uri,null);val m=MediaMuxer(file.absolutePath,MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4);muxer=m;val tracks=HashMap<Int,Int>();var size=1024*1024;for(i in 0 until extractor.trackCount){val f=extractor.getTrackFormat(i);val mime=f.getString("mime").orEmpty();if(mime.startsWith("video/")||mime.startsWith("audio/")){tracks[i]=m.addTrack(f);extractor.selectTrack(i);if(f.containsKey("max-input-size"))size=maxOf(size,f.getInteger("max-input-size"));if(mime.startsWith("video/")&&f.containsKey("rotation-degrees"))m.setOrientationHint(f.getInteger("rotation-degrees"))}};check(tracks.isNotEmpty());m.start();started=true;val b=ByteBuffer.allocateDirect(size);val info=MediaCodec.BufferInfo();while(true){val track=extractor.sampleTrackIndex;if(track<0)break;b.clear();val n=extractor.readSampleData(b,0);if(n<0)break;info.set(0,n,extractor.sampleTime,extractor.sampleFlags and MediaExtractor.SAMPLE_FLAG_SYNC);m.writeSampleData(tracks.getValue(track),b,info);extractor.advance()};m.stop();started=false}finally{if(started)runCatching{muxer?.stop()};muxer?.release();extractor.release()}
    }
}
