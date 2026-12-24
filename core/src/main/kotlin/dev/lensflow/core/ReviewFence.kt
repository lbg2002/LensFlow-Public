package dev.lensflow.core

/** A single user-approved, short-lived capability for an asynchronous local trash readback.
 * Supply monotonic elapsed time (ms). No filesystem, camera, or Android side effects.
 * Issue when opening a review; claim exactly once at explicit confirmation; consume on UI thread
 * immediately before launching the system trash dialog. Never reuse another review's deadline. */
class ReviewFence(private val nowMs:()->Long, private val ttlMs:Long=60_000L) {
    init { require(ttlMs in 1..120_000) }
    class Claim internal constructor(internal val token:String, internal val revision:Long,
        internal val epoch:Long, internal val deadline:Long)
    private var current:Claim?=null
    private var claimed=false
    @Synchronized fun issue(token:String,revision:Long,epoch:Long) {
        require(token.isNotBlank())
        val now=nowMs(); require(now>=0 && now<Long.MAX_VALUE-ttlMs)
        current=Claim(token,revision,epoch,now+ttlMs);claimed=false
    }
    @Synchronized fun invalidate(){current=null;claimed=false}
    @Synchronized fun claim(token:String,revision:Long,epoch:Long):Claim? {
        val c=current?:return null
        if(claimed || token!=c.token || !live(c,revision,epoch))return null
        claimed=true;return c
    }
    @Synchronized fun consume(c:Claim,revision:Long,epoch:Long,foreground:Boolean):Boolean {
        if(c!==current || !claimed)return false
        invalidate()
        return foreground && live(c,revision,epoch)
    }
    private fun live(c:Claim,revision:Long,epoch:Long)=c.revision==revision && c.epoch==epoch && nowMs()<c.deadline
}
