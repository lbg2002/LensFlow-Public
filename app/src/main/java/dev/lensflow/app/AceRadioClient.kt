package dev.lensflow.app

import android.content.*
import android.net.Network
import android.os.*
import dev.lensflow.ace.*
import java.io.IOException
import java.io.InputStream
import java.util.UUID
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference

/** Bound only during a foreground handshake/session. Never reconnect a dead Binder in place. */
internal class AceRadioClient(
    private val app:Context,
    private val network:Network?,
    private val onPhase:(String)->Unit,
    private val choose:(List<String>,(Int)->Unit)->Unit,
    private val expected:String?,
    private val reply:(Result<AuthorizedAceWifi>)->Unit
) : ServiceConnection, AuthorizedAceWifi {
    private val main = Handler(Looper.getMainLooper())
    private val closed = AtomicBoolean()
    private var bound = false
    private var delivered = false
    private val lost = AtomicReference<(() -> Unit)?>(null)
    @Volatile private var radio:IAceRadio? = null
    override var fingerprint:String? = null
        private set

    private val request=Intent(app,AceRadioService::class.java).setAction(UUID.randomUUID().toString())
    fun bind():AceRadioClient {
        bound = app.bindService(request,this,Context.BIND_AUTO_CREATE)
        if (!bound) {
            runCatching { app.unbindService(this) }
            throw IOException("Cannot bind")
        }
        return this
    }
    override fun onServiceConnected(name:ComponentName, service:IBinder) {
        if (closed.get() || radio != null) return
        val remote = IAceRadio.Stub.asInterface(service)
        radio = remote
        try {
            remote.start(network?.networkHandle?:0L,expected,object:IAceEvents.Stub(){
                override fun phase(text:String){main.post{if(!closed.get()&&!delivered)onPhase(text.take(48))}}
                override fun choose(names:Array<String>){main.post{
                    if(!closed.get()&&!delivered)choose(names.take(12)){i->
                        if(!closed.get())runCatching{remote.selectCamera(i)}.onFailure{failedConnection("连接已中断")}
                    }
                }}
                override fun ready(key:String) {
                    main.post {
                        if (closed.get() || delivered) return@post
                        if (!AcePairing.accepts(expected,key)) return@post failedConnection("相机身份不匹配")
                        fingerprint = key
                        runCatching{app.startForegroundService(request)}
                        delivered = true
                        reply(Result.success(this@AceRadioClient))
                    }
                }
                override fun failed(reason:String) { main.post { failedConnection(reason.take(80)) } }
            })
        } catch (e:Exception) { failedConnection("无法启动相机连接") }
    }
    override fun onServiceDisconnected(name:ComponentName) = failedConnection("影石无线模块意外退出，请重新连接")
    override fun onBindingDied(name:ComponentName) = onServiceDisconnected(name)
    override fun onNullBinding(name:ComponentName) = onServiceDisconnected(name)
    private fun failedConnection(reason:String) {
        if (closed.get()) return
        close()
        if (delivered) lost.get()?.invoke() else reply(Result.failure(IOException(reason)))
    }
    override fun setOnLost(listener:(()->Unit)?) {
        lost.set(listener)
        if (closed.get()) listener?.invoke()
    }
    private fun remote() = radio?.takeUnless { closed.get() } ?: throw IOException("Wireless session closed")
    private inline fun <T> call(block:(IAceRadio)->T):T = try {
        block(remote())
    } catch (e:RemoteException) { throw IOException("Wireless service disconnected",e) }
    override fun requireCurrentSession() {
        if (!call { it.current() }) throw IOException("Camera changed")
    }
    override fun list(start:Int,limit:Int):WirelessListing {
        val page = call { it.page(start,limit) } ?: throw IOException("Catalog unavailable")
        val files = page.getStringArray("files") ?: throw IOException("Incomplete catalog")
        return WirelessListing(files.map { WirelessObject(it) },page.getInt("total",-1))
    }
    override fun mediaChunk(relativePath:String,position:Long,count:Int)=call{it.mediaChunk(relativePath,position,count)}
    override fun thumbnail(relativePath:String):ByteArray? {
        val b=call{it.thumbnail(relativePath)}?:return null
        if(b.size<2)when(b.firstOrNull()?.toInt()){
            1->throw java.net.SocketTimeoutException()
            2->throw java.net.UnknownServiceException()
            3->throw java.net.ConnectException()
            else->throw IOException("Preview unavailable")
        }
        return b
    }
    override fun lookup(relativePath:String):WirelessObject? {
        val data = call { it.metadata(relativePath) } ?: throw IOException("Metadata unavailable")
        if (data.isEmpty()) return null
        if(data.size==1)when(data[0]){
            -1L->throw dev.lensflow.core.SourceChangedException("相机文件已变化")
            -2L->throw java.net.SocketTimeoutException()
            -3L->throw java.net.ConnectException()
            -4L->throw java.net.UnknownServiceException()
            else->throw IOException("Camera metadata unavailable")
        }
        if (data.size != 2 || data[0] <= 0) throw IOException("Invalid metadata")
        return WirelessObject(relativePath,data[0],data[1].takeIf { it > 0 })
    }
    override fun fileIssue()=call{it.fileIssue()}
    override fun localVideo(path:String,limit:Long)=call{it.localVideo(path,limit)}
    override fun openOriginal(relativePath:String):InputStream {
        val fd=call{it.stream(relativePath)}?:throw IOException("Stream unavailable")
        if(fd.statSize>=0L)return ParcelFileDescriptor.AutoCloseInputStream(fd)
        return object:java.io.FilterInputStream(ParcelFileDescriptor.AutoCloseInputStream(fd)){
            override fun read(b:ByteArray)=read(b,0,b.size)
            override fun read(b:ByteArray,off:Int,len:Int):Int {
                val count=try{super.read(b,off,len)}catch(e:IOException){checkResult();throw e}
                if(count<0)checkResult()
                return count
            }
            override fun read():Int {
                val b=ByteArray(1)
                return if(read(b)<0)-1 else b[0].toInt() and 255
            }
            private fun checkResult(){
                when(call{it.streamResult()}){
                    1->return
                    2->throw java.net.SocketTimeoutException()
                    3->throw java.io.EOFException()
                    4->throw dev.lensflow.core.SourceChangedException("Original changed")
                    5->throw java.net.ConnectException()
                    else->throw IOException("Stream interrupted")
                }
            }
        }
    }
    override fun cancelRead() { runCatching { radio?.cancel() } }
    override fun close() {
        if (!closed.compareAndSet(false,true)) return
        radio = null
        fun detach() { if (bound) { bound=false; runCatching { app.unbindService(this) } } }
        if (Looper.myLooper() == Looper.getMainLooper()) detach() else main.post { detach() }
    }
}
