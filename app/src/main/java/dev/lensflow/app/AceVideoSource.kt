package dev.lensflow.app

import android.graphics.Bitmap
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
    override fun close(){closed=true}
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
    fun cover():ByteArray? {
        remaining=8L shl 20
        deadline=System.nanoTime()+10_000_000_000L
        val extractor=MediaMetadataRetriever()
        try {
            extractor.setDataSource(this)
            val frame=extractor.getScaledFrameAtTime(0L,MediaMetadataRetriever.OPTION_CLOSEST_SYNC,480,480)?:return null
            try{
                val out=ByteArrayOutputStream()
                return if(frame.compress(Bitmap.CompressFormat.JPEG,78,out))out.toByteArray() else null
            }finally{frame.recycle()}
        }finally{extractor.release()}
    }
}
