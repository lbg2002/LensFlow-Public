package dev.lensflow.app
import org.junit.Assert.*
import org.junit.Test
class AcePrivacyPolicyTest {
    @Test fun explicitCurrentConsentOnly(){
        assertFalse(AcePrivacyPolicy.allowed(true,true,0))
        assertFalse(AcePrivacyPolicy.allowed(true,true,AcePrivacyPolicy.NOTICE_REVISION+1))
        assertFalse(AcePrivacyPolicy.allowed(false,true,AcePrivacyPolicy.NOTICE_REVISION))
        assertFalse(AcePrivacyPolicy.allowed(true,false,AcePrivacyPolicy.NOTICE_REVISION))
        assertTrue(AcePrivacyPolicy.allowed(true,true,AcePrivacyPolicy.NOTICE_REVISION))
    }
}
