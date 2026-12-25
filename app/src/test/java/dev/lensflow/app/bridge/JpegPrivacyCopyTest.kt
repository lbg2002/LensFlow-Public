package dev.lensflow.app.bridge
import org.junit.Assert.*
import org.junit.Test
import java.io.*

class JpegPrivacyCopyTest {
    private fun segment(m:Int,p:ByteArray)=byteArrayOf(-1,m.toByte(),((p.size+2) ushr 8).toByte(),(p.size+2).toByte())+p
    private val sof=segment(192,byteArrayOf(8,0,1,0,1,1,1,0x11,0))
    private val sos=segment(218,byteArrayOf(1,1,0,0,63,0))
    private val scan=byteArrayOf(0x12,-1,0,0x34,-1,-48,0x56)
    private val exif="Exif\u0000\u0000".toByteArray()+byteArrayOf(0x4d,0x4d,0,42,0,0,0,8,0,1,1,0x12,0,3,0,0,0,1,0,6,0,0,0,0,0,0)
    private fun jpeg(extra:ByteArray=byteArrayOf(),tail:ByteArray=byteArrayOf())=byteArrayOf(-1,-40)+extra+sof+sos+scan+tail+byteArrayOf(-1,-39)
    @Test fun stripsEveryMetadataSegmentAcrossMultipleScansKeepsOrientationAndEntropy(){
        val input=jpeg(segment(225,exif)+segment(225,"xmp gps 123".toByteArray())+segment(237,"IPTC location".toByteArray()),segment(254,"after scan".toByteArray())+sos+scan)
        val output=ByteArrayOutputStream()
        val r=JpegPrivacyCopy.process(input.inputStream(),output)
        assertEquals(4,r.removed);assertEquals(6,r.orientation);assertEquals(2,r.scans)
        val clean=output.toByteArray()
        assertArrayEquals(jpeg(segment(225,exif),sos+scan),clean)
        val verified=JpegPrivacyCopy.process(clean.inputStream(),null,verify=true)
        assertEquals(6,verified.orientation);assertEquals(2,verified.scans)
        assertTrue(String(input).contains("IPTC location"))
        assertArrayEquals(jpeg(segment(225,exif)+segment(225,"xmp gps 123".toByteArray())+segment(237,"IPTC location".toByteArray()),segment(254,"after scan".toByteArray())+sos+scan),input)
    }
    @Test fun refusesAmbiguousExifTrailingBytesAndUnverifiedMetadata(){
        listOf(jpeg(segment(225,exif)+segment(225,exif)),jpeg()+byteArrayOf(1),jpeg(segment(225,"Exif\u0000\u0000broken".toByteArray()))).forEach{bad->assertTrue(runCatching{JpegPrivacyCopy.process(bad.inputStream(),ByteArrayOutputStream())}.isFailure)}
        assertTrue(runCatching{JpegPrivacyCopy.process(jpeg(segment(237,"private".toByteArray())).inputStream(),null,verify=true)}.isFailure)
        assertTrue(runCatching{JpegPrivacyCopy.process(jpeg().inputStream(),null,cancelled={true})}.isFailure)
    }
    @Test fun realJpegPixelDecodeIdenticalAndColorProfileExplicitlyRetained(){
        val image=java.awt.image.BufferedImage(20,12,java.awt.image.BufferedImage.TYPE_INT_RGB)
        for(y in 0 until image.height)for(x in 0 until image.width)image.setRGB(x,y,((x*12) shl 16) or ((y*20) shl 8) or 90)
        val raw=ByteArrayOutputStream();assertTrue(javax.imageio.ImageIO.write(image,"jpeg",raw))
        val input=raw.toByteArray()
        val extra=segment(225,"http://ns.adobe.com/xap/1.0/\u0000GPS note".toByteArray())+segment(237,"IPTC".toByteArray())
        val original=input.copyOfRange(0,2)+extra+input.copyOfRange(2,input.size)
        val before=original.clone()
        val output=ByteArrayOutputStream();JpegPrivacyCopy.process(original.inputStream(),output)
        val after=output.toByteArray()
        assertArrayEquals(before,original)
        val a=javax.imageio.ImageIO.read(original.inputStream());val b=javax.imageio.ImageIO.read(after.inputStream())
        assertArrayEquals(a.getRGB(0,0,a.width,a.height,null,0,a.width),b.getRGB(0,0,b.width,b.height,null,0,b.width))
        val iccSegment=segment(226,"ICC_PROFILE\u0000".toByteArray()+byteArrayOf(1,1)+"possible private profile data".toByteArray())
        val guarded=ByteArrayOutputStream();JpegPrivacyCopy.process(jpeg(iccSegment+segment(225,"metadata".toByteArray())).inputStream(),guarded)
        assertArrayEquals(jpeg(iccSegment),guarded.toByteArray()) // documented limitation, not generalized anonymization
    }
}
