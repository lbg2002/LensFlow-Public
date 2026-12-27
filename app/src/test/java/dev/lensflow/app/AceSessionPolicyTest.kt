package dev.lensflow.app

import org.junit.Assert.*
import org.junit.Test

class AceSessionPolicyTest {
    @Test fun preserveShortSwitchAndActiveTransfers(){
        assertFalse(AceSessionPolicy.expired(120001,false))
        assertFalse(AceSessionPolicy.expired(600000,true))
        assertTrue(AceSessionPolicy.expired(600000,false))
    }
    @Test fun onlyCacheWhenSeekingFailsOrExplicitlyRequested(){
        assertFalse(AceSessionPolicy.tryCache(50000,false,true))
        assertTrue(AceSessionPolicy.tryCache(50000,false,false))
        assertTrue(AceSessionPolicy.tryCache(50000,true,true))
    }
    @Test fun largeCacheIsOptInAndBounded(){
        assertFalse(AceSessionPolicy.tryCache(129L shl 20,false,false))
        assertTrue(AceSessionPolicy.tryCache(129L shl 20,true,false))
        assertFalse(AceSessionPolicy.tryCache((2L shl 30)+1,true,false))
        assertFalse(AceSessionPolicy.tryCache(-1,true,false))
    }
}
