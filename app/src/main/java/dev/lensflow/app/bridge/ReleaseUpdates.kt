package dev.lensflow.app.bridge

import java.io.InputStream
import java.io.OutputStream
import java.net.URL
import javax.net.ssl.HttpsURLConnection
import org.json.JSONObject

internal data class ReleaseStatus(val text:String,val asset:ReleaseAsset?=null,val notes:String="")

/** No account/token, polling, generic downloader, or automatic install. */
internal object ReleaseUpdates {
    const val PAGE=ReleaseAssetRules.PAGE
    private const val API=ReleaseAssetRules.API
    internal const val MAX_BYTES=128*1024
    internal fun statusForHttp(code:Int):ReleaseStatus = when(code){
        404 -> ReleaseStatus("无法确认最新正式发布；可能仅有预览版、尚未发布或访问受限。请核对 Releases 页面。")
        401,403 -> ReleaseStatus("无法确认最新版本：GitHub 访问受限。请在浏览器核对。")
        in 300..399 -> ReleaseStatus("发布接口返回重定向，已拒绝跟随。请在浏览器核对。")
        else -> ReleaseStatus("暂时无法核对发布版本（HTTP $code），请稍后重试。")
    }
    internal fun compareTag(tag:String,current:String):Int? {
        fun parse(s:String):List<Long>? {
            val m=Regex("^v?([0-9]{1,9})\\.([0-9]{1,9})\\.([0-9]{1,9})$").matchEntire(s)?:return null
            return m.groupValues.drop(1).map{it.toLong()}
        }
        val a=parse(tag)?:return null;val b=parse(current)?:return null
        for(i in 0..2)if(a[i]!=b[i])return a[i].compareTo(b[i])
        return 0
    }
    internal fun readBounded(input:InputStream,clock:()->Long=System::nanoTime):ByteArray {
        val start=clock(); val dst=java.io.ByteArrayOutputStream();val buf=ByteArray(4096)
        while(true){
            require(clock()-start<12_000_000_000L){"发布信息响应超时"}
            val n=input.read(buf);if(n<0)break
            require(n>0&&n<=MAX_BYTES-dst.size()){"发布信息过大或响应异常"}
            dst.write(buf,0,n)
        }
        return dst.toByteArray()
    }
    // Reject process-wide cookies. Android public API exposes no per-connection Authenticator
    // override; the app does not install one, sends no Authorization, uses NO_PROXY and only
    // fixed HTTPS GitHub hosts. Do not modify process-wide auth settings.
    private fun credentialFree(){
        require(java.net.CookieHandler.getDefault()==null){"当前网络配置包含全局 Cookie 处理器；请在浏览器核对发布"}
    }
    fun query(current:String,edition:ReleaseEdition?):ReleaseStatus {
        return try{
            credentialFree()
            val c=URL(API).openConnection(java.net.Proxy.NO_PROXY) as HttpsURLConnection
            try{
                c.connectTimeout=4500;c.readTimeout=4500;c.instanceFollowRedirects=false;c.useCaches=false
                c.setRequestProperty("Accept","application/vnd.github+json")
                c.setRequestProperty("X-GitHub-Api-Version","2022-11-28")
                c.setRequestProperty("User-Agent","LensFlow-update-check")
                val code=c.responseCode
                if(code!=200)return statusForHttp(code)
                require(c.contentLengthLong<=MAX_BYTES){"发布信息过大"}
                val obj=JSONObject(c.inputStream.use{String(readBounded(it),Charsets.UTF_8)})
                require(!obj.optBoolean("draft",true)&&!obj.optBoolean("prerelease",true)){"未确认正式发布"}
                val tag=obj.optString("tag_name")
                require(tag.matches(Regex("^v?[0-9]{1,9}\\.[0-9]{1,9}\\.[0-9]{1,9}$"))){"无法识别正式发布版本号"}
                val comparison=compareTag(tag,current)
                val description=when(comparison){
                    1->"发现正式发布记录 $tag。"
                    0->"正式发布记录 $tag 与当前版本名称一致。"
                    -1->"发布记录 $tag 低于当前版本名称。"
                    else->"已发现正式发布记录 $tag，请核对当前版本。"
                }
                if(edition==null)return ReleaseStatus(description+" 当前安装不属于支持自动下载的发行包；请选择本地同签名 APK。")
                if(comparison!=1)return ReleaseStatus(description)
                val all=obj.optJSONArray("assets")?:return ReleaseStatus(description+" 无适用的本版安装包。")
                val candidates=(0 until all.length()).mapNotNull{ i->
                    val a=all.optJSONObject(i)?:return@mapNotNull null
                    if(a.optString("state")!="uploaded")return@mapNotNull null
                    ReleaseAssetRules.asset(tag,a.optString("name"),a.optString("browser_download_url"),a.optLong("size",-1),a.optString("digest"),edition)
                }
                val file=ReleaseAssetRules.select(candidates,edition)
                ReleaseStatus(description+if(file!=null)" 已核实安装包发布元数据（需下载后验证摘要、包名、版本号及签名）。" else " 未找到唯一且具有 SHA-256 摘要的适用 APK，请浏览发布页。",file,(obj.opt("body") as? String)?.trim().orEmpty())
            }finally{c.disconnect()}
        }catch(e:Exception){ReleaseStatus("无法核对官方发布记录：网络超时、响应异常或访问受限。请在浏览器核对。")}
    }
    fun download(asset:ReleaseAsset,edition:ReleaseEdition,out:OutputStream,cancelled:()->Boolean,progress:(Long)->Unit){
        require(ReleaseAssetRules.validFor(asset,edition)){"发布候选无效"}
        var url=URL(asset.url)
        repeat(2){attempt->
            if(cancelled())throw java.io.InterruptedIOException("已取消下载")
            credentialFree()
            val c=url.openConnection(java.net.Proxy.NO_PROXY) as HttpsURLConnection
            try{
                c.connectTimeout=8000;c.readTimeout=8000;c.instanceFollowRedirects=false;c.useCaches=false
                c.setRequestProperty("Accept","application/octet-stream")
                c.setRequestProperty("Accept-Encoding","identity")
                c.setRequestProperty("User-Agent","LensFlow-update-download")
                val code=c.responseCode
                if(code in listOf(301,302,303,307,308)){
                    require(attempt==0){"重定向次数超限"}
                    url=(ReleaseAssetRules.redirect(c.getHeaderField("Location").orEmpty())?:error("已拒绝非官方资产下载重定向")).toURL()
                }else{
                    require(code==200){"下载失败（HTTP $code）"}
                    require(c.contentEncoding.isNullOrBlank()||c.contentEncoding.equals("identity",true)){"下载编码不受支持"}
                    require(c.contentLengthLong==-1L||c.contentLengthLong==asset.bytes){"下载大小与发布记录不符"}
                    c.inputStream.use{ReleaseAssetRules.copyExact(it,out,asset,cancelled,progress)}
                    return
                }
            }finally{c.disconnect()}
        }
        error("下载没有获得有效响应")
    }
}
