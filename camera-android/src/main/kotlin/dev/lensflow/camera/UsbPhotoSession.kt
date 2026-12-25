package dev.lensflow.camera

import android.mtp.MtpConstants
import android.mtp.MtpDevice
import android.mtp.MtpObjectInfo
import android.os.Looper
import android.os.ParcelFileDescriptor
import dev.lensflow.core.*
import java.io.Closeable
import java.io.File
import java.io.IOException
import java.io.OutputStream
import java.util.ArrayDeque
import java.util.UUID
import java.util.concurrent.atomic.AtomicBoolean

data class UsbCatalog(val assets: List<Asset>, val complete: Boolean)
private data class Folder(val storage: Int, val parent: Int, val depth: Int)
private data class Issued(val storage: Int, val parent: Int, val handle: Int, val asset: Asset)

/** Single-session, serial read-only MTP adapter. No delete, send, format or partial-read operation exists here. */
class UsbPhotoSession internal constructor(
    private val cache: File, vendor: Int, product: Int, private val device: MtpDevice,
    private val isPresent: () -> Boolean, private val releaseReceiver: () -> Unit
) : SourcePort, Closeable, PagedCameraCatalog {
    private val epoch = Epoch("usb:$vendor:$product", UUID.randomUUID().toString(), UUID.randomUUID().toString())
    private val valid = AtomicBoolean(true)
    private val released = AtomicBoolean(false)
    private val issued = HashMap<Ref, Issued>()
    private var generation = 0L
    private var scan:Iterator<Issued?>?=null
    private var incomplete=false
    private var finished=false

    private fun checkLive() {
        check(Looper.myLooper() != Looper.getMainLooper()) { "USB 读取不能阻塞主线程" }
        if (!valid.get() || !isPresent()) throw IOException("相机会话已失效，请重新连接并选择")
    }
    private fun meta(i: MtpObjectInfo, ref: Ref): Asset? {
        return UsbMetadata(i.storageId,i.parent,i.objectHandle,i.format,i.name,i.compressedSizeLong,
            i.dateCreated,i.dateModified,i.protectionStatus).toAsset(ref)
    }

    /** MTP returns whole directory handle arrays; we only perform bounded per-object metadata
     * reads between user-visible pages, and never treat a handle as persistent across scans. */
    private fun entries(gen:Long):Sequence<Issued?> = sequence {
        val storage=device.storageIds?:throw IOException("相机没有返回存储卡目录")
        val q=ArrayDeque<Folder>()
        storage.distinct().forEach{q.add(Folder(it,-1,0))}
        val visited=HashSet<Pair<Int,Int>>();val seenHandles=HashSet<Pair<Int,Int>>()
        var examined=0;var accepted=0
        scan@ while(q.isNotEmpty()){
            checkLive()
            val f=q.removeFirst()
            if(!visited.add(f.storage to f.parent)){incomplete=true;yield(null);continue}
            if(visited.size>CameraLimits.MAX_DIRECTORIES||f.depth>CameraLimits.MAX_DEPTH){incomplete=true;break}
            val handles=device.getObjectHandles(f.storage,0,f.parent)
            if(handles==null){incomplete=true;yield(null);continue}
            if(handles.isEmpty()){yield(null);continue}
            for(h in handles){
                if(++examined>CameraLimits.MAX_OBJECTS||accepted>=CameraLimits.MAX_ASSETS){incomplete=true;break@scan}
                if(!valid.get()||Thread.currentThread().isInterrupted)throw IOException("目录读取已中断")
                if(!seenHandles.add(f.storage to h)){incomplete=true;yield(null);continue}
                val info=device.getObjectInfo(h)
                if(info==null||info.storageId!=f.storage||info.objectHandle!=h||
                     !(info.parent==f.parent||(f.parent==-1&&info.parent==0))){incomplete=true;yield(null);continue}
                if(info.format==MtpConstants.FORMAT_ASSOCIATION){
                    if(q.size+visited.size>=CameraLimits.MAX_DIRECTORIES){incomplete=true;yield(null);continue}
                    q.add(Folder(f.storage,h,f.depth+1));yield(null);continue
                }
                val ref=Ref(epoch,f.storage.toString(),f.parent.toString(),"$gen:$h")
                val a=meta(info,ref)
                if(a==null){yield(null);continue}
                accepted++;yield(Issued(f.storage,info.parent,h,a))
            }
        }
    }
    @Synchronized override fun nextCatalogPage(limit:Int):CameraCatalogPage{
        require(limit in 1..128);checkLive()
        if(finished)return CameraCatalogPage(emptyList(),false,!incomplete)
        val iter=scan?:entries(++generation).iterator().also{scan=it}
        try{
            val page=ArrayList<Asset>(limit)
            var steps=0
            while(page.size<limit&&steps<limit*4&&iter.hasNext()){
                steps++
                val i=iter.next()?:continue;check(issued.put(i.asset.ref,i)==null);page+=i.asset
            }
            val more=iter.hasNext();checkLive()
            if(!more){finished=true;scan=null}
            return CameraCatalogPage(page,more,!more&&!incomplete)
        }catch(e:Exception){invalidate();throw e}
    }
    @Synchronized fun catalog(limit:Int=10_000,onBatch:(List<Asset>)->Unit={}):UsbCatalog{
        require(limit in 1..CameraLimits.MAX_ASSETS);checkLive()
        issued.clear();scan=null;incomplete=false;finished=false
        val results=ArrayList<Asset>()
        while(results.size<limit){
            val page=nextCatalogPage(minOf(64,limit-results.size))
            results+=page.items
            if(page.items.isNotEmpty())onBatch(page.items)
            if(!page.hasMore)return UsbCatalog(results,page.complete)
        }
        return UsbCatalog(results,false)
    }
    @Synchronized override fun stat(ref: Ref): Asset? {
        checkLive()
        val item = issued[ref] ?: throw IOException("对象引用不属于本轮目录，请刷新")
        val current = device.getObjectInfo(item.handle) ?: throw IOException("设备未能读取文件信息，不能据此判断文件不存在")
        if (current.format == MtpConstants.FORMAT_ASSOCIATION || current.storageId != item.storage ||
            current.objectHandle != item.handle || current.parent != item.parent) return null
        return meta(current,ref)?.takeIf { it.revision == item.asset.revision }
    }
    @Synchronized fun thumbnail(ref: Ref): ByteArray? {
        val a = stat(ref) ?: return null
        val handle = issued.getValue(a.ref).handle
        val size = device.getObjectInfo(handle)?.thumbCompressedSizeLong ?: return null
        if (size !in 1L..CameraLimits.MAX_THUMB.toLong()) return null
        return device.getThumbnail(handle)?.takeIf { it.size in 1..CameraLimits.MAX_THUMB && stat(ref) != null }
    }

    /** MTP import is a native whole-object operation; no false byte progress or range resume.
     * One private temporary regular fd bridges the arbitrary core OutputStream; originals are never re-encoded.
     */
    @Synchronized override fun copyOriginal(ref: Ref, out: OutputStream): ReadReceipt {
        val current = stat(ref) ?: throw IOException("原文件信息已变化，请刷新目录")
        val expected = current.bytes ?: throw IOException("当前设备没有提供可信文件大小，无法安全暂存")
        if (expected > CameraLimits.MAX_IMPORT || cache.usableSpace < 2*expected + CameraLimits.RESERVE)
            throw IOException("临时空间不足或超过单次导入的安全上限")
        val stageDir = File(cache,"lf-usb-stage")
        if (!stageDir.exists() && !stageDir.mkdir() && !stageDir.isDirectory) throw IOException("无法建立临时区")
        val stage = File.createTempFile("lf-", ".part", stageDir)
        try {
            val handle = issued.getValue(ref).handle
            var count = 0L
            // Open independent reader and writer before unlinking. The OS reclaims the private file
            // even if the process is killed mid-import. Never expose a named partial original.
            stage.inputStream().use { input ->
                ParcelFileDescriptor.open(stage, ParcelFileDescriptor.MODE_WRITE_ONLY or ParcelFileDescriptor.MODE_TRUNCATE).use { fd ->
                    if (!stage.delete()) throw IOException("无法建立匿名临时文件")
                    val ok = device.importFile(handle,fd)
                    if (!ok || fd.statSize != expected || stat(ref)?.revision != current.revision)
                        throw IOException("传输不完整或源已变化，取消发布")
                }
                val buf = ByteArray(64*1024)
                while (true) {
                    if (!valid.get() || Thread.currentThread().isInterrupted) throw IOException("原图读取已中断")
                    val n = input.read(buf); if (n < 0) break
                    if (count + n > expected) throw IOException("数据超过设备自报长度")
                    out.write(buf,0,n); count += n
                }
            }
            checkLive()
            if (count != expected) throw IOException("读取长度不符")
            return ReadReceipt(count,true)
        } finally { stage.delete() }
    }
    internal fun invalidate() { valid.set(false) }
    override fun close() {
        invalidate()
        if (released.compareAndSet(false,true)) {
            releaseReceiver()
            synchronized(this) { issued.clear(); device.close() }
        }
    }
}
