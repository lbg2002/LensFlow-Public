package dev.lensflow.core

import java.util.LinkedHashMap

/** Grid decode target; never up-samples a source. Detail uses a separate bounded representation. */
object PreviewSize {
    private val tiers=intArrayOf(192,256,384,512,768)
    fun bucket(measuredPx:Int):Int = tiers.firstOrNull{it>=measuredPx.coerceAtLeast(1)}?:tiers.last()
}
enum class PreviewRepresentation { THUMBNAIL, DETAIL }
data class PreviewKey(val scope:String,val memberVersion:String,val representation:PreviewRepresentation,val dimension:Int){
    init { require(scope.isNotBlank()&&memberVersion.isNotBlank()&&dimension in 1..2048) }
}

/**
 * Demand-driven visible preview queue. At most one active request, bounded desired/terminal sets.
 * No threads, polling service or timer: Controller pumps on viewport changes/completion, and may
 * schedule ONE short foreground retry callback using [nextRetryAtMs]. On leaving foreground
 * invalidate(keepVisible=false); a still-running old request occupies the one slot until complete.
 */
class VisiblePreviewScheduler<K:Any>(
    private val maxVisible:Int=128,
    private val maxAttempts:Int=3,
    private val clockMs:()->Long={System.nanoTime()/1_000_000}
){
    init{require(maxVisible in 1..512);require(maxAttempts in 1..5)}
    enum class Outcome { SUCCESS, UNSUPPORTED, RETRYABLE }
    data class Request<K>(val key:K,val generation:Long,val attempt:Int,val token:Long)
    private data class Retry(val attempts:Int,val due:Long)
    private var desired=emptyList<K>()
    private var focus:K?=null
    private val settled=LinkedHashMap<K,Outcome>(16,.75f,true)
    private val retry=HashMap<K,Retry>()
    private val maxSettled=maxVisible*4
    private var generation=0L
    private var sequence=0L
    private var active:Request<K>?=null

    /** Visible keys in order of user interest (typically frame order or distance to viewport center).
     * Focus moves to first; no invisible queued work survives scroll, and capacity is always bounded.
     */
    @Synchronized fun updateVisible(keys:List<K>,focused:K?=null){
        val next=LinkedHashSet<K>()
        if(focused!=null&&focused in keys)next.add(focused)
        for(k in keys){if(next.size>=maxVisible)break;next.add(k)}
        desired=next.toList();focus=focused?.takeIf{it in next}
        retry.keys.retainAll(next)
    }
    @Synchronized fun poll():Request<K>?{
        if(active!=null)return null
        val now=clockMs()
        val k=desired.firstOrNull{it !in settled && (retry[it]?.due?:Long.MIN_VALUE)<=now}?:return null
        val n=(retry[k]?.attempts?:0)+1
        return Request(k,generation,n,++sequence).also{active=it}
    }
    @Synchronized fun isCurrent(r:Request<K>):Boolean = active==r && r.generation==generation && r.key in desired
    /** True only if this completion belongs to the current relevant viewport/generation.
     * A late completion always releases its own active slot but cannot mutate current-generation state.
     */
    @Synchronized fun complete(r:Request<K>,outcome:Outcome):Boolean{
        if(active!=r)return false
        val current=r.generation==generation && r.key in desired
        active=null
        if(!current)return false
        if(outcome==Outcome.RETRYABLE && r.attempt<maxAttempts){
            retry[r.key]=Retry(r.attempt,clockMs()+minOf(1000L,150L*(1L shl (r.attempt-1))))
        }else{
            retry.remove(r.key)
            settled[r.key]=outcome
            while(settled.size>maxSettled)settled.remove(settled.keys.first())
        }
        return true
    }
    /** Earliest delayed visible retry, or null (no background polling needed). */
    @Synchronized fun nextRetryAtMs():Long? {
        if(active!=null)return null
        val now=clockMs()
        if(desired.any{it !in settled&&(retry[it]?.due?:Long.MIN_VALUE)<=now})return null
        return desired.mapNotNull{if(it in settled)null else retry[it]?.due}.minOrNull()
    }
    /** A cache eviction/new readable representation can request the visible key again. */
    @Synchronized fun evict(key:K){settled.remove(key);retry.remove(key)}
    @Synchronized fun invalidate(keepVisible:Boolean=true){
        generation++;settled.clear();retry.clear()
        if(!keepVisible){desired=emptyList();focus=null}
    }
    @Synchronized fun visibleCount():Int=desired.size
    @Synchronized fun pendingCount():Int=desired.count{it !in settled && it!=active?.key}
}
