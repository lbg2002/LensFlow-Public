package dev.lensflow.app.bridge

import java.io.*
import java.net.URI
import java.security.MessageDigest

internal enum class ReleaseEdition { PUBLIC, FULL }
internal data class ReleaseAsset(val tag:String,val url:String,val bytes:Long,val sha256:String,val edition:ReleaseEdition)


internal object ReleaseAssetRules {
    const val PAGE="https://github.com/lbg2002/LensFlow-Public/releases"
    const val API="https://api.github.com/repos/lbg2002/LensFlow-Public/releases/latest"
    const val MAX_APK=128L*1024*1024
    private val tagRule=Regex("^v?[0-9]{1,9}\\.[0-9]{1,9}\\.[0-9]{1,9}$")
    fun edition(privateEdition:Boolean,packageName:String):ReleaseEdition? = when {
        privateEdition&&packageName=="dev.lensflow.app.preview.compact.ace.sdk" -> ReleaseEdition.FULL
        !privateEdition&&packageName=="dev.lensflow.app.community.preview" -> ReleaseEdition.PUBLIC
        else -> null
    }
    fun fileName(tag:String,edition:ReleaseEdition)=when(edition){
        ReleaseEdition.PUBLIC->"LensFlow-Public-${tag.removePrefix("v")}.apk"
        ReleaseEdition.FULL->"LensFlow-Full-${tag.removePrefix("v")}-ARM64.apk"
    }
    fun validFor(asset:ReleaseAsset,edition:ReleaseEdition?):Boolean =
        edition!=null&&asset.edition==edition&&asset(asset.tag,fileName(asset.tag,edition),asset.url,asset.bytes,"sha256:"+asset.sha256,edition)==asset
    fun select(candidates:List<ReleaseAsset>,edition:ReleaseEdition?):ReleaseAsset? =
        candidates.filter{validFor(it,edition)}.singleOrNull()
    fun asset(tag:String,name:String,url:String,size:Long,digest:String,edition:ReleaseEdition=ReleaseEdition.PUBLIC):ReleaseAsset? {
        if(!tagRule.matches(tag))return null
        val expected=fileName(tag,edition)
        if(name!=expected||url!="$PAGE/download/$tag/$expected"||size !in 1..MAX_APK)return null
        if(!digest.matches(Regex("sha256:[a-fA-F0-9]{64}")))return null
        return ReleaseAsset(tag,url,size,digest.substringAfter(':').lowercase(java.util.Locale.ROOT),edition)
    }
    /** One-way from exact browser URL to explicit GitHub-owned asset CDN, never to arbitrary hosts. */
    fun redirect(location:String):URI? = runCatching{
        val u=URI(location)
        require(u.scheme=="https"&&u.host in setOf("release-assets.githubusercontent.com","objects.githubusercontent.com"))
        require(u.rawUserInfo==null&&u.port==-1&&u.rawFragment==null&&u.rawPath.startsWith("/")&&u.rawPath.length>1)
        require(location.length<=16384)
        u
    }.getOrNull()
    fun copyExact(src:InputStream,out:OutputStream,asset:ReleaseAsset,cancelled:()->Boolean,progress:(Long)->Unit,
                  clock:()->Long=System::nanoTime) {
        require(asset.bytes in 1..MAX_APK)
        val started=clock();val hash=MessageDigest.getInstance("SHA-256")
        val buf=ByteArray(64*1024);var count=0L;var report=started
        fun check(){if(cancelled()||Thread.currentThread().isInterrupted)throw InterruptedIOException("已取消下载")
            require(clock()-started<180_000_000_000L){"下载总时长超限"}}
        while(true){check();val n=src.read(buf);check();if(n<0)break
            require(n>0&&n.toLong()<=asset.bytes-count){"安装包大小不符"}
            out.write(buf,0,n);hash.update(buf,0,n);count+=n;val now=clock()
            if(now-report>=200_000_000L){progress(count);report=now}
        }
        require(count==asset.bytes){"安装包下载不完整"}
        val sha=hash.digest().joinToString(""){"%02x".format(java.util.Locale.ROOT,it.toInt() and 255)}
        require(sha==asset.sha256){"下载的 SHA-256 与发布记录不符"}
        check();progress(count)
    }
}
