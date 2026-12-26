package dev.lensflow.ace
import org.junit.Assert.*
import org.junit.Test
import java.io.IOException
class AceHttpTest {
    @Test fun completeObjectRequiresAllBytes(){
        assertTrue(AceHttp.complete(206,"bytes 0-99/100",100,100))
        assertTrue(AceHttp.complete(200,"bytes 0-99/100",100,100))
        assertTrue(AceHttp.complete(200,null,-1,100))
        assertFalse(AceHttp.complete(206,"bytes 0-98/100",99,100))
        assertFalse(AceHttp.complete(200,"bytes 1-99/100",99,100))
        assertFalse(AceHttp.complete(200,null,99,100))
        assertTrue(AceHttp.validSlice(206,"bytes 20-99/100",80,20,30,100))
        assertFalse(AceHttp.validSlice(206,"bytes 20-99/100",79,20,30,100))
    }
    @Test fun embeddedCoverNeedsBothMarkers(){
        val data=ByteArray(512)
        data[9]=-1;data[10]=0xd8.toByte();data[11]=-1
        assertTrue(AceCover.candidates(data).none())
        data[388]=-1;data[389]=0xd9.toByte()
        assertEquals(9..389,AceCover.candidates(data).single())
        assertTrue(AceCover.candidates(data.copyOfRange(10,400)).none())
    }
    @Test fun verifiesVideoOffsetsAndBounds(){
        assertTrue(AceHttp.validSlice(206,"bytes 100-199/500",100,100,199,500))
        assertTrue(AceHttp.validSlice(206,"bytes 400-499/500",-1,400,499,500))
        assertFalse(AceHttp.validSlice(206,"bytes 101-200/500",100,100,199,500))
        assertFalse(AceHttp.validSlice(206,"bytes 100-199/501",100,100,199,500))
        assertFalse(AceHttp.validSlice(206,"bytes 100-199/500",99,100,199,500))
        assertFalse(AceHttp.validSlice(200,null,500,100,199,500))
        assertFalse(AceHttp.validSlice(302,null,500,0,99,500))
    }
    @Test fun verifiesTotalInsteadOfSlice(){
        assertEquals(12345L,AceHttp.size(206,1,"bytes 0-0/12345"))
        assertEquals(12345L,AceHttp.size(206,512,"Bytes 0-511/12345 "))
        assertEquals(12345L,AceHttp.size(200,12345,null))
    }
    @Test fun rejectsAmbiguousOrPartialSizes(){
        for(v in listOf("bytes 1-1/10","bytes 0-10/10","bytes 0-0/*","bytes 0-1/12",null))
            assertNull(AceHttp.size(206,1,v))
        assertNull(AceHttp.size(200,-1,null))
        assertNull(AceHttp.size(302,100,null))
        assertNull(AceHttp.size(200,1,"bytes 0-0/99"))
    }
    @Test fun supportsOmittedDatesButRejectsChanges(){
        assertTrue(AceHttp.compatible(12,0,12,1))
        assertFalse(AceHttp.compatible(12,1,12,2))
        assertFalse(AceHttp.compatible(12,1,13,1))
    }
    @Test fun rejectsErrorDocumentsAndCompression(){
        assertThrows(IOException::class.java){AceHttp.requireBinary("text/html",null)}
        assertThrows(IOException::class.java){AceHttp.requireBinary("image/jpeg","gzip")}
    }
}
