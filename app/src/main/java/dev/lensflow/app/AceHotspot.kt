package dev.lensflow.app

import android.net.*
import java.net.InetAddress

/** Only match a directly connected camera subnet, never the default Internet route. */
internal object AceHotspot {
    private val address = InetAddress.getByAddress(byteArrayOf(192.toByte(),168.toByte(),42,1))
    fun matches(link:LinkProperties) = link.routes.any {
        !it.hasGateway() && it.destination.prefixLength >= 24 && it.matches(address)
    }
    @Suppress("DEPRECATION")
    fun select(cm:ConnectivityManager, automatic:Boolean):Network? {
        val wifi = cm.allNetworks.filter { network ->
            val caps = cm.getNetworkCapabilities(network)
            caps?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) == true &&
                caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_VPN)
        }
        val hotspots = wifi.filter { cm.getLinkProperties(it)?.let(::matches) == true }
        return when {
            hotspots.isNotEmpty() -> hotspots.singleOrNull()
            automatic -> null
            else -> wifi.singleOrNull() // Explicit request can also use a private HTTPS camera LAN.
        }
    }
}
