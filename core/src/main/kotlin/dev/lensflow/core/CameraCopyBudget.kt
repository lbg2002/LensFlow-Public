package dev.lensflow.core

import java.io.IOException

/** Snapshot of the *target* volume, not cache space. A non-reservable snapshot can race
 * other writers; a provider ENOSPC during writing is still an ordinary failure. */
object CameraCopyBudget {
    const val MAX_STILL_BYTES = 512L * 1024 * 1024
    const val MAX_LARGE_BYTES = 64L * 1024 * 1024 * 1024
    const val RESERVE_BYTES = 64L * 1024 * 1024
    fun limit(expected: Long?, targetFree: Long, video: Boolean): Long {
        require(expected == null || expected > 0L) { "源文件大小无效" }
        val hardLimit = if (video) MAX_LARGE_BYTES else MAX_STILL_BYTES
        require(expected == null || expected <= hardLimit) { "单文件超过当前导入上限" }
        val available = (targetFree.coerceAtLeast(0L) - RESERVE_BYTES).coerceAtLeast(0L)
        if (available == 0L || expected != null && expected > available) throw IOException("目标存储空间不足，需保留64 MiB")
        return minOf(hardLimit, available, expected ?: Long.MAX_VALUE)
    }
}

/** Signature gate only: not a decoder and not a claim that a complete movie is playable. */
object CameraMediaHeader {
    fun valid(prefix: ByteArray, n:Int, mime:String):Boolean {
        if(n !in 0..prefix.size) return false
        if(mime=="image/jpeg") return n>=3 && prefix[0]==0xff.toByte() && prefix[1]==0xd8.toByte() && prefix[2]==0xff.toByte()
        if(mime=="image/x-adobe-dng"){
            if(n<8)return false
            val little=prefix[0]==73.toByte() && prefix[1]==73.toByte() && prefix[2]==42.toByte() && prefix[3]==0.toByte()
            val big=prefix[0]==77.toByte() && prefix[1]==77.toByte() && prefix[2]==0.toByte() && prefix[3]==42.toByte()
            if(!little && !big)return false
            val off=(0..3).fold(0L){v,i -> (v shl 8) or (prefix[if(little)7-i else 4+i].toLong() and 255L)}
            return off>=8 && off%2==0L // TIFF container sanity, not full DNG or sensor validation.
        }
        if(mime !in setOf("video/mp4","video/quicktime") || n<16 || String(prefix,4,4,Charsets.US_ASCII)!="ftyp")return false
        val ftyp=(0..3).fold(0L){ acc,i -> (acc shl 8) or (prefix[i].toLong() and 255L) }
        if(ftyp<16 || ftyp>n && n<256 || (ftyp-16)%4!=0L || ftyp>4096L)return false
        // Only a small bounded prefix is read. Exclude still-image ISO-BMFF and arbitrary content.
        fun isVideoBrand(offset:Int):Boolean{
            val s=String(prefix,offset,4,Charsets.US_ASCII)
            if(mime=="video/quicktime")return s=="qt  "
            return s in setOf("isom","mp41","mp42","avc1","hvc1","hev1","M4V ","MSNV","XAVC","dash") ||
                (s.startsWith("iso") && s[3] in '2'..'9')
        }
        if(isVideoBrand(8))return true
        var off=16
        while(off+4<=minOf(n.toLong(),ftyp)){if(isVideoBrand(off))return true;off+=4}
        return false
    }
}

/** Per-operation, single-writer progress coalescing; no worker, timer, polling or wake lock. */
class OriginalCopyProgress(private val deliver:(Long)->Unit, private val now:()->Long=System::nanoTime) {
    private var lastTick:Long?=null
    private var lastDelivered=-1L
    private var latest=-1L
    fun bytes(value:Long) {
        require(value>=latest && value>=0L)
        latest=value;val tick=now()
        if(lastTick?.let{tick-it>=200_000_000L}!=false){lastTick=tick;flush()}
    }
    fun flush(){if(latest>=0L && latest!=lastDelivered){lastDelivered=latest;deliver(latest)}}
}
