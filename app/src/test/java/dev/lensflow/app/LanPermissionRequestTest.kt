package dev.lensflow.app

import org.junit.Assert.*
import org.junit.Test

class LanPermissionRequestTest {
    @Test fun resultWaitsForResumeAndOnlyRunsOnce(){
        val gate=LanPermissionRequest()
        val seen=mutableListOf<Boolean>()
        gate.resume()
        gate.request({seen.add(it)}){gate.pause()}
        gate.receive(true)
        gate.receive(false)
        assertTrue(seen.isEmpty())
        gate.resume()
        gate.resume()
        gate.receive(true)
        assertEquals(listOf(true),seen)
    }

    @Test fun secondRequestCannotReplaceTheFirst(){
        val gate=LanPermissionRequest()
        val seen=mutableListOf<String>()
        gate.resume()
        gate.request({seen+="a:$it"}){}
        gate.request({seen+="b:$it"}){fail("duplicate launch")}
        gate.receive(true)
        assertEquals(listOf("b:false","a:true"),seen)
    }

    @Test fun destroyDropsLateGrant(){
        val gate=LanPermissionRequest()
        gate.request({fail("late grant")}){}
        gate.receive(true)
        gate.clear()
        gate.resume()
        gate.receive(true)
    }

    @Test fun failedLaunchDoesNotBlockRetryOrSwallowDenial(){
        val gate=LanPermissionRequest()
        val seen=mutableListOf<Boolean>()
        gate.resume()
        gate.request({seen.add(it)}){throw SecurityException()}
        gate.request({seen.add(it)}){gate.receive(false)}
        gate.request({seen.add(it)}){gate.receive(true)}
        assertEquals(listOf(false,false,true),seen)
    }
}
