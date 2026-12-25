package dev.lensflow.app

import org.junit.Assert.*
import org.junit.Test
import java.nio.file.Files
import java.io.File

class PreviewFileCacheTest {
    private fun id(n:Int)="%064x".format(n)
    @Test fun scanOnceAccurateWritesAndExternalRemoval(){
        val d=Files.createTempDirectory("lens-preview-test").toFile()
        try{
            fun f(i:Int,n:Int)=File(d,"${id(i)}.thumb").apply{writeBytes(ByteArray(n))}
            f(1,10);val cache=PreviewFileCache(d,high=100,low=70)
            assertEquals(10L,cache.accountedBytes())
            val x=f(2,30);cache.record(x);assertEquals(40L,cache.accountedBytes())
            cache.record(f(2,15));assertEquals(25L,cache.accountedBytes())
            x.delete();assertNull(cache.find(id(2)));assertEquals(10L,cache.accountedBytes())
            assertEquals(1,cache.directoryScans())
        }finally{d.deleteRecursively()}
    }
    @Test fun watermarksRespectPinnedAndDoNotDeleteForeign(){
        val d=Files.createTempDirectory("lens-preview-test").toFile()
        try{
            val foreign=File(d,"not-a-thumb.jpg").apply{writeBytes(ByteArray(10))}
            fun f(i:Int,n:Int)=File(d,"${id(i)}.thumb").apply{writeBytes(ByteArray(n))}
            val cache=PreviewFileCache(d,high=60,low=40)
            cache.record(f(1,25));cache.record(f(2,25));cache.find(id(1))
            val evicted=cache.record(f(3,30),setOf(id(1)))
            assertTrue(id(2) in evicted);assertNotNull(cache.find(id(1)))
            assertTrue(cache.accountedBytes()<=60L);assertTrue(foreign.exists())
            cache.clear();assertTrue(foreign.exists());assertEquals(0L,cache.accountedBytes())
        }finally{d.deleteRecursively()}
    }
    @Test fun pinnedAllDeclinesNewFileInsteadOfUnboundedGrowth(){
        val d=Files.createTempDirectory("lens-preview-test").toFile()
        try{
            fun f(i:Int,n:Int)=File(d,"${id(i)}.thumb").apply{writeBytes(ByteArray(n))}
            val c=PreviewFileCache(d,high=40,low=30);c.record(f(1,30))
            val evicted=c.record(f(2,30),setOf(id(1)))
            assertTrue(id(2) in evicted);assertEquals(30L,c.accountedBytes())
        }finally{d.deleteRecursively()}
    }
}
