package dev.lensflow.app

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import org.junit.Assert.*
import org.junit.Test

class JpegBurstExifTest {
    private fun fixture(le:Boolean=true,sub:String="100",serial:String="SYNTHETIC",mutate:(ByteBuffer)->Unit={}):ByteArray{
        val b=ByteBuffer.allocate(512).order(if(le)ByteOrder.LITTLE_ENDIAN else ByteOrder.BIG_ENDIAN)
        b.put((if(le)73 else 77).toByte()).put((if(le)73 else 77).toByte()).putShort(42).putInt(8)
        var dataAt=128
        fun ascii(pos:Int,tag:Int,s:String){
            val data=s.toByteArray(Charsets.US_ASCII)+byteArrayOf(0)
            b.position(pos);b.putShort(tag.toShort()).putShort(2).putInt(data.size)
            if(data.size<=4)b.put(data) else {b.putInt(dataAt);b.position(dataAt);b.put(data);dataAt+=data.size}
        }
        b.putShort(8,3)
        ascii(10,0x010f,"LF-SYNTHETIC");ascii(22,0x0110,"LF-QA")
        b.position(34);b.putShort(0x8769.toShort()).putShort(4).putInt(1).putInt(64)
        b.putShort(64,4)
        ascii(66,0x9003,"2026:12:25 12:00:00");ascii(78,0x9291,sub)
        ascii(90,0x9011,"+00:00");ascii(102,0xa431,serial)
        mutate(b)
        val tiff=b.array()
        val payload=byteArrayOf(69,120,105,102,0,0)+tiff
        return jpeg(payload)
    }
    private fun jpeg(vararg chunks:ByteArray):ByteArray=ByteArrayOutputStream().apply{
        write(byteArrayOf(0xff.toByte(),0xd8.toByte()))
        chunks.forEach{p->val n=p.size+2;write(byteArrayOf(0xff.toByte(),0xe1.toByte(),(n shr 8).toByte(),n.toByte()));write(p)}
        write(byteArrayOf(0xff.toByte(),0xda.toByte(),0,8,1,1,0,0,63,0))
    }.toByteArray()
    private fun parse(xs:ByteArray,id:String="a")=JpegBurstExif.read(id,ByteArrayInputStream(xs))
    @Test fun bothByteOrdersAndRealCandidateEvidence(){
        val a=parse(fixture(), "a")!!
        val b=parse(fixture(false,"650"), "b")!!
        assertEquals(a.cameraKey,b.cameraKey)
        assertEquals(550L,java.time.Duration.between(a.captured,b.captured).toMillis())
        assertEquals(setOf("b"),BurstEvidencePolicy.localCandidates(a,listOf(b,parse(fixture(serial="OTHER"),"other")!!)))
    }
    @Test fun rejectsBadEndianOffsetsAndLengths(){
        listOf(fixture{it.put(0,0)},fixture{it.putInt(4,-1)},fixture{it.putInt(42,-1)},
            fixture{it.putInt(70,-1)},fixture{it.putInt(74,8)},fixture{it.putShort(64,1025)},fixture().copyOf(10)).forEach{assertNull(parse(it))}
    }
    @Test fun rejectsDuplicateCriticalTagsAndExif(){
        assertNull(parse(fixture{it.putShort(102,0x9003.toShort())}))
        assertNull(parse(fixture{it.putShort(22,0x010f.toShort())}))
        val p=fixture().let{it.copyOfRange(6,it.size-10)}
        assertNull(parse(jpeg(p,p)))
    }
    @Test fun acceptsIndependentXmpButRejectsMissingOrInvalidSerial(){
        val p=fixture().let{it.copyOfRange(6,it.size-10)}
        assertNotNull(parse(jpeg("http://ns.adobe.com/xap/1.0/\u0000synthetic".toByteArray(),p)))
        assertNull(parse(fixture(serial="")));assertNull(parse(fixture(sub="1")))
        assertNull(parse(fixture{it.putShort(102,0xa430.toShort())}))
    }
}
