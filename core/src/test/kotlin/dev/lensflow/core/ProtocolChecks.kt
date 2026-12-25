package dev.lensflow.core
/** Synthetic explicit-confirmation tests; never authorize or mutate camera media. */
fun protocolChecks():Int {
    var count=0
    fun test(name:String,f:()->Unit){f();count++;println("PASS $name")}
    val e=Epoch("fixture","session","card")
    val j=Asset(Ref(e,"store","DCIM","j"),"IMG_001.JPG",Kind.JPEG,"r1",3)
    val r=Asset(Ref(e,"store","DCIM","r"),"IMG_001.CR3",Kind.RAW,"r2",4)
    test("WEAK-PAIR-01 candidate never automatically groups"){
        check(pairAssets(listOf(j,r)).size==2)
        val candidate=weakPairCandidates(listOf(j,r)).single()
        check(confirmedPair(candidate,listOf(j,r))?.members==listOf(j,r))
    }
    test("WEAK-PAIR-02 stale conflicting or ambiguous candidate invalidated"){
        val c=weakPairCandidates(listOf(j,r)).single()
        check(confirmedPair(c,listOf(j,r.copy(revision="changed")))==null)
        check(weakPairCandidates(listOf(j,r,j.copy(ref=j.ref.copy(locator="extra")))).isEmpty())
        check(weakPairCandidates(listOf(j,r.copy(ref=r.ref.copy(epoch=e.copy(card="other"))))).isEmpty())
        check(weakPairCandidates(listOf(j.copy(capturedAtMs=1),r.copy(capturedAtMs=2))).isEmpty())
        check(weakPairCandidates(listOf(j.copy(captureId="known"),r)).isEmpty())
    }
    test("WEAK-PAIR-03 weak hints cannot change proof"){
        val h=weakMediaHint("abc",null,"x")
        check(h.matches(Regex("[a-f0-9]{64}")))
        check(weakMediaHint("a","bc","x")!=weakMediaHint("ab","c","x"))
        check(h!=weakMediaHint("abc","","x"))
        val a=j.copy(weakIdentityHint=h,modifiedAtMs=12345)
        check(a.sourceSha256==null&&a.capturedAtMs==null&&a.captureId==null)
    }
    return count
}
