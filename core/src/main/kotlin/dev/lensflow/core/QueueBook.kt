package dev.lensflow.core

import java.io.*
import java.nio.file.*
import java.nio.channels.FileChannel
import java.util.UUID

/** Transfer-only persistence. No deletes, credentials, public URIs, or media payloads in this book.
 * Supply a dedicated app-private noBackup directory. One coordinator/process owns it exclusively.
 * The Android destination publisher has a separate publication journal keyed by the same job ID.
 */
enum class JobState { QUEUED, RUNNING, NEEDS_RECONCILE, DONE, FAILED, CANCELLED }
data class JobRecord(val id:UUID,val ref:Ref,val revision:String,val destinationKey:String,val state:JobState,val completedAtMs:Long?=null,val batchId:UUID?=null,val publishedReceiptId:UUID?=null)
class QueueBook(private val directory:File,private val capacity:Int=10000) {
    companion object {
        private val owners=HashMap<File,QueueBook>()
        /** One owner for the app process including Activity recreation. Never pass an external directory. */
        @Synchronized fun shared(directory:File):QueueBook {
            val key=directory.canonicalFile
            return owners.getOrPut(key){QueueBook(key)}
        }
    }
    private val rows=linkedMapOf<UUID,JobRecord>()
    private data class Key(val ref:Ref,val rev:String,val dest:String)
    private val active=hashMapOf<Key,UUID>()
    private fun JobRecord.key()=Key(ref,revision,destinationKey)
    private fun JobState.isActive()=this==JobState.QUEUED || this==JobState.RUNNING || this==JobState.NEEDS_RECONCILE
    init {
        require(capacity in 1..50000)
        val dir=directory.toPath()
        Files.createDirectories(dir); require(Files.isDirectory(dir,LinkOption.NOFOLLOW_LINKS))
        Files.newDirectoryStream(dir,"*.lfjob").use{ stream ->
            for(path in stream){
                require(rows.size<capacity && Files.isRegularFile(path,LinkOption.NOFOLLOW_LINKS) && Files.size(path) in 1..65536)
                val id=UUID.fromString(path.fileName.toString().removeSuffix(".lfjob"))
                val r=DataInputStream(BufferedInputStream(Files.newInputStream(path))).use { input ->
                    val magic=input.readInt();require(magic in 0x4c465131..0x4c465133)
                    val e=Epoch(input.readUTF(),input.readUTF(),input.readUTF())
                    val ref=Ref(e,input.readUTF(),input.readUTF(),input.readUTF())
                    val revision=input.readUTF();val dest=input.readUTF();val state=JobState.valueOf(input.readUTF())
                    val completed=if(magic>=0x4c465132) input.readLong().takeIf{it>0L} else if(!state.isActive())Files.getLastModifiedTime(path,LinkOption.NOFOLLOW_LINKS).toMillis().coerceAtLeast(1L) else null
                    val batch=if(magic>=0x4c465132)input.readUTF().takeIf{it.isNotEmpty()}?.let(UUID::fromString) else null
                    val receipt=if(magic>=0x4c465133)input.readUTF().takeIf{it.isNotEmpty()}?.let(UUID::fromString) else null
                    val rec=JobRecord(id,ref,revision,dest,state,completed,batch,receipt)
                    require(input.read()==-1);rec
                }
                // A process could have died after the external provider published but before record().
                val recovered=if(r.state==JobState.RUNNING)r.copy(state=JobState.NEEDS_RECONCILE) else r
                rows[id]=recovered
                if(recovered.state.isActive())require(active.put(recovered.key(),id)==null)
            }
        }
    }

    @Synchronized fun all():List<JobRecord> = rows.values.toList()
    @Synchronized fun enqueue(asset:Asset,destinationKey:String):JobRecord {
        require(destinationKey.isNotBlank() && destinationKey.length<=160)
        return active[Key(asset.ref,asset.revision,destinationKey)]?.let(rows::getValue)?:enqueueBatch(listOf(asset),destinationKey).single()
    }

    /** Admission and reclaim are serialized under the sole book owner. Only known terminal
     * descriptor records are reclaimed; publisher receipts and media are outside this directory.
     * Unknown state is never evicted. New batch admission preflights every file before writes;
     * I/O failure rolls back the newly written QUEUED records (never published). Process death
     * may leave queued descriptors, which are reported, not replayed automatically. */
    @Synchronized fun enqueueBatch(assets:List<Asset>,destinationKey:String,batchId:UUID=UUID.randomUUID()):List<JobRecord>{
        require(destinationKey.isNotBlank() && destinationKey.length<=160)
        require(assets.isNotEmpty() && assets.size<=capacity)
        val keys=assets.map{Key(it.ref,it.revision,destinationKey)}
        require(keys.toSet().size==keys.size){"duplicate batch member"}
        val existing=keys.map{active[it]?.let(rows::getValue)}
        require(existing.all{it==null||it.state==JobState.QUEUED}){"存在未核对任务；先核对再保存"}
        val needed=existing.count{it==null}
        val reclaim=(rows.size+needed-capacity).coerceAtLeast(0)
        val terminal=rows.values.filter{!it.state.isActive() && it.completedAtMs!=null}
            .sortedWith(compareBy<JobRecord>{it.completedAtMs}.thenBy{it.id.toString()})
        require(terminal.size>=reclaim){"任务记录已满，存在未完成任务；先核对"}
        terminal.take(reclaim).forEach{forgetCompleted(it.id)}
        val created=ArrayList<JobRecord>()
        try{
            return assets.mapIndexed{index,asset->
                val old=existing[index]
                if(old!=null)old else JobRecord(UUID.randomUUID(),asset.ref,asset.revision,destinationKey,JobState.QUEUED,batchId=batchId).also{save(it);created.add(it)}
            }
        }catch(e:Exception){
            // No transfer can start until admission returns. A failed rollback stays queued and visible.
            created.forEach{r->runCatching{cancelQueued(r.id);forgetCompleted(r.id)}}
            throw e
        }
    }
    /** User owns session start/restart; no automatic execution during constructor or OS boot. */
    @Synchronized fun start(id:UUID,live:Asset):JobRecord{
        val r=rows.getValue(id);require(r.state==JobState.QUEUED && r.ref==live.ref && r.revision==live.revision)
        require(rows.values.none {it.ref.epoch==r.ref.epoch && it.state==JobState.RUNNING})
        return r.copy(state=JobState.RUNNING).also(::save)
    }
    @Synchronized fun record(id:UUID,result:TransferResult,publishedReceiptId:UUID?=null):JobRecord{
        val r=rows.getValue(id);require(r.state==JobState.RUNNING)
        val s=when(result){
            is TransferResult.Saved->JobState.DONE
            is TransferResult.Failed->if(result.reason==TransferFailure.CANCELLED)JobState.CANCELLED else JobState.FAILED
            TransferResult.NeedsReconcile->JobState.NEEDS_RECONCILE
        }
        require(publishedReceiptId==null||result is TransferResult.Saved)
        return r.copy(state=s,completedAtMs=if(s.isActive())null else System.currentTimeMillis(),publishedReceiptId=if(result is TransferResult.Saved)publishedReceiptId?:id else null).also(::save)
    }
    /** This records an external read-only destination reconciliation, never invokes a publisher.
     * verifiedPublished=false means the prior operation is settled as failed (not safe to auto-retry).
     * Leave in NEEDS_RECONCILE when not proven either way. */
    @Synchronized fun settle(id:UUID,verifiedPublished:Boolean):JobRecord {
        val r=rows.getValue(id);require(r.state==JobState.NEEDS_RECONCILE)
        return r.copy(state=if(verifiedPublished)JobState.DONE else JobState.FAILED,completedAtMs=System.currentTimeMillis(),publishedReceiptId=if(verifiedPublished)id else null).also(::save)
    }
    @Synchronized fun cancelQueued(id:UUID):JobRecord{
        val r=rows.getValue(id);require(r.state==JobState.QUEUED)
        return r.copy(state=JobState.CANCELLED,completedAtMs=System.currentTimeMillis()).also(::save)
    }
    /** Frees finished ledger descriptors only. Public photos and publisher records are never touched. */
    @Synchronized fun forgetCompleted(id:UUID){
        val r=rows.getValue(id);require(!r.state.isActive())
        Files.deleteIfExists(directory.toPath().resolve(id.toString()+".lfjob"));rows.remove(id);syncDirectory()
    }
    private fun syncDirectory(){
        // Provider/filesystem dependent: failure to directory-sync is not evidence of power-loss durability.
        try{FileChannel.open(directory.toPath(),StandardOpenOption.READ).use{it.force(true)}}catch(_:IOException){}catch(_:UnsupportedOperationException){}
    }
    private fun save(r:JobRecord){
        val dir=directory.toPath();val tmp=Files.createTempFile(dir,"staging-", ".part")
        try{
            FileOutputStream(tmp.toFile()).use{file->
                val o=DataOutputStream(BufferedOutputStream(file));o.writeInt(0x4c465133)
                val e=r.ref.epoch
                for(text in listOf(e.cameraId,e.session,e.card,r.ref.storage,r.ref.folder,r.ref.locator,r.revision,r.destinationKey,r.state.name)){
                    require(text.length<=1800);o.writeUTF(text)
                }
                o.writeLong(r.completedAtMs?:0L);o.writeUTF(r.batchId?.toString().orEmpty());o.writeUTF(r.publishedReceiptId?.toString().orEmpty())
                o.flush();file.fd.sync()
            }
            // No non-atomic fallback. Same-directory move or fail without mutating live in-memory state.
            Files.move(tmp,dir.resolve(r.id.toString()+".lfjob"),StandardCopyOption.ATOMIC_MOVE,StandardCopyOption.REPLACE_EXISTING)
            syncDirectory()
            rows[r.id]=r
            if(r.state.isActive())active[r.key()]=r.id else active.remove(r.key())
        }finally{Files.deleteIfExists(tmp)}
    }
}

/** The external provider already returned a public destination. Failure to persist its receipt
 * cannot be relabelled as a failed copy/new-ID retry, regardless of the bookkeeping exception. */
class CommittedButUnrecorded(cause:Exception):IOException("Published destination requires reconciliation",cause)
fun <T> finishPublished(record:()->T):T=try {record()} catch(e:Exception) {throw CommittedButUnrecorded(e)}
