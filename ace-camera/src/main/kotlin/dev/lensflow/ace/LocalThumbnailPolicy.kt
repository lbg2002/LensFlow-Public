package dev.lensflow.ace

import dev.lensflow.core.Kind
import java.io.EOFException
import java.io.InputStream
import java.io.IOException

/** Non-network fallback for small, explicitly selected local JPEG documents only. */
internal object LocalThumbnailPolicy {
    const val MAX_BYTES = 12 * 1024 * 1024
    const val MAX_PIXELS = 80_000_000L
    const val TARGET = 320
    private val localAuthorities=setOf("com.android.externalstorage.documents","com.android.providers.downloads.documents")
    fun allowed(authority:String?,kind:Kind?,mime:String,size:Long?):Boolean =
        authority in localAuthorities && kind==Kind.JPEG && mime.equals("image/jpeg",true) &&
        size!=null && size in 3L..MAX_BYTES.toLong()
    fun target(w:Int,h:Int):Pair<Int,Int> {
        require(w>0 && h>0 && w.toLong()*h<=MAX_PIXELS){"JPEG dimensions exceed preview budget"}
        val scale=minOf(1.0,TARGET.toDouble()/maxOf(w,h))
        return maxOf(1,(w*scale).toInt()) to maxOf(1,(h*scale).toInt())
    }
    fun read(input:InputStream,expected:Int,check:()->Unit):ByteArray {
        require(expected in 3..MAX_BYTES)
        val bytes=ByteArray(expected);var offset=0
        while(offset<bytes.size){
            check();val n=input.read(bytes,offset,minOf(64*1024,bytes.size-offset))
            if(n<0)throw EOFException("JPEG changed length");if(n==0)throw IOException("No read progress")
            offset+=n
        }
        check();require(input.read()==-1){"JPEG changed length"}
        require(bytes[0]==0xff.toByte()&&bytes[1]==0xd8.toByte()&&bytes[2]==0xff.toByte()){"Not JPEG"}
        check();return bytes
    }
}
