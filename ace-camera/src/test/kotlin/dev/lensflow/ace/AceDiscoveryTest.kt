package dev.lensflow.ace
import org.junit.Assert.*
import org.junit.Test
class AceDiscoveryTest {
    @Test fun filtersModel(){
        listOf("Insta360 Ace Pro 123A","AcePro_12AB","ACE PRO").forEach{assertTrue(AceDiscovery.match(it))}
        listOf(null,"Insta360 Ace Pro 2 1111","AcePro2","Headset","Insta360 X5","Ace").forEach{assertFalse(AceDiscovery.match(it))}
    }
    @Test fun rejectsInvalidWifi(){
        assertTrue(AceDiscovery.validNetwork("Ace Pro","abcdefgh"))
        assertFalse(AceDiscovery.validNetwork("","abcdefgh"))
        assertFalse(AceDiscovery.validNetwork("camera",""))
        assertFalse(AceDiscovery.validNetwork("a".repeat(33),"abcdefgh"))
    }
}
