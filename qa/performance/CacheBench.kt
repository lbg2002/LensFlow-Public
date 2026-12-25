package dev.lensflow.app
import java.io.File
import java.nio.file.Files
import java.lang.management.ManagementFactory
import java.util.Locale
import kotlin.math.ceil
private const val WRITES=36
private val bean=ManagementFactory.getThreadMXBean()
private data class R(val wall:Double,val cpu:Double,val scans:Int,val count:Int)
private fun measure(block:()->Pair<Int,Int>):R{val s=System.nanoTime();val c=bean.currentThreadCpuTime;val(scans,count)=block();return R((System.nanoTime()-s)/1e6,(bean.currentThreadCpuTime-c)/1e6,scans,count)}
private fun key(n:Int)=n.toString(16).padStart(64,'0')
fun main(){
 System.err.println("label,n,trial,wall_ms,cpu_ms,directory_scans,files_examined")
 println("label,n,writes,rounds,median_wall_ms,p95_wall_ms,median_cpu_ms,directory_scans,files_examined")
 for(n in listOf(1000,3600,10000)){
  val dir=Files.createTempDirectory("lensflow-synthetic-thumb").toFile()
  try{
   repeat(n){File(dir,key(it)+".thumb").writeBytes(byteArrayOf(1))}
   fun old():R=measure {var count=0; repeat(WRITES){i->val f=File(dir,key(i)+".thumb");f.writeBytes(byteArrayOf(1,2));val fs=dir.listFiles().orEmpty();count+=fs.size;val occupied=fs.sumOf{it.length()};check(occupied<96L*1024*1024)};WRITES to count }
   fun fresh():R=measure {val cache=PreviewFileCache(dir);repeat(WRITES){i->val k=key(i);val f=File(dir,k+".thumb");f.writeBytes(byteArrayOf(1,2));check(cache.record(f).isEmpty());check(cache.find(k)==f)};check(cache.accountedBytes()==n+WRITES.toLong());cache.directoryScans() to n+WRITES*2}
   old();fresh()
   val a=mutableListOf<R>();val b=mutableListOf<R>();repeat(7){if(it%2==0){a+=old();b+=fresh()}else{b+=fresh();a+=old()}}
   for((name,rs) in listOf("0.3.2-non-ace-trim" to a,"preview-cache" to b)){
    rs.forEachIndexed { trial,r -> System.err.println(String.format(Locale.ROOT,"%s,%d,%d,%.3f,%.3f,%d,%d",name,n,trial+1,r.wall,r.cpu,r.scans,r.count)) }
    fun median(f:(R)->Double)=rs.map(f).sorted()[rs.size/2]
    val p95=rs.map{it.wall}.sorted()[ceil(.95*rs.size).toInt()-1]
    println(String.format(Locale.ROOT,"%s,%d,%d,%d,%.3f,%.3f,%.3f,%d,%d",name,n,WRITES,rs.size,median{it.wall},p95,median{it.cpu},rs[0].scans,rs[0].count))
   }
  } finally{dir.deleteRecursively()}
 }
}
