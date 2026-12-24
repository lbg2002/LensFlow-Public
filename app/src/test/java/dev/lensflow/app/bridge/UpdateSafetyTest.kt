package dev.lensflow.app.bridge

import org.junit.Test
import org.junit.Assert.*
import java.io.ByteArrayInputStream

class UpdateSafetyTest {
    @Test fun rejectsWrongIdentityOrDowngrade(){
        assertTrue(UpdateIdentity.versionAllowed("lens","lens",5,4))
        assertFalse(UpdateIdentity.versionAllowed("other","lens",5,4))
        assertFalse(UpdateIdentity.versionAllowed("lens","lens",4,4))
        assertFalse(UpdateIdentity.versionAllowed("lens","lens",3,4))
        assertFalse(UpdateIdentity.versionAllowed("","",5,4))
    }
    @Test fun signerSetsMustMatchExactly(){
        assertTrue(UpdateIdentity.signerMatch(listOf("a","b"),listOf("b","a")))
        assertFalse(UpdateIdentity.signerMatch(listOf("a"),listOf("b")))
        assertFalse(UpdateIdentity.signerMatch(listOf("a","c"),listOf("a","b")))
        assertFalse(UpdateIdentity.signerMatch(listOf("a","a"),listOf("a","a")))
        assertFalse(UpdateIdentity.signerMatch(emptyList<String>(),emptyList<String>()))
    }
    @Test fun handlesReleaseVersionsWithoutPretendingPreviewIsStable(){
        assertEquals(1,ReleaseUpdates.compareTag("v0.10.0","0.3.0"))
        assertEquals(-1,ReleaseUpdates.compareTag("v0.2.1","0.3.0"))
        assertEquals(0,ReleaseUpdates.compareTag("v0.3.0","0.3.0"))
        assertNull(ReleaseUpdates.compareTag("v0.3.0-rc1","0.3.0"))
        assertNull(ReleaseUpdates.compareTag("v0.3.0","0.3.0-compact"))
        assertNull(ReleaseUpdates.compareTag("v99999999999999999999.0.0","0.3.0"))
    }
    @Test fun inaccessibleReleaseNeverClaimsLatest(){
        for(code in listOf(401,403,404))assertTrue(ReleaseUpdates.statusForHttp(code).text.contains("无法确认"))
        for(code in listOf(301,302,307,308))assertTrue(ReleaseUpdates.statusForHttp(code).text.contains("拒绝跟随"))
    }
    @Test fun metadataResponseIsBoundedAndDeadlineChecked(){
        val data=ByteArray(ReleaseUpdates.MAX_BYTES)
        assertArrayEquals(data,ReleaseUpdates.readBounded(ByteArrayInputStream(data)))
        try{ReleaseUpdates.readBounded(ByteArrayInputStream(ByteArray(data.size+1)));fail("oversized")}catch(_:IllegalArgumentException){}
        var now=-13_000_000_000L
        try{ReleaseUpdates.readBounded(ByteArrayInputStream(data)){now+=13_000_000_000L;now};fail("deadline")}catch(_:IllegalArgumentException){}
    }
}
