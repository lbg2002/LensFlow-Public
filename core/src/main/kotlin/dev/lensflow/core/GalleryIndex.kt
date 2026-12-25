package dev.lensflow.core

import java.util.ArrayDeque
import java.util.Locale
import java.util.TreeSet

/**
 * Session-scoped, incremental presentation index. It does not grant access or prove an original.
 * Keep Asset/Ref/revision as the authority; selection and transfer must revalidate members.
 * A changed page only repairs connected capture-ID/stem buckets using the authoritative
 * [pairAssets] function (including its ambiguity rules). No second pairing policy.
 *
 * Call mutation methods on the catalog worker. Snapshots are immutable copies; [Delta] permits
 * Controller/UI metadata for untouched rows to be retained. [orderedRefs] does not re-sort.
 */
class GalleryIndex {
    data class Delta(
        val removed:Set<Ref>,
        val changed:List<Shot>,
        val removedShots:List<Shot>,
        val physicalCount:Int,
        /** Number of physical rows actually fed to pairAssets during this mutation. */
        val repairedPhysicalRows:Int,
        val affected:List<Shot> = changed
    )
    private data class Dir(val epoch:Epoch,val storage:String,val folder:String)
    private data class Bucket(val dir:Dir,val capture:Boolean,val value:String)
    private data class Node(val asset:Asset,val sequence:Long)
    private data class Row(val shot:Shot,val first:Ref,val time:Long?,val sequence:Long)
    private val nodes=LinkedHashMap<Ref,Node>()
    private val groups=HashMap<Bucket,MutableSet<Ref>>()
    private val owners=HashMap<Ref,Ref>() // physical member -> first physical member in rendered Shot
    private val rows=HashMap<Ref,Row>()
    private val ordering=TreeSet<Row>(Comparator { a,b ->
        // Unknown time remains after all dated photos. Stable input order breaks equal timestamps.
        val date=when {
            a.time==null && b.time==null -> 0
            a.time==null -> 1
            b.time==null -> -1
            else -> b.time.compareTo(a.time)
        }
        if(date!=0) date else a.sequence.compareTo(b.sequence)
    })
    private var sequence=0L
    private var scope:Epoch?=null

    private fun keys(a:Asset):List<Bucket> {
        val d=Dir(a.ref.epoch,a.ref.storage,a.ref.folder)
        val stem=a.name.substringBeforeLast('.',a.name).lowercase(Locale.ROOT)
        return buildList {
            add(Bucket(d,false,stem)) // include known IDs: they can make a fallback stem ambiguous
            a.captureId?.takeIf { it.isNotBlank() }?.let { add(Bucket(d,true,it)) }
        }
    }
    private fun requirePage(page:List<Asset>){
        require(page.map { it.ref }.toSet().size==page.size) { "duplicate physical ref" }
        val epoch=page.firstOrNull()?.ref?.epoch ?: return
        require(page.all{it.ref.epoch==epoch} && (scope==null || scope==epoch)) { "stale/mixed catalog epoch" }
        scope=epoch
    }
    /** Connected component closure includes every candidate sharing an involved bucket.
     * This ensures pairAssets sees the original conflict/ambiguity context, not a subset guess.
     */
    private fun closure(seeds:Collection<Ref>,extraKeys:Collection<Bucket> = emptyList()):Set<Ref> {
        val result=LinkedHashSet<Ref>();val visitedKeys=HashSet<Bucket>();val queue=ArrayDeque<Ref>()
        fun add(r:Ref){if(r in nodes && result.add(r))queue.addLast(r)}
        fun bucket(k:Bucket){if(visitedKeys.add(k))groups[k].orEmpty().forEach(::add)}
        seeds.forEach(::add);extraKeys.forEach(::bucket)
        while(queue.isNotEmpty()){
            val r=queue.removeFirst();val a=nodes[r]?.asset ?: continue
            keys(a).forEach(::bucket)
        }
        return result
    }
    private fun removeBucket(a:Asset) {
        for(k in keys(a)) groups[k]?.let { s->s.remove(a.ref);if(s.isEmpty())groups.remove(k) }
    }
    private fun addBucket(a:Asset) {
        for(k in keys(a))groups.getOrPut(k){LinkedHashSet()}.add(a.ref)
    }
    private fun mutate(page:List<Asset>,remove:Collection<Ref>):Delta {
        val updates=page.filter{nodes[it.ref]?.asset!=it}
        val deletions=remove.filter{it in nodes}
        if(updates.isEmpty()&&deletions.isEmpty())return Delta(emptySet(),emptyList(),emptyList(),nodes.size,0)
        val seeds=updates.map { it.ref }+deletions
        val before=closure(seeds,updates.flatMap(::keys))
        val prior=LinkedHashMap<Ref,Row>()
        fun remember(refs:Collection<Ref>){
            for(r in refs)owners[r]?.let{head->rows[head]?.let{prior[head]=it}}
        }
        remember(before)
        for(r in deletions)nodes.remove(r)?.let{removeBucket(it.asset)}
        for(a in updates){
            val old=nodes[a.ref]
            if(old!=null)removeBucket(old.asset)
            nodes[a.ref]=Node(a,old?.sequence?:sequence++)
            addBucket(a)
        }
        val after=closure(before+updates.map{it.ref})
        remember(after)
        for(row in prior.values){
            ordering.remove(row);rows.remove(row.first)
            row.shot.members.forEach{owners.remove(it.ref)}
        }
        val subset=after.mapNotNull{nodes[it]}.sortedBy{it.sequence}.map{it.asset}
        val rebuilt=pairAssets(subset).map { shot ->
            val first=shot.members.first()
            val order=shot.members.minOf{nodes.getValue(it.ref).sequence}
            Row(shot,first.ref,first.capturedAtMs,order)
        }
        for(row in rebuilt){
            rows[row.first]=row;check(ordering.add(row))
            row.shot.members.forEach{owners[it.ref]=row.first}
        }
        val newByHead=rebuilt.associateBy{it.first}
        val removed=prior.values.filter { old->newByHead[old.first]?.shot!=old.shot }.map{it.shot}
        val changed=rebuilt.filter { row->prior[row.first]?.shot!=row.shot }.map{it.shot}
        return Delta(removed.map{it.members.first().ref}.toSet(),changed,removed,nodes.size,subset.size,rebuilt.map{it.shot})
    }
    /** Merge one page. A repeated identical page does no repair; a replacement revision invalidates
     * its old presentation and returns the actual old Asset in removedShots. */
    @Synchronized fun upsert(page:List<Asset>):Delta {requirePage(page);return mutate(page,emptyList())}
    /** Only use with an authoritative complete scan of the same epoch. Unknown/partial scans use
     * upsert; omission never implies deletion. For a new session call clear before replaceAll. */
    @Synchronized fun replaceAll(assets:List<Asset>):Delta {
        requirePage(assets)
        val observed=assets.map{it.ref}.toSet()
        return mutate(assets,nodes.keys.filter{it !in observed})
    }
    @Synchronized fun clear(){nodes.clear();groups.clear();owners.clear();rows.clear();ordering.clear();scope=null;sequence=0}
    @Synchronized fun get(ref:Ref):Asset?=nodes[ref]?.asset
    @Synchronized fun orderedRefs():List<Ref> = ordering.map{it.first}
    @Synchronized fun shots():List<Shot> = ordering.map{it.shot}
    @Synchronized fun window(query:CatalogQuery=CatalogQuery(),favorites:Set<Ref> = emptySet(),
                             saved:Set<Ref> = emptySet(),complete:Boolean=true):CatalogWindow =
        CatalogWindow.fromShots(ordering.map{it.shot},query,favorites,saved,complete)
    @Synchronized fun physicalCount():Int=nodes.size
}
