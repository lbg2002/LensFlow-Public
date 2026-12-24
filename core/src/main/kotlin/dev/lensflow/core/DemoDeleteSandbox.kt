package dev.lensflow.core

import java.util.UUID

/** There is intentionally no public real-camera erase port in this candidate. */
enum class DeleteState { VERIFIED_DEMO_DELETE, BLOCKED, UNKNOWN_OUTCOME, NOT_SENT }
data class DeleteItem(val ref:Ref,val state:DeleteState)
data class DeleteReview(val id:String,val names:List<String>,val refs:List<Ref>,val expiresAt:Long)
data class RecordedDelete(val op:String,val ref:Ref,val state:DeleteState?)
enum class DemoFault { NONE, REJECT_BEFORE_WRITE, DISCONNECT_AFTER_WRITE }
private data class Ticket(val frozen:List<Asset>,val expiresAt:Long,val epoch:Epoch)

/** Strict in-memory simulation only. Does not accept files, USB, HTTP or arbitrary deletion callbacks. */
class DemoDeleteSandbox(val demoEpoch:Epoch,synthetic:List<Asset>,private val clockMs:()->Long={System.nanoTime()/1_000_000}) {
    private var current=demoEpoch
    private val rows=synthetic.associateByTo(linkedMapOf()){it.ref}
    init { require(rows.size==synthetic.size && synthetic.all {it.ref.epoch==demoEpoch}) }
    private val tickets=mutableMapOf<String,Ticket>()
    private val entries=mutableListOf<RecordedDelete>()
    private val busy=mutableSetOf<Ref>()
    private var online=true

    @Synchronized fun available():List<Asset> = rows.values.toList()
    @Synchronized fun journal():List<RecordedDelete> = entries.toList()
    @Synchronized fun setBusy(ref:Ref,active:Boolean){if(active)busy.add(ref) else busy.remove(ref)}
    @Synchronized fun changed(row:Asset){ require(row.ref.epoch==current); rows[row.ref]=row }
    @Synchronized fun reconnect(newEpoch:Epoch){current=newEpoch;tickets.clear();rows.clear();busy.clear();online=true}

    /** Select specific physical members; no basename queries or implicit group expansion. */
    @Synchronized fun prepare(selection:List<Asset>):DeleteReview? {
        val f=selection.toList()
        val now=clockMs(); tickets.entries.removeAll{it.value.expiresAt<=now}
        if(!online || f.isEmpty() || f.size>200 || tickets.size>=16 || f.map{it.ref}.distinct().size!=f.size ||
           f.any {it.ref.epoch!=current || it.kind==Kind.OTHER || it.protection!=Protection.NO || it.ref in busy || rows[it.ref]!=it})return null
        val id=UUID.randomUUID().toString()
        tickets[id]=Ticket(f,now+60000,current)
        return DeleteReview(id,f.map{it.name},f.map{it.ref},now+60000)
    }
    /** Every fixture member has no independently verified backup. Warnings are never automatic approval. */
    @Synchronized fun confirm(id:String,reviewed:List<Ref>,acknowledgeUnverified:Boolean,
                              faultAt:Int=-1,fault:DemoFault=DemoFault.NONE):List<DeleteItem> {
        val t=tickets.remove(id) ?: return emptyList()
        val f=t.frozen; val result=f.map{DeleteItem(it.ref,DeleteState.NOT_SENT)}.toMutableList()
        if(!online || t.epoch!=current || clockMs()>=t.expiresAt || !acknowledgeUnverified ||
           reviewed!=f.map{it.ref})return result
        for((i,a) in f.withIndex()){
            if(rows[a.ref]!=a || a.ref in busy || a.protection!=Protection.NO || a.ref.epoch!=current ||
               clockMs()>=t.expiresAt || (faultAt==i && fault==DemoFault.REJECT_BEFORE_WRITE)) {
                result[i]=DeleteItem(a.ref,DeleteState.BLOCKED);break
            }
            entries.add(RecordedDelete(id,a.ref,null)) // intent before operation; fixture has no persistent storage
            rows.remove(a.ref)
            if(i==faultAt && fault==DemoFault.DISCONNECT_AFTER_WRITE){
                online=false;tickets.clear()
                result[i]=DeleteItem(a.ref,DeleteState.UNKNOWN_OUTCOME)
                entries.add(RecordedDelete(id,a.ref,DeleteState.UNKNOWN_OUTCOME));break
            }
            check(!rows.containsKey(a.ref))
            result[i]=DeleteItem(a.ref,DeleteState.VERIFIED_DEMO_DELETE)
            entries.add(RecordedDelete(id,a.ref,DeleteState.VERIFIED_DEMO_DELETE))
        }
        return result.toList()
    }
}
