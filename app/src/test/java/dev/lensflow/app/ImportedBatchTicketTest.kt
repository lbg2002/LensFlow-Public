package dev.lensflow.app
import java.util.UUID
import org.junit.Assert.*
import org.junit.Test
class ImportedBatchTicketTest{
 @Test fun noForgedOrRepeatedReceiptIntent(){
   val id=UUID.randomUUID().toString()
   val token=ImportedBatchTicket.issue(listOf(id))
   assertTrue(ImportedBatchTicket.consume("untrusted").isEmpty())
   assertEquals(listOf(id),ImportedBatchTicket.consume(token))
   assertTrue(ImportedBatchTicket.consume(token).isEmpty())
 }
}
