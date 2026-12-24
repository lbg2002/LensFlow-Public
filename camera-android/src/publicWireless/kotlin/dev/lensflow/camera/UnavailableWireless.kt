package dev.lensflow.camera
import android.content.Context
import dev.lensflow.core.*
import java.io.Closeable
import java.net.URI
data class WifiCatalog(val assets:List<Asset>,val complete:Boolean)
interface WifiAlbum:SourcePort,Closeable { fun catalog(onBatch:(List<Asset>)->Unit={}):WifiCatalog;fun thumbnail(ref:Ref):ByteArray? }
interface WifiGetTransport:Closeable
fun interface WifiAlbumProvider { fun open(address:CameraAddress,wire:WifiGetTransport):WifiAlbum }
class CameraAddress private constructor(val uri:URI) { companion object { fun parse(text:String):CameraAddress= throw UnsupportedOperationException("此构建无厂商无线模块") } }
object ApprovedWifiProfiles { val active:WifiAlbumProvider? get()=null }
data class WifiInspection(val responseCode:Int?,val message:String)
class CameraWifi(context:Context){
    fun permissionNeeded():String?=null
    fun inspect(displayedUrl:String)=WifiInspection(null,"此构建无厂商无线模块，未发送网络请求")
    fun openReadTransport(displayedUrl:String,credentials:((String)->Pair<CharArray,CharArray>?)?=null,onLost:()->Unit):WifiGetTransport=throw UnsupportedOperationException("此构建无厂商无线模块")
}
