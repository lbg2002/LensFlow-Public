package dev.lensflow.ace.binding

import java.io.IOException
import java.net.URI

/** HTTP exception for the single, documented example hotspot. It is not automatic LAN permission. */
internal object AceEndpointPolicy {
    fun address(endpoint:URI):ByteArray {
        if(endpoint.scheme !in listOf("http","https") || endpoint.host==null || endpoint.userInfo!=null ||
            endpoint.query!=null || endpoint.fragment!=null || endpoint.path !in listOf("", "/"))
            throw IOException("Unsupported camera endpoint")
        val parts=endpoint.host.split('.')
        if(parts.size!=4 || parts.any { !it.matches(Regex("0|[1-9][0-9]{0,2}")) })
            throw IOException("Camera endpoint requires an unambiguous private IPv4 address")
        val a=parts.map{it.toInt()}
        if(a.any{it !in 0..255} || !(a[0]==10 || a[0]==192&&a[1]==168 || a[0]==172&&a[1] in 16..31))
            throw IOException("Only private camera IPv4 endpoints are supported")
        if(endpoint.scheme=="http" && (endpoint.host!="192.168.42.1" || endpoint.port !in listOf(-1,80)))
            throw IOException("This camera HTTP endpoint is not the documented supported hotspot address")
        if(endpoint.port!=-1 && endpoint.port !in 1..65535) throw IOException("Invalid camera port")
        return a.map{it.toByte()}.toByteArray()
    }
    fun originalUri(endpoint:URI,path:String):URI {
        address(endpoint)
        val p=path.removePrefix("/")
        if(path.length>2048 || path.startsWith("//") ||
            p.split('/').any{it.length !in 1..255 || it=="." || it==".." || it.any{c->c !in "abcdefghijklmnopqrstuvwxyzABCDEFGHIJKLMNOPQRSTUVWXYZ0123456789 _-."}} ||
            p.substringAfterLast('.', "").lowercase(java.util.Locale.ROOT) !in setOf("jpg","jpeg","dng","mp4","mov"))
            throw IOException("Not a safe original media path")
        return URI(endpoint.scheme,null,endpoint.host,endpoint.port,"/"+p,null,null)
    }
}
