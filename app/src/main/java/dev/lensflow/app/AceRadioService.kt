package dev.lensflow.app

import android.app.Service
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
    override fun onBind(intent:Intent):IBinder? {
        val id = intent.action ?: return null
        return Radio().also { radios[id] = it }
    }
    override fun onUnbind(intent:Intent):Boolean {
        radios.remove(intent.action)?.close()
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
        override fun metadata(path:String):LongArray? = runCatching {
            val item = active().lookup(path) ?: return@runCatching longArrayOf()
            require(item.relativePath == path)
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
        // The service owns the sole writer. AIDL transfers the reader as a return value.
        @Volatile private var result=0
        override fun streamResult()=result
        override fun stream(path:String):ParcelFileDescriptor? {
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
