package dev.lensflow.camera

import dev.lensflow.core.*
import org.junit.Assert.*
import org.junit.Test

class UsbMetadataTest {
    private val ref=Ref(Epoch("camera","session","slot"),"storage","folder","gen:1")
    private val jpeg=UsbMetadata(1,-1,1,0x3801,"IMG_0001.JPG",8,1000L,2000L,0)
    @Test fun protectionAndUnknownSizeStayConservative() {
        val a=jpeg.copy(compressedSizeLong=0xffff_ffff,protectionStatus=7).toAsset(ref)!!
        assertNull(a.bytes);assertEquals(Protection.UNKNOWN,a.protection);assertNull(a.captureId)
        assertFalse(a.reliableSubsecondTime)
        assertEquals(Protection.YES,jpeg.copy(protectionStatus=1).toAsset(ref)!!.protection)
    }
    @Test fun fileNameCannotSupplyPathOrRawSubtype() {
        for(n in listOf("../a.jpg","a\\b.cr3","b\n.jpg","a.heic")) assertNull(jpeg.copy(objectName=n).toAsset(ref))
        assertEquals(Kind.RAW,jpeg.copy(objectName="a.CR3").toAsset(ref)!!.kind)
        val raw=jpeg.copy(objectName="IMG_0001.CR3").toAsset(ref.copy(locator="gen:2"))!!
        assertEquals(2,pairAssets(listOf(jpeg.toAsset(ref)!!,raw)).size)
    }
    @Test fun replacementOrHandleReuseChangesRevision() {
        val first=jpeg.toAsset(ref)!!.revision
        for(m in listOf(jpeg.copy(dateModified=3000),jpeg.copy(compressedSizeLong=9),jpeg.copy(objectHandle=2),
            jpeg.copy(storageId=2),jpeg.copy(parent=3),jpeg.copy(objectName="other.jpg"))) {
            assertNotEquals(first,m.toAsset(ref)!!.revision)
        }
    }
}
