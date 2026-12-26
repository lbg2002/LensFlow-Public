package dev.lensflow.ace

import java.io.IOException

/** A partial response advertises the size of the slice, not the object. */
object AceHttp {
    private val contentRange=Regex("""bytes\s+0-([0-9]+)/([0-9]+)""",RegexOption.IGNORE_CASE)
    fun size(status:Int,length:Long,range:String?):Long? {
        if(status==200)return length.takeIf{it>0 && (range==null || complete(status,range,length,it))}
        if(status!=206)return null
        val m=contentRange.matchEntire(range?.trim().orEmpty())?:return null
        val end=m.groupValues[1].toLongOrNull()?:return null
        val total=m.groupValues[2].toLongOrNull()?:return null
        return total.takeIf{end<total && (length<0 || length==end+1)}
    }
    private val span=Regex("""bytes\s+([0-9]+)-([0-9]+)/([0-9]+)""",RegexOption.IGNORE_CASE)
    // Some cameras serve through EOF even when the requested end was smaller.
    fun validSlice(status:Int,range:String?,length:Long,start:Long,end:Long,total:Long):Boolean {
        if(total<=0 || start !in 0 until total || end !in start until total)return false
        if(status==200 && range==null)return start==0L && length==total
        if(status!=206 && status!=200)return false
        val fields=span.matchEntire(range?.trim().orEmpty())?.groupValues?:return false
        val last=fields[2].toLongOrNull()?:return false
        return fields[1].toLongOrNull()==start && last in end until total &&
            fields[3].toLongOrNull()==total && (length == -1L || length==last-start+1)
    }
    fun complete(status:Int,range:String?,length:Long,total:Long):Boolean =
        total>0 && (if(status==200 && range==null)length==total || length == -1L
            else validSlice(status,range,length,0,total-1,total))
    fun compatible(size:Long,stamp:Long,actual:Long,modified:Long)=
        size>0 && size==actual && (stamp<=0 || modified<=0 || stamp==modified)
    fun requireBinary(type:String?,encoding:String?){
        val mime=type.orEmpty().substringBefore(';').trim().lowercase()
        if(mime.startsWith("text/") && mime!="text/plain" || mime.contains("json") || mime.contains("xml") ||
            !encoding.isNullOrBlank()&&!encoding.equals("identity",true))throw IOException("Unexpected media type")
    }
}
