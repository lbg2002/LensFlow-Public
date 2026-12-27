package dev.lensflow.ace

import dev.lensflow.core.*
import java.io.*
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference

/** App-owned contract, NOT the vendor SDK. A licensed implementation must supply the authenticated,
 * exact first-generation Ace Pro Wi-Fi session, no cellular fallback and no in-session retargeting.
 * The SAF-only build intentionally has no factory or default transport capable of creating one. */
interface AuthorizedAceWifi : Closeable {
    val fingerprint:String? get()=null
    /** Throw on link loss, model mismatch, camera authorization denial, recording or media swap.
     * Must represent this connection generation only, never automatically retarget another camera. */
    /** Vendor disconnect/card-change callback. Register after authorization; null unregisters.
     * Callback must also fire if loss happened immediately before registration. */
    fun setOnLost(listener:(()->Unit)?){}
    fun requireCurrentSession()
    fun list(start:Int,limit:Int):WirelessListing
    /** Null only for positively absent; throw on network/authorization error. */
    fun lookup(relativePath:String):WirelessObject?
    /** No HTTP redirect/fallback, no re-encoding, no LRV fallback, no full buffering. */
    fun mediaChunk(relativePath:String,position:Long,count:Int):ByteArray?=null
    fun thumbnail(relativePath:String):ByteArray?=null
    fun fileIssue():Int=0
    fun fetchFile(path:String,dir:File,expected:Long):File?=null
    fun localVideo(path:String,limit:Long):android.os.ParcelFileDescriptor?=null
    fun openOriginal(relativePath:String):InputStream
    /** Must unblock any current blocking vendor download, including a still-opening stream. */
    fun cancelRead()
}
data class WirelessListing(val files:List<WirelessObject>,val total:Int)
data class WirelessObject(val relativePath:String,val bytes:Long?=null,val lastModifiedMs:Long?=null)
data class AceWirelessPage(val items:List<Asset>,val more:Boolean,val capped:Boolean)

private fun supportedRelative(path:String):Boolean {
    if(path.isEmpty() || path.length>2048 || path.startsWith("//"))return false
    val p=path.removePrefix("/")
    return p.split('/').all { segment -> segment.isNotEmpty() && segment!="." && segment!=".." &&
        segment.length<=255 && segment.all { it in 'a'..'z'||it in 'A'..'Z'||it in '0'..'9'||it in " _-." } }
}
class AceWirelessReadPort(private val link:AuthorizedAceWifi):VerifiedOriginalSource,Closeable {
    val epoch=Epoch("ace-pro-wifi",UUID.randomUUID().toString(),UUID.randomUUID().toString())
    private data class Entry(val meta:WirelessObject,val asset:Asset,
        val observed:AtomicReference<WirelessObject?> = AtomicReference(null))
    private val known=ConcurrentHashMap<String,Entry>()
    private val closed=AtomicBoolean();private val transfer=AtomicReference<AtomicBoolean?>()
    private val reading=AtomicReference<InputStream?>()
    private val invalid=AtomicBoolean();private var offset=0;private var total:Int?=null;private var done=false
    private val ceiling=20000
    private fun active(){if(invalid.get() || closed.get() || Thread.currentThread().isInterrupted) throw InterruptedIOException("Session closed");link.requireCurrentSession()}
    @Synchronized fun nextPage(limit:Int=36):AceWirelessPage {
        require(limit in 1..128);active()
        if(done)return AceWirelessPage(emptyList(),false,total?.let{it>ceiling}==true)
        val take=minOf(limit,ceiling-offset)
        val page=link.list(offset,take)
        if(page.total<0 || (total!=null && total!=page.total) || page.files.size>take ||
            page.files.size>page.total.toLong()-offset || (page.files.isEmpty() && offset<page.total))
            {invalid.set(true);throw IOException("The camera catalog changed; start a new session")}
        active();total=page.total;offset+=page.files.size
        val assets=buildList {
            for (m in page.files) {
                if(!supportedRelative(m.relativePath) || (m.bytes!=null && m.bytes<0))continue
                val name=m.relativePath.substringAfterLast('/')
                val kind=mediaKind(name)?:continue
                val parent=m.relativePath.substringBeforeLast('/',"")
                val a=Asset(Ref(epoch,"sdk-wifi",parent,m.relativePath),name,kind,"sdk:${m.bytes}:${m.lastModifiedMs}",m.bytes,
                    modifiedAtMs=m.lastModifiedMs?.takeIf{it>0},
                    weakIdentityHint=weakMediaHint("ace-sdk",m.relativePath,m.bytes?.toString(),m.lastModifiedMs?.toString()))
                if(known.putIfAbsent(m.relativePath,Entry(m,a))!=null){invalid.set(true);throw IOException("Camera listing repeated a file; refresh")}
                add(a)
            }
        }
        done=offset>=page.total || offset>=ceiling
        return AceWirelessPage(assets,!done,done && page.total>ceiling)
    }
    private fun entry(r:Ref)=known[r.locator]?.takeIf{it.asset.ref==r}
    private fun current(e:Entry):WirelessObject? {
        active()
        val m=link.lookup(e.meta.relativePath)?:return null
        if(m.relativePath!=e.meta.relativePath || m.bytes?.let{it<=0}==true ||
            (e.meta.bytes!=null && m.bytes!=e.meta.bytes) ||
            (e.meta.lastModifiedMs!=null && m.lastModifiedMs!=e.meta.lastModifiedMs))return null
        val prior=e.observed.get()
        if(prior!=null && prior!=m)return null
        if(prior==null && !e.observed.compareAndSet(null,m) && e.observed.get()!=m)return null
        active();return m
    }
    fun fileIssue():String=when(runCatching{link.fileIssue()}.getOrDefault(0)){
        1->"缓存空间不足"
        2->"相机返回的文件大小不一致"
        3->"相机响应超时"
        4->"影石下载接口未完成传输"
        5->"相机返回的文件格式异常"
        6->"文件大小超出缓存范围"
        else->""
    }
    @Volatile var readStage:String="准备读取"
        private set
    @Synchronized fun localVideo(ref:Ref,limit:Long):android.os.ParcelFileDescriptor?{
        val e=entry(ref)?:return null
        val size=e.observed.get()?.bytes?:return null
        if(e.asset.kind!=Kind.OTHER || size !in 1..limit || closed.get() || invalid.get() || transfer.get()!=null)return null
        active()
        return link.localVideo(e.meta.relativePath,limit)
    }
    @Synchronized fun videoChunk(ref:Ref,position:Long,count:Int):ByteArray {
        val e=entry(ref)?:throw IOException("Unknown file")
        val size=e.observed.get()?.bytes?:throw IOException("Unknown size")
        require(e.asset.kind==Kind.OTHER && position in 0 until size && count in 1..131072 && count<=size-position)
        if(closed.get()||invalid.get()||transfer.get()!=null)throw InterruptedIOException()
        return link.mediaChunk(e.meta.relativePath,position,count)?.takeIf{it.size==count}?:throw IOException("Incomplete video")
    }
    @Synchronized fun thumbnail(ref:Ref):ByteArray?{
        val e=entry(ref)?:return null
        if(e.asset.kind!=Kind.JPEG||closed.get()||invalid.get()||transfer.get()!=null)return null
        return link.thumbnail(e.meta.relativePath)?.takeIf{!closed.get()&&!invalid.get()&&it.size in 1..98304}
    }
    @Synchronized override fun stat(ref:Ref):Asset? {
        active();val e=entry(ref)?:return null
        return current(e)?.let{e.asset}
    }
    /** On-demand metadata for the selected visible original; never reported as capture date or digest. */
    @Synchronized fun inspectOriginal(ref:Ref):WirelessObject?=entry(ref)?.let{current(it)}
    override fun copyOriginal(ref:Ref,out:OutputStream):ReadReceipt {
        val e=entry(ref)?:throw SourceChangedException("Not a selected original")
        return copyVerifiedOriginal(e.asset,out)
    }
    override fun copyVerifiedOriginal(selected:Asset,out:OutputStream)=copyChecked(selected,out,false)
    // A second TransferEngine pass gets a fresh stage, hash and length verification.
    fun rangedPhotoSource():VerifiedOriginalSource=object:VerifiedOriginalSource by this {
        override fun copyVerifiedOriginal(selected:Asset,out:OutputStream)=copyChecked(selected,out,true)
    }
    @Synchronized private fun copyChecked(selected:Asset,out:OutputStream,ranged:Boolean):ReadReceipt {
        val token=AtomicBoolean()
        if(!transfer.compareAndSet(null,token))throw IOException("Another transfer is active")
        try {
            val e=entry(selected.ref)?.takeIf{it.asset==selected}?:throw SourceChangedException("Selected original changed")
            readStage="获取原件大小"
            val before=current(e)?:throw SourceChangedException("Original changed")
            val expected=before.bytes?:throw IOException("Original size not independently observed")
            fun openCheck(){if(invalid.get()||closed.get()||token.get()||Thread.currentThread().isInterrupted)throw InterruptedIOException("Transfer cancelled")}
            openCheck()
            readStage="读取原件数据"
            val n=if(ranged){
                require(selected.kind==Kind.JPEG && expected in 3L..(128L shl 20))
                readStage="分段读取原图"
                var offset=0L
                while(offset<expected){
                    openCheck()
                    val count=minOf(131072L,expected-offset).toInt()
                    val bytes=link.mediaChunk(e.meta.relativePath,offset,count)?.takeIf{it.size==count}
                        ?:throw EOFException("Incomplete range")
                    if(offset==0L && (bytes[0]!=(-1).toByte() || bytes[1]!=0xd8.toByte() || bytes[2]!=(-1).toByte()))
                        throw SourceChangedException("Incorrect media signature")
                    openCheck()
                    out.write(bytes)
                    offset+=count
                }
                offset
            }else link.openOriginal(e.meta.relativePath).use { input ->
                reading.set(input);try{copyBounded(input,out,expected,::openCheck)}finally{reading.compareAndSet(input,null)}
            }
            openCheck()
            readStage="复核相机文件"
            if(current(e)!=before)throw SourceChangedException("Original changed during transfer")
            openCheck()
            readStage="本地回读"
            return ReadReceipt(n,true)
        } catch(e:IOException){
            readStage=when(e){
                is EOFException->"原件数据不完整"
                is java.net.SocketTimeoutException->"相机响应超时"
                is java.net.ConnectException->"相机热点不可达"
                is java.net.UnknownServiceException->"系统限制相机网络"
                else->readStage
            }
            throw e
        } finally {transfer.compareAndSet(token,null)}
    }
    fun setOnLost(listener:(()->Unit)?) {
        if(closed.get()){listener?.invoke();return}
        if(listener==null)link.setOnLost(null) else link.setOnLost{if(invalid.compareAndSet(false,true))listener()}
    }
    fun stopPreview(){if(transfer.get()==null)link.cancelRead()}
    fun cancelRead(){transfer.get()?.let {it.set(true);link.cancelRead();runCatching{reading.get()?.close()}}}
    override fun close(){if(closed.compareAndSet(false,true)){try{runCatching{link.setOnLost(null)};cancelRead()}finally{try{link.close()}finally{known.clear()}}}}
}
