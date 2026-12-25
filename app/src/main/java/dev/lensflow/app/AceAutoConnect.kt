package dev.lensflow.app

/** Main-thread only. A denial, dropped card or SDK crash must not start a retry loop. */
internal class AceAutoConnect {
    var paused=false
        private set
    private var last:Long?=null
    fun begin(handle:Long):Boolean {
        if(paused || last==handle)return false
        mark(handle)
        return true
    }
    fun mark(handle:Long){last=handle}
    fun lost(handle:Long){if(last==handle)last=null}
    fun pause(){paused=true}
    fun enable(){paused=false}
    fun resume(){last=null;paused=false}
}
