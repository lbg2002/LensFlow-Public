package dev.lensflow.app

import android.app.Service
import android.app.Notification
import android.app.NotificationManager
import android.app.NotificationChannel
import android.app.PendingIntent
import android.content.pm.ServiceInfo
import java.io.File
import java.util.UUID
import android.content.Intent
import android.net.Network
import android.os.*
import dev.lensflow.ace.*
import dev.lensflow.ace.binding.AceSdkBinding
import java.io.Closeable
import java.io.IOException
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference

/** Full edition only. A native SDK abort must not take the gallery or transfer ledger down.
 * Each binding uses a unique action so late calls cannot reach a subsequent session. */
internal class AceRadioService : Service() {
    private val radios = mutableMapOf<String, Radio>()
    private val main = Handler(Looper.getMainLooper())
    private var protectedId:String?=null
    override fun onCreate(){
        super.onCreate()
        // Remove only our own interrupted download folders after a process restart.
        val pattern=Regex("ace-fetch-[0-9a-f]{8}(-[0-9a-f]{4}){3}-[0-9a-f]{12}")
        val leftovers=cacheDir.listFiles()?.filter{pattern.matches(it.name)}.orEmpty()
        if(leftovers.isNotEmpty())Thread({
            leftovers.filter{!java.nio.file.Files.isSymbolicLink(it.toPath())}.forEach{it.deleteRecursively()}
        },"LensFlow-cache-clean").start()
    }
    override fun onStartCommand(intent:Intent?,flags:Int,startId:Int):Int{
        val id=intent?.action
        if(id==null || id !in radios){
            if(protectedId==null)stopSelf(startId)
            return START_NOT_STICKY
        }
        try{
            val channel="lensflow-ace-session"
            getSystemService(NotificationManager::class.java)!!.createNotificationChannel(
                NotificationChannel(channel,"相机连接",NotificationManager.IMPORTANCE_LOW))
            val open=Intent(this,MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP)
            val notification=Notification.Builder(this,channel)
                .setSmallIcon(android.R.drawable.ic_menu_camera)
                .setContentTitle("Ace Pro 已连接")
                .setContentText("轻触返回光影流，可在相机页断开")
                .setContentIntent(PendingIntent.getActivity(this,0,open,PendingIntent.FLAG_IMMUTABLE))
                .setOngoing(true).setOnlyAlertOnce(true).build()
            startForeground(5195,notification,ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE)
            protectedId=id
        }catch(_:RuntimeException){stopSelf(startId)}
        return START_NOT_STICKY
    }
    override fun onBind(intent:Intent):IBinder? {
        val id = intent.action ?: return null
        return Radio().also { radios[id] = it }
    }
    override fun onUnbind(intent:Intent):Boolean {
        radios.remove(intent.action)?.close()
        if(protectedId==intent.action){
            protectedId=null
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf()
        }
        return false
    }
    override fun onDestroy() {
        radios.values.forEach { it.close() }
        radios.clear()
        super.onDestroy()
    }

    private inner class Radio : IAceRadio.Stub(), Closeable {
        private val closed = AtomicBoolean()
        private val started = AtomicBoolean()
        private var pending:Closeable? = null
        @Volatile private var link:AuthorizedAceWifi? = null
        private val writer = AtomicReference<ParcelFileDescriptor?>()
        private val selection=AtomicReference<((Int)->Unit)?>(null)
        override fun selectCamera(index:Int){selection.getAndSet(null)?.invoke(index)}
        override fun start(handle:Long, expected:String?, events:IAceEvents) {
            if (!started.compareAndSet(false,true)) return
            fun fail(reason:String) {
                if (!closed.get()) runCatching { events.failed(reason) }
            }
            main.post {
                if (closed.get()) return@post
                try {
                    val network = if(handle==0L)null else Network.fromNetworkHandle(handle)
                    pending = AceSdkBinding.connect(application, network, expected,
                        {text->if(!closed.get())events.phase(text)},
                        {names,answer->if(!closed.get()){selection.set(answer);events.choose(names.toTypedArray())}}
                    ) { result ->
                        val current = result.getOrNull()
                        if (current == null) {
                            fail(result.exceptionOrNull()?.message ?: "连接失败")
                        } else if (closed.get() || !AcePairing.accepts(expected,current.fingerprint)) {
                            runCatching { current.close() }
                            fail("相机身份不匹配")
                        } else {
                            link = current
                            runCatching {
                                current.setOnLost { fail("连接或存储卡已变化") }
                                events.ready(requireNotNull(current.fingerprint))
                            }.onFailure { fail("无法监测相机状态") }
                        }
                    }
                } catch (e:Exception) { fail("无线模块启动失败") }
                  catch (e:LinkageError) { fail("无线模块载入失败") }
            }
        }
        private fun active():AuthorizedAceWifi =
            link?.takeUnless { closed.get() } ?: throw IOException("Closed")
        override fun current() = runCatching { active().requireCurrentSession() }.isSuccess
        override fun page(offset:Int, limit:Int):Bundle? = runCatching {
            require(limit in 1..128)
            val page = active().list(offset,limit)
            require(page.files.size <= limit && page.files.all { it.relativePath.length <= 2048 })
            Bundle().apply {
                putStringArray("files",page.files.map { it.relativePath }.toTypedArray())
                putInt("total",page.total)
            }
        }.getOrNull()
        override fun mediaChunk(path:String,position:Long,count:Int):ByteArray? = runCatching {
            require(count in 1..131072)
            active().mediaChunk(path,position,count)?.takeIf{it.size==count}
        }.getOrNull()
        override fun thumbnail(path:String):ByteArray? = try{
            active().thumbnail(path)?.takeIf{it.size in 1..98304}
        }catch(e:Exception){byteArrayOf(when(e){is java.net.SocketTimeoutException->1;is java.net.UnknownServiceException,is SecurityException->2;is java.net.ConnectException->3;else->0}.toByte())}
        private val sizes=java.util.concurrent.ConcurrentHashMap<String,Long>()
        override fun metadata(path:String):LongArray? = runCatching {
            val item = active().lookup(path) ?: return@runCatching longArrayOf()
            require(item.relativePath == path)
            sizes[path]=requireNotNull(item.bytes)
            longArrayOf(requireNotNull(item.bytes), item.lastModifiedMs ?: 0L)
        }.getOrElse{e->
            longArrayOf(when(e){
                is dev.lensflow.core.SourceChangedException -> -1L
                is java.net.SocketTimeoutException -> -2L
                is java.net.ConnectException -> -3L
                is java.net.UnknownServiceException,is SecurityException -> -4L
                else -> -5L
            })
        }
        // Only the read-only descriptor leaves this service. Unlink temporary media on open.
        @Volatile private var issue=0
        override fun fileIssue()=issue
        private val epoch=java.util.concurrent.atomic.AtomicLong()
        private fun staged(path:String,limit:Long,video:Boolean):ParcelFileDescriptor? {
            issue=0
            val expected=sizes[path]?:return null
            if(expected !in 12L..limit){issue=6;return null}
            if(cacheDir.usableSpace-64L*1024*1024<expected){issue=1;return null}
            val ticket=epoch.get()
            val dir=File(cacheDir,"ace-fetch-"+UUID.randomUUID())
            if(!dir.mkdir())return null
            try{
                val link=active()
                val f=try{link.fetchFile(path,dir,expected)}catch(e:Exception){
                    issue=when(e){
                        is java.io.EOFException->2
                        is java.net.SocketTimeoutException->3
                        else->4
                    }
                    null
                }?:run{
                    if(!video||ticket!=epoch.get()||closed.get())return null
                    val temp=File(dir,"preview.tmp")
                    link.openOriginal(path).use{input->
                        temp.outputStream().use{out->
                            val buffer=ByteArray(128*1024)
                            var copied=0L
                            while(true){
                                if(ticket!=epoch.get()||closed.get())return null
                                val count=input.read(buffer)
                                if(count<0)break
                                if(count==0||count>expected-copied)return null
                                out.write(buffer,0,count)
                                copied+=count
                            }
                        }
                    }
                    temp
                }
                if(closed.get()||ticket!=epoch.get())return null
                if(f.length()!=expected){issue=2;return null}
                val prefix=ByteArray(256)
                val n=f.inputStream().use{it.read(prefix)}
                val mime=if(!video)"image/jpeg" else if(path.endsWith(".mov",true))"video/quicktime" else "video/mp4"
                if(!dev.lensflow.core.CameraMediaHeader.valid(prefix,n,mime)){issue=5;return null}
                if(video && link.lookup(path)?.bytes!=expected)return null
                issue=0
                return ParcelFileDescriptor.open(f,ParcelFileDescriptor.MODE_READ_ONLY)
            }catch(_:Exception){return null}
            finally{dir.deleteRecursively()}
        }
        override fun localVideo(path:String,limit:Long):ParcelFileDescriptor? {
            if(path.substringAfterLast('.').lowercase() !in setOf("mp4","mov"))return null
            return staged(path,minOf(limit,AceSessionPolicy.MANUAL_LIMIT),true)
        }
        // The service owns the sole writer. AIDL transfers the reader as a return value.
        @Volatile private var result=0
        override fun streamResult()=result
        override fun stream(path:String):ParcelFileDescriptor? {
            val ticket=epoch.get()
            if(path.substringAfterLast('.').lowercase() in setOf("jpg","jpeg")){
                staged(path,128L shl 20,false)?.let{return it}
                if(ticket!=epoch.get() || closed.get())return null
            }
            val (source,sink)=ParcelFileDescriptor.createReliablePipe()
            if(closed.get() || !writer.compareAndSet(null,sink)){
                source.close();sink.close()
                return null
            }
            result=0
            Thread({
                val output=ParcelFileDescriptor.AutoCloseOutputStream(sink)
                try {
                    active().openOriginal(path).use { it.copyTo(output,128*1024) }
                    result=1
                } catch(e:Exception){
                    result=when(e){
                        is java.net.SocketTimeoutException->2
                        is java.io.EOFException,is java.net.ProtocolException->3
                        is dev.lensflow.core.SourceChangedException->4
                        is java.net.ConnectException->5
                        else->6
                    }
                } finally {
                    writer.compareAndSet(sink,null)
                    if(result!=1)runCatching{sink.closeWithError("Incomplete original")}
                    runCatching{output.close()}
                }
            },"LensFlow-ace-pipe").start()
            return source
        }
        override fun cancel() {
            epoch.incrementAndGet()
            writer.get()?.let { runCatching { it.closeWithError("Cancelled") } }
            runCatching { link?.cancelRead() }
        }
        override fun close() {
            if (!closed.compareAndSet(false,true)) return
            selection.set(null)
            val owner = pending
            Thread({
                cancel()
                runCatching { owner?.close() }
                runCatching { link?.close() }
            },"LensFlow-ace-release").start()
        }
    }
}
