package dev.lensflow.ace.binding

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.ExifInterface
import java.io.*

/** Prefer the EXIF thumbnail in the first 256 KiB. Only visible JPEGs may use a bounded decode. */
internal object AcePreview {
    fun read(input:InputStream,length:Long):ByteArray? {
        val prefix=ByteArray(256*1024)
        var n=0
        while(n<prefix.size){
            val got=input.read(prefix,n,prefix.size-n)
            if(got<=0)break
            n+=got
        }
        if(n<3||prefix[0]!=(-1).toByte()||prefix[1]!=0xd8.toByte()||prefix[2]!=(-1).toByte())return null
        val exif=runCatching{ExifInterface(ByteArrayInputStream(prefix,0,n))}.getOrNull()
        val tiny=exif?.thumbnail
        if(tiny!=null && tiny.size in 4..65536 && tiny[0]==(-1).toByte() && tiny[1]==0xd8.toByte()){
            val bounds=BitmapFactory.Options().apply{inJustDecodeBounds=true}
            BitmapFactory.decodeByteArray(tiny,0,tiny.size,bounds)
            if(bounds.outWidth in 1..1024 && bounds.outHeight in 1..1024 &&
                BitmapFactory.decodeByteArray(tiny,0,tiny.size)?.also{it.recycle()}!=null)return tiny
        }
        val budget=if(length>0)minOf(length,48L shl 20) else 48L shl 20
        val options=BitmapFactory.Options().apply{inJustDecodeBounds=true}
        BitmapFactory.decodeByteArray(prefix,0,n,options)
        if(options.outWidth<=0||options.outHeight<=0||options.outWidth.toLong()*options.outHeight>100_000_000L)return null
        var sample=1
        while(maxOf(options.outWidth,options.outHeight)/sample>512)sample*=2
        options.inSampleSize=sample
        options.inJustDecodeBounds=false
        val rest=object:FilterInputStream(input){
            var left=budget-n
            override fun read():Int=if(left<=0)-1 else super.read().also{if(it>=0)left--}
            override fun read(b:ByteArray,off:Int,len:Int):Int=if(left<=0)-1 else super.read(b,off,minOf(left,len.toLong()).toInt()).also{if(it>0)left-=it}
        }
        val bmp=BitmapFactory.decodeStream(SequenceInputStream(ByteArrayInputStream(prefix,0,n),rest),null,options)?:return null
        return try{
            val bytes=ByteArrayOutputStream()
            for(q in intArrayOf(82,62,42)){
                bytes.reset()
                if(bmp.compress(Bitmap.CompressFormat.JPEG,q,bytes)&&bytes.size() in 1..98304)return bytes.toByteArray()
            }
            null
        }finally{bmp.recycle()}
    }
}
