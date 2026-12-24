package dev.lensflow.camera

import dev.lensflow.core.*
import java.io.*
import java.net.URI
import java.util.concurrent.atomic.AtomicBoolean

interface WifiAlbum:SourcePort,Closeable {
    fun catalog(onBatch:(List<Asset>)->Unit={}):WifiCatalog
    fun thumbnail(ref:Ref):ByteArray?
}
fun interface WifiAlbumProvider { fun open(address:CameraAddress,wire:WifiGetTransport):WifiAlbum }

/** No implicit authentication, cross-network requests, redirects, writes, or unlimited accumulation.
 * A provider chooses documented discovered resources; this boundary only constrains their origin and bytes.
 */
class BoundWifiReader(address:CameraAddress,private val wire:WifiGetTransport):Closeable {
    val root:URI=address.uri
    private val closed=AtomicBoolean()
    private fun live(){if(closed.get()||Thread.currentThread().isInterrupted)throw IOException("只读链路已关闭")}
    fun resolve(here:URI,link:String):URI=WifiPhotoSession.resolve(root,here,link)
    fun json(url:URI):ByteArray=ByteArrayOutputStream().use{bytes(url,"application/json",it,CameraLimits.CAPABILITY_BYTES.toLong());it.toByteArray()}
    fun bytes(url:URI,accept:String,out:OutputStream,limit:Long,expected:Long?=null):Long{
        require(limit in 1..CameraLimits.MAX_IMPORT && (expected==null||expected in 1..limit));live()
        val u=resolve(root,url.toASCIIString());var count=-1L
        wire.get(u,accept){mime,declared,input->
            require(count<0 && mime in accept.split(',').map{it.trim()} && (declared==null||declared in 1..limit) && (declared==null||expected==null||declared==expected))
            if(accept!="application/json" && accept!="image/jpeg")require(expected!=null||declared!=null){"缺少原件长度证据"}
            val max=declared?:expected?:limit;var n=0L;val buf=ByteArray(32*1024)
            while(true){live();val k=input.read(buf);if(k<0)break;require(k>0 && k<=max-n);out.write(buf,0,k);n+=k}
            live();require(n>0 && (expected==null||expected==n) && (declared==null||declared==n));count=n
        }
        live();require(count>0);return count
    }
    override fun close(){closed.set(true);wire.close()}
}
