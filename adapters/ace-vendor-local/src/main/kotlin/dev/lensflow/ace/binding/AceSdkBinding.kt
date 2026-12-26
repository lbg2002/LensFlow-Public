package dev.lensflow.ace.binding

import dev.lensflow.ace.AcePairing
import android.app.Application
import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import com.arashivision.sdk.camera.core.model.file.MediaFileType
import com.arashivision.sdk.camera.core.model.option.StorageData
import com.arashivision.sdk.camera.api.param.listener.StorageStateListener
import android.os.Handler
import android.os.Looper
import android.security.NetworkSecurityPolicy
import com.arashivision.sdk.camera.InstaCameraSDK
import com.arashivision.sdk.camera.api.CameraDevice
import com.arashivision.sdk.camera.api.param.listener.DisconnectListener
import com.arashivision.sdk.camera.core.model.CameraType
import com.arashivision.sdk.camera.core.model.ConnectType
import com.arashivision.sdk.camera.core.model.authorization.AuthorizationStatus
import dev.lensflow.ace.AuthorizedAceWifi
import dev.lensflow.ace.WirelessListing
import dev.lensflow.ace.WirelessObject
import kotlinx.coroutines.*
import java.io.*
import java.net.HttpURLConnection
import java.net.InetAddress
import java.net.CookieHandler
import java.net.URI
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference

object AceSdkBinding {
    val available:Boolean get()=true
    private var initialized=false
    private val claimed=AtomicReference<Any?>()
    private val main=Handler(Looper.getMainLooper())
    fun connect(app:Application, initial:Network?, expected:String?,phase:(String)->Unit,choose:(List<String>,(Int)->Unit)->Unit,reply:(Result<AuthorizedAceWifi>)->Unit):Closeable {
        val finished=AtomicBoolean();val cancelled=AtomicBoolean()
        fun notify(r:Result<AuthorizedAceWifi>){
            if(finished.compareAndSet(false,true)) main.post {
                if(cancelled.get())r.getOrNull()?.close() else reply(r)
            } else r.getOrNull()?.close()
        }
        val token=Any()

        val cm=app.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
        if(initial!=null && cm.getNetworkCapabilities(initial)?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)!=true) {
            notify(Result.failure(IOException("请先连接相机 Wi-Fi")));return Closeable{}
        }
        try {
            synchronized(this) {
                if(!initialized) {
                    InstaCameraSDK.init(app) {
                        fileDir = app.filesDir.absolutePath
                        cacheDir = app.cacheDir.absolutePath
                    }
                    initialized=true
                }
            }
        } catch(t:Throwable) {
            notify(Result.failure(IOException("影石 SDK 初始化失败")))
            return Closeable{}
        }
        val scope=CoroutineScope(SupervisorJob()+Dispatchers.IO)
        val session=AtomicReference<AuthorizedAceWifi?>()
        val lease=AceBootstrap(cm)
        fun releaseClaim(){
            lease.close()
            synchronized(this){if(claimed.get()===token){runCatching{cm.bindProcessToNetwork(null)};claimed.compareAndSet(token,null)}}
        }
        val job=scope.launch {
            var camera:CameraDevice?=null
            var problem="上次无线会话尚未释放，请稍后再试"
            try {
                // Closing the old binding may still be draining a disconnect.
                withTimeout(5000){while(!claimed.compareAndSet(null,token))delay(100)}
                var verified=expected
                val network=initial?:run{
                    val pair=lease.join(expected,{step->
                        problem=when(step){
                            "正在查找 Ace Pro"->"未找到 Ace Pro，请打开相机并靠近手机"
                            "正在连接蓝牙"->"蓝牙连接失败，请检查机身授权"
                            "正在获取相机热点"->"无法获取热点，请检查相机 Wi-Fi"
                            else->"未加入相机热点，请开启 Wi-Fi 并确认连接"
                        }
                        phase(step)
                    }){names->
                        val answer=CompletableDeferred<Int>()
                        choose(names){answer.complete(it)}
                        withTimeout(25000){answer.await()}
                    }
                    verified=pair.second
                    pair.first
                }
                check(cm.bindProcessToNetwork(network))
                phase("正在连接相机")
                problem="连接失败，请检查相机热点和局域网权限"
                val device=withContext(Dispatchers.Main.immediate){
                    CameraDevice.get(ConnectType.WIFI).also { camera=it }
                }
                withTimeout(20000){device.connect(network.networkHandle).getOrThrow()}
                problem="当前设备不是初代 Ace Pro"
                if(device.system.getCameraType().getOrThrow()!=CameraType.ACE_PRO)throw IOException("The selected device is not the first-generation Ace Pro")
                phase("请在相机上确认授权")
                problem="请在相机上确认授权后重试"
                if(withTimeout(20000){device.checkAuthorization().getOrThrow()}!=AuthorizationStatus.AUTHORIZED)
                    throw IOException("Camera authorization is required; confirm it on the camera and reconnect")
                problem="未能核对相机身份"
                val serial=device.system.getSerialNumber().getOrThrow()
                if(serial.isBlank() || serial=="-")throw IOException("Camera identity is not available")
                val key=AcePairing.fingerprint(serial)
                problem="这不是已记住的相机，请手动确认连接"
                if(!AcePairing.accepts(verified,key))throw IOException(problem)
                problem="无法访问相机存储卡，请检查卡状态和 Wi-Fi"
                val storage=withTimeout(8000){device.system.fetchStorageDataList().getOrThrow()}
                if(storage.isEmpty() || storage.none{it.state==StorageData.State.PASS})throw IOException("Camera storage not available")
                val link=OfficialAceSession(cm,network,device,serial,storage){releaseClaim()}
                session.set(link);camera=null
                if(cancelled.get())link.close() else notify(Result.success(link))
            }catch(t:Throwable) {
                withContext(NonCancellable){camera?.let{runCatching{withTimeout(3000){it.disconnect()}};runCatching{it.release()}}}
                releaseClaim()
                notify(Result.failure(IOException(problem)))
            }
        }
        job.invokeOnCompletion { if(session.get()==null)releaseClaim() }
        return Closeable{cancelled.set(true);lease.close();job.cancel();session.get()?.close();scope.cancel()}
    }
}
private class OfficialAceSession(private val cm:ConnectivityManager,private val network:Network,private val device:CameraDevice,private val serial:String,initialStorage:List<StorageData>,private val released:()->Unit):AuthorizedAceWifi {
    override val fingerprint=AcePairing.fingerprint(serial)
    private val dead=AtomicBoolean();private val closed=AtomicBoolean()
    private val currentHttp=AtomicReference<HttpURLConnection?>()
    private val ioEpoch=java.util.concurrent.atomic.AtomicLong()
    private val known=ConcurrentHashMap.newKeySet<String>()
    private val onLost=AtomicReference<(() -> Unit)?>(null)
    private val endpoint=URI(device.file.getEndpoint())
    private val storage=initialStorage.toList()
    private val checked=ConcurrentHashMap<String,Pair<Long,Long>>()
    private var monitoring=false
    private val networkMonitor=object:ConnectivityManager.NetworkCallback(){
        override fun onLost(n:Network){if(n==network)invalidate()}
    }
    private val storageMonitor=object:StorageStateListener{
        override fun onStorageStateListChanged(storageDataList:List<StorageData>){if(storageDataList!=storage)invalidate()}
    }
    private val disconnectListener=object:DisconnectListener{
        override fun onDisconnect(throwable:Throwable?){invalidate()}
    }
    init {
        val numericAddress=InetAddress.getByAddress(AceEndpointPolicy.address(endpoint))
        if(cm.getLinkProperties(network)?.routes?.none{!it.hasGateway() && it.matches(numericAddress)}!=false)
            throw IOException("Camera endpoint is not directly on the selected Wi-Fi link")
        device.registerDisconnectListener(disconnectListener)
        try{device.system.registerStorageStatusListener(storageMonitor)
            cm.registerNetworkCallback(NetworkRequest.Builder().addTransportType(NetworkCapabilities.TRANSPORT_WIFI).build(),networkMonitor);monitoring=true}
        catch(t:Throwable){runCatching{device.system.unregisterStorageStatusListener(storageMonitor)};runCatching{device.unregisterDisconnectListener(disconnectListener)};throw t}
    }
    override fun setOnLost(listener:(()->Unit)?){onLost.set(listener);if(dead.get())listener?.invoke()}
    private fun invalidate(){ if(dead.compareAndSet(false,true)){cancelRead();onLost.get()?.invoke()} }
    override fun requireCurrentSession(){
        if(dead.get() || closed.get() || cm.getNetworkCapabilities(network)?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)!=true ||
            !device.isConnected() || runBlocking{withTimeout(5000){device.capture.isWorking()}} || device.system.getStorageDataList().getOrNull()!=storage || device.system.getCameraType().getOrNull()!=CameraType.ACE_PRO || device.system.getSerialNumber().getOrNull()!=serial ||
            URI(device.file.getEndpoint())!=endpoint){invalidate();throw IOException("Ace Wi-Fi session changed")}
    }
    override fun list(start:Int,limit:Int):WirelessListing {
        require(start>=0&&limit in 1..128);requireCurrentSession()
        val (files,total)=runBlocking{withTimeout(15000){device.file.listMediaFiles(MediaFileType.VIDEO_AND_PHOTO,start,limit,false).getOrThrow()}}
        requireCurrentSession()
        known.addAll(files.filter{it.length<=2048})
        return WirelessListing(files.map{WirelessObject(it)},total)
    }
    private fun connection(path:String,method:String):HttpURLConnection{
        requireCurrentSession()
        if(path !in known)throw IOException("Not a catalogued media path")
        val target=AceEndpointPolicy.originalUri(endpoint,path)
        if(endpoint.scheme=="http" && CookieHandler.getDefault()!=null)throw IOException("Unexpected HTTP cookie handler")
        if(endpoint.scheme=="http" && !NetworkSecurityPolicy.getInstance().isCleartextTrafficPermitted(endpoint.host))
            throw IOException("Camera HTTP is blocked by Android security policy; use the card-reader path until the exact device endpoint is verified")
        return (network.openConnection(target.toURL()) as HttpURLConnection).apply{
            instanceFollowRedirects=false
            requestMethod=method
            connectTimeout=8000;readTimeout=15000;useCaches=false
            setRequestProperty("Accept-Encoding","identity")
            setRequestProperty("Cookie","")
        }
    }
    override fun lookup(relativePath:String):WirelessObject? {
        requireCurrentSession()
        if(relativePath !in known)return null
        val generation=ioEpoch.get()
        fun checkProbe(){if(ioEpoch.get()!=generation)throw InterruptedIOException("Camera metadata read cancelled")}
        fun <T> probe(c:HttpURLConnection,read:()->T):T{
            if(!currentHttp.compareAndSet(null,c)){c.disconnect();throw IOException("Transfer busy")}
            try{checkProbe();return read().also{checkProbe()}}
            finally{currentHttp.compareAndSet(c,null);c.disconnect()}
        }
        fun snapshot(c:HttpURLConnection,range:Boolean):WirelessObject? {
            val status=c.responseCode
            if(status==404)return null
            val size=when(status){
                200->c.contentLengthLong
                206->if(range)Regex("""bytes 0-0/([0-9]+)""").matchEntire(c.getHeaderField("Content-Range")?:"")?.groupValues?.get(1)?.toLongOrNull()?:-1 else -1
                else->throw IOException("Camera cannot verify media existence")
            }
            if(size<=0 || c.contentType?.startsWith("text/",ignoreCase=true)==true)throw IOException("Camera omitted verifiable binary metadata")
            val value=size to c.lastModified
            val old=checked.putIfAbsent(relativePath,value)
            if(old!=null && old!=value)throw IOException("Camera file changed")
            return WirelessObject(relativePath,size,c.lastModified.takeIf{it>0})
        }
        val head=connection(relativePath,"HEAD")
        val headResult=probe(head){
            if(head.responseCode in listOf(405,501))Pair(false,null)
            else Pair(true,snapshot(head,false))
        }
        if(headResult.first)return headResult.second
        checkProbe()
        val range=connection(relativePath,"GET")
        range.setRequestProperty("Range","bytes=0-0")
        return probe(range){snapshot(range,true)}
    }

    override fun openOriginal(relativePath:String):InputStream{
        val generation=ioEpoch.get()
        val c=connection(relativePath,"GET")
        if(!currentHttp.compareAndSet(null,c)){c.disconnect();throw IOException("Transfer busy")}
        try {
            if(ioEpoch.get()!=generation)throw InterruptedIOException("Camera original read cancelled")
            if(c.responseCode!=200 || c.contentType?.startsWith("text/",ignoreCase=true)==true || c.getHeaderField("Content-Encoding")?.let{!it.equals("identity",true)}==true)throw IOException("Not an identity media response")
            val expected=c.contentLengthLong
            val before=checked[relativePath]?:throw IOException("Original not verified")
            if(expected!=before.first || c.lastModified!=before.second)throw IOException("Original headers changed")
            val input=c.inputStream
            return object:FilterInputStream(input){
                var readBytes=0L
                private fun account(n:Int):Int{
                    if(n<0 && expected>=0 && readBytes!=expected)throw EOFException("Incomplete original")
                    if(n>0){readBytes+=n;if(expected>=0 && readBytes>expected)throw IOException("Source changed")}
                    return n
                }
                override fun read():Int {val x=super.read();account(if(x<0)-1 else 1);return x}
                override fun read(b:ByteArray,off:Int,len:Int)=account(super.read(b,off,len))
                override fun close(){try{super.close()}finally{currentHttp.compareAndSet(c,null);c.disconnect()}}
            }
        }catch(t:Throwable){currentHttp.compareAndSet(c,null);c.disconnect();throw t}
    }
    override fun cancelRead(){ioEpoch.incrementAndGet();currentHttp.getAndSet(null)?.disconnect()}
    override fun close(){
        if(!closed.compareAndSet(false,true))return
        dead.set(true);cancelRead();known.clear();checked.clear();if(monitoring)runCatching{cm.unregisterNetworkCallback(networkMonitor)}
        CoroutineScope(Dispatchers.IO).launch{
            try{runCatching{device.system.unregisterStorageStatusListener(storageMonitor)};runCatching{device.unregisterDisconnectListener(disconnectListener)};runCatching{withTimeout(3000){device.disconnect()}};runCatching{device.release()}}finally{released()}
        }
    }
}
