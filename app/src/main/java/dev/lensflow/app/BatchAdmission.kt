package dev.lensflow.app
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean

/** One application-process slot. QUEUED work may be cancelled and released before a worker claims
 * it; RUNNING work is never released early. Old callback/token cannot release a later admission. */
internal class BatchAdmission {
    private val tokens=ConcurrentHashMap<String,AtomicBoolean>()
    private val started=HashSet<String>()
    val active:Map<String,AtomicBoolean> get()=tokens
    @Synchronized fun admit(id:String):AtomicBoolean?{
        if(tokens.isNotEmpty())return null
        return AtomicBoolean().also{tokens[id]=it}
    }
    @Synchronized fun begin(id:String,token:AtomicBoolean):Boolean{
        if(tokens[id]!==token||id in started)return false
        if(token.get()){tokens.remove(id);return false}
        started.add(id);return true
    }
    /** Cancel. True = exact queued slot released; false = running/old token, not released. */
    @Synchronized fun cancel(id:String,token:AtomicBoolean):Boolean{
        if(tokens[id]!==token)return false
        token.set(true)
        if(id in started)return false
        return tokens.remove(id,token)
    }
    /** FGS failed before invoking work. Never release an already-running task. */
    @Synchronized fun abandonUnstarted(id:String,token:AtomicBoolean):Boolean=cancel(id,token)
    /** Called by the owner of a successfully begun task in its unconditional finally. */
    @Synchronized fun finish(id:String,token:AtomicBoolean):Boolean{
        if(tokens[id]!==token||!started.remove(id))return false
        return tokens.remove(id,token)
    }
}
