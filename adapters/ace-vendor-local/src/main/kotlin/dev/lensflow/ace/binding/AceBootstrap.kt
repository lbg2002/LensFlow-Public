package dev.lensflow.ace.binding

import android.annotation.SuppressLint
import android.net.*
import android.net.wifi.WifiNetworkSpecifier
import android.os.Handler
import android.os.Looper
import com.arashivision.inskmp.insble.data.BleDeviceCore
import com.arashivision.sdk.camera.api.CameraDevice
import com.arashivision.sdk.camera.core.callback.bleScanCallback
import com.arashivision.sdk.camera.core.model.*
import com.arashivision.sdk.camera.core.model.option.WiFiData
import dev.lensflow.ace.*
import kotlinx.coroutines.*
import java.io.Closeable
import java.io.IOException

/** Owned by a single connection in :ace_radio. No credential leaves this process. */
internal class AceBootstrap(private val cm:ConnectivityManager):Closeable {
    private var callback:ConnectivityManager.NetworkCallback?=null
    private var closed=false
    @Synchronized override fun close(){
        closed=true
        callback?.let{runCatching{cm.unregisterNetworkCallback(it)}}
        callback=null
    }
    @SuppressLint("MissingPermission")
    @Synchronized private fun request(ssid:String,password:String,ready:CompletableDeferred<Network>){
        check(!closed)
        require(AceDiscovery.validNetwork(ssid,password))
        val spec=WifiNetworkSpecifier.Builder().setSsid(ssid).setWpa2Passphrase(password).build()
        val req=NetworkRequest.Builder().addTransportType(NetworkCapabilities.TRANSPORT_WIFI)
            .removeCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET).setNetworkSpecifier(spec).build()
        val cb=object:ConnectivityManager.NetworkCallback(){
            override fun onAvailable(network:Network){ready.complete(network)}
            override fun onUnavailable(){ready.completeExceptionally(IOException("Wi-Fi unavailable"))}
        }
        cm.requestNetwork(req,cb,Handler(Looper.getMainLooper()),35000)
        callback=cb
    }
    @SuppressLint("MissingPermission")
    suspend fun join(expected:String?,phase:(String)->Unit,choose:suspend (List<String>)->Int):Pair<Network,String>{
        val ble=withContext(Dispatchers.Main.immediate){CameraDevice.get(ConnectType.BLE)}
        try {
            phase("正在查找 Ace Pro")
            val found=CompletableDeferred<List<BleDeviceCore>>()
            val seen=java.util.concurrent.ConcurrentHashMap<String,BleDeviceCore>()
            fun add(d:BleDeviceCore){if(AceDiscovery.match(d.name))seen[d.address.ifBlank{d.name.orEmpty()}]=d}
            try{
                withContext(Dispatchers.Main.immediate){
                    ble.scan(4500L,bleScanCallback {
                        scanning { d->add(d) }
                        finished { devices->devices.forEach(::add);found.complete(seen.values.take(12)) }
                        error { found.completeExceptionally(IOException("Scan failed")) }
                    })
                }
                withTimeout(9000){found.await()}
            } finally {withContext(NonCancellable+Dispatchers.Main.immediate){runCatching{ble.stopScan()}}}
            val devices=found.await()
            if(devices.isEmpty())throw IOException("未找到 Ace Pro，请打开相机并靠近手机")
            val d=devices.singleOrNull()?:devices[choose(devices.map{it.name.orEmpty().trim()})]
            phase("正在连接蓝牙")
            withTimeout(16000){ble.connect(d).getOrThrow()}
            if(ble.system.getCameraType().getOrThrow()!=CameraType.ACE_PRO)throw IOException("请选择初代 Ace Pro")
            val key=AcePairing.fingerprint(ble.system.getSerialNumber().getOrThrow())
            if(!AcePairing.accepts(expected,key))throw IOException("未找到已记住的相机")
            phase("正在获取相机热点")
            val data=withTimeout(8000){
                val current=ble.system.getWifiData().getOrNull()?:ble.system.fetchWifiData().getOrThrow()
                if(current.state==WiFiData.State.OFF){
                    ble.system.openCameraWiFi().getOrThrow()
                    delay(800)
                    ble.system.fetchWifiData().getOrThrow()
                }else current
            }
            phase("请确认加入相机 Wi-Fi")
            val ready=CompletableDeferred<Network>()
            request(data.ssid,data.pwd,ready)
            return withTimeout(38000){ready.await()} to key
        }finally{
            withContext(NonCancellable){
                runCatching{withTimeout(2500){ble.disconnect()}}
                runCatching{ble.release()}
            }
        }
    }
}
