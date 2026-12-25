package dev.lensflow.qa

import dev.lensflow.core.*
import java.lang.management.ManagementFactory
import java.util.Locale

private const val PAGE=36
private val epoch=Epoch("fixture-camera","fixture-session","fixture-card")
/** Physical objects, not image bytes. Deliberately mixes paired RAW/JPEG, video, missing date,
 * same stem ambiguity and two directories. Fixed deterministic fixture, no personal files. */
private fun fixture(n:Int):List<Asset> = List(n){i->
    val folder="DCIM/"+(i/720)
    val g=i/2
    val jpeg=i%2==0
    val kind=when{i%19==0->Kind.OTHER;jpeg->Kind.JPEG;else->Kind.RAW}
    val name="IMG_"+g.toString().padStart(5,'0')+when(kind){Kind.JPEG->".jpg";Kind.RAW->".cr3";Kind.OTHER->".mp4"}
    val id=if(i%17==0)null else "capture-"+g
    val ms=if(i%23==0)null else 1700000000000L+(g%1100)*1000
    Asset(Ref(epoch,"SD",folder,"object-$i"),name,kind,"v1",bytes=1024L+i,capturedAtMs=ms,captureId=id,reliableSubsecondTime=false)
}
private data class Measure(val label:String,val n:Int,val wall:Double,val cpu:Double,val visits:Long,val shots:Int,val probes:Long)
private val bean=ManagementFactory.getThreadMXBean()
private fun elapsed(label:String,n:Int,block:()->Triple<Long,Int,Long>):Measure {
    val start=System.nanoTime();val cpu0=bean.currentThreadCpuTime
    val (visits,shots,probes)=block()
    return Measure(label,n,(System.nanoTime()-start)/1e6,(bean.currentThreadCpuTime-cpu0)/1e6,visits,shots,probes)
}
/** 0.3.2 LensController.acePage/radioPage: clone accumulated map then pair & sort every page.
 * data conversion/device IO/Compose are deliberately excluded; no UI/fps/power claims. */
private fun baseline(assets:List<Asset>):Measure=elapsed("0.3.2-full-page",assets.size){
    var map=LinkedHashMap<Ref,Asset>();var visits=0L;var shots=emptyList<Shot>()
    for(page in assets.chunked(PAGE)){
        val next=LinkedHashMap(map);for(a in page)next[a.ref]=a
        visits+=next.size.toLong()
        shots=pairAssets(next.values.toList()).sortedByDescending{it.members.first().capturedAtMs?:0}
        map=next
    }
    Triple(visits,shots.size,assets.size.toLong()) // C01 baseline reloadLocal metadata query once/item in source.
}
private fun incremental(assets:List<Asset>):Measure=elapsed("incremental-page",assets.size) {
    val index=GalleryIndex();var visits=0L
    for(page in assets.chunked(PAGE)){
        visits+=index.upsert(page).repairedPhysicalRows
        index.orderedRefs() // real presentation order snapshot; no full re-sort or remapping
    }
    Triple(visits,index.shots().size,minOf(assets.size,80).toLong())
}

private fun verifyEquivalence(){
    val all=fixture(1000); val map=LinkedHashMap<Ref,Asset>();val index=GalleryIndex()
    for(page in all.chunked(36)){
        page.forEach { map[it.ref]=it };index.upsert(page)
        val baseline=pairAssets(map.values.toList()).sortedByDescending{it.members.first().capturedAtMs?:0}
        check(index.shots()==baseline){"incremental pairing/order differs after ${map.size}"}
    }
    val p=all[0];val changed=p.copy(revision="v2",name="changed.jpg",captureId=null)
    map[p.ref]=changed;index.upsert(listOf(changed))
    check(index.shots()==pairAssets(map.values.toList()).sortedByDescending{it.members.first().capturedAtMs?:0})
}
fun main(args:Array<String>){
    val rounds=args.firstOrNull()?.toIntOrNull()?.coerceIn(3,30)?:7
    verifyEquivalence();baseline(fixture(1000));incremental(fixture(1000))
    System.err.println("label,n,trial,wall_ms,cpu_ms,processed_physical_rows,final_shots")
    println("label,n,rounds,median_wall_ms,p95_wall_ms,median_cpu_ms,processed_physical_rows,final_shots,modeled_warm_return_provider_queries")
    for(n in listOf(1000,3600,10000)){
        val assets=fixture(n);val old=mutableListOf<Measure>();val new=mutableListOf<Measure>()
        repeat(rounds){i->if(i%2==0){old+=baseline(assets);new+=incremental(assets)}else{new+=incremental(assets);old+=baseline(assets)}}
        check(old.first().shots==new.first().shots)
        for(rs in listOf(old,new)){
            rs.forEachIndexed { trial,r -> System.err.println(String.format(Locale.ROOT,"%s,%d,%d,%.3f,%.3f,%d,%d",r.label,n,trial+1,r.wall,r.cpu,r.visits,r.shots)) }
            fun med(f:(Measure)->Double)=rs.map(f).sorted()[rs.size/2]
            fun p95(f:(Measure)->Double)=rs.map(f).sorted()[(kotlin.math.ceil(.95*rs.size).toInt()-1).coerceIn(rs.indices)]
            val r=rs[0]
            println(String.format(Locale.ROOT,"%s,%d,%d,%.3f,%.3f,%.3f,%d,%d,%d",r.label,n,rounds,med{it.wall},p95{it.wall},med{it.cpu},r.visits,r.shots,r.probes))
        }
    }
}
