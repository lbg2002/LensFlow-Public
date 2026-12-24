package dev.lensflow.camera

import org.junit.Assert.*
import org.junit.Test

class TransportPolicyTest {
    @Test fun explicitLocalAddressOnly() {
        val ok = listOf("https://192.168.1.4:8443/ccapi", "http://10.12.0.1/ccapi/","https://172.16.9.3/ccapi")
        ok.forEach { assertEquals(it,CameraAddress.parse(it).uri.toString()) }
        listOf("https://example.com/ccapi","https://127.0.0.1/ccapi","https://8.8.8.8/ccapi","https://192.168.0.255/ccapi","ftp://10.0.0.4/ccapi","https://10.0.0.1/ccapi?x=y","https://a:b@10.0.0.1/ccapi","https://10.0.0.4:0/ccapi","https://10.0.0.1/ccapi/x","https://010.0.0.1/ccapi","https://10.0.0.1/%63capi").forEach {
            assertTrue(it, runCatching { CameraAddress.parse(it) }.isFailure)
        }
    }
    @Test fun requiresDirectInterface() {
        fun ip(a:Int,b:Int,c:Int,d:Int)=byteArrayOf(a.toByte(),b.toByte(),c.toByte(),d.toByte())
        val local=ip(192,168,2,22)
        assertTrue(localPeer(local,ip(192,168,2,1),24))
        assertFalse(localPeer(local,local.clone(),24))
        assertFalse(localPeer(local,ip(192,168,2,255),24))
        assertFalse(localPeer(local,ip(192,168,2,0),24))
        assertFalse(localPeer(local,ip(192,168,3,1),24))
        assertFalse(localPeer(local,ip(192,168,3,1),0))
    }
}
