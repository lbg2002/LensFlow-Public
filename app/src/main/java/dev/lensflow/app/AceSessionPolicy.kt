package dev.lensflow.app

internal object AceSessionPolicy {
    const val IDLE_MS=10L*60*1000
    const val MANUAL_LIMIT=2L shl 30
    const val AUTO_LIMIT=128L shl 20
    const val COVER_LIMIT=16L shl 20
    fun expired(elapsed:Long,saving:Boolean)=!saving && elapsed>=IDLE_MS
    fun tryCache(bytes:Long,explicit:Boolean,seekable:Boolean)=
        if(explicit)bytes in 1..MANUAL_LIMIT else !seekable && bytes in 1..AUTO_LIMIT
}
