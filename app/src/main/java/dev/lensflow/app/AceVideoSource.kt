package dev.lensflow.app

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import dev.lensflow.ace.AceCover
import android.media.MediaDataSource
import android.media.MediaMetadataRetriever
import dev.lensflow.ace.AceWirelessReadPort
import dev.lensflow.core.Ref
import java.io.ByteArrayOutputStream
import java.io.IOException

/** One selected file in one authenticated session. Never hand the camera URL to a player. */
internal class AceVideoSource(
    private val port:AceWirelessReadPort, private val ref:Ref,
    private val active:()->Boolean
):MediaDataSource(){
    @Volatile private var closed=false
    private val length=port.inspectOriginal(ref)?.bytes?:throw IOException("Missing length")
    private var remaining=Long.MAX_VALUE
    private var deadline=Long.MAX_VALUE
    override fun getSize()=length
    @Volatile private var local:android.os.ParcelFileDescriptor?=null
    val localFd get()=local?.fileDescriptor
    val canCache get()=length in 1..AceSessionPolicy.MANUAL_LIMIT
    fun seekable():Boolean=runCatching{
        val sample=ByteArray(16)
        length>=16 && readAt(0,sample,0,16)==16 && readAt(length-16,sample,0,16)==16
    }.getOrDefault(false)
    fun cache(limit:Long):Boolean {
        if(closed||!active()||length>limit)return false
        val fd=port.localVideo(ref,limit)?:return false
        synchronized(this){
            if(closed||!active()||fd.statSize!=length){fd.close();return false}
            local=fd
        }
        return true
    }
    override fun close(){closed=true;runCatching{local?.close()};local=null}
    @Synchronized override fun readAt(position:Long,buffer:ByteArray,offset:Int,size:Int):Int{
        if(closed||!active()||position<0||System.nanoTime()>deadline)throw IOException("Stopped")
        if(size==0)return 0
        if(position>=length)return -1
        val n=minOf(length-position,size.toLong(),131072L).toInt()
        if(n>remaining)throw IOException("Frame budget")
        remaining-=n
        val data=port.videoChunk(ref,position,n)
        if(closed||!active())throw IOException("Stopped")
        data.copyInto(buffer,offset)
        return n
    }
    private fun jpeg(frame:Bitmap):ByteArray? {
        try {
            val out=ByteArrayOutputStream()
            return if(frame.compress(Bitmap.CompressFormat.JPEG,80,out))out.toByteArray() else null
        }finally{frame.recycle()}
    }
    private fun embedded(start:Long,count:Int):ByteArray? {
        val bytes=ByteArray(count)
        var offset=0
        while(offset<count){
            val n=readAt(start+offset,bytes,offset,count-offset)
            if(n<=0)return null
            offset+=n
        }
        for(range in AceCover.candidates(bytes)){
            val size=range.last-range.first+1
            val opt=BitmapFactory.Options().apply{inJustDecodeBounds=true}
            BitmapFactory.decodeByteArray(bytes,range.first,size,opt)
            if(opt.outWidth !in 64..8192 || opt.outHeight !in 36..8192)continue
            opt.inJustDecodeBounds=false
            while(maxOf(opt.outWidth,opt.outHeight)/opt.inSampleSize.coerceAtLeast(1)>640)
                opt.inSampleSize=opt.inSampleSize.coerceAtLeast(1)*2
            val image=BitmapFactory.decodeByteArray(bytes,range.first,size,opt)?:continue
            return jpeg(image)
        }
        return null
    }
    fun cover():ByteArray? {
        if(local==null && length<=AceSessionPolicy.COVER_LIMIT)cache(AceSessionPolicy.COVER_LIMIT)
        if(local==null)return remoteCover()
        val decoder=MediaMetadataRetriever()
        return try{
            decoder.setDataSource(requireNotNull(localFd))
            decoder.getScaledFrameAtTime(-1,MediaMetadataRetriever.OPTION_CLOSEST_SYNC,480,480)?.let(::jpeg)
        }finally{decoder.release()}
    }
    private fun remoteCover():ByteArray? {
        remaining=16L shl 20
        deadline=System.nanoTime()+16_000_000_000L
        val tail=minOf(length,512L*1024).toInt()
        runCatching{embedded(length-tail,tail)}.getOrNull()?.let{return it}
        if(length>tail)runCatching{embedded(0,tail)}.getOrNull()?.let{return it}
        if(closed||!active())return null
        val extractor=MediaMetadataRetriever()
        try {
            extractor.setDataSource(this)
            val frame=extractor.getScaledFrameAtTime(-1L,MediaMetadataRetriever.OPTION_CLOSEST_SYNC,480,480)
                ?:extractor.getScaledFrameAtTime(0L,MediaMetadataRetriever.OPTION_NEXT_SYNC,480,480)
                ?:return null
            return jpeg(frame)
        }finally{extractor.release()}
    }
}
