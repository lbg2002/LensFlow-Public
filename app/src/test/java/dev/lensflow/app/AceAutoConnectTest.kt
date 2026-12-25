package dev.lensflow.app

import org.junit.Assert.*
import org.junit.Test

class AceAutoConnectTest {
    @Test fun repeatedWifiCallbacksDoNotRetryAFailedAttempt(){
        val policy=AceAutoConnect()
        assertTrue(policy.begin(4))
        repeat(10){assertFalse(policy.begin(4))}
        policy.lost(5)
        assertFalse(policy.begin(4))
        assertTrue(policy.begin(7))
    }
    @Test fun explicitDisconnectSuppressesTheRestOfThisVisit(){
        val policy=AceAutoConnect()
        policy.pause()
        assertFalse(policy.begin(3))
        policy.lost(3)
        assertFalse(policy.begin(4))
        policy.resume()
        assertTrue(policy.begin(4))
    }
    @Test fun manualFailureCannotTriggerImmediateAutoRetry(){
        val policy=AceAutoConnect()
        policy.mark(6)
        assertFalse(policy.begin(6))
        policy.lost(6)
        assertTrue(policy.begin(6))
    }
}
