package dev.lensflow.app

import java.util.UUID
/** MainActivity is exported. Its receipt intent is only a display hint, but still require the
 * app-private one-time ticket from an explicit click in IncomingShareActivity. No replay across
 * process death or repeated external intents, and no file permission or action is restored. */
internal object ImportedBatchTicket {
    private data class Pending(val token:String,val ids:List<String>)
    private var pending:Pending?=null
    @Synchronized fun issue(ids:List<String>):String{
        val exact=ids.distinct().take(12)
        require(exact.isNotEmpty()&&exact.all{runCatching{UUID.fromString(it)}.isSuccess})
        return UUID.randomUUID().toString().also{pending=Pending(it,exact)}
    }
    @Synchronized fun consume(token:String?):List<String>{
        val p=pending?:return emptyList()
        if(p.token!=token)return emptyList()
        pending=null
        return p.ids
    }
}
