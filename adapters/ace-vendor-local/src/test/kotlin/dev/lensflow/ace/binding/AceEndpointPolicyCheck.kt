package dev.lensflow.ace.binding
import java.net.URI
import java.io.IOException
fun main() {
    val allow=URI("http://192.168.42.1:80/")
    check(AceEndpointPolicy.address(allow).size==4)
    check(AceEndpointPolicy.address(URI("http://192.168.42.1")).size==4)
    check(AceEndpointPolicy.address(URI("https://10.0.0.8:443/")).size==4)
    val deny=listOf("http://192.168.42.2:80/","http://192.168.42.1:8080/","http://1.2.3.4/","http://192.168.042.1/","http://192.168.42.1.evil.test/","http://alice@192.168.42.1/","http://192.168.42.1/?q=x","http://192.168.42.1/path","https://8.8.8.8/","http://192.168.42.1/#tag")
    deny.forEach{check(runCatching{AceEndpointPolicy.address(URI(it))}.isFailure){it}}
    check(AceEndpointPolicy.originalUri(allow,"/DCIM/Camera01/VID_20240801_154541_00_012.mp4").host==allow.host)
    listOf("//outside/abc.mp4","../x.mp4","%2e%2e/x.mp4","/DCIM/./friend.jpg","file:///x.jpg","/DCIM/a.lrv","a.jpg?token=secret","a.jpg#s","/DCIM/a\\b.jpg","/x.txt").forEach{check(runCatching{AceEndpointPolicy.originalUri(allow,it)}.isFailure){it}}
    println("24 endpoint/path policy cases passed")
}
