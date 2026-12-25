package dev.lensflow.app

/** Exact provider/tree identity. Same display name on another volume/provider is unrelated. */
internal data class TreeIdentity(val authority:String,val documentId:String)
internal object DirectoryGrantPolicy {
    fun canRelease(candidate:TreeIdentity,known:Set<TreeIdentity>,destination:TreeIdentity?,source:TreeIdentity?,busy:Boolean):Boolean =
        !busy&&candidate in known&&candidate!=destination&&candidate!=source
}
