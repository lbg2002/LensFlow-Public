package dev.lensflow.ace

import android.content.ContentResolver
import android.database.Cursor
import android.graphics.Bitmap
import android.graphics.ImageDecoder
import java.nio.ByteBuffer
import android.net.Uri
import android.os.CancellationSignal
import android.os.ParcelFileDescriptor
import android.provider.DocumentsContract as DC
import android.provider.DocumentsContract.Document as D
import android.util.Size
import dev.lensflow.core.*
import java.io.*
import java.util.ArrayDeque
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference

data class AceDirectoryPage(val items: List<Asset>, val hasMore: Boolean, val truncated: Boolean)
internal data class Doc(val id:String,val name:String,val mime:String,val size:Long?,val modified:Long?,val flags:Long)
/** All blocking callbacks must be invoked on the caller's I/O worker. Never writes to the selected tree. */
class AceDirectorySession private constructor(private val resolver:ContentResolver, private val tree:Uri, rootId:String) : SourcePort, Closeable {
    companion object {
        fun open(resolver:ContentResolver,tree:Uri):AceDirectorySession {
            require(tree.scheme=="content" && !tree.authority.isNullOrBlank() && DC.isTreeUri(tree))
            val root=DC.getTreeDocumentId(tree)
            require(root.isNotEmpty() && root.length<=4096)
            return AceDirectorySession(resolver,tree,root)
        }
    }
    val epoch = Epoch("ace-directory",UUID.randomUUID().toString(),UUID.randomUUID().toString())
    private data class Dir(val id:String,val depth:Int)
    private data class Entry(val parent:String,val doc:Doc,val asset:Asset?)
    private val fields = arrayOf(D.COLUMN_DOCUMENT_ID,D.COLUMN_DISPLAY_NAME,D.COLUMN_MIME_TYPE,D.COLUMN_SIZE,D.COLUMN_LAST_MODIFIED,D.COLUMN_FLAGS)
    private val entries=ConcurrentHashMap<String,Entry>()
    private val dirs=ArrayDeque<Dir>().apply { add(Dir(rootId,0)) }
    private val seenDirs=hashSetOf(rootId)
    private val index=ProxyIndex()
    private val stopped=AtomicBoolean()
    private val ops=ConcurrentHashMap.newKeySet<CancellationSignal>()
    private val copy=AtomicReference<CancellationSignal?>()
    private val stream=AtomicReference<InputStream?>()
    private var directory:Dir?=null
    private var cursor:Cursor?=null
    private var seen=0
    private var truncated=false
    private var ended=false
    private fun active() { if(stopped.get() || Thread.currentThread().isInterrupted) throw InterruptedIOException("Directory session closed") }
    private fun begin():CancellationSignal {
        active(); val s=CancellationSignal(); ops.add(s)
        if(stopped.get()){ ops.remove(s);s.cancel();throw InterruptedIOException("Session closed") };return s
    }
    private fun done(s:CancellationSignal){ops.remove(s)}
    private fun uri(id:String)=DC.buildDocumentUriUsingTree(tree,id)
    private fun doc(c:Cursor):Doc? {
        fun text(key:String):String? = c.getColumnIndex(key).takeIf{it>=0}?.let{c.getString(it)}
        fun number(key:String):Long? = c.getColumnIndex(key).takeIf{it>=0 && !c.isNull(it)}?.let{c.getLong(it).takeIf{n->n>=0}}
        val id=text(D.COLUMN_DOCUMENT_ID)?:return null;val name=text(D.COLUMN_DISPLAY_NAME)?:return null
        if(id.isBlank() || id.length>4096 || !safeName(name))return null
        return Doc(id,name,text(D.COLUMN_MIME_TYPE)?:"",number(D.COLUMN_SIZE),number(D.COLUMN_LAST_MODIFIED),number(D.COLUMN_FLAGS)?:0L)
    }
    private fun checkExtras(c:Cursor) {
        if(c.extras.getBoolean(DC.EXTRA_LOADING,false) || c.extras.getString(DC.EXTRA_ERROR)!=null)
            throw IOException("Directory is unavailable or still loading; reopen to refresh")
    }
    @Synchronized fun nextPage(limit:Int=36):AceDirectoryPage {
        require(limit in 1..128);active()
        val items=ArrayList<Asset>();var budget=256
        val signal=begin()
        try {
            while(!ended && budget-->0 && items.size<limit) {
                active()
                if(cursor==null) {
                    val dir=dirs.pollFirst()?:break
                    directory=dir
                    cursor=resolver.query(DC.buildChildDocumentsUriUsingTree(tree,dir.id),fields,null,null,null,signal)
                        ?:throw IOException("No directory listing from provider")
                    checkExtras(cursor!!)
                }
                val c=cursor!!;val d=directory!!
                if(!c.moveToNext()) {
                    checkExtras(c); index.finished(d.id); c.close();cursor=null;directory=null;continue
                }
                if(++seen>20000){truncated=true;ended=true;c.close();cursor=null;break}
                val x=doc(c)?:continue
                if(x.mime==D.MIME_TYPE_DIR) {
                    if(d.depth>=4 || seenDirs.size>=512){truncated=true;continue}
                    if(seenDirs.add(x.id)) dirs.add(Dir(x.id,d.depth+1))
                    continue
                }
                val kind=mediaKind(x.name);val isProxy=proxyName(x.name)
                if(kind==null && !isProxy)continue
                val ref=Ref(epoch,"tree",d.id,x.id)
                val asset=kind?.let { Asset(ref,x.name,it,"saf:${x.size}:${x.modified}",x.size,
                    modifiedAtMs=x.modified?.takeIf{it>0},
                    weakIdentityHint=weakMediaHint("ace-saf",d.id,x.id,x.name,x.size?.toString(),x.modified?.toString())) }
                val entry=Entry(d.id,x,asset)
                if(entries.putIfAbsent(x.id,entry)!=null)continue
                if(kind==Kind.OTHER || isProxy) index.record(d.id,x.name,x.id,isProxy)
                if(asset!=null)items+=asset
            }
        } catch(t:Exception){ ended=true;cursor?.close();cursor=null;throw t } finally {done(signal)}
        return AceDirectoryPage(items,!ended && (cursor!=null || dirs.isNotEmpty()),truncated)
    }
    private fun entry(ref:Ref):Entry? {
        active()
        return if(ref.epoch==epoch && ref.storage=="tree") entries[ref.locator]?.takeIf { it.parent==ref.folder && it.asset!=null } else null
    }
    private fun current(e:Entry,s:CancellationSignal):Boolean {
        s.throwIfCanceled()
        return resolver.query(uri(e.doc.id),fields,null,null,null,s)?.use { c ->
            checkExtras(c); c.moveToFirst() && doc(c)==e.doc
        }?:throw IOException("No metadata response from provider")
    }
    override fun stat(ref:Ref):Asset? {
        val e=entry(ref)?:return null;val s=begin()
        return try {if(current(e,s)) e.asset else null} finally {done(s)}
    }
    override fun copyOriginal(ref:Ref,out:OutputStream):ReadReceipt {
        val e=entry(ref)?:throw FileNotFoundException("Not a known original in this folder")
        val s=begin()
        if(!copy.compareAndSet(null,s)){done(s);throw IOException("A transfer is already active")}
        try {
            if(!current(e,s))throw IOException("Original changed before transfer")
            val fd=resolver.openFileDescriptor(uri(e.doc.id),"r",s)?:throw FileNotFoundException()
            val n=ParcelFileDescriptor.AutoCloseInputStream(fd).use { input ->
                stream.set(input)
                try { copyBounded(input,out,e.doc.size){ active();s.throwIfCanceled() } } finally {stream.compareAndSet(input,null)}
            }
            if(!current(e,s))throw IOException("Original changed during transfer")
            return ReadReceipt(n,true)
        } finally {copy.compareAndSet(s,null);done(s)}
    }
    fun cancelRead(){copy.get()?.cancel();runCatching {stream.get()?.close()}}
    fun thumbnail(ref:Ref):ByteArray? {
        val e=entry(ref)?:return null
        val fast=e.doc.flags and D.FLAG_SUPPORTS_THUMBNAIL.toLong()!=0L
        val fallback=LocalThumbnailPolicy.allowed(tree.authority,e.asset?.kind,e.doc.mime,e.doc.size)
        if(!fast&&!fallback)return null
        val s=begin()
        try {
            if(!current(e,s))return null
            // Call provider thumbnail first; fallback is intentionally limited to original JPEG files
            // from known Android local document providers, never a cloud provider or wireless source.
            val b=if(fast)try{resolver.loadThumbnail(uri(e.doc.id),Size(320,320),s)}
                catch(_:Exception){active();s.throwIfCanceled();null} else null
            val bitmap=b ?: if(fallback&&copy.get()==null)try{
                val fd=resolver.openFileDescriptor(uri(e.doc.id),"r",s)?:return null
                val bytes=ParcelFileDescriptor.AutoCloseInputStream(fd).use{input->
                    LocalThumbnailPolicy.read(input,e.doc.size!!.toInt()){active();s.throwIfCanceled()}
                }
                active();s.throwIfCanceled()
                ImageDecoder.decodeBitmap(ImageDecoder.createSource(ByteBuffer.wrap(bytes))){decoder,info,_->
                    require(info.mimeType=="image/jpeg")
                    val (w,h)=LocalThumbnailPolicy.target(info.size.width,info.size.height)
                    decoder.setTargetSize(w,h)
                    decoder.allocator=ImageDecoder.ALLOCATOR_SOFTWARE
                    decoder.memorySizePolicy=ImageDecoder.MEMORY_POLICY_LOW_RAM
                    decoder.setOnPartialImageListener{false}
                }
            }catch(_:Exception){return null} else return null
            return try{
                active();s.throwIfCanceled()
                if(!current(e,s)||bitmap.width !in 1..640||bitmap.height !in 1..640)null
                else ByteArrayOutputStream().use{out->if(bitmap.compress(Bitmap.CompressFormat.JPEG,78,out)&&out.size()<=512*1024)out.toByteArray() else null}
            }finally{bitmap.recycle()}
        } catch(_:IOException){return null} finally {done(s)}
    }
    @Synchronized private fun proxy(e:Entry):Entry? = index.resolve(e.parent,e.doc.name,e.doc.id)?.let(entries::get)
    fun originalUri(ref:Ref):Uri? {
        val e=entry(ref)?:return null;val s=begin()
        return try {if(current(e,s)) uri(e.doc.id) else null} finally {done(s)}
    }
    fun playbackUri(ref:Ref,preferProxy:Boolean):Uri? {
        val original=entry(ref)?.takeIf{it.asset?.kind==Kind.OTHER}?:return null
        val target=if(preferProxy)proxy(original)?:return null else original;val s=begin()
        return try { if(current(original,s) && (target===original || current(target,s)))uri(target.doc.id) else null } finally {done(s)}
    }
    fun hasProxy(ref:Ref):Boolean {
        val e=entry(ref)?.takeIf {it.asset?.kind==Kind.OTHER}?:return false
        return proxy(e)!=null
    }
    override fun close(){
        if(!stopped.compareAndSet(false,true))return
        ops.forEach {it.cancel()};cancelRead()
        synchronized(this){cursor?.close();cursor=null;dirs.clear();entries.clear()}
    }
}
