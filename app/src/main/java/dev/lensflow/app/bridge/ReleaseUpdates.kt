package dev.lensflow.app.bridge

import java.io.InputStream
import java.net.URL
import javax.net.ssl.HttpsURLConnection
import org.json.JSONObject

internal data class ReleaseStatus(val text:String)

/** One deliberate metadata query. No credentials, caching, polling, asset URL following or installation. */
internal object ReleaseUpdates {
    val PAGE="https://github.com/"+dev.lensflow.app.BuildConfig.RELEASE_REPOSITORY+"/releases"
    private val API="https://api.github.com/repos/"+dev.lensflow.app.BuildConfig.RELEASE_REPOSITORY+"/releases/latest"
    internal const val MAX_BYTES=128*1024

    internal fun statusForHttp(code:Int):ReleaseStatus = when(code){
        401,403,404 -> ReleaseStatus("无法确认最新版本：仓库可能是私有的、尚无正式发布，或访问受限。请在已登录 GitHub 的浏览器核对。")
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
    fun query(current:String):ReleaseStatus {
        return try{
            val c=URL(API).openConnection() as HttpsURLConnection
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
                ReleaseStatus(when(comparison){
                    1->"发现发布记录 $tag，可到发布页核对适用安装包。"
                    0->"正式发布记录 $tag 与当前版本名称一致。"
                    -1->"发布记录 $tag 低于当前版本名称。"
                    else->"已发现正式发布记录 $tag，请核对当前版本与适用安装包。"
                }+" 安装仍需下载到本机并独立核验签名及版本号。")
            }finally{c.disconnect()}
        }catch(e:Exception){ReleaseStatus("无法核对官方发布记录：网络超时、响应异常或访问受限。请在浏览器核对。")}
    }
}
