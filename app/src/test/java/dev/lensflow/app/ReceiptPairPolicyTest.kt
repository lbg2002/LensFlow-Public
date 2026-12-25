package dev.lensflow.app
import dev.lensflow.app.ui.Format
import org.junit.Test
import org.junit.Assert.*
class ReceiptPairPolicyTest {
    @Test fun oneSelectedOrFailedMemberCannotCreatePair(){
        val groups=listOf(listOf("a","b"))
        assertTrue(ReceiptPairPolicy.savedPairs(groups,setOf("a"),mapOf("a" to "A","b" to "B")).isEmpty())
        assertTrue(ReceiptPairPolicy.savedPairs(groups,setOf("a","b"),mapOf("a" to "A")).isEmpty())
        assertEquals(listOf("A" to "B"),ReceiptPairPolicy.savedPairs(groups,setOf("a","b"),mapOf("a" to "A","b" to "B")))
    }
    @Test fun requireMutualActualReceiptRelationshipNotWeakName(){
        assertTrue(ReceiptPairPolicy.valid("A","B",Format.JPEG,Format.RAW,mapOf("A" to "B","B" to "A")::get))
        assertFalse(ReceiptPairPolicy.valid("A","B",Format.JPEG,Format.RAW,mapOf("A" to "B")::get))
        assertFalse(ReceiptPairPolicy.valid("A","B",Format.JPEG,Format.VIDEO,mapOf("A" to "B","B" to "A")::get))
    }
}
