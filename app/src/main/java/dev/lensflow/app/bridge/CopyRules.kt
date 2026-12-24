package dev.lensflow.app.bridge

import java.io.*
import java.security.MessageDigest
import java.time.LocalDate
import java.util.Locale
import java.util.concurrent.CancellationException

internal data class DigestCount(val size: Long, val sha: String)
internal object CopyRules {
    // High enough for EOS R50 individual stills; unknown/oversized inputs fail closed.
    const val MAX_BYTES = 512L * 1024 * 1024
    fun name(raw: String): String {
        val x = raw.trim()
        require(x.length in 1..128 && x != "." && x != ".." && !x.startsWith(".") &&
            !x.any { it < ' ' || it == '/' || it == '\\' || Character.getType(it) == Character.FORMAT.toInt() }) { "不安全的文件名" }
        return x
    }
    fun day(raw: String): String = if (raw == "undated" || raw.isBlank()) "undated" else LocalDate.parse(raw).toString()
    fun mime(name: String, raw: String): String {
        val ext = name.substringAfterLast('.', "").lowercase(Locale.ROOT)
        val expected = when (ext) {
            "jpeg", "jpg" -> "image/jpeg"
            "png" -> "image/png"
            "webp" -> "image/webp"
            "cr3" -> "image/x-canon-cr3"
            else -> error("不支持的照片格式")
        }
        require(raw.lowercase(Locale.ROOT) == expected ||
            (ext == "cr3" && raw in setOf("application/octet-stream", "image/x-raw", "image/cr3"))) { "文件名与格式不一致" }
        return expected
    }
    fun matchCrxFamily(header:ByteArray, length:Long):Boolean {
        if (header.size < 16 || length < 16 || String(header,4,4,Charsets.US_ASCII)!="ftyp" || String(header,8,4,Charsets.US_ASCII)!="crx ") return false
        val box = (0..3).fold(0L) { v,i -> (v shl 8) or (header[i].toLong() and 255L) }
        return box in 16L..minOf(length,65536L) && (box-16L)%4L==0L
    }
    fun suffix(original:String, extra:String):String = original.substringBeforeLast('.')+"_"+extra+"."+original.substringAfterLast('.')
    fun copy(input: InputStream, output: OutputStream?, limit: Long, cancelled: () -> Boolean = {false}, progressed: (Long) -> Unit = {}): DigestCount {
        require(limit in 0..dev.lensflow.core.CameraCopyBudget.MAX_LARGE_BYTES)
        val md = MessageDigest.getInstance("SHA-256")
        val b = ByteArray(64*1024); var count = 0L
        while(true) {
            if (cancelled() || Thread.currentThread().isInterrupted) throw CancellationException("传输已取消")
            val n = input.read(b)
            if(n < 0) break
            if(n == 0) throw EOFException("源读取未取得进展")
            if(n > limit-count) throw IOException("文件超出声明或允许的大小")
            output?.write(b,0,n); md.update(b,0,n); count+=n; progressed(count)
        }
        return DigestCount(count,md.digest().joinToString("") { "%02x".format(Locale.ROOT,it.toInt() and 255) })
    }
}
