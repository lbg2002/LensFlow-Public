package dev.lensflow.app

import java.io.File
import java.util.LinkedHashMap

/**
 * App-private thumbnail directory only. Operations perform disk I/O; Controller must call on an
 * I/O worker, never from Compose or Activity callbacks. A directory is scanned once per cache
 * object; subsequent owned writes account for exact length. No periodic scans, chmod, or touching
 * originals. Generation checks/atomic temporary-file rename remain the caller's responsibility.
 */
internal class PreviewFileCache(
    private val dir:File,
    private val high:Long=96L*1024*1024,
    private val low:Long=80L*1024*1024
) {
    init{require(low in 0..high && high>=1)}
    private data class Entry(val file:File,val length:Long)
    private val files=LinkedHashMap<String,Entry>(16,.75f,true)
    private var ready=false
    private var bytes=0L
    private var scans=0
    private val name=Regex("[0-9a-f]{64}")
    private fun validId(id:String)=name.matches(id)
    private fun owned(file:File,id:String):Boolean = runCatching{
        validId(id)&&file.name=="$id.thumb"&&file.canonicalFile==File(dir.canonicalFile,"$id.thumb")&&
            file.canonicalFile.parentFile==dir.canonicalFile
    }.getOrDefault(false)
    private fun id(file:File)=file.name.removeSuffix(".thumb").takeIf{file.name.endsWith(".thumb")&&validId(it)}
    private fun safeLength(file:File,id:String):Long? = runCatching{
        if(owned(file,id)&&file.isFile)file.length().takeIf{it in 1..8L*1024*1024} else null
    }.getOrNull()
    private fun initialize(){
        if(ready)return
        ready=true;scans++
        // Initial ordering is last modified, afterward LRU is in-memory (no metadata writes).
        val initial=dir.listFiles().orEmpty().mapNotNull{f->
            val k=id(f)?:return@mapNotNull null
            val n=safeLength(f,k)?:return@mapNotNull null
            Triple(k,Entry(f,n),f.lastModified())
        }
        for((k,e,_) in initial.sortedBy{it.third}){
            files[k]=e;bytes+=e.length
        }
    }
    private fun removeKey(k:String){files.remove(k)?.let{bytes-=it.length}}
    /** One file check, no directory traversal. System cache eviction or length change is observed. */
    @Synchronized fun find(id:String):File? {
        if(!validId(id))return null
        initialize()
        val f=File(dir,"$id.thumb");val n=safeLength(f,id)
        val old=files[id]
        if(n==null){removeKey(id);return null}
        if(old?.length!=n){removeKey(id);files[id]=Entry(f,n);bytes+=n}
        return f
    }
    /** Register a completed owned thumbnail after atomic rename. Returns the IDs actually evicted
     * (including the new ID if it cannot be safely admitted). Caller clears stale URIs for these IDs.
     * Visible/focused IDs may be pinned during water-mark eviction. No claims of reclaimed bytes
     * on delete failure; repeated attempts occur only on a subsequent write/explicit clear.
     */
    @Synchronized fun record(file:File,pinned:Set<String> = emptySet()):List<String>{
        initialize();val k=id(file)?:return emptyList()
        val n=safeLength(file,k)?:return emptyList()
        removeKey(k);files[k]=Entry(file,n);bytes+=n
        if(bytes<=high)return emptyList()
        val evicted=ArrayList<String>()
        val keys=files.keys.toList()
        for(key in keys){
            if(bytes<=low)break
            if(key==k||key in pinned)continue
            val e=files[key]?:continue
            if(removeOwned(e,key)){removeKey(key);evicted.add(key)}
        }
        // Never grow beyond the configured high-water mark because all other files are pinned.
        // Failed deletions do not pretend to clear space. Decline this new file if possible.
        if(bytes>high && removeOwned(Entry(file,n),k)){removeKey(k);evicted.add(k)}
        return evicted
    }
    private fun removeOwned(e:Entry,k:String):Boolean = runCatching{
        if(!owned(e.file,k))false else !e.file.exists() || (e.file.isFile&&e.file.delete())
    }.getOrDefault(false)
    /** Deletes only the app-owned exact thumbnail names, not parts, unknown files or directories. */
    @Synchronized fun clear():List<String>{
        initialize();val removed=ArrayList<String>()
        for(k in files.keys.toList()){
            val e=files[k]?:continue
            if(removeOwned(e,k)){removeKey(k);removed.add(k)}
        }
        return removed
    }
    /** Approximate cache payload from accounted writes; not a free-disk or physical I/O report. */
    @Synchronized fun accountedBytes():Long{initialize();return bytes}
    @Synchronized fun directoryScans():Int=scans
}
