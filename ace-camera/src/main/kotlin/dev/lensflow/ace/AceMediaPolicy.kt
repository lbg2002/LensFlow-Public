package dev.lensflow.ace

import dev.lensflow.core.Kind
import java.io.*
import java.util.Locale

internal fun safeName(n:String) = n.isNotBlank() && n.length <= 255 && n != "." && n != ".." && n.none { it == '/' || it == '\\' || it.code < 32 }
internal fun mediaKind(n:String):Kind? = when(n.substringAfterLast('.', "").lowercase(Locale.ROOT)) {
    "jpg","jpeg" -> Kind.JPEG
    "dng" -> Kind.RAW
    "mp4","mov" -> Kind.OTHER
    else -> null
}
internal fun proxyName(n:String) = n.endsWith(".lrv",true)
// Restricted to the exact documented Ace VID/LRV scheme; unknown formats stay unpaired.
private val masterPattern=Regex("""VID_([0-9]{8}_[0-9]{6})_00_([0-9]{3})[.]MP4""", RegexOption.IGNORE_CASE)
private val proxyPattern=Regex("""LRV_([0-9]{8}_[0-9]{6})_01_([0-9]{3})[.]LRV""", RegexOption.IGNORE_CASE)
internal fun pairKey(parent:String,n:String,proxy:Boolean):Pair<String,String>? {
    val match=(if(proxy)proxyPattern else masterPattern).matchEntire(n)?:return null
    return parent to (match.groupValues[1]+"_"+match.groupValues[2])
}
internal class ProxyIndex {
    private val masters = HashMap<Pair<String,String>,String?>()
    private val proxies = HashMap<Pair<String,String>,String?>()
    private val complete = HashSet<String>()
    fun record(parent:String,n:String,id:String,proxy:Boolean) {
        val map = if(proxy) proxies else masters
        val k = pairKey(parent,n,proxy)?:return
        map[k] = if(!map.containsKey(k) || map[k] == id) id else null
    }
    fun finished(parent:String) { complete.add(parent) }
    fun resolve(parent:String,name:String,id:String):String? {
        val k = pairKey(parent,name,false)?:return null
        return if(parent in complete && masters[k] == id) proxies[k] else null
    }
}
internal fun copyBounded(input:InputStream,output:OutputStream,expected:Long?,check:()->Unit):Long {
    val buffer=ByteArray(128*1024); var count=0L
    while(true) {
        check(); val n=input.read(buffer); if(n < 0) break
        if(n == 0) throw IOException("Provider returned an empty read")
        if(expected != null && n.toLong() > expected-count) throw IOException("Source size changed")
        check(); output.write(buffer,0,n); count+=n
    }
    check()
    if(count == 0L || (expected != null && expected != count)) throw IOException("Incomplete source file")
    return count
}

