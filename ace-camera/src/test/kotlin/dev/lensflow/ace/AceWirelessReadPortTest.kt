package dev.lensflow.ace
import org.junit.Test
import org.junit.Assert.*
import java.io.*

class AceWirelessReadPortTest {
    class Fake(val rows:MutableList<WirelessObject>):AuthorizedAceWifi {
        var on=true;var opened="";var canceled=false;var listed=0;var lookups=0
        var overrideLookup:WirelessObject?=null
        var changeAfterOpen:WirelessObject?=null
        val bytes=byteArrayOf(0,1,2,3)
        var loss:(()->Unit)?=null
        override fun setOnLost(listener:(()->Unit)?){loss=listener}
        override fun requireCurrentSession(){if(!on)throw IOException("disconnected")}
        override fun list(start:Int,limit:Int)=WirelessListing(rows.drop(start).take(limit),rows.size).also{listed++}
        override fun lookup(relativePath:String)=(overrideLookup?:rows.firstOrNull{it.relativePath==relativePath}).also{lookups++}
        override fun openOriginal(relativePath:String)=bytes.inputStream().also{opened=relativePath;changeAfterOpen?.let{overrideLookup=it}}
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
    private class MemoryStage:dev.lensflow.core.PendingStage {
        val buffer=ByteArrayOutputStream();var published=false;var abandoned=false
        override fun openWrite():OutputStream=buffer
        override fun openRead():InputStream=buffer.toByteArray().inputStream()
        override fun publish():String {published=true;return "test:saved"}
        override fun abandon(){abandoned=true}
    }
    @Test fun transferUsesExactlyTwoMetadataLookupsAndActualSize() {
        val f=Fake(mutableListOf(obj.copy(bytes=null,lastModifiedMs=null)));f.overrideLookup=obj
        val p=AceWirelessReadPort(f);val a=p.nextPage().items.single();val stage=MemoryStage()
        val result=dev.lensflow.core.TransferEngine.copy(a,p,stage,100)
        assertTrue(result is dev.lensflow.core.TransferResult.Saved)
        assertEquals(2,f.lookups);assertEquals(4,stage.buffer.size());assertTrue(stage.published)
    }
    @Test fun changedMetadataAfterOpenIsNotPublished(){
        val f=Fake(mutableListOf(obj));f.changeAfterOpen=obj.copy(lastModifiedMs=18)
        val p=AceWirelessReadPort(f);val a=p.nextPage().items.single();val stage=MemoryStage()
        assertEquals(dev.lensflow.core.TransferResult.Failed(dev.lensflow.core.TransferFailure.SOURCE_CHANGED),dev.lensflow.core.TransferEngine.copy(a,p,stage,100))
        assertFalse(stage.published);assertTrue(stage.abandoned);assertEquals(2,f.lookups)
    }
    @Test fun missingActualSizeFailsBeforeGet(){
        val f=Fake(mutableListOf(obj.copy(bytes=null)));val p=AceWirelessReadPort(f);val a=p.nextPage().items.single()
        assertThrows(IOException::class.java){p.copyOriginal(a.ref,ByteArrayOutputStream())}
        assertEquals("",f.opened)
    }
    @Test fun disconnectedNeverSucceeds() {
        val f=Fake(mutableListOf(obj));val p=AceWirelessReadPort(f);val a=p.nextPage().items.single()
        f.on=false;assertThrows(IOException::class.java){p.copyOriginal(a.ref,ByteArrayOutputStream())}
        assertEquals("",f.opened)
    }
}
