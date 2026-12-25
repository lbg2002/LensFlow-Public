package dev.lensflow.ace

import org.junit.Assert.*
import org.junit.Test

class AcePairingTest {
    @Test fun rememberOnlyACanonicalFingerprint(){
        val key=AcePairing.fingerprint("test-serial")
        assertTrue(AcePairing.valid(key))
        assertEquals(64,key.length)
        assertTrue(AcePairing.accepts(null,key))
        assertTrue(AcePairing.accepts(key,AcePairing.fingerprint("test-serial")))
        assertFalse(key.contains("test-serial"))
    }
    @Test fun anotherCameraOnTheSameHotspotIsNotTheRememberedDevice(){
        val expected=AcePairing.fingerprint("camera A")
        assertFalse(AcePairing.accepts(expected,AcePairing.fingerprint("camera B")))
        assertFalse(AcePairing.accepts(expected,null))
        assertFalse(AcePairing.accepts(null,null))
    }
    @Test fun neverTrustMissingOrMalformedIdentity(){
        for(value in listOf("", " ", "-", " - "))assertTrue(runCatching{AcePairing.fingerprint(value)}.isFailure)
        for(value in listOf("", "x".repeat(64), "a".repeat(63),"b".repeat(65))){
            assertFalse(AcePairing.valid(value))
            assertFalse(AcePairing.accepts(value,value))
        }
    }
}
