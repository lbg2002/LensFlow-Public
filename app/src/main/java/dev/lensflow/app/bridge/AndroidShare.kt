package dev.lensflow.app.bridge

import android.app.Activity
import android.content.*
import android.net.Uri
import android.os.Looper
import androidx.core.content.FileProvider
import java.io.*
import java.util.UUID

data class SharePhoto(val uri:Uri,val mime:String,internal val leaseFile:File?=null)
data class ShareTarget(val packageName:String,val label:String)
enum class ShareLaunch { OPENED_TARGET, OPENED_CHOOSER, NO_HANDLER, INVALID_SELECTION, TARGET_UNAVAILABLE }
class AndroidShare(context:Context) {
    private val app=context.applicationContext
    private val auth=app.packageName+".files"
    private val leases=File(app.cacheDir,"lensflow-share")
    /** Only call in response to a real user selection. Source bytes must have been obtained from
     * the selected source and representation; the returned FileProvider URI exposes just this file. */
    fun prepare(name:String,mime:String,expectedBytes:Long?,cancelled:()->Boolean={false},
                expectedSha256:String?=null,open:()->InputStream):SharePhoto {
        check(Looper.myLooper()!=Looper.getMainLooper())
        val n=CopyRules.name(name);val m=shareMime(n,mime)
        require(expectedBytes==null||expectedBytes in 1..CopyRules.MAX_BYTES)
        require(expectedSha256==null||expectedSha256.matches(Regex("[0-9a-fA-F]{64}")))
        synchronized(leaseLock){
            if(!leases.isDirectory && !leases.mkdirs())throw IOException("无法创建分享缓存")
            cleanExpired(false)
            val used=leases.walkTopDown().filter{it.isFile}.sumOf{it.length()}
            val limit=minOf(CopyRules.MAX_BYTES,512L*1024*1024-used,(leases.usableSpace-16L*1024*1024).coerceAtLeast(0),expectedBytes?:CopyRules.MAX_BYTES)
            require(limit>0 && (expectedBytes==null||expectedBytes<=limit)){"分享缓存空间不足"}
            val dir=File(leases,UUID.randomUUID().toString());check(dir.mkdir())
            val out=File(dir,n)
            try{
                val d=open().use{input->FileOutputStream(out).use{dest->CopyRules.copy(input,dest,limit,cancelled).also{dest.fd.sync()}}}
                require(d.size>0&&(expectedBytes==null||d.size==expectedBytes)){"分享副本不完整"}
                require(expectedSha256==null||d.sha.equals(expectedSha256,true)){"所选原件内容已变化，未分享"}
                dir.setLastModified(System.currentTimeMillis())
                return SharePhoto(FileProvider.getUriForFile(app,auth,out),m,out)
            }catch(t:Throwable){out.delete();dir.delete();throw t}
        }
    }
    /** The published MediaStore object is already an exact file and Android owns the temporary
     * grant. Never copy a large video unnecessarily. Tree/unknown providers are instead staged. */
    fun published(photo:PublishedPhoto,cancelled:()->Boolean):SharePhoto {
        check(Looper.myLooper()!=Looper.getMainLooper())
        val mime=shareMime(photo.name,photo.mime)
        val u=photo.uri
        require(u.scheme=="content"){ "所选文件没有可分享的内容地址" }
        if(cancelled())throw java.util.concurrent.CancellationException()
        if(u.authority==android.provider.MediaStore.AUTHORITY && u.query==null && u.fragment==null &&
            u.path?.matches(Regex("/[A-Za-z0-9_-]+/((images|video)/media|file)/[0-9]+"))==true){
            app.contentResolver.openFileDescriptor(u,"r")?.use { fd->
                if(fd.statSize>=0&&fd.statSize!=photo.bytes)throw IOException("本地文件大小已改变，请刷新")
            }?:throw IOException("原件已失效，请重新导入")
            // Verify the recorded bytes, without another full-file copy. Length alone does
            // not detect a same-size replacement. This is the pre-handoff observation;
            // Android controls the subsequent URI lease and cannot freeze a public item.
            require(photo.bytes in 1..dev.lensflow.core.CameraCopyBudget.MAX_LARGE_BYTES)
            val observed=app.contentResolver.openInputStream(u)?.use{CopyRules.copy(it,null,photo.bytes,cancelled)}
                ?:throw IOException("原件已失效，请重新导入")
            require(observed.size==photo.bytes&&observed.sha.equals(photo.sha256,true)){"本地文件内容已变化，请重新选择"}
            return SharePhoto(u,mime)
        }
        require(photo.bytes<=CopyRules.MAX_BYTES){"此大文件位于外部目录。请先保存到默认本地相册再分享，避免重复复制。"}
        return prepare(photo.name,mime,photo.bytes,cancelled,photo.sha256){
            app.contentResolver.openInputStream(u)?:throw IOException("外部原件已失效，请重新授权目录")
        }
    }
    /** Discard only newly generated, never handed-off lease files; never delete original media. */
    fun discard(photos:List<SharePhoto>){
        synchronized(leaseLock){ photos.forEach{p->
            val f=p.leaseFile?:return@forEach
            runCatching{
                val d=f.parentFile
                if(d!=null && d.canonicalFile.parentFile==leases.canonicalFile && f.canonicalFile.parentFile==d.canonicalFile &&
                    UUID.fromString(d.name).toString()==d.name && FileProvider.getUriForFile(app,auth,f)==p.uri){
                    app.revokeUriPermission(p.uri,Intent.FLAG_GRANT_READ_URI_PERMISSION);f.delete();d.delete()
                }
            }
        }}
    }
    /** Foreground/next-prepare maintenance only. User-visible clear-now must surface delayed-read risk. */
    fun cleanExpired(clearNow:Boolean=false):Int {
        check(Looper.myLooper()!=Looper.getMainLooper()); var count=0
        synchronized(leaseLock){ val cutoff=System.currentTimeMillis()-24L*3600*1000
            leases.listFiles()?.filter{it.isDirectory && it.canonicalFile.parentFile==leases.canonicalFile &&
              runCatching{UUID.fromString(it.name)}.isSuccess && (clearNow || it.lastModified()<cutoff)}?.forEach{dir->
                dir.listFiles()?.filter{it.isFile && it.canonicalFile.parentFile==dir.canonicalFile}?.forEach{f->
                    runCatching{app.revokeUriPermission(FileProvider.getUriForFile(app,auth,f),Intent.FLAG_GRANT_READ_URI_PERMISSION)}
                    if(f.delete())count++
                };dir.delete()
            }
        };return count
    }
    private fun build(photos:List<SharePhoto>,prompt:String?):Intent{
        require(photos.size in 1..32 && photos.map{it.uri}.distinct().size==photos.size)
        require(photos.all{it.uri.scheme=="content" && it.mime in ALLOWED})
        val xs=photos.map{it.uri}
        val shape=ShareSelectionShape.of(photos.map{it.mime})
        val type=shape.mime
        return Intent(shape.action).apply{
            this.type=type
            if(xs.size==1) putExtra(Intent.EXTRA_STREAM,xs[0]) else putParcelableArrayListExtra(Intent.EXTRA_STREAM,ArrayList(xs))
            clipData=ClipData(ClipDescription("LensFlow", arrayOf(type)),ClipData.Item(xs.first())).apply {xs.drop(1).forEach{addItem(ClipData.Item(it))}}
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            if(!prompt.isNullOrBlank())putExtra(Intent.EXTRA_TEXT,prompt.take(8192))
        }
    }
    fun targets(photos:List<SharePhoto>):List<ShareTarget> = targetsForMimes(photos.map{it.mime})
    /** Query the precise count/MIME combination before staging any file or granting a URI. */
    fun targetsForMimes(mimes:List<String>):List<ShareTarget> {
        val shape=ShareSelectionShape.of(mimes)
        val i=Intent(shape.action).setType(shape.mime)
        return app.packageManager.queryIntentActivities(i,android.content.pm.PackageManager.MATCH_DEFAULT_ONLY)
            .filter{it.activityInfo.exported&&it.activityInfo.packageName!=app.packageName}
            .map{ShareTarget(it.activityInfo.packageName,it.loadLabel(app.packageManager).toString())}
            .distinctBy{it.packageName}.sortedBy{it.label}
    }
    /** A successful return only means Android opened a handler. It is not an upload/send receipt. */
    fun launch(activity:Activity,photos:List<SharePhoto>,prompt:String?=null,targetPackage:String?=null):ShareLaunch {
        val i=runCatching{require(photos.all{ it.uri.authority==auth||it.uri.authority==android.provider.MediaStore.AUTHORITY });build(photos,prompt)}.getOrElse{return ShareLaunch.INVALID_SELECTION}
        if(targetPackage!=null){
            // A target-bound prompt must NEVER escape into a system chooser. Package availability
            // can change between rendering and dispatch; recheck exactly this MIME/count.
            if(targetPackage==app.packageName||runCatching{targetsForMimes(photos.map{it.mime}).none{it.packageName==targetPackage}}.getOrDefault(true))
                return ShareLaunch.TARGET_UNAVAILABLE
            return try{activity.startActivity(Intent(i).setPackage(targetPackage));ShareLaunch.OPENED_TARGET}
            catch(_:ActivityNotFoundException){ShareLaunch.TARGET_UNAVAILABLE}
            catch(_:SecurityException){ShareLaunch.TARGET_UNAVAILABLE}
        }
        return try{activity.startActivity(Intent.createChooser(i,"分享选中的照片与视频").apply{
            clipData=i.clipData;addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            putExtra(Intent.EXTRA_EXCLUDE_COMPONENTS,arrayOf(ComponentName(activity,IncomingShareActivity::class.java)))
        });ShareLaunch.OPENED_CHOOSER}catch(_:ActivityNotFoundException){ShareLaunch.NO_HANDLER}catch(_:SecurityException){ShareLaunch.NO_HANDLER}
    }
    fun copyPrompt(prompt:String){if(prompt.isNotBlank()){
        app.getSystemService(ClipboardManager::class.java)?.setPrimaryClip(ClipData.newPlainText("LensFlow 提示词",prompt.take(8192)))
    }}
    companion object {private val leaseLock=Any()
        internal fun shareMime(name:String,raw:String):String{
            val lower=name.substringAfterLast('.').lowercase(java.util.Locale.ROOT)
            return if(lower in setOf("dng","mp4","mov"))DirectCameraStage.checkedMime(name,raw)
                else CopyRules.mime(name,raw)
        }
        internal val ALLOWED=ShareSelectionShape.ALLOWED}
}
