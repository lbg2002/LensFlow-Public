package dev.lensflow.app
import dev.lensflow.app.ui.Format

/** Pure grouping rule for durable published receipt IDs. No basename/time-based inference. */
internal object ReceiptPairPolicy {
    fun savedPairs(groups:List<List<String>>,selected:Set<String>,receiptByMember:Map<String,String>):List<Pair<String,String>> =
        groups.mapNotNull{g->
            if(g.size!=2||g.distinct().size!=2||g.any{it !in selected})return@mapNotNull null
            val a=receiptByMember[g[0]]?:return@mapNotNull null
            val b=receiptByMember[g[1]]?:return@mapNotNull null
            (a to b).takeIf{a!=b}
        }.distinct()
    fun valid(a:String,b:String,first:Format,other:Format,relation:(String)->String?):Boolean=
        a!=b&&relation(a)==b&&relation(b)==a&&setOf(first,other)==setOf(Format.JPEG,Format.RAW)
}
