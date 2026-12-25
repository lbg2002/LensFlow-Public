package dev.lensflow.app
import org.junit.Test
import org.junit.Assert.*
class BatchAdmissionTest {
 @Test fun queuedWorkDroppedOnActivityDestroyReleasesSlotAndNeverStarts(){
    val gate=BatchAdmission();val old=gate.admit("old")!!
    assertTrue(gate.cancel("old",old));assertTrue(old.get())
    val next=gate.admit("new")!!
    assertFalse(gate.begin("old",old));assertTrue(gate.begin("new",next))
    assertFalse(gate.finish("old",old));assertTrue(gate.finish("new",next))
 }
 @Test fun runningTaskIsNotReleasedUntilItsOwnFinally(){
    val gate=BatchAdmission();val a=gate.admit("active")!!
    assertTrue(gate.begin("active",a))
    assertFalse(gate.cancel("active",a));assertTrue(a.get())
    assertFalse(gate.abandonUnstarted("active",a));assertNull(gate.admit("new"))
    assertTrue(gate.finish("active",a));assertNotNull(gate.admit("new"))
 }
 @Test fun failedForegroundServiceReleaseIndependentOfDeadUiFence(){
    val gate=BatchAdmission();val t=gate.admit("fgs")!!
    assertTrue(gate.abandonUnstarted("fgs",t));assertFalse(gate.begin("fgs",t))
    val next=gate.admit("fgs")!!
    assertFalse(gate.abandonUnstarted("fgs",t));assertSame(next,gate.active["fgs"])
 }
}
