package dev.lensflow.ace.binding

import android.net.Network
import okhttp3.*
import java.net.Proxy
import java.net.URI
import java.util.concurrent.TimeUnit

/** No global URL handlers, proxy resolution, ambient cookies, or fallback to the default route. */
internal fun cameraClient(network:Network)=OkHttpClient.Builder()
    .socketFactory(network.socketFactory)
    .proxy(Proxy.NO_PROXY)
    .cookieJar(CookieJar.NO_COOKIES)
    .followRedirects(false).followSslRedirects(false)
    .retryOnConnectionFailure(false)
    .connectTimeout(5,TimeUnit.SECONDS).readTimeout(12,TimeUnit.SECONDS)
    .build()

internal class AceRequest(client:OkHttpClient,uri:URI,range:String?,preview:Boolean){
    private val call=client.newCall(Request.Builder().url(uri.toASCIIString())
        .header("Accept-Encoding","identity")
        .header("Connection","close")
        .apply{if(range!=null)header("Range",range)}
        .build())
    init { if(preview)call.timeout().timeout(12,TimeUnit.SECONDS) }
    private val result=lazy{call.execute()}
    private val response get()=result.value
    val responseCode get()=response.code
    val contentType get()=response.header("Content-Type")
    val contentEncoding get()=response.header("Content-Encoding")
    val contentLengthLong get()=response.body?.contentLength()?:-1L
    val lastModified get()=response.headers.getDate("Last-Modified")?.time?:0L
    val inputStream get()=requireNotNull(response.body).byteStream()
    fun getHeaderField(key:String)=response.header(key)
    fun disconnect(){
        if(result.isInitialized())response.close() else call.cancel()
    }
}
