package dev.lensflow.app.bridge

import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.Looper
import android.provider.DocumentsContract
import android.provider.MediaStore
import org.json.JSONObject
import java.io.*
import java.util.UUID

data class PublishedPhoto(val uri:Uri, val name:String, val mime:String, val bytes:Long,
    val sha256:String, val sourceVerified:Boolean, val origin:String, val id:String, val createdAtMs:Long?=null)
data class RecoveryNotice(val id:String,val state:String,val displayName:String,val destination:Uri?)
class ExistingPublishOperation(val jobId:UUID,val state:String):IOException("已有相同任务，请先核对记录：$jobId ($state)")
class PublishUncertain(val jobId:String, cause:Throwable) : IOException("需核对保存结果；请勿盲目重试：$jobId", cause)

/** Blocking IO entry points. Never call on the UI thread. The journal only owns app-private records,
 * not public photo lifetimes. Empty/missing URI checks are not treated as successful deletion. */
class PhotoPublisher(context:Context) {
    private val app=context.applicationContext
    private val resolver=app.contentResolver
    private val ledger=PublishLedger.open(app)
    private val stages=File(app.noBackupFilesDir,"photo-stages").apply { check(isDirectory || mkdirs()) }
    private fun worker(){check(Looper.myLooper()!=Looper.getMainLooper()){"文件 I/O 不得在主线程运行"}}
    private fun write(j:JSONObject,status:String)=ledger.put(j,status)
    private fun asPhoto(j:JSONObject)=PublishedPhoto(Uri.parse(j.getString("uri")),j.getString("name"),j.getString("mime"),j.getLong("bytes"),j.getString("sha"),j.optBoolean("proof"),j.getString("origin"),j.getString("id"),j.optLong("created",0L).takeIf{it>0L})
    fun publishedFor(jobId:UUID):PublishedPhoto?{worker();return ledger.get(jobId.toString())?.takeIf{it.optString("state")=="PUBLISHED"}?.let(::asPhoto)}
    fun listPublished():List<PublishedPhoto>{worker();return ledger.finished().map(::asPhoto)}
    fun listPublishedPage(before:PublishCursor?=null,limit:Int=80):PublishedPage {
        worker();val rows=ledger.page(before,limit)
        return PublishedPage(rows.map(::asPhoto),rows.lastOrNull()?.takeIf{rows.size==limit}?.let{PublishCursor(it.getLong("created"),it.getString("id"))})
    }
    /** Reports incomplete transactions. Never resumes writes or deletes user documents on startup. */
    fun recover():List<RecoveryNotice>{worker();return ledger.unfinished().map{j->
        RecoveryNotice(j.getString("id"),j.optString("state"),j.optString("name"),j.optString("uri").takeIf{it.isNotBlank()}?.let(Uri::parse))
    }}
    /** User-requested reconciliation never retries a camera or provider write. A published
     * MediaStore row is accepted only after ownership, visibility, length and digest match.
     * SAF rename ambiguity/missing identity stays unresolved. */
    fun reconcileMedia(id:String):PublishedPhoto? {
        worker();require(runCatching{UUID.fromString(id)}.isSuccess)
        synchronized(activeJobs){if(id in activeJobs)return null; activeJobs.add(id)}
        try {
            val j=ledger.get(id)?:return null
            if(j.optString("state") !in setOf("COMMITTING","VERIFY_REQUIRED"))return null
            val uri=Uri.parse(j.optString("uri"));if(uri.scheme!="content"||uri.authority!=MediaStore.AUTHORITY)return null
            val actual=resolver.query(uri,arrayOf(MediaStore.MediaColumns.DISPLAY_NAME,MediaStore.MediaColumns.OWNER_PACKAGE_NAME,MediaStore.MediaColumns.IS_PENDING),null,null,null)?.use{c->
                if(c.moveToFirst() && c.getString(1)==app.packageName && c.getInt(2)==0)c.getString(0) else null
            }?:return null
            val expected=j.getLong("bytes")
            val d=resolver.openInputStream(uri)?.use{CopyRules.copy(it,null,expected)}?:return null
            if(d.size!=expected||d.sha!=j.getString("sha"))return null
            j.put("name",actual);write(j,"PUBLISHED");return asPhoto(j)
        }finally{synchronized(activeJobs){activeJobs.remove(id)}}
    }
    /** Restores only by readback: we never finalize or remove a public destination automatically.
     * Private unfinished bytes from interrupted FILE_STAGING can be discarded explicitly. */
    fun discardInterruptedPrivateStage(id:String):Boolean {
        worker(); synchronized(activeJobs) { if(id in activeJobs) return false
            val uuid=runCatching{UUID.fromString(id).toString()}.getOrNull()?:return false
            val j=ledger.get(uuid)?:return false
            if(j.optString("state") !in setOf("FILE_STAGING","STAGED") || j.optString("uri").isNotBlank()) return false
            val f=File(stages,"$uuid.part"); if(f.exists()&&!f.delete()) return false
            write(j,"FAILED");return true
        }
    }
    /** Stream a user-selected camera original into exactly one pending system destination.
     * Supported: JPEG/DNG/MP4/MOV originals, not proxy material. Caller must pass the exact
     * physical asset (never a UI-group or LRV link). No resume and no cleartext auth. */
    fun publishCameraOriginal(asset:dev.lensflow.core.Asset, source:dev.lensflow.core.SourcePort,
        mime:String, day:String, tree:Uri?, jobId:UUID, cancelled:()->Boolean,
        onBytes:(Long)->Unit={}, onVerifying:()->Unit={},wireless:Boolean=false):PublishedPhoto {
        worker()
        val n=CopyRules.name(asset.name);val m=DirectCameraStage.checkedMime(n,mime);val d=CopyRules.day(day)
        val id=jobId.toString()
        val j=JSONObject().put("id",id).put("name",n).put("origin",if(wireless)"ace-wifi" else "ace-directory").put("mime",m)
            .put("created",System.currentTimeMillis()).put("day",d)
        val progress=dev.lensflow.core.OriginalCopyProgress(onBytes)
        val stage=DirectCameraStage(app,ledger,j,jobId,n,m,d,tree){progress.flush();onVerifying()}
        val quota=stage.quota(asset.bytes) // before allocation or camera IO
        synchronized(activeJobs){if(id in activeJobs || !ledger.claim(j))throw ExistingPublishOperation(jobId,ledger.get(id)?.optString("state")?:"ACTIVE");activeJobs.add(id)}
        try {
            return when(val v=dev.lensflow.core.TransferEngine.copy(asset,source,stage,quota,cancelled,progress::bytes)){
                is dev.lensflow.core.TransferResult.Saved -> asPhoto(j)
                is dev.lensflow.core.TransferResult.Failed -> {
                    if(!stage.rollbackCertain){
                        runCatching{write(j,"VERIFY_REQUIRED")}
                        throw PublishUncertain(id,IOException("目标目录存在未完成项，请核对；原文件未改"))
                    }
                    write(j,"FAILED")
                    val why=if(source is dev.lensflow.ace.AceWirelessReadPort && v.reason==dev.lensflow.core.TransferFailure.IO)
                        source.fileIssue().ifBlank{source.readStage+"失败"} else v.reason.toString()
                    throw IOException("原件未保存："+why)
                }
                dev.lensflow.core.TransferResult.NeedsReconcile -> {
                    runCatching{write(j,"VERIFY_REQUIRED")};throw PublishUncertain(id,IOException("存储提供方未确认提交"))
                }
            }
        } finally {synchronized(activeJobs){activeJobs.remove(id)}}
    }
    /** Reuse the caller's app-private, already read-back verified camera stage. No extra
     * full-file publish staging copy; destination copy and readback still match the prior SHA.
     * The caller retains stage ownership and cleanup. No arbitrary file path is accepted. */
    fun publishVerifiedCameraStage(name:String,mime:String,day:String,verifiedStage:File,
        verifiedSha256:String,sourceSha256:String?,tree:Uri?,jobId:UUID,cancelled:()->Boolean):PublishedPhoto =
        publish(name,mime,day,verifiedStage.length(),sourceSha256,tree,origin="camera",cancelled=cancelled,
            jobId=jobId,reuseVerifiedStage=verifiedStage,verifiedStageSha256=verifiedSha256){error("verified stage cannot fall back")}
    /** Pictures/LensFlow/<day>/... or explicitly selected SAF tree. No formal file is ever removed
     * from clear-cache/uninstall paths. Imported derivatives always remain new independent files. */
    fun publish(name:String,mime:String,day:String,expectedBytes:Long?=null,sourceSha256:String?=null,
        tree:Uri?=null,origin:String="camera",cancelled:()->Boolean={false},onBytes:(Long)->Unit={},
        validatePrivateStage:(File)->Unit={},jobId:UUID?=null,
        reuseVerifiedStage:File?=null,verifiedStageSha256:String?=null,open:()->InputStream):PublishedPhoto {
        worker()
        val n=CopyRules.name(name);val m=CopyRules.mime(n,mime);val d=CopyRules.day(day)
        require(origin in setOf("camera","import","derivative"))
        require(expectedBytes==null || expectedBytes in 1..CopyRules.MAX_BYTES)
        require(sourceSha256==null || Regex("[0-9a-fA-F]{64}").matches(sourceSha256))
        if(tree!=null) require(tree.scheme=="content" && tree.authority=="com.android.externalstorage.documents" && DocumentsContract.isTreeUri(tree)&&
            resolver.persistedUriPermissions.any{it.uri==tree&&it.isWritePermission&&it.isReadPermission}){"请重新选择并授权保存目录"}
        val uuid=jobId?:UUID.randomUUID();val id=uuid.toString()
        val stage=if(reuseVerifiedStage!=null){
            val root=File(app.cacheDir,"camera-stage").canonicalFile
            require(origin=="camera"&&jobId!=null&&verifiedStageSha256?.matches(Regex("[a-fA-F0-9]{64}"))==true){"缺少已核验的相机暂存凭据"}
            require(reuseVerifiedStage.isFile&&!java.nio.file.Files.isSymbolicLink(reuseVerifiedStage.toPath())&&
                reuseVerifiedStage.canonicalFile.parentFile==root && reuseVerifiedStage.name.matches(Regex("transfer-[0-9]+[.]tmp"))&&
                expectedBytes!=null&&expectedBytes==reuseVerifiedStage.length()&&expectedBytes in 1..CopyRules.MAX_BYTES){"相机暂存不属于当前只读操作"}
            reuseVerifiedStage
        }else{require(verifiedStageSha256==null);File(stages,"$id.part")}
        val j=JSONObject().put("id",id).put("name",n).put("origin",origin).put("mime",m)
            .put("created",System.currentTimeMillis()).put("day",d)
        synchronized(activeJobs){if(id in activeJobs || !ledger.claim(j))throw ExistingPublishOperation(uuid,ledger.get(id)?.optString("state")?:"ACTIVE");activeJobs.add(id)}
        var pending:Uri?=null;var publicCommitStarted=false;var allocationRequested=false
        try {
            write(j,"FILE_STAGING")
            val src=if(reuseVerifiedStage!=null){
                if(cancelled())throw java.util.concurrent.CancellationException()
                DigestCount(requireNotNull(expectedBytes),requireNotNull(verifiedStageSha256).lowercase(java.util.Locale.ROOT))
            }else{
                val available=(stages.usableSpace-16L*1024*1024).coerceAtLeast(0L)
                val limit=minOf(CopyRules.MAX_BYTES,expectedBytes?:CopyRules.MAX_BYTES,available)
                if(expectedBytes!=null&&expectedBytes>limit)throw IOException("手机可用空间不足")
                open().use{ins->FileOutputStream(stage).use{out->CopyRules.copy(ins,out,limit,cancelled,onBytes).also{out.fd.sync()}}}
            }
            require(src.size>0L && (expectedBytes==null||src.size==expectedBytes)){"原文件不完整"}
            require(sourceSha256==null||src.sha.equals(sourceSha256,true)){"源校验值不一致"}
            if(origin=="import"||origin=="derivative"||reuseVerifiedStage!=null) ImportContentValidator.validate(stage,m)
            validatePrivateStage(stage)
            j.put("bytes",src.size).put("sha",src.sha).put("proof",sourceSha256!=null);write(j,"STAGED")
            val token=id.take(12)
            write(j,"ALLOCATING");allocationRequested=true
            if(tree==null) {
                // Insert, never open by path and never overwrite an existing row even for same names.
                pending=resolver.insert(MediaStore.Images.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY),
                    ContentValues().apply{
                        put(MediaStore.MediaColumns.DISPLAY_NAME,n);put(MediaStore.MediaColumns.MIME_TYPE,m)
                        put(MediaStore.MediaColumns.RELATIVE_PATH,"Pictures/LensFlow/$d/")
                        put(MediaStore.MediaColumns.IS_PENDING,1)
                    })?:throw IOException("无法创建待发布照片")
            } else {
                val parent=DocumentsContract.buildDocumentUriUsingTree(tree,DocumentsContract.getTreeDocumentId(tree))
                pending=DocumentsContract.createDocument(resolver,parent,m,"LF_pending_"+id+"."+n.substringAfterLast('.'))?:throw IOException("目录不支持创建新文件")
            }
            val dst=checkNotNull(pending)
            j.put("uri",dst.toString());write(j,"COPYING")
            if(tree!=null){
                val flags=resolver.query(dst,arrayOf(DocumentsContract.Document.COLUMN_FLAGS),null,null,null)?.use{c->if(c.moveToFirst()) c.getLong(0) else 0L}?:0L
                if((flags and DocumentsContract.Document.FLAG_SUPPORTS_RENAME.toLong())==0L)throw IOException("目录不支持安全发布，请改用默认图片目录")
            }
            val copied=resolver.openOutputStream(dst,"w")?.use{out->stage.inputStream().use{ins->CopyRules.copy(ins,out,src.size,cancelled)}.also{out.flush()}}?:throw IOException("保存位置不可写")
            check(copied==src){"暂存原件变化或复制不完整"}
            val saved=resolver.openInputStream(dst)?.use{CopyRules.copy(it,null,src.size,cancelled)}?:throw IOException("无法回读保存文件")
            check(saved==src){"保存位置回读验证失败"}
            if(cancelled())throw java.util.concurrent.CancellationException()
            write(j,"COMMITTING");publicCommitStarted=true
            val final=if(tree==null){
                check(resolver.update(dst,ContentValues().apply{put(MediaStore.MediaColumns.IS_PENDING,0)},null,null)==1){"系统未确认发布"}
                dst
            }else{
                // To avoid provider-specific rename-overwrite, choose an unoccupied name; if the
                // selected provider cannot promise safe rename, V1 exposes the system MediaStore path.
                val parentId=DocumentsContract.getTreeDocumentId(tree)
                val children=DocumentsContract.buildChildDocumentsUriUsingTree(tree,parentId)
                val preferred=CopyRules.suffix(n,token)
                val collision=resolver.query(children,arrayOf(DocumentsContract.Document.COLUMN_DISPLAY_NAME),null,null,null)?.use{c->
                    var checked=0;var found=false
                    while(c.moveToNext()){
                        check(++checked<=50000){"目录条目过多，请选择较小的目标目录"}
                        if(preferred.equals(c.getString(0),true)){found=true;break}
                    };found
                }?:throw IOException("无法核对同名文件")
                check(!collision){"文件名冲突"}
                DocumentsContract.renameDocument(resolver,dst,preferred)?:throw IOException("目标未确认重命名")
            }
            j.put("uri",final.toString())
            val actual=resolver.query(final,arrayOf("_display_name"),null,null,null)?.use{c->if(c.moveToFirst())c.getString(0) else null}
            j.put("name",actual?:n);write(j,"PUBLISHED")
            return asPhoto(j)
        } catch(t:Exception) {
            if(publicCommitStarted || (allocationRequested && pending==null)){
                runCatching{write(j,"VERIFY_REQUIRED")};throw PublishUncertain(id,t)
            }
            // Only remove an exact pending allocation from this call, never an existing public item.
            val cleaned=try {
                val p=pending
                if(p==null)true
                else if(tree==null)resolver.delete(p,"${MediaStore.MediaColumns.IS_PENDING}=? AND ${MediaStore.MediaColumns.OWNER_PACKAGE_NAME}=?",arrayOf("1",app.packageName))==1
                else false // SAF partial documents may already be visible; never blindly unlink.
            }catch(_:Exception){false}
            runCatching{write(j,if(cleaned)"FAILED" else "VERIFY_REQUIRED")}
            if(!cleaned)throw PublishUncertain(id,t);throw t
        } finally {
            if(reuseVerifiedStage==null)stage.delete();synchronized(activeJobs){activeJobs.remove(id)}
        }
    }
    companion object{private val activeJobs=mutableSetOf<String>()}
}
