package dev.lensflow.app.bridge

import org.junit.Assert.*
import org.junit.Test
import java.io.*
import java.util.concurrent.CancellationException

class CopyRulesTest {
    @Test fun emptyAtBoundary() {
        val r=CopyRules.copy(ByteArray(0).inputStream(),null,0)
        assertEquals(0L,r.size);assertEquals("e3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855",r.sha)
    }
    @Test fun reportedBytesAreWrittenBytes() {
        val src=ByteArray(131077){(it%233).toByte()};val out=ByteArrayOutputStream();val counts=mutableListOf<Long>()
        val d=CopyRules.copy(src.inputStream(),out,src.size.toLong(),progressed={counts.add(it);assertEquals(out.size().toLong(),it)})
        assertArrayEquals(src,out.toByteArray());assertEquals(src.size.toLong(),d.size)
        assertEquals(d.sha,CopyRules.copy(out.toByteArray().inputStream(),null,d.size).sha)
        assertEquals(counts.sorted(),counts)
    }
    @Test fun oversizedChunkDoesNotWriteBeyondLimit() {
        val out=ByteArrayOutputStream()
        assertThrows(IOException::class.java){CopyRules.copy(byteArrayOf(1,2,3).inputStream(),out,2)}
        assertEquals(0,out.size())
    }
    @Test fun cancelledBeforeRead() {
        val s=object:InputStream(){override fun read():Int=error("should not read")}
        assertThrows(CancellationException::class.java){CopyRules.copy(s,null,32,cancelled={true})}
    }
    @Test fun zeroProgressFailsWithoutLooping() {
        val s=object:InputStream(){ override fun read():Int=0;override fun read(b:ByteArray, off:Int, len:Int)=0}
        assertThrows(EOFException::class.java){CopyRules.copy(s,null,16)}
    }
    @Test fun rejectsUnexpectedNameAndType() {
        listOf("../x.jpg","a/b.jpg",".p.jpg","a\\b.jpg","a\u202Egpj.exe","x\u0000.jpg").forEach{
            assertThrows(IllegalArgumentException::class.java){CopyRules.name(it)}
        }
        assertThrows(IllegalArgumentException::class.java){CopyRules.mime("a.cr3","image/jpeg")}
        assertThrows(IllegalArgumentException::class.java){CopyRules.mime("a.jpg","image/png")}
        assertEquals("image/x-canon-cr3",CopyRules.mime("海边.CR3","application/octet-stream"))
    }
    @Test fun sourceDateAndAlternativeName() {
        assertEquals("2024-02-29",CopyRules.day("2024-02-29"));assertEquals("undated",CopyRules.day(""))
        assertThrows(java.time.DateTimeException::class.java){CopyRules.day("2025-02-29")}
        assertEquals("IMG_1_x.JPG",CopyRules.suffix("IMG_1.JPG","x"))
    }
    @org.junit.Test fun crxFamilyIsBoundedAndNotADecoder() {
        val h = byteArrayOf(0,0,0,16) + "ftypcrx ".toByteArray(Charsets.US_ASCII) + ByteArray(4)
        org.junit.Assert.assertTrue(CopyRules.matchCrxFamily(h,16))
        org.junit.Assert.assertFalse(CopyRules.matchCrxFamily(h,15))
        for (size in listOf(1,15,17,32)) {
            val other=h.copyOf().apply { this[3]=size.toByte() }
            org.junit.Assert.assertFalse(CopyRules.matchCrxFamily(other,20))
        }
        org.junit.Assert.assertFalse(CopyRules.matchCrxFamily(h.copyOf(12),32))
        org.junit.Assert.assertFalse(CopyRules.matchCrxFamily(h.copyOf().apply{this[8]=0},32))
    }
}
