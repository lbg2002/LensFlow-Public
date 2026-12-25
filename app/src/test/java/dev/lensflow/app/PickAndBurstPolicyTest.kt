package dev.lensflow.app
import org.junit.Test
import org.junit.Assert.*
import dev.lensflow.core.*
class PickAndBurstPolicyTest {
    @Test fun collectionExplicitKnownIdsOnlyAndPreservesUnavailable(){
        val previous=setOf("unavailable","old")
        val next=PickCollectionPolicy.update(previous,listOf("new"),setOf("new"),true)
        assertEquals(setOf("unavailable","old","new"),next)
        assertTrue(runCatching{PickCollectionPolicy.update(previous,listOf("forged"),emptySet(),true)}.isFailure)
        assertEquals(setOf("old","new"),PickCollectionPolicy.update(next,listOf("unavailable"),emptySet(),false))
    }
    private fun ex(id:String, serial:String?="123",time:String?="2026:12:25 10:00:00",sub:String?="193",zone:String?="+08:00")=
        BurstEvidencePolicy.parse(id,"Canon","R50",serial,time,sub,zone)
    @Test fun requirePreciseTimezoneAndSameDeviceForLocalCandidates(){
        val seed=ex("seed")!!
        val near=ex("near",time="2026:12:25 10:00:02",sub="100")!!
        val different=ex("different",serial="456")!!
        val far=ex("far",time="2026:12:25 10:00:03")!!
        assertEquals(setOf("near"),BurstEvidencePolicy.localCandidates(seed,listOf(seed,near,different,far)))
        assertNull(ex("coarse",sub="1"));assertNull(ex("no-zone",zone=null));assertNull(ex("no-serial",serial=null));assertNull(ex("invalid",time="2026:02:30 10:00:00"))
    }
    @Test fun cameraCandidateNeedsReliableSubsecondAndSameScope(){
        val e=Epoch("camera","session","card")
        fun asset(id:String,time:Long,scope:Epoch=e,precise:Boolean=true)=Asset(Ref(scope,"store","folder",id),"$id.jpg",Kind.JPEG,"rev",20,time,reliableSubsecondTime=precise)
        val current=asset("a",1000)
        val near=asset("b",2900)
        assertEquals(listOf(near),BurstEvidencePolicy.cameraCandidates(current,listOf(current,near,asset("coarse",1100,precise=false),asset("late",4000),asset("swap",1050,e.copy(card="other")))))
        assertTrue(BurstEvidencePolicy.cameraCandidates(current.copy(reliableSubsecondTime=false),listOf(near)).isEmpty())
    }
}
