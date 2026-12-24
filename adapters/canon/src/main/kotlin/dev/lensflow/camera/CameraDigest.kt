package dev.lensflow.camera

import java.io.Closeable
import java.io.IOException
import java.net.URI
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Locale

/** Narrow GET-only HTTP Digest interoperability profile. TLS still authenticates the device.
 * Credentials are copied on construction; outputs necessarily contain an immutable HTTP header.
 * Do not cache/log that header. Call only following a challenge from this exact TLS connection.
 */
internal class CameraDigest(
    private val root:URI, user:CharArray, password:CharArray,
    private val cnonce:()->String={ newCnonce() }
):Closeable {
    init {
        require(root.scheme=="https" && root.host!=null && root.rawUserInfo==null &&
            root.rawQuery==null && root.rawFragment==null && root==root.normalize())
        require(user.size in 1..128 && password.size in 1..256 &&
            user.all{it.code in 32..126 && it!=':'} && password.all{it.code in 32..126}) {
            "此相机认证仅支持可打印 ASCII 凭据，用户名不能含冒号"
        }
    }
    private val username=user.copyOf()
    private val secret=password.copyOf()
    private var realm:String?=null
    private data class Window(val client:String,var count:Long)
    private val windows=java.util.LinkedHashMap<String,Window>(80,0.75f,true)
    private var closed=false

    @Synchronized fun respond(url:URI,challenges:List<String>):String {
        if(closed) refuse()
        val base=root.rawPath.orEmpty().trimEnd('/')
        if(url.scheme!="https" || !url.host.equals(root.host,true) || effectivePort(url)!=effectivePort(root) ||
            url.rawUserInfo!=null || url.rawFragment!=null || url.normalize()!=url ||
            url.rawPath.let{it==null || (!it.startsWith("$base/") && it!=base) || '%' in it || '\\' in it || "//" in it}) refuse()
        val uri=url.rawPath.ifEmpty{"/"}+(url.rawQuery?.let{"?"+it}?:"")
        if(uri.length>2048 || uri.any{it.code !in 33..126} || uri.contains('\\'))refuse()
        val f=parse(challenges)
        val r=f.getValue("realm");val n=f.getValue("nonce")
        if(realm!=null && realm!=r) refuse()
        val window=windows[n] ?: Window(cnonce(),0L)
        val old=window.count
        if(old>=0xffffffffL)refuse()
        val nc=(old+1).toString(16).padStart(8,'0')
        val c=window.client
        if(!c.matches(Regex("[A-Za-z0-9._~-]{8,128}")))refuse()
        val digest=MessageDigest.getInstance("MD5")
        fun add(v:String){for(ch in v)digest.update(ch.code.toByte())}
        fun add(v:CharArray){for(ch in v)digest.update(ch.code.toByte())}
        fun finish():ByteArray{val value=digest.digest();return try{hexBytes(value)}finally{value.fill(0)}}
        // Protocol input is ASCII here, including in the opt-in UTF-8 profile's ASCII subset.
        add(username);add(":");add(r);add(":");add(secret);val a1=finish()
        val response=try {
            add("GET:");add(uri);val a2=finish()
            try{
                digest.update(a1);add(":");add(n);add(":");add(nc);add(":");add(c);add(":auth:");digest.update(a2)
                val h=finish();try{String(h,Charsets.US_ASCII)}finally{h.fill(0)}
            }finally{a2.fill(0)}
        }finally{a1.fill(0);digest.reset()}
        window.count=old+1;windows[n]=window
        if(windows.size>64){val oldest=windows.entries.iterator();oldest.next();oldest.remove()}
        realm=r
        return buildString {
            append("Digest username=");quoted(username.concatToString());append(", realm=");quoted(r)
            append(", nonce=");quoted(n);append(", uri=");quoted(uri)
            append(", algorithm=MD5, response=");quoted(response)
            append(", qop=auth, nc=");append(nc);append(", cnonce=");quoted(c)
            f["opaque"]?.let{append(", opaque=");quoted(it)}
        }
    }
    @Synchronized override fun close(){if(!closed){closed=true;username.fill('\u0000');secret.fill('\u0000');windows.clear();realm=null}}
    companion object {
        private const val DIGITS="0123456789abcdef"
        private val entropy by lazy { SecureRandom() }
        private fun hexBytes(bytes:ByteArray):ByteArray=ByteArray(bytes.size*2){ i->
            val b=bytes[i/2].toInt() and 255;DIGITS[if(i%2==0)b ushr 4 else b and 15].code.toByte()
        }
        private fun newCnonce():String{val b=ByteArray(16);entropy.nextBytes(b);return try{String(hexBytes(b),Charsets.US_ASCII)}finally{b.fill(0)}}
        private fun StringBuilder.quoted(s:String){append('"');for(ch in s){if(ch=='"'||ch=='\\')append('\\');append(ch)};append('"')}
        private fun effectivePort(u:URI)=if(u.port==-1)443 else u.port
        private fun refuse():Nothing=throw IOException("不支持的相机认证请求，未发送凭据")
        fun accepts(challenges:List<String>):Boolean=try{parse(challenges);true}catch(_:IOException){false}
        private fun parse(challenges:List<String>):Map<String,String>{
            val s=challenges.singleOrNull()?:refuse()
            if(s.length !in 1..4096 || s.any{it.code !in 32..126 && it!='\t'})refuse()
            var i=0
            fun ws(){while(i<s.length && (s[i]==' '||s[i]=='\t'))i++}
            fun token():String{
                val a=i
                while(i<s.length && (s[i].isLetterOrDigit() || s[i] in "!#\$%&'*+-.^_`|~"))i++
                if(i==a)refuse();return s.substring(a,i)
            }
            fun value():String{
                if(i>=s.length)refuse()
                if(s[i]!='"')return token()
                i++;val out=StringBuilder()
                while(i<s.length){val ch=s[i++];if(ch=='"')return out.toString()
                    val c=if(ch=='\\'){if(i==s.length)refuse();s[i++]}else ch
                    if(c.code !in 32..126)refuse();out.append(c)
                };refuse()
            }
            ws();if(!token().equals("Digest",true) || i==s.length || s[i] !in " \t")refuse();ws()
            val map=mutableMapOf<String,String>()
            while(i<s.length){
                val name=token().lowercase(Locale.ROOT);ws();if(i==s.length||s[i++]!='=')refuse();ws()
                val v=value()
                if(name !in setOf("realm","nonce","algorithm","qop","opaque","stale","charset","userhash")||
                   v.length>1024||map.put(name,v)!=null)refuse()
                ws();if(i==s.length)break;if(s[i++]!=',')refuse();ws();if(i==s.length)refuse()
            }
            if(map["realm"].isNullOrBlank() || map["nonce"].isNullOrBlank() ||
                !(map["algorithm"]?:"MD5").equals("MD5",true) ||
                !(map["charset"]?:"UTF-8").equals("UTF-8",true) ||
                !(map["userhash"]?:"false").equals("false",true) ||
                (map["stale"]?:"false").lowercase(Locale.ROOT) !in setOf("true","false") ||
                !map["qop"].equals("auth",true))refuse()
            return map
        }
    }
}
