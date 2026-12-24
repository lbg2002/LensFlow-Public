package dev.lensflow.ace
import dev.lensflow.core.Kind
import org.junit.Test
import org.junit.Assert.*
import java.io.*

class AcePolicyTest {
    private val mp4="VID_20240801_154541_00_012.mp4"
    private val lrv="LRV_20240801_154541_01_012.lrv"
    @Test fun officialPairNeedsDirectoryCompletion() {
        val i=ProxyIndex();i.record("d",lrv,"proxy",true);i.record("d",mp4,"master",false)
        assertNull(i.resolve("d",mp4,"master"));i.finished("d");assertEquals("proxy",i.resolve("d",mp4,"master"))
        assertNull(i.resolve("d",mp4,"other"));assertNull(i.resolve("other",mp4,"master"))
    }
    @Test fun orphanAmbiguousAndUnknownAlwaysStaySeparate() {
        val i=ProxyIndex();i.record("d",mp4,"vid",false);i.record("other",lrv,"lr",true);i.finished("d")
        assertNull(i.resolve("d",mp4,"vid"));i.record("d",lrv,"p1",true);i.record("d",lrv,"p2",true)
        assertNull(i.resolve("d",mp4,"vid"))
        assertNull(pairKey("d","renamed.mp4",false));assertNull(pairKey("d","VID_20240801_154541_00_013.lrv",true))
    }
    @Test fun differentClipsNeverMerge() {
        assertNotEquals(pairKey("d",mp4,false),pairKey("d",lrv.replace("012","013"),true))
        assertNotEquals(pairKey("d",mp4,false),pairKey("other",lrv,true))
    }
    @Test fun originalMediaAreNotProxies() {
        assertNull(mediaKind(lrv));assertEquals(Kind.OTHER,mediaKind(mp4));assertEquals(Kind.RAW,mediaKind("a.DNG"));assertEquals(Kind.JPEG,mediaKind("b.JpG"))
        assertTrue(proxyName(lrv));assertFalse(safeName("../b.jpg"));assertFalse(safeName("a\nb.jpg"))
    }
    @Test fun originalBytesAreIdentical() {
        val data=ByteArray(406083){(it%251).toByte()};val out=ByteArrayOutputStream()
        assertEquals(data.size.toLong(),copyBounded(data.inputStream(),out,data.size.toLong()){});assertArrayEquals(data,out.toByteArray())
    }
    @Test fun wrongLengthsAndEmptyAreRejected() {
        listOf(0L to byteArrayOf(1),2L to byteArrayOf(1),0L to byteArrayOf()).forEach { (n,b)->
            assertThrows(IOException::class.java){copyBounded(b.inputStream(),ByteArrayOutputStream(),n){}}
        }
    }
    @Test fun cancellationDoesNotReturnReceipt() {
        var calls=0
        assertThrows(InterruptedIOException::class.java){
            copyBounded(ByteArray(250000).inputStream(),ByteArrayOutputStream(),null){
                if(++calls==3)throw InterruptedIOException()
            }
        }
    }
}
