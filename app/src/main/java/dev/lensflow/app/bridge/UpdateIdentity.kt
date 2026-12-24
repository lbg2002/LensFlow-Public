package dev.lensflow.app.bridge

internal object UpdateIdentity {
    fun versionAllowed(candidatePackage:String,currentPackage:String,candidateCode:Long,currentCode:Long)=
        candidatePackage.isNotBlank() && candidatePackage==currentPackage && currentCode>0 && candidateCode>currentCode
    fun <T> signerMatch(candidate:List<T>,installed:List<T>):Boolean =
        candidate.isNotEmpty() && candidate.size==installed.size && candidate.toSet().size==candidate.size &&
            candidate.toSet()==installed.toSet()
}
