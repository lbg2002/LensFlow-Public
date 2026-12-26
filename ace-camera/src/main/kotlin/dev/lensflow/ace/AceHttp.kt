package dev.lensflow.ace

import java.io.IOException

/** A partial response advertises the size of the slice, not the object. */
object AceHttp {
    private val contentRange=Regex("""bytes\s+0-([0-9]+)/([0-9]+)""",RegexOption.IGNORE_CASE)
    fun size(status:Int,length:Long,range:String?):Long? {
        if(status==200)return length.takeIf{it>0 && range.isNullOrBlank()}
        if(status!=206)return null
        val m=contentRange.matchEntire(range?.trim().orEmpty())?:return null
        val end=m.groupValues[1].toLongOrNull()?:return null
        val total=m.groupValues[2].toLongOrNull()?:return null
        return total.takeIf{end<total && (length<0 || length==end+1)}
    }
    fun validSlice(status:Int,range:String?,length:Long,start:Long,end:Long,total:Long):Boolean {
        if(total<=0 || start !in 0 until total || end !in start until total)return false
        if(status==200)return start==0L && range==null && length==total
        return status==206 && range?.trim().equals("bytes $start-$end/$total",true) && (length == -1L || length==end-start+1)
    }
    fun compatible(size:Long,stamp:Long,actual:Long,modified:Long)=
        size>0 && size==actual && (stamp<=0 || modified<=0 || stamp==modified)
    fun requireBinary(type:String?,encoding:String?){
        val mime=type.orEmpty().substringBefore(';').trim().lowercase()
        if(mime.startsWith("text/") && mime!="text/plain" || mime.contains("json") || mime.contains("xml") ||
            !encoding.isNullOrBlank()&&!encoding.equals("identity",true))throw IOException("Unexpected media type")
    }
}
