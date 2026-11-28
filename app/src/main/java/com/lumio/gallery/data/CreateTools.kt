package com.lumio.gallery.data

import android.content.Context
import android.graphics.*
import android.graphics.pdf.PdfDocument
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaCodecList
import android.media.MediaFormat
import android.media.MediaMuxer
import android.net.Uri
import java.io.File
import java.io.OutputStream
import kotlin.math.ceil
import android.media.MediaMetadataRetriever
import android.os.CancellationSignal

object CreateTools {
    fun create(context: Context, items: List<MediaItem>, kind: String, columns: Int = 2, delayMs: Int = 500): Uri {
        val photos = items.filterNot { it.isVideo }
        require(photos.isNotEmpty()) { "Select at least one photo" }
        val stamp = System.currentTimeMillis()
        return when(kind) {
            "PDF" -> writeMedia(context,"Lumio_$stamp.pdf","application/pdf","Download/Lumio") { out ->
                val doc = PdfDocument()
                try { photos.forEachIndexed { i,item -> val b = readBitmap(context,item.uri,1800); val page = doc.startPage(PdfDocument.PageInfo.Builder(595,842,i+1).create()); page.canvas.drawColor(Color.WHITE); fit(page.canvas,b,Rect(20,20,575,822)); doc.finishPage(page); b.recycle() }; doc.writeTo(out) } finally { doc.close() }
            }
            "Collage" -> {
                val c = columns.coerceIn(1,4); val rows = ceil(photos.size.toDouble()/c).toInt(); require(photos.size <= 24) { "Select up to 24 photos" }
                val side = minOf(800, 4096 / maxOf(rows,c)); val b = Bitmap.createBitmap(c*side,rows*side,Bitmap.Config.ARGB_8888); val canvas = Canvas(b); canvas.drawColor(Color.WHITE)
                try { photos.forEachIndexed { i,item -> val image = readBitmap(context,item.uri,side*2); val left=i%c*side; val top=i/c*side; crop(canvas,image,Rect(left+4,top+4,left+side-4,top+side-4)); image.recycle() }; savePhotoCopy(context,b,imageFormats.first(),95,"Lumio_Collage_$stamp") } finally { b.recycle() }
            }
            "GIF" -> { require(photos.size <= 40) { "Select up to 40 photos" }; writeMedia(context,"Lumio_$stamp.gif","image/gif","Pictures/Lumio") { out -> photoGif(context, photos, out, delayMs) } }
            "Movie" -> { require(photos.size <= 30) { "Select up to 30 photos" }; val tmp=File.createTempFile("lumio_movie_",".mp4",context.cacheDir); try { movie(context,photos,tmp); writeMedia(context,"Lumio_$stamp.mp4","video/mp4","Movies/Lumio") { out -> tmp.inputStream().use { it.copyTo(out) } } } finally { tmp.delete() } }
            else -> error("Unsupported creation")
        }
    }
    private fun fit(canvas: Canvas, b: Bitmap, rect: Rect) { val scale=minOf(rect.width().toFloat()/b.width,rect.height().toFloat()/b.height); val w=(b.width*scale).toInt(); val h=(b.height*scale).toInt(); val x=rect.left+(rect.width()-w)/2; val y=rect.top+(rect.height()-h)/2; canvas.drawBitmap(b,null,Rect(x,y,x+w,y+h),Paint(Paint.FILTER_BITMAP_FLAG)) }
    private fun crop(canvas: Canvas,b: Bitmap,rect: Rect) { val scale=maxOf(rect.width().toFloat()/b.width,rect.height().toFloat()/b.height); val sw=(rect.width()/scale).toInt().coerceAtLeast(1); val sh=(rect.height()/scale).toInt().coerceAtLeast(1); val x=(b.width-sw)/2; val y=(b.height-sh)/2; canvas.drawBitmap(b,Rect(x,y,x+sw,y+sh),rect,Paint(Paint.FILTER_BITMAP_FLAG)) }
    private fun frame(context: Context, item: MediaItem, side: Int): Bitmap { val src=readBitmap(context,item.uri,side*2); val b=Bitmap.createBitmap(side,side,Bitmap.Config.ARGB_8888); Canvas(b).apply { drawColor(Color.BLACK); fit(this,src,Rect(0,0,side,side)) }; src.recycle(); return b }
    fun photoGif(context: Context, photos: List<MediaItem>, out: OutputStream, delayMs: Int, signal: CancellationSignal? = null) {
        require(photos.size in 1..40) { "Select up to 40 photos" }
        gifFrames(photos.size, out, delayMs) { index, side ->
            signal?.throwIfCanceled()
            frame(context, photos[index], side)
        }
    }

    fun videoGif(
        context: Context, item: MediaItem, start: Long, end: Long, speed: Float,
        reverse: Boolean, out: OutputStream, signal: CancellationSignal
    ) {
        require(end > start)
        val count = ((end - start) / 120).toInt().coerceIn(2, 100)
        val delay = ((end - start).toFloat() / count / speed).toInt().coerceIn(20, 655350)
        MediaMetadataRetriever().use { retriever ->
            retriever.setDataSource(context, item.uri)
            gifFrames(count, out, delay) { index, side ->
                signal.throwIfCanceled()
                val step = if (reverse) count - 1 - index else index
                val timestamp = (start + (end - start) * step / count) * 1000
                val frame = retriever.getScaledFrameAtTime(timestamp, MediaMetadataRetriever.OPTION_CLOSEST, side, side)
                    ?: error("Frame unavailable")
                try {
                    Bitmap.createBitmap(side, side, Bitmap.Config.ARGB_8888).also { output ->
                        Canvas(output).apply {
                            drawColor(Color.BLACK)
                            fit(this, frame, Rect(0, 0, side, side))
                        }
                    }
                } finally {
                    frame.recycle()
                }
            }
        }
    }

    private fun gifFrames(count:Int,out:OutputStream,delay:Int,load:(Int,Int)->Bitmap) {
        fun byte(v:Int)=out.write(v and 255)
        fun short(v:Int){byte(v);byte(v shr 8)}
        val side=480
        out.write("GIF89a".toByteArray()); short(side);short(side);byte(0xf7);byte(0);byte(0)
        for(i in 0..255){byte(((i shr 5) and 7)*255/7);byte(((i shr 2) and 7)*255/7);byte((i and 3)*255/3)}
        byte(0x21);byte(0xff);byte(11);out.write("NETSCAPE2.0".toByteArray());byte(3);byte(1);short(0);byte(0)
        for(i in 0 until count){
            val b=load(i,side);val pixels=IntArray(side*side);b.getPixels(pixels,0,side,0,0,side,side);b.recycle()
            byte(0x21);byte(0xf9);byte(4);byte(4);short((delay/10).coerceAtLeast(2));byte(0);byte(0)
            byte(0x2c);short(0);short(0);short(side);short(side);byte(0);byte(8)
            val block=ByteArray(255);var count=0;var bits=0;var accumulator=0
            fun emit(v:Int){block[count++]=v.toByte();if(count==255){byte(count);out.write(block,0,count);count=0}}
            fun code(v:Int){accumulator=accumulator or (v shl bits);bits+=9;while(bits>=8){emit(accumulator and 255);accumulator=accumulator ushr 8;bits-=8}}
            code(256);var codes=0
            for(p in pixels){if(codes==250){code(256);codes=0};code(((p shr 16 and 255) and 0xe0) or ((p shr 11) and 0x1c) or ((p shr 6) and 3));codes++}
            code(257);if(bits>0)emit(accumulator and 255);if(count>0){byte(count);out.write(block,0,count)};byte(0)
        }
        byte(0x3b)
    }
    private fun movie(context:Context,photos:List<MediaItem>,file:File){
        val side=480;val fps=12;val mime="video/avc"
        val planar=MediaCodecInfo.CodecCapabilities.COLOR_FormatYUV420Planar;val semi=MediaCodecInfo.CodecCapabilities.COLOR_FormatYUV420SemiPlanar
        val info=MediaCodecList(MediaCodecList.REGULAR_CODECS).codecInfos.firstOrNull{it.isEncoder && it.supportedTypes.any{t->t.equals(mime,true)} && it.getCapabilitiesForType(mime).colorFormats.any{f->f==planar||f==semi}}?:error("No compatible local movie encoder")
        val color=if(info.getCapabilitiesForType(mime).colorFormats.contains(planar))planar else semi
        val codec=MediaCodec.createByCodecName(info.name);val mux=MediaMuxer(file.absolutePath,MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4);var started=false;var track=-1
        val bufferInfo=MediaCodec.BufferInfo()
        try{
            val format=MediaFormat.createVideoFormat(mime,side,side).apply{setInteger(MediaFormat.KEY_COLOR_FORMAT,color);setInteger(MediaFormat.KEY_BIT_RATE,1_800_000);setInteger(MediaFormat.KEY_FRAME_RATE,fps);setInteger(MediaFormat.KEY_I_FRAME_INTERVAL,1)}
            codec.configure(format,null,null,MediaCodec.CONFIGURE_FLAG_ENCODE);codec.start()
            fun drain(wait:Boolean):Boolean{while(true){val i=codec.dequeueOutputBuffer(bufferInfo,if(wait)10000L else 0L);when{ i==MediaCodec.INFO_TRY_AGAIN_LATER->return false; i==MediaCodec.INFO_OUTPUT_FORMAT_CHANGED->{track=mux.addTrack(codec.outputFormat);mux.start();started=true}; i>=0->{val data=codec.getOutputBuffer(i)!!;if(bufferInfo.size>0 && bufferInfo.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG==0){check(started);data.position(bufferInfo.offset);data.limit(bufferInfo.offset+bufferInfo.size);mux.writeSampleData(track,data,bufferInfo)};codec.releaseOutputBuffer(i,false);if(bufferInfo.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM!=0)return true}}}}
            var number=0L
            for(photo in photos){val b=frame(context,photo,side);val bytes=yuv(b,color==semi);b.recycle();repeat(fps){var i=codec.dequeueInputBuffer(10000);var retries=0;while(i<0){drain(false);i=codec.dequeueInputBuffer(10000);if(++retries>500)error("Encoder timed out")};codec.getInputBuffer(i)!!.apply{clear();put(bytes)};codec.queueInputBuffer(i,0,bytes.size,number++*1_000_000/fps,0);drain(false)}}
            var i=codec.dequeueInputBuffer(10000);var tries=0;while(i<0){drain(false);i=codec.dequeueInputBuffer(10000);if(++tries>500)error("Encoder timed out")};codec.queueInputBuffer(i,0,0,number*1_000_000/fps,MediaCodec.BUFFER_FLAG_END_OF_STREAM)
            tries=0;while(!drain(true)){if(++tries>500)error("Encoder timed out")}
        }finally{runCatching{codec.stop()};codec.release();if(started)runCatching{mux.stop()};mux.release()}
    }
    private fun yuv(b:Bitmap,semi:Boolean):ByteArray {val w=b.width;val h=b.height;val size=w*h;val p=IntArray(size);b.getPixels(p,0,w,0,0,w,h);val out=ByteArray(size*3/2);for(y in 0 until h)for(x in 0 until w){val c=p[y*w+x];val r=c shr 16 and 255;val g=c shr 8 and 255;val bl=c and 255;out[y*w+x]=(((66*r+129*g+25*bl+128) shr 8)+16).coerceIn(0,255).toByte();if(y%2==0&&x%2==0){val u=(((-38*r-74*g+112*bl+128) shr 8)+128).coerceIn(0,255).toByte();val v=(((112*r-94*g-18*bl+128) shr 8)+128).coerceIn(0,255).toByte();val i=y/2*(w/2)+x/2;if(semi){out[size+i*2]=u;out[size+i*2+1]=v}else{out[size+i]=u;out[size+size/4+i]=v}}};return out}
}
