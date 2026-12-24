package dev.lensflow.app.bridge

import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.StatFs
import android.os.storage.StorageManager
import android.provider.DocumentsContract
import android.provider.MediaStore
import dev.lensflow.core.CameraCopyBudget
import dev.lensflow.core.Proof
import dev.lensflow.core.VerifiedPendingStage
import org.json.JSONObject
import java.io.*
import java.util.UUID
import java.util.Locale

/** One original -> one unpublished destination. No private full-file intermediate.
 * SAF is restricted to Android's local-storage provider; a partial SAF file can be visible
 * with a UUID prefix, so abandoned/uncertain documents are never blindly deleted. */
internal class DirectCameraStage(
    private val app:Context, private val ledger:PublishLedger, private val j:JSONObject,
    private val id:UUID, private val name:String, private val mime:String,
    private val day:String, private val tree:Uri?, private val onVerifying:()->Unit
):VerifiedPendingStage {
    private val r=app.contentResolver
    var dest:Uri?=null; private set
    var allocationRequested=false; private set
    var committing=false; private set
    var rollbackCertain=true; private set
    val isVideo get()=mime.startsWith("video/")
    private fun put(s:String)=ledger.put(j,s)
    private fun vals(block:ContentValues.()->Unit)=ContentValues().apply(block)
    private fun requireTree(){
        val t=tree ?:return
        require(t.scheme=="content" && t.authority=="com.android.externalstorage.documents" && DocumentsContract.isTreeUri(t) &&
            r.persistedUriPermissions.any { it.uri==t && it.isReadPermission && it.isWritePermission }) { "请重新选择并授权本地保存目录" }
    }
    fun quota(expected:Long?):Long {
        requireTree()
        val volumeId=tree?.let{DocumentsContract.getTreeDocumentId(it).substringBefore(':')}?:"primary"
        val opt=app.getSystemService(StorageManager::class.java)?.storageVolumes.orEmpty()
        val v=opt.firstOrNull { if(volumeId.equals("primary",true))it.isPrimary else it.uuid.equals(volumeId,true) }
        val directory=v?.directory ?: throw IOException("不能确定目标存储卷，请改用内部存储")
        val free=try{StatFs(directory.absolutePath).availableBytes}catch(e:RuntimeException){throw IOException("无法读取目标存储卷的剩余空间",e)}
        return CameraCopyBudget.limit(expected,free,isVideo)
    }
    override fun openWrite():OutputStream{
        check(!allocationRequested)
        put("ALLOCATING");allocationRequested=true
        val t=tree
        val u=if(t==null){
            val collection=if(isVideo)MediaStore.Video.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
                else MediaStore.Images.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
            r.insert(collection,vals { put(MediaStore.MediaColumns.DISPLAY_NAME,name);put(MediaStore.MediaColumns.MIME_TYPE,mime)
                put(MediaStore.MediaColumns.RELATIVE_PATH,relativePath(mime,day));put(MediaStore.MediaColumns.IS_PENDING,1) })
        }else{
            val parent=DocumentsContract.buildDocumentUriUsingTree(t,DocumentsContract.getTreeDocumentId(t))
            DocumentsContract.createDocument(r,parent,mime,"LF_pending_"+id+"."+name.substringAfterLast('.'))
        }?:throw IOException("无法确认目标文件是否创建")
        dest=u;j.put("uri",u.toString());put("COPYING")
        if(t!=null){
            val flags=r.query(u,arrayOf(DocumentsContract.Document.COLUMN_FLAGS),null,null,null)?.use{if(it.moveToFirst())it.getLong(0) else 0L}?:0L
            check((flags and DocumentsContract.Document.FLAG_SUPPORTS_RENAME.toLong())!=0L) { "目标不支持安全重命名，请改用默认目录" }
        }
        return r.openOutputStream(u,"w") ?: throw IOException("目标未返回写入流")
    }
    override fun openRead():InputStream {
        onVerifying()
        val stream=r.openInputStream(checkNotNull(dest))?.buffered(8192) ?: throw IOException("目标不可回读")
        try{
            val prefix=ByteArray(256);stream.mark(prefix.size+1);var n=0
            while(n<prefix.size){val k=stream.read(prefix,n,prefix.size-n);if(k<0)break;if(k==0)throw EOFException();n+=k}
            require(dev.lensflow.core.CameraMediaHeader.valid(prefix,n,mime)) { "媒体文件头与声明不符" }
            stream.reset();return stream
        }catch(e:Exception){stream.close();throw e}
    }
    override fun publishVerified(bytes:Long,sha256:String,proof:Proof):String {
        val u=checkNotNull(dest)
        j.put("bytes",bytes).put("sha",sha256).put("proof",proof==Proof.SOURCE_MATCH)
        put("COMMITTING");committing=true
        val f=if(tree==null){
            check(r.update(u,vals {put(MediaStore.MediaColumns.IS_PENDING,0)},
                "${MediaStore.MediaColumns.IS_PENDING}=?",arrayOf("1"))==1) { "系统未确认保存" };u
        } else {
            // The external-storage provider renames to a unique unused path and doesn't replace.
            // UUID-suffixed name additionally avoids collisions between concurrent app jobs.
            val finalName=CopyRules.suffix(name,id.toString())
            DocumentsContract.renameDocument(r,u,finalName) ?: throw IOException("目标未确认重命名")
        }
        dest=f;j.put("uri",f.toString())
        j.put("name",r.query(f,arrayOf("_display_name"),null,null,null)?.use{if(it.moveToFirst())it.getString(0) else null}?:name)
        put("PUBLISHED");return f.toString()
    }
    override fun abandon(){
        if(committing){rollbackCertain=false;return}
        val u=dest
        rollbackCertain=when {
            u==null -> !allocationRequested
            // Never unlink a public SAF document after an uncertain/cancelled operation.
            tree!=null -> false
            else -> try{r.delete(u,"${MediaStore.MediaColumns.IS_PENDING}=? AND ${MediaStore.MediaColumns.OWNER_PACKAGE_NAME}=?",
                arrayOf("1",app.packageName))==1}catch(_:Exception){false}
        }
    }
    companion object {
        fun checkedMime(n:String, value:String):String {
            val ext=n.substringAfterLast('.',"").lowercase(Locale.ROOT)
            return when {
                ext=="mp4" && value=="video/mp4" -> value
                ext=="mov" && value=="video/quicktime" -> value
                ext=="dng" && value=="image/x-adobe-dng" -> value
                ext in setOf("jpg","jpeg") && value=="image/jpeg" -> value
                else -> throw IOException("仅支持明确的 JPEG/DNG/MP4/MOV 原始媒体；代理流不能作为原件")
            }
        }
        fun relativePath(mime:String, day:String)=if(mime.startsWith("video/"))"Movies/LensFlow/$day/" else "Pictures/LensFlow/$day/"
    }
}
