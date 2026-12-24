package dev.lensflow.ace

import dev.lensflow.core.Kind
import org.junit.Assert.*
import org.junit.Test

class LocalThumbnailPolicyTest {
    private val auth="com.android.externalstorage.documents"
    @Test fun onlyKnownLocalBoundedJpegs(){
        assertTrue(LocalThumbnailPolicy.allowed(auth,Kind.JPEG,"image/jpeg",1024L))
        assertFalse(LocalThumbnailPolicy.allowed("cloud.example",Kind.JPEG,"image/jpeg",1024L))
        assertFalse(LocalThumbnailPolicy.allowed(auth,Kind.RAW,"image/jpeg",1024L))
        assertFalse(LocalThumbnailPolicy.allowed(auth,Kind.OTHER,"video/mp4",1024L))
        assertFalse(LocalThumbnailPolicy.allowed(auth,Kind.JPEG,"image/jpeg",null))
        assertFalse(LocalThumbnailPolicy.allowed(auth,Kind.JPEG,"image/jpeg",LocalThumbnailPolicy.MAX_BYTES.toLong()+1))
    }
    @Test fun reducedGeometryRetainsAspectAndBudget(){
        assertEquals(320 to 180,LocalThumbnailPolicy.target(4000,2250))
        assertEquals(180 to 320,LocalThumbnailPolicy.target(2250,4000))
        assertEquals(10 to 10,LocalThumbnailPolicy.target(10,10))
        assertThrows(IllegalArgumentException::class.java){LocalThumbnailPolicy.target(100000,100000)}
    }
    @Test fun boundedReadChecksLengthMagicAndCancellation(){
        val b=byteArrayOf(0xff.toByte(),0xd8.toByte(),0xff.toByte(),1,2)
        assertArrayEquals(b,LocalThumbnailPolicy.read(b.inputStream(),b.size){})
        assertThrows(java.io.EOFException::class.java){LocalThumbnailPolicy.read(b.inputStream(),b.size+1){}}
        assertThrows(IllegalArgumentException::class.java){LocalThumbnailPolicy.read(b.inputStream(),b.size-1){}}
        assertThrows(IllegalArgumentException::class.java){LocalThumbnailPolicy.read(byteArrayOf(1,2,3).inputStream(),3){}}
        assertThrows(java.util.concurrent.CancellationException::class.java){LocalThumbnailPolicy.read(b.inputStream(),b.size){throw java.util.concurrent.CancellationException()}}
    }
}
