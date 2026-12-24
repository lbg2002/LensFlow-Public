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
) : SourcePort, Closeable {
    private val epoch = Epoch("usb:$vendor:$product", UUID.randomUUID().toString(), UUID.randomUUID().toString())
    private val valid = AtomicBoolean(true)
    private val released = AtomicBoolean(false)
    private val issued = HashMap<Ref, Issued>()
    private var generation = 0L

    private fun checkLive() {
        check(Looper.myLooper() != Looper.getMainLooper()) { "USB 读取不能阻塞主线程" }
        if (!valid.get() || !isPresent()) throw IOException("相机会话已失效，请重新连接并选择")
    }
    private fun meta(i: MtpObjectInfo, ref: Ref): Asset? {
        return UsbMetadata(i.storageId,i.parent,i.objectHandle,i.format,i.name,i.compressedSizeLong,
            i.dateCreated,i.dateModified,i.protectionStatus).toAsset(ref)
    }

    @Synchronized fun catalog(limit: Int = 10_000, onBatch: (List<Asset>) -> Unit = {}): UsbCatalog {
        require(limit in 1..CameraLimits.MAX_ASSETS); checkLive()
        issued.clear(); val gen = ++generation
        val storage = device.storageIds ?: throw IOException("相机没有返回存储卡目录")
        val q = ArrayDeque<Folder>()
        storage.distinct().forEach { q.add(Folder(it, -1, 0)) } // PTP all-ones parent: root only (0 = all objects).
        val visited = HashSet<Pair<Int,Int>>()
        val seenHandles = HashSet<Pair<Int,Int>>()
        val assets = ArrayList<Asset>(); val batch = ArrayList<Asset>(64)
        var complete = true; var examined = 0
        scan@ while (q.isNotEmpty()) {
            checkLive()
            val f = q.removeFirst()
            if (!visited.add(f.storage to f.parent)) { complete = false; continue }
            if (visited.size > CameraLimits.MAX_DIRECTORIES || f.depth > CameraLimits.MAX_DEPTH) { complete = false; break }
            val handles = device.getObjectHandles(f.storage, 0, f.parent)
            if (handles == null) { complete = false; continue }
            for (h in handles) {
                if (++examined > CameraLimits.MAX_OBJECTS || assets.size >= limit) { complete = false; break@scan }
                if (!valid.get() || Thread.currentThread().isInterrupted) throw IOException("目录读取已中断")
                if (!seenHandles.add(f.storage to h)) { complete = false; continue }
                val info = device.getObjectInfo(h)
                if (info == null || info.storageId != f.storage || info.objectHandle != h ||
                    !(info.parent == f.parent || (f.parent == -1 && info.parent == 0))) { complete = false; continue }
                if (info.format == MtpConstants.FORMAT_ASSOCIATION) {
                    if (q.size + visited.size >= CameraLimits.MAX_DIRECTORIES) { complete = false; continue }
                    q.add(Folder(f.storage, h, f.depth + 1)); continue
                }
                val ref = Ref(epoch,f.storage.toString(),f.parent.toString(),"$gen:$h")
                val a = meta(info, ref) ?: continue
                issued[ref] = Issued(f.storage,info.parent,h,a)
                assets.add(a); batch.add(a)
                if (batch.size == 64) { onBatch(batch.toList()); batch.clear() }
            }
        }
        checkLive(); if (batch.isNotEmpty()) onBatch(batch.toList())
        return UsbCatalog(assets.toList(),complete)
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
