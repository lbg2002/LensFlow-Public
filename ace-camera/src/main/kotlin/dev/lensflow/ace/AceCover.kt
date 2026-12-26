package dev.lensflow.ace

/** Find complete JPEG candidates in a bounded window of a camera video. Decode separately. */
object AceCover {
    fun candidates(bytes:ByteArray):Sequence<IntRange> = sequence {
        require(bytes.size<=1024*1024)
        var start=-1
        var found=0
        for(i in 0 until bytes.lastIndex){
            if(bytes[i]!=(-1).toByte())continue
            if(bytes[i+1]==0xd8.toByte() && i+2<bytes.size && bytes[i+2]==(-1).toByte() && start<0)start=i
            if(bytes[i+1]==0xd9.toByte() && start>=0){
                if(i-start>=128){
                    yield(start..i+1)
                    if(++found==6)break
                }
                start=-1
            }
        }
    }
}
