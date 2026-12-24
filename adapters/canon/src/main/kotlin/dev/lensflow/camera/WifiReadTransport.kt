package dev.lensflow.camera

import java.io.*
import java.net.HttpURLConnection
import java.net.URI
import java.util.Locale
import java.util.concurrent.TimeUnit
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference

/** Scoped, serial GET only. Calling close also aborts an in-flight stream and is safe off the IO worker. */
internal class WifiReadTransport(private val address:CameraAddress,private val open:(URI)->HttpURLConnection,
    private val credentials:((String)->Pair<CharArray,CharArray>?)?,
    private val matchesNetwork:()->Boolean):WifiGetTransport {
    constructor(address:CameraAddress,open:(URI)->HttpURLConnection,matchesNetwork:()->Boolean):this(address,open,null,matchesNetwork)
    private val inRequest=AtomicBoolean()
    private val closed=AtomicBoolean()
    private val active=AtomicReference<HttpURLConnection?>()
    private fun live(){if(closed.get()||Thread.currentThread().isInterrupted||!matchesNetwork())throw IOException("相机链路已失效")}
    @Volatile private var digest:CameraDigest?=null
    private val credentialLock=Any()
    override fun get(url:URI,accept:String,body:(String,Long?,InputStream)->Unit){
        require(accept in setOf("application/json","image/jpeg","image/jpeg, application/octet-stream","image/x-canon-cr3, application/octet-stream"))
        live()
        val safe=WifiPhotoSession.resolve(address.uri,address.uri,url.toASCIIString())
        if(!inRequest.compareAndSet(false,true))throw IOException("必须串行读取相机")
        try{
        var auth:String?=null
        for(attempt in 0..1){
            live()
            val challenge=requestOnce(safe,accept,auth,body)?:return
            if(attempt!=0 || credentials==null || !CameraDigest.accepts(challenge)){
                close();throw IOException("相机认证失败或认证方式不受支持；没有自动重试")
            }
            // No socket is held while waiting for the human, and the session never reselects its Network.
            if(digest==null){
                val p=credentials.invoke(safe.rawAuthority)?:throw IOException("已取消相机登录")
                try{synchronized(credentialLock){live();if(digest==null)digest=CameraDigest(address.uri,p.first,p.second)}}finally{p.first.fill(0.toChar());p.second.fill(0.toChar())}
            }
            live();auth=digest?.respond(safe,challenge)?:throw IOException("登录已失效")
        }
        }finally{inRequest.set(false)}
    }
    private fun requestOnce(safe:URI,accept:String,auth:String?,body:(String,Long?,InputStream)->Unit):List<String>?{
        val c=open(safe);if(!active.compareAndSet(null,c)){c.disconnect();throw IOException("同一相机会话只能执行一个读取")}
        // One temporary deadline task per explicit read; no idle service or network poll.
        val expired=AtomicBoolean()
        val clock=Executors.newSingleThreadScheduledExecutor{r->Thread(r,"LensFlow-read-deadline").apply{isDaemon=true}}
        val deadline=clock.schedule({expired.set(true);c.disconnect()},if(accept=="application/json")20L else 300L,TimeUnit.SECONDS)
        try{
            live();c.instanceFollowRedirects=false;c.useCaches=false;c.doOutput=false;c.requestMethod="GET"
            c.connectTimeout=5000;c.readTimeout=7000;c.setRequestProperty("Accept",accept);c.setRequestProperty("Accept-Encoding","identity")
            if(auth!=null){live();c.setRequestProperty("Authorization",auth)}
            val status=c.responseCode
            if(status==401){
                live();return c.headerFields.entries.filter{it.key?.equals("WWW-Authenticate",true)==true}.flatMap{it.value}
            }
            if(status!=200)throw IOException(when(status){401,403->"相机要求授权；未获得文件";in 300..399->"拒绝访问重定向资源";else->"只读资源不可用（HTTP $status）"})
            require(c.contentEncoding==null||c.contentEncoding.equals("identity",true)){"不接受压缩传输"}
            val len=c.getHeaderField("Content-Length")?.let{v->v.trim().toLongOrNull()?.takeIf{it>=0}?:throw IOException("响应长度无效")}
            val mime=c.contentType.orEmpty().substringBefore(';').trim().lowercase(Locale.ROOT)
            live();c.inputStream.use{body(mime,len,it)};live();if(expired.get())throw IOException("读取已超时，原件未确认")
            return null
        }finally{deadline.cancel(false);clock.shutdownNow();active.compareAndSet(c,null);c.disconnect()}
    }
    override fun close(){closed.set(true);active.getAndSet(null)?.disconnect();synchronized(credentialLock){digest?.close();digest=null}}
}
