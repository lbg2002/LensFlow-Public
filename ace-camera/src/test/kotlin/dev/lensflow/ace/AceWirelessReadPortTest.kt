package dev.lensflow.ace
import org.junit.Test
import org.junit.Assert.*
import java.io.*

class AceWirelessReadPortTest {
    class Fake(val rows:MutableList<WirelessObject>):AuthorizedAceWifi {
        var on=true;var opened="";var canceled=false;var listed=0
        val bytes=byteArrayOf(0,1,2,3)
        var loss:(()->Unit)?=null
        override fun setOnLost(listener:(()->Unit)?){loss=listener}
        override fun requireCurrentSession(){if(!on)throw IOException("disconnected")}
        override fun list(start:Int,limit:Int)=WirelessListing(rows.drop(start).take(limit),rows.size).also{listed++}
        override fun lookup(relativePath:String)=rows.firstOrNull{it.relativePath==relativePath}
        override fun openOriginal(relativePath:String)=bytes.inputStream().also{opened=relativePath}
        override fun cancelRead(){canceled=true}
        override fun close(){on=false}
    }
    val obj=WirelessObject("/DCIM/Camera01/VID_20240801_154541_00_012.mp4",4,17)
    @Test fun onlyCataloguedOriginalTransfer() {
        val f=Fake(mutableListOf(obj,obj.copy(relativePath="/DCIM/Camera01/lrv.lrv")));val p=AceWirelessReadPort(f)
        val first=p.nextPage(1);assertTrue(first.more);assertEquals(1,f.listed);assertTrue(p.nextPage(1).items.isEmpty())
        val a=first.items.single();val out=ByteArrayOutputStream()
        assertEquals(4L,p.copyOriginal(a.ref,out).bytes);assertArrayEquals(f.bytes,out.toByteArray());assertEquals(obj.relativePath,f.opened)
        assertNull(p.stat(a.ref.copy(folder="elsewhere")));p.close();assertFalse(f.on)
    }
    @Test fun rejectsForeignUnsafeAndProxyReferences() {
        val f=Fake(mutableListOf(obj,WirelessObject("https://other/clip.mp4"),WirelessObject("/DCIM/../bad.mp4"),WirelessObject("//other/clip.mp4"),WirelessObject("DCIM/wrong.lrv")))
        val p=AceWirelessReadPort(f);val a=p.nextPage().items.single()
        val another=AceWirelessReadPort(Fake(mutableListOf(obj)));another.nextPage();assertNull(another.stat(a.ref))
    }
    @Test fun invalidatesWhenCatalogChangesOrFilesChange() {
        val f=Fake(mutableListOf(obj,obj.copy(relativePath="DCIM/1.jpg")));val p=AceWirelessReadPort(f);val a=p.nextPage(1).items.single()
        f.rows.removeAt(1);assertThrows(IOException::class.java){p.nextPage(1)}
        f.rows[0]=obj.copy(bytes=5);assertThrows(IOException::class.java){p.copyOriginal(a.ref,ByteArrayOutputStream())}
    }
    @Test fun disconnectEventInvalidatesOnceAndUnsubscribes(){
        val f=Fake(mutableListOf(obj));val p=AceWirelessReadPort(f);val a=p.nextPage().items.single()
        var count=0;p.setOnLost{count++};f.loss?.invoke();f.loss?.invoke();assertEquals(1,count)
        assertThrows(InterruptedIOException::class.java){p.stat(a.ref)}
        p.close();assertNull(f.loss)
    }
    @Test fun disconnectedNeverSucceeds() {
        val f=Fake(mutableListOf(obj));val p=AceWirelessReadPort(f);val a=p.nextPage().items.single()
        f.on=false;assertThrows(IOException::class.java){p.copyOriginal(a.ref,ByteArrayOutputStream())}
        assertEquals("",f.opened)
    }
}
