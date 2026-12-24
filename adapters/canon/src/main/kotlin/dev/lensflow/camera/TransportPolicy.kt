package dev.lensflow.camera

import java.net.URI

/** The camera's displayed base address only. No credentials, remote hosts, query, redirects or arbitrary paths. */
class CameraAddress private constructor(val uri: URI) {
    companion object {
        fun parse(text: String): CameraAddress {
            val input = text.trim()
            require(input.length in 1..384) { "请输入机身显示的 CCAPI 地址" }
            val u = try { URI(input) } catch (_: Exception) { throw IllegalArgumentException("相机地址格式无效") }
            require(u.scheme == "http" || u.scheme == "https") { "仅支持 HTTP 或 HTTPS" }
            require(u.rawUserInfo == null && u.rawQuery == null && u.rawFragment == null) { "相机地址不能含凭据、参数或片段" }
            require(u.rawPath == "/ccapi" || u.rawPath == "/ccapi/") { "请输入机身显示的 /ccapi 基址，不要添加命令" }
            require(u.port == -1 || u.port in 1..65535) { "端口无效" }
            val octets = u.host?.split('.') ?: emptyList()
            require(octets.size == 4 && octets.all { it.matches(Regex("0|[1-9][0-9]{0,2}")) && it.toInt() <= 255 }) {
                "此版本仅接受本地 Wi-Fi 上的私有 IPv4 数字地址"
            }
            val (a,b,_,d) = octets.map { it.toInt() }
            require((a == 10 || (a == 172 && b in 16..31) || (a == 192 && b == 168) || (a == 169 && b == 254)) &&
                d !in listOf(0,255)) { "只允许相机所在的局域网地址" }
            return CameraAddress(u)
        }
    }
}

data class UsbCameraChoice(val key: String, val label: String, val granted: Boolean)

/** Policy constants, not a per-model capability declaration. */
object CameraLimits {
    const val MAX_ASSETS = 25_000
    const val MAX_OBJECTS = 65_536
    const val MAX_DIRECTORIES = 4_096
    const val MAX_DEPTH = 32
    const val MAX_THUMB = 2 * 1024 * 1024
    const val MAX_IMPORT = 512L * 1024 * 1024
    const val RESERVE = 64L * 1024 * 1024
    const val CAPABILITY_BYTES = 256 * 1024
}

internal fun localPeer(networkAddress: ByteArray, peer: ByteArray, prefix: Int): Boolean {
    // Reject /0 default routes and network/broadcast addresses; require a directly attached IPv4 peer.
    if (networkAddress.size != 4 || peer.size != 4 || prefix !in 1..30 || networkAddress.contentEquals(peer)) return false
    fun number(ip: ByteArray): Long = ip.fold(0L){ n,b -> (n shl 8) or (b.toLong() and 255) }
    val mask = (0xffff_ffffL shl (32-prefix)) and 0xffff_ffffL
    val local = number(networkAddress); val other = number(peer); val host = other and (mask.inv() and 0xffff_ffffL)
    return (local and mask) == (other and mask) && host != 0L && host != (mask.inv() and 0xffff_ffffL)
}
