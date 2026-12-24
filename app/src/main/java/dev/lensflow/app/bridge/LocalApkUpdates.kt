package dev.lensflow.app.bridge

import android.content.*
import android.content.pm.PackageManager
import android.content.pm.Signature
import android.net.Uri
import android.os.Looper
import android.provider.DocumentsContract
import android.provider.OpenableColumns
import androidx.core.content.FileProvider
import java.io.*
import java.util.UUID

data class UpdateCandidate(val token:UUID,val versionName:String,val versionCode:Long,val bytes:Long,val sha256:String)

/** User-selected local SAF APKs or explicitly requested verified public release assets.
 * No automatic installation. Exact current signer identities only (no rotation support).
 * The platform installer remains the authority on actual APK signature validity and compatibility. */
class LocalApkUpdates(context:Context) {
    private val app=context.applicationContext
    private val pm=app.packageManager
    private val root=File(app.cacheDir,"lensflow-updates")
    private fun io(){check(Looper.myLooper()!=Looper.getMainLooper()){"请在后台核验安装包"}}
    @Suppress("DEPRECATION")
    private fun metadata(file:File,id:UUID):UpdateCandidate {
        val pkg=pm.getPackageArchiveInfo(file.absolutePath,PackageManager.GET_SIGNING_CERTIFICATES)?:error("系统不能解析此 APK")
        val here=pm.getPackageInfo(app.packageName,PackageManager.GET_SIGNING_CERTIFICATES)
        require(UpdateIdentity.versionAllowed(pkg.packageName,here.packageName,pkg.longVersionCode,here.longVersionCode)){"包名不符或不是更新版本"}
        require(pkg.splitNames.isNullOrEmpty()){"不支持分体安装包"}
        val candidate=pkg.signingInfo?.apkContentsSigners
        val installed=here.signingInfo?.apkContentsSigners
        require(candidate!=null && installed!=null && UpdateIdentity.signerMatch(candidate.toList(),installed.toList())){"签名不符、签名缺失或存在未支持的轮换"}
        val digest=FileInputStream(file).use{CopyRules.copy(it,null,128L shl 20)}
        return UpdateCandidate(id,pkg.versionName.orEmpty().take(128),pkg.longVersionCode,digest.size,digest.sha)
    }
    fun inspect(selected:Uri):UpdateCandidate {
        io();require(selected.scheme=="content" && selected.authority in setOf("com.android.externalstorage.documents","com.android.providers.downloads.documents") && DocumentsContract.isDocumentUri(app,selected)){"请选择手机本地的单个 APK 文件"}
        synchronized(lock) {
            check(root.isDirectory||root.mkdirs())
            val now=System.currentTimeMillis()
            root.listFiles()?.filter{it.isFile && now-it.lastModified()>24L*3600000}?.forEach{it.delete()}
            val used=root.listFiles()?.sumOf{it.length()}?:0
            val budget=minOf(128L shl 20, (256L shl 20)-used,root.usableSpace-(16L shl 20))
            require(budget>0){"更新缓存空间不足"}
            val size=app.contentResolver.query(selected,arrayOf(OpenableColumns.SIZE),null,null,null)?.use{c->if(c.moveToFirst()&&!c.isNull(0)) c.getLong(0) else null}
            require(size==null || size in 1..budget){"安装包为空或超出上限"}
            val id=UUID.randomUUID();val file=File(root,"$id.apk")
            check(file.createNewFile())
            try {
                val copied=app.contentResolver.openInputStream(selected)?.use{src->FileOutputStream(file).use{dst->CopyRules.copy(src,dst,budget).also{dst.fd.sync()}}}?:error("安装包不可读")
                require(copied.size>0 && (size==null||size==copied.size)){"安装包不完整"}
                ApkContainerRules.check(file)
                return metadata(file,id).also{require(it.sha256==copied.sha && it.bytes==copied.size){"安装包校验期间发生变化"}}
            }catch(t:Throwable){file.delete();throw t}
        }
    }
    internal fun inspectDownload(asset:ReleaseAsset,cancelled:()->Boolean,progress:(Long)->Unit):UpdateCandidate {
        io();val edition=ReleaseAssetRules.edition(dev.lensflow.app.BuildConfig.PRIVATE_CAMERA_EDITION,app.packageName)
        require(edition!=null&&ReleaseAssetRules.validFor(asset,edition)){"拒绝非本发行版的安装包"}
        synchronized(lock){
            check(root.isDirectory||root.mkdirs())
            val now=System.currentTimeMillis()
            root.listFiles()?.filter{it.isFile && now-it.lastModified()>24L*3600000}?.forEach{it.delete()}
            val used=root.listFiles()?.sumOf{it.length()}?:0
            val budget=minOf(128L shl 20,(256L shl 20)-used,root.usableSpace-(16L shl 20))
            require(asset.bytes in 1..budget){"安装包过大或更新缓存空间不足"}
            if(cancelled())throw InterruptedIOException("已取消下载")
            val id=UUID.randomUUID();val file=File(root,"$id.apk")
            check(file.createNewFile())
            try{
                FileOutputStream(file).use{dst->ReleaseUpdates.download(asset,edition,dst,cancelled,progress);dst.fd.sync()}
                if(cancelled())throw InterruptedIOException("已取消下载")
                ApkContainerRules.check(file)
                return metadata(file,id).also{
                    require(it.sha256==asset.sha256&&it.bytes==asset.bytes){"安装包实际摘要或大小不符"}
                    require(it.versionName==asset.tag.removePrefix("v")){"安装包版本名称与发布标签不符"}
                    if(cancelled())throw InterruptedIOException("已取消下载")
                }
            }catch(t:Throwable){file.delete();throw t}
        }
    }
    fun canRequestInstall():Boolean = runCatching{pm.canRequestPackageInstalls()}.getOrDefault(false)
    fun discard(candidate:UpdateCandidate){io();synchronized(lock){File(root,"${candidate.token}.apk").delete()}}
    /** Off-main. Invoke ONLY after showing the candidate and obtaining a separate user confirmation.
     * Activity.startActivity(result) on main opens a SYSTEM installer, never installs silently. */
    @Suppress("DEPRECATION")
    fun prepareInstall(candidate:UpdateCandidate):Intent {
        io();synchronized(lock) {
            val file=File(root,"${candidate.token}.apk")
            require(file.isFile && metadata(file,candidate.token)==candidate){"更新候选已失效，请重新选择"}
            check(runCatching{pm.canRequestPackageInstalls()}.getOrDefault(false)){"此分发版本或系统未允许请求安装；请在系统文件管理器中手动打开所选 APK"}
            val uri=FileProvider.getUriForFile(app,app.packageName+".files",file)
            val i=Intent(Intent.ACTION_INSTALL_PACKAGE).setDataAndType(uri,"application/vnd.android.package-archive")
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION).apply{clipData=ClipData.newRawUri("LensFlow APK",uri)}
            val holder=pm.resolveActivity(i,PackageManager.MATCH_DEFAULT_ONLY or PackageManager.MATCH_SYSTEM_ONLY)?.activityInfo?:error("未找到系统安装器；请使用文件管理器")
            require(holder.exported && holder.applicationInfo.flags and android.content.pm.ApplicationInfo.FLAG_SYSTEM!=0){"拒绝非系统安装器"}
            return i.setComponent(ComponentName(holder.packageName,holder.name))
        }
    }
    companion object {private val lock=Any()}
}
