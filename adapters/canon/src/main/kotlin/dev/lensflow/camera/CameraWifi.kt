package dev.lensflow.camera

import android.content.Context
import android.content.pm.PackageManager
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.os.Build
import android.os.Looper
import java.io.Closeable
import java.io.IOException
import java.net.HttpURLConnection
import java.net.Proxy
import java.util.concurrent.atomic.AtomicBoolean

data class WifiInspection(val responseCode: Int?, val message: String) {
    /** HTTP reachability cannot attest to device identity or R50 feature coverage. */
    val verifiedCameraSession: Boolean get() = false
}

/** User connects to the camera's Wi-Fi in Android Settings. No SSID sweep, no process-wide binding. */
class CameraWifi(context: Context) {
    private val ctx = context.applicationContext
    private val connectivity get() = ctx.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager

    /** Dynamic LAN permission is distinct from attaching to Wi-Fi. No automatic request upon startup. */
    fun permissionNeeded(): String? {
        val permission = "android.permission.ACCESS_LOCAL_NETWORK"
        return if (Build.VERSION.SDK_INT >= 37 && ctx.applicationInfo.targetSdkVersion >= 37 &&
            ctx.checkSelfPermission(permission) != PackageManager.PERMISSION_GRANTED) permission else null
    }

    private fun onInterface(n: Network, address: CameraAddress): Boolean {
        val caps = connectivity.getNetworkCapabilities(n) ?: return false
        if (!caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) || caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN)) return false
        val peer = address.uri.host.split('.').map { it.toInt().toByte() }.toByteArray()
        return connectivity.getLinkProperties(n)?.linkAddresses?.any { localPeer(it.address.address,peer,it.prefixLength) } == true
    }

    /** One anonymous read of the exact URL shown by the camera. Never try a guessed authentication scheme.
     * Does not grant any file access, and never follows a returned URL. Call off the main thread.
     */
    fun inspect(displayedUrl: String): WifiInspection {
        check(Looper.myLooper() != Looper.getMainLooper()) { "网络诊断请在后台执行" }
        val addr = CameraAddress.parse(displayedUrl)
        if (permissionNeeded() != null) return WifiInspection(null,"尚未获得系统局域网访问权限")
        if (addr.uri.scheme != "https") return WifiInspection(null,"该地址使用 HTTP；此版本未批准机型专用明文策略，未发送请求")
        @Suppress("DEPRECATION")
        val candidates = connectivity.allNetworks.filter { onInterface(it,addr) }
        if (candidates.size != 1) return WifiInspection(null, if(candidates.isEmpty()) "请先在系统设置连接相机 Wi-Fi" else "本机有多个匹配网络；请仅保留目标相机链路")
        val selected = candidates.single()
        val http = selected.openConnection(addr.uri.toURL(),Proxy.NO_PROXY) as HttpURLConnection
        try {
            http.instanceFollowRedirects=false; http.connectTimeout=5000; http.readTimeout=6000
            http.requestMethod="GET"; http.useCaches=false; http.doOutput=false
            http.setRequestProperty("Accept","application/json")
            val code = http.responseCode
            if (!onInterface(selected,addr)) throw IOException("诊断期间相机网络已断开")
            return WifiInspection(code, when(code) {
                in 200..299 -> "相机地址已响应；尚无此固件的协议验收，未启用相册读写"
                401,403 -> "设备要求认证；可在可信 HTTPS 地址尝试打开无线只读相册"
                in 300..399 -> "设备返回重定向；已拒绝跟随"
                else -> "相机地址返回 HTTP $code；未建立相机会话"
            })
        } finally { http.disconnect() }
    }

    /** Opens the single selected Wi-Fi Network; no process binding or trust-manager overrides. */
    fun openReadTransport(displayedUrl:String,credentials:((String)->Pair<CharArray,CharArray>?)?=null,onLost:()->Unit): WifiGetTransport {
        check(Looper.myLooper()!=Looper.getMainLooper())
        val addr=CameraAddress.parse(displayedUrl);require(addr.uri.scheme=="https" && permissionNeeded()==null)
        @Suppress("DEPRECATION")
        val network=connectivity.allNetworks.filter{onInterface(it,addr)}.singleOrNull()?:throw IOException("没有唯一匹配的相机 Wi-Fi")
        val wire=WifiReadTransport(addr,{u->network.openConnection(u.toURL(),Proxy.NO_PROXY) as HttpURLConnection},credentials){onInterface(network,addr)}
        val watcher=try{watchSelected(addr,network){wire.close();onLost()}}catch(e:Exception){wire.close();throw e}
        return object:WifiGetTransport{
            private val ended=AtomicBoolean()
            override fun get(url:java.net.URI,accept:String,body:(String,Long?,java.io.InputStream)->Unit)=wire.get(url,accept,body)
            override fun close(){if(ended.compareAndSet(false,true))try{wire.close()}finally{watcher.close()}}
        }
    }

    /** Passive, foreground-only lifecycle handle. Unregister on stop; callers discard previous session data. */
    fun watch(displayedUrl:String, onLost:()->Unit): Closeable {
        val a = CameraAddress.parse(displayedUrl)
        @Suppress("DEPRECATION")
        val selected = connectivity.allNetworks.filter { onInterface(it,a) }.singleOrNull() ?: throw IOException("没有唯一匹配的 Wi-Fi")
        return watchSelected(a,selected,onLost)
    }
    private fun watchSelected(a:CameraAddress,selected:Network,onLost:()->Unit):Closeable {
        val active = AtomicBoolean(true); val lost = AtomicBoolean(false)
        val cb = object:ConnectivityManager.NetworkCallback(){
            private fun invalidate(n:Network) {
                if (n==selected && active.get() && lost.compareAndSet(false,true)) onLost()
            }
            override fun onLost(network:Network) { invalidate(network) }
            override fun onLinkPropertiesChanged(network:Network,linkProperties:android.net.LinkProperties) {
                if (network != selected) return
                val peer = a.uri.host.split('.').map { it.toInt().toByte() }.toByteArray()
                if (linkProperties.linkAddresses.none { localPeer(it.address.address,peer,it.prefixLength) }) invalidate(network)
            }
            override fun onCapabilitiesChanged(network:Network, capabilities:NetworkCapabilities) {
                if (network==selected && (!capabilities.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) ||
                    capabilities.hasTransport(NetworkCapabilities.TRANSPORT_VPN))) invalidate(network)
            }
        }
        val req=NetworkRequest.Builder().clearCapabilities().addTransportType(NetworkCapabilities.TRANSPORT_WIFI).build()
        connectivity.registerNetworkCallback(req,cb)
        if(!onInterface(selected,a) && lost.compareAndSet(false,true)) onLost()
        return Closeable { if (active.compareAndSet(true,false)) connectivity.unregisterNetworkCallback(cb) }
    }
}
