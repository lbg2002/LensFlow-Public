package dev.lensflow.core

import java.io.OutputStream
import java.util.Locale

/** Camera identity is session-scoped. Neither IP address nor filename is an identity. */
data class Epoch(val cameraId:String, val session:String, val card:String) {
    init { require(listOf(cameraId,session,card).all { it.isNotBlank() }) }
}
data class Ref(val epoch:Epoch,val storage:String,val folder:String,val locator:String) {
    init { require(storage.isNotBlank() && locator.isNotBlank()) }
}
enum class Kind { JPEG, RAW, OTHER }
enum class Protection { YES, NO, UNKNOWN }
data class Asset(
    val ref:Ref, val name:String, val kind:Kind, val revision:String,
    val bytes:Long?=null, val capturedAtMs:Long?=null, val captureId:String?=null,
    val protection:Protection=Protection.UNKNOWN, val sourceSha256:String?=null,
    /** Set only if the adapter actually verified precision and the classifier on this firmware. */
    val reliableSubsecondTime:Boolean=false
) {
    init {
        require(name.isNotBlank() && revision.isNotBlank() && (bytes == null || bytes >= 0))
        require(sourceSha256 == null || sourceSha256.matches(Regex("[a-fA-F0-9]{64}")))
    }
}
data class Shot(val members:List<Asset>) {
    init { require(members.isNotEmpty() && members.size <= 2) }
}
data class ReadReceipt(val bytes:Long,val complete:Boolean)
interface SourcePort {
    /** Throws if inaccessible; null only if the lookup reliably reported absence. */
    fun stat(ref:Ref):Asset?
    /** Writes original unmodified bytes only; caller owns and closes the sink. No resume by default. */
    fun copyOriginal(ref:Ref,out:OutputStream):ReadReceipt
}

private data class Directory(val epoch:Epoch,val storage:String,val folder:String)
private fun stem(a:Asset) = a.name.substringBeforeLast('.', a.name).lowercase(Locale.ROOT)

/** Conservative grouping; conflicting or ambiguous camera ids never fall back to a guess. */
fun pairAssets(assets:List<Asset>):List<Shot> {
    require(assets.distinctBy { it.ref }.size == assets.size) { "duplicate physical ref" }
    val mate = mutableMapOf<Ref,Asset>()
    assets.groupBy { Directory(it.ref.epoch,it.ref.storage,it.ref.folder) }.values.forEach { dir ->
        fun addPair(candidates:List<Asset>, fallback:Boolean) {
            if (candidates.size != 2) return
            val (a,b)=candidates
            if (setOf(a.kind,b.kind) != setOf(Kind.JPEG,Kind.RAW)) return
            if (a.capturedAtMs!=null && b.capturedAtMs!=null && a.capturedAtMs!=b.capturedAtMs) return
            if (fallback && !(a.reliableSubsecondTime && b.reliableSubsecondTime &&
                      a.capturedAtMs!=null && a.capturedAtMs==b.capturedAtMs)) return
            mate[a.ref]=b; mate[b.ref]=a
        }
        dir.filter { !it.captureId.isNullOrBlank() }.groupBy { it.captureId }.values.forEach { addPair(it,false) }
        // Mixed known/unknown capture id, same basename collisions, or coarse seconds: stay separate.
        dir.groupBy(::stem).values.filter { group -> group.all { it.captureId.isNullOrBlank() } }
            .forEach { addPair(it,true) }
    }
    val seen=HashSet<Ref>()
    return buildList {
        assets.forEach { asset ->
            if(seen.add(asset.ref)) {
                val other=mate[asset.ref]
                add(if(other!=null && seen.add(other.ref)) Shot(listOf(asset,other).sortedBy { it.kind.ordinal }) else Shot(listOf(asset)))
            }
        }
    }
}

/** Generation-safe partial scans. Until finish(), missing rows remain visible as cached entries. */
class CatalogIndex {
    private val items=linkedMapOf<Ref,Asset>()
    private var generation=0L
    private var scope:Epoch?=null
    private val observed=mutableSetOf<Ref>()
    var version:Long=0L; private set
    @Synchronized fun begin(epoch:Epoch):Long { scope=epoch; observed.clear(); return ++generation }
    @Synchronized fun addPage(id:Long, page:List<Asset>){
        require(scope!=null && generation==id && page.all{it.ref.epoch==scope})
        for (a in page){ items[a.ref]=a; observed.add(a.ref) }
        if(page.isNotEmpty()) version++
    }
    @Synchronized fun finish(id:Long,complete:Boolean) {
        require(scope!=null && generation==id)
        if(complete){ items.keys.removeAll { it.epoch==scope && it !in observed };version++ }
        observed.clear();scope=null
    }
    @Synchronized fun list(epoch:Epoch): List<Asset> = items.values.filter{it.ref.epoch==epoch}
    @Synchronized fun snapshot(epoch:Epoch, selection:Set<Ref>): List<Asset> {
        require(selection.isNotEmpty() && selection.all { it.epoch==epoch && it in items })
        return selection.map { items.getValue(it) }
    }
}
