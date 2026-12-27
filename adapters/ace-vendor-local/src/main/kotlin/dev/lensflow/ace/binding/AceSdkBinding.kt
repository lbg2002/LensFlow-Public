package dev.lensflow.ace.binding

import dev.lensflow.ace.AcePairing
import dev.lensflow.ace.AceHttp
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
import java.net.InetAddress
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
                problem="相机热点未就绪，请靠近相机后重试"
                val gateway=InetAddress.getByAddress(byteArrayOf(192.toByte(),168.toByte(),42,1))
                withTimeout(7000){
                    while(cm.getNetworkCapabilities(network)?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)!=true ||
                        cm.getLinkProperties(network)?.routes?.any{!it.hasGateway()&&it.matches(gateway)}!=true)delay(150)
                }
                check(cm.bindProcessToNetwork(network))
                if(initial==null)delay(450)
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
    private val client=cameraClient(network)
    private val currentHttp=AtomicReference<AceRequest?>()
    private val ioEpoch=java.util.concurrent.atomic.AtomicLong()
    private val known=ConcurrentHashMap.newKeySet<String>()
    private val onLost=AtomicReference<(() -> Unit)?>(null)
    private val endpoint=URI(device.file.getEndpoint())
    // Free space fluctuates even when a card stays mounted.
    private fun identities(cards:List<StorageData>)=cards.map{it.copy(free=0L)}.groupingBy{it}.eachCount()
    private val storage=identities(initialStorage)
    private val checked=ConcurrentHashMap<String,Pair<Long,Long>>()
    private var monitoring=false
    private val networkMonitor=object:ConnectivityManager.NetworkCallback(){
        override fun onLost(n:Network){if(n==network)invalidate()}
    }
    private val storageMonitor=object:StorageStateListener{
        override fun onStorageStateListChanged(storageDataList:List<StorageData>){if(identities(storageDataList)!=storage)invalidate()}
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
            !device.isConnected()){invalidate();throw IOException("Disconnected")}
        val cards=device.system.getStorageDataList().getOrNull()?:throw IOException("Storage busy")
        val model=device.system.getCameraType().getOrNull()?:throw IOException("Missing model")
        val identity=device.system.getSerialNumber().getOrNull()?:throw IOException("Missing serial")
        if(identities(cards)!=storage || model!=CameraType.ACE_PRO || identity!=serial || URI(device.file.getEndpoint())!=endpoint){
            invalidate();throw IOException("Ace Wi-Fi session changed")
        }
        if(runBlocking{withTimeoutOrNull(5000){device.capture.isWorking()}}!=false)throw IOException("Camera busy")
    }
    override fun list(start:Int,limit:Int):WirelessListing {
        require(start>=0&&limit in 1..128);requireCurrentSession()
        val (files,total)=runBlocking{withTimeout(15000){device.file.listMediaFiles(MediaFileType.VIDEO_AND_PHOTO,start,limit,false).getOrThrow()}}
        requireCurrentSession()
        known.addAll(files.filter{it.length<=2048})
        return WirelessListing(files.map{WirelessObject(it)},total)
    }
    private fun connection(path:String,range:String?=null,preview:Boolean=false):AceRequest{
        requireCurrentSession()
        if(path !in known)throw IOException("Not a catalogued media path")
        val target=AceEndpointPolicy.originalUri(endpoint,path)
        if(endpoint.scheme=="http" && !NetworkSecurityPolicy.getInstance().isCleartextTrafficPermitted(endpoint.host))
            throw java.net.UnknownServiceException("Camera HTTP blocked")
        return AceRequest(client,target,range,preview)
    }
    override fun lookup(relativePath:String):WirelessObject? {
        if(relativePath !in known)return null
        val generation=ioEpoch.get()
        // Some camera firmwares reject HEAD, omit its length or only implement GET.
        for(ranged in listOf(false,true)){
            val c=connection(relativePath,if(ranged)"bytes=0-0" else null)
            if(!currentHttp.compareAndSet(null,c)){c.disconnect();throw IOException("Transfer busy")}
            try{
                if(ioEpoch.get()!=generation)throw InterruptedIOException()
                val status=c.responseCode
                if(status==404&&!ranged)return null
                AceHttp.requireBinary(c.contentType,c.contentEncoding)
                val size=AceHttp.size(status,c.contentLengthLong,c.getHeaderField("Content-Range"))
                    ?:throw IOException("No reliable object length")
                if(ioEpoch.get()!=generation)throw InterruptedIOException()
                val stamp=c.lastModified
                val old=checked.putIfAbsent(relativePath,size to stamp)
                if(old!=null&&!AceHttp.compatible(old.first,old.second,size,stamp))throw dev.lensflow.core.SourceChangedException("Camera file changed")
                return WirelessObject(relativePath,size,(old?.second?:stamp).takeIf{it>0})
            }catch(e:dev.lensflow.core.SourceChangedException){throw e}
            catch(e:IOException){if(ranged||ioEpoch.get()!=generation)throw e}
            finally{currentHttp.compareAndSet(c,null);c.disconnect()}
        }
        throw IOException("Media unavailable")
    }
    private val downloading=AtomicReference<Job?>()
    override fun fetchFile(path:String,dir:File,expected:Long):File {
        val generation=ioEpoch.get()
        val before=checked[path]?:throw IOException("Missing size")
        require(path in known && before.first==expected && expected>0 && dir.isDirectory)
        val target=AceEndpointPolicy.originalUri(endpoint,path)
        requireCurrentSession()
        if(cm.boundNetworkForProcess!=network)throw IOException("Route changed")
        val local=runBlocking(Dispatchers.IO){
            val owner=coroutineContext.job
            check(downloading.compareAndSet(null,owner))
            try{
                if(ioEpoch.get()!=generation)throw InterruptedIOException()
                withTimeout(if(expected<=(128L shl 20))120000L else 600000L){
                    device.file.downloadMediaFile(target.toASCIIString(),dir.absolutePath){received,total->
                        if(received>expected || total>expected || generation!=ioEpoch.get())owner.cancel()
                    }.getOrThrow()
                }
            }finally{downloading.compareAndSet(owner,null)}
        }
        val file=File(local)
        if(!java.nio.file.Files.isRegularFile(file.toPath(),java.nio.file.LinkOption.NOFOLLOW_LINKS) ||
            file.canonicalFile.parentFile!=dir.canonicalFile || file.length()!=expected)throw EOFException()
        if(ioEpoch.get()!=generation)throw InterruptedIOException()
        requireCurrentSession()
        return file
    }
    private data class Window(val path:String,val start:Long,val bytes:ByteArray)
    @Volatile private var window:Window?=null
    @Synchronized override fun mediaChunk(relativePath:String,position:Long,count:Int):ByteArray {
        val before=checked[relativePath]?:throw IOException("Missing metadata")
        val size=before.first
        require(relativePath.substringAfterLast('.').lowercase() in setOf("mp4","mov","jpg","jpeg"))
        require(position in 0 until size && count in 1..131072 && count<=size-position)
        if(dead.get()||closed.get())throw InterruptedIOException()
        window?.let{ w->
            val offset=position-w.start
            if(w.path==relativePath && offset>=0 && offset<=w.bytes.size-count)
                return w.bytes.copyOfRange(offset.toInt(),offset.toInt()+count)
        }
        val end=position+minOf(512L*1024,size-position)-1
        val c=connection(relativePath,"bytes=$position-",preview=true)
        if(!currentHttp.compareAndSet(null,c)){c.disconnect();throw IOException("Transfer busy")}
        try {
            AceHttp.requireBinary(c.contentType,c.contentEncoding)
            val status=c.responseCode
            val range=c.getHeaderField("Content-Range")
            val skip=if(status==200 && range==null && position<=2L*1024*1024)position else 0L
            if(!AceHttp.validSlice(status,range,c.contentLengthLong,position-skip,end,size) ||
                !AceHttp.compatible(size,before.second,size,c.lastModified))throw IOException("Invalid range")
            val bytes=ByteArray((end-position+1).toInt())
            val data=DataInputStream(c.inputStream)
            var left=skip
            while(left>0){
                val n=data.skip(left)
                if(n<=0)throw EOFException()
                left-=n
            }
            data.readFully(bytes)
            if(dead.get()||closed.get()||currentHttp.get()!==c)throw InterruptedIOException()
            window=Window(relativePath,position,bytes)
            return bytes.copyOf(count)
        }finally{currentHttp.compareAndSet(c,null);c.disconnect()}
    }
    override fun thumbnail(relativePath:String):ByteArray? {
        if(relativePath !in known || !relativePath.substringAfterLast('.').lowercase().let{it=="jpg"||it=="jpeg"})return null
        val c=connection(relativePath,preview=true)
        if(!currentHttp.compareAndSet(null,c)){c.disconnect();throw IOException("Transfer busy")}
        try{
            if(c.responseCode!=200)throw IOException("No preview")
            AceHttp.requireBinary(c.contentType,c.contentEncoding)
            return c.inputStream.use{AcePreview.read(it,c.contentLengthLong)}
        }finally{currentHttp.compareAndSet(c,null);c.disconnect()}
    }
    override fun openOriginal(relativePath:String):InputStream{
        window=null
        val generation=ioEpoch.get()
        val c=connection(relativePath)
        if(!currentHttp.compareAndSet(null,c)){c.disconnect();throw IOException("Transfer busy")}
        try {
            if(ioEpoch.get()!=generation)throw InterruptedIOException("Camera original read cancelled")
            val status=c.responseCode
            AceHttp.requireBinary(c.contentType,c.contentEncoding)
            val before=checked[relativePath]?:throw IOException("Original not verified")
            val expected=before.first
            if(!AceHttp.complete(status,c.getHeaderField("Content-Range"),c.contentLengthLong,expected))
                throw java.net.ProtocolException("Incomplete response")
            if(!AceHttp.compatible(expected,before.second,expected,c.lastModified))
                throw dev.lensflow.core.SourceChangedException("Original changed")
            val input=PushbackInputStream(c.inputStream,12)
            val prefix=ByteArray(12)
            DataInputStream(input).readFully(prefix)
            val jpeg=prefix[0]==(-1).toByte() && prefix[1]==0xd8.toByte() && prefix[2]==(-1).toByte()
            val valid=when(relativePath.substringAfterLast('.').lowercase()){
                "jpg","jpeg"->jpeg
                "dng"->String(prefix,0,2,Charsets.US_ASCII) in setOf("II","MM")
                else->String(prefix,4,4,Charsets.US_ASCII) in setOf("ftyp","moov","mdat","wide","free")
            }
            if(!valid)throw IOException("Invalid media signature")
            input.unread(prefix)
            return object:FilterInputStream(input){
                var readBytes=0L
                private fun account(n:Int):Int{
                    if(n<0 && expected>=0 && readBytes!=expected)throw EOFException("Incomplete original")
                    if(n>0){readBytes+=n;if(expected>=0 && readBytes>expected)throw IOException("Source changed")}
                    return n
                }
                override fun read(b:ByteArray)=read(b,0,b.size)
                override fun read():Int {val x=super.read();account(if(x<0)-1 else 1);return x}
                override fun read(b:ByteArray,off:Int,len:Int)=account(super.read(b,off,len))
                override fun close(){try{super.close()}finally{currentHttp.compareAndSet(c,null);c.disconnect()}}
            }
        }catch(t:Throwable){currentHttp.compareAndSet(c,null);c.disconnect();throw t}
    }
    override fun cancelRead(){ioEpoch.incrementAndGet();downloading.get()?.cancel();currentHttp.getAndSet(null)?.disconnect()}
    override fun close(){
        if(!closed.compareAndSet(false,true))return
        dead.set(true);cancelRead();window=null;client.connectionPool.evictAll();known.clear();checked.clear();if(monitoring)runCatching{cm.unregisterNetworkCallback(networkMonitor)}
        CoroutineScope(Dispatchers.IO).launch{
            try{runCatching{device.system.unregisterStorageStatusListener(storageMonitor)};runCatching{device.unregisterDisconnectListener(disconnectListener)};runCatching{withTimeout(3000){device.disconnect()}};runCatching{device.release()}}finally{released()}
        }
    }
}
