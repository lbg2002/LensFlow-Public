package dev.lensflow.core

import java.util.LinkedHashMap

/** Weighted bitmap/preview budget with explicit leases. Never targets original files. */
class ByteLru<K:Any,V:Any>(val capacity:Long){
    init{require(capacity>=0)}
    private class Entry<V>(val v:V,val n:Long,var readers:Int=0)
    private val entries=LinkedHashMap<K,Entry<V>>(16,.75f,true)
    var bytes:Long=0L;private set
    class Lease<V> internal constructor(val value:V,private var release:(()->Unit)?):AutoCloseable{
        @Synchronized override fun close(){release?.invoke();release=null}
    }
    @Synchronized fun put(key:K,value:V,weight:Long):Boolean{
        require(weight>=0); if(weight==0L || weight>capacity)return false
        val old=entries[key]; if(old!=null && old.readers>0)return false
        val freeable=entries.filter{it.key!=key && it.value.readers==0}.values.sumOf{it.n}
        val retained=bytes-(old?.n?:0L)-freeable
        if(weight>capacity-retained)return false
        if(old!=null){entries.remove(key);bytes-=old.n}
        val it=entries.entries.iterator()
        while(weight>capacity-bytes && it.hasNext()){
            val e=it.next();if(e.value.readers==0){bytes-=e.value.n;it.remove()}
        }
        entries[key]=Entry(value,weight);bytes+=weight;return true
    }
    @Synchronized fun get(key:K):Lease<V>?{
        val e=entries[key]?:return null;e.readers++
        return Lease(e.v){ synchronized(this){ e.readers-- } }
    }
    @Synchronized fun trim(){
        val i=entries.entries.iterator()
        while(i.hasNext()){val e=i.next();if(e.value.readers==0){bytes-=e.value.n;i.remove()}}
    }
}

enum class WorkPriority { FOCUSED, EXPLICIT_TRANSFER, VISIBLE_THUMB, PREFETCH, MAINTENANCE }
/** Caller owns task persistence and executes a polled command off UI. Only one operation per session. */
class SessionQueue<K:Any,T:Any>(private val capacity:Int=32) {
    init{require(capacity in 1..512)}
    data class Pending<K,T>(val key:K,val value:T,val priority:WorkPriority)
    private val queued=linkedMapOf<K,Pending<K,T>>()
    private var active:Pending<K,T>?=null
    private var priorityRuns=0
    @Synchronized fun offer(key:K,value:T,priority:WorkPriority):Boolean {
        if(active?.key==key)return true
        val old=queued[key]
        if(old!=null){if(priority.ordinal<old.priority.ordinal)queued[key]=old.copy(priority=priority);return true}
        if(queued.size>=capacity)return false
        queued[key]=Pending(key,value,priority);return true
    }
    @Synchronized fun poll():Pending<K,T>? {
        if(active!=null || queued.isEmpty())return null
        // After eight priority choices serve the oldest waiting descriptor, avoiding permanent starvation.
        val next=if(priorityRuns>=8){priorityRuns=0;queued.values.first()}
                 else {priorityRuns++;queued.values.minBy{it.priority.ordinal}}
        queued.remove(next.key);active=next;return next
    }
    @Synchronized fun complete(key:K){require(active?.key==key);active=null}
    @Synchronized fun cancelQueued(key:K):Boolean=queued.remove(key)!=null
    @Synchronized fun dropSpeculative(){queued.entries.removeAll{it.value.priority>=WorkPriority.PREFETCH}}
    @Synchronized fun count() = queued.size
}

/** Orientation mapping for tile requests: normalized display coordinates to original sample coordinates. */
fun sourcePoint(exifOrientation:Int, x:Double, y:Double):Pair<Double,Double>{
    require(x.isFinite() && y.isFinite());val u=x.coerceIn(0.0,1.0);val v=y.coerceIn(0.0,1.0)
    return when(exifOrientation){
        1->u to v;2->1-u to v;3->1-u to 1-v;4->u to 1-v
        5->v to u;6->v to 1-u;7->1-v to 1-u;8->1-v to u
        else->throw IllegalArgumentException("unknown EXIF orientation")
    }
}
