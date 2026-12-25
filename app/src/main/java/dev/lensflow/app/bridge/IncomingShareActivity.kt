package dev.lensflow.app.bridge

import android.app.Activity
import android.app.AlertDialog
import android.content.*
import android.content.pm.PackageManager
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.Bundle
import android.os.Process
import android.provider.OpenableColumns
import android.widget.*
import java.io.IOException
import java.util.UUID
import java.util.concurrent.atomic.AtomicBoolean

/** Deliberately separate from the main activity. Every exported entry requires local confirmation.
 * No filename, extras, provider-controlled path or prompt is ever used as an executable instruction. */
class IncomingShareActivity:Activity(){
    private val cancelled=AtomicBoolean(false)
    private var importing=false
    private var thread:Thread?=null
    private lateinit var output:TextView
    private lateinit var resultsButton:Button
    private val savedIds=ArrayList<String>()
    override fun onCreate(saved:Bundle?){
        super.onCreate(saved)
        title="导入到 LensFlow"
        output=TextView(this).apply{textSize=18f;setPadding(42,64,42,32)}
        resultsButton=Button(this).apply{text="查看本批结果";isEnabled=false;setOnClickListener{
            startActivity(Intent(this@IncomingShareActivity,dev.lensflow.app.MainActivity::class.java).setAction("dev.lensflow.VIEW_IMPORTED_BATCH").putExtra("ticket",dev.lensflow.app.ImportedBatchTicket.issue(savedIds)));finish()}}
        val stop=Button(this).apply{text="返回";setOnClickListener{cancelled.set(true);finish()}}
        setContentView(LinearLayout(this).apply{orientation=LinearLayout.VERTICAL;addView(output);addView(resultsButton);addView(stop)})
        if(saved?.getBoolean("started")==true){output.text="上次导入已中断。已保存文件将保留，请在本地相册核对。";return}
        val selected=runCatching{extract(intent)}.getOrNull()
        if(selected.isNullOrEmpty()){output.text="没有可读取的照片。请在目标应用中使用系统分享重新选择。";return}
        val destination=getSharedPreferences("preferences-v1",Context.MODE_PRIVATE).getString("tree",null)?.let(Uri::parse)
        val targetLabel=destination?.let{runCatching{android.provider.DocumentsContract.getTreeDocumentId(it)}.getOrDefault("已授权目录")}?: "默认本地相册"
        output.text="仅在你确认后读取选中的 ${selected.size} 个文件。处理结果将另存到 $targetLabel，不覆盖原片。"
        AlertDialog.Builder(this).setTitle("导入处理结果？").setMessage(output.text)
            .setNegativeButton("取消"){_,_->finish()}.setOnCancelListener{finish()}
            .setPositiveButton("导入新文件"){_,_->import(selected,destination)}.show()
    }
    @Suppress("DEPRECATION")
    private fun extract(intent:Intent):List<Uri>{
        require(intent.action==Intent.ACTION_SEND||intent.action==Intent.ACTION_SEND_MULTIPLE)
        require(intent.flags and Intent.FLAG_GRANT_READ_URI_PERMISSION!=0){"发送方未授予所选文件的读取权"}
        val a:List<Uri> = if(intent.action==Intent.ACTION_SEND) listOfNotNull(intent.getParcelableExtra<Uri>(Intent.EXTRA_STREAM))
            else intent.getParcelableArrayListExtra<Uri>(Intent.EXTRA_STREAM)?.toList().orEmpty()
        require(a.size<=12)
        val clip=intent.clipData
        require((clip?.itemCount?:0)<=12)
        val b=if(clip==null) emptyList() else (0 until clip.itemCount).map{requireNotNull(clip.getItemAt(it).uri)}
        if(a.isNotEmpty()&&b.isNotEmpty())require(a.toSet()==b.toSet())
        val xs=(if(a.isEmpty())b else a).distinct();require(xs.size in 1..12)
        return xs.onEach{u->
            require(u.scheme=="content" && !u.authority.isNullOrBlank() && '@' !in u.authority!!)
            val info=packageManager.resolveContentProvider(u.authority!!,0)
            require(info?.applicationInfo?.uid!=Process.myUid() && u.authority!=packageName+".files")
            require(checkUriPermission(u, Process.myPid(),Process.myUid(),Intent.FLAG_GRANT_READ_URI_PERMISSION)==PackageManager.PERMISSION_GRANTED)
        }
    }
    private fun import(uris:List<Uri>,destination:Uri?){
        if(importing)return;importing=true;output.text="正在验证并保存…"
        thread=Thread({
            var success=0
            var budget=CopyRules.MAX_BYTES
            try{
                val pub=PhotoPublisher(this)
                for(uri in uris){
                    if(cancelled.get())break
                    val claimed=contentResolver.getType(uri)?.lowercase(java.util.Locale.ROOT)
                    val ext=when(claimed){"image/jpeg"->"jpg";"image/png"->"png";"image/webp"->"webp";else->throw IOException("只接受 JPEG、PNG 或 WebP 处理结果")}
                    var size:Long?=null;var suggested:String?=null
                    contentResolver.query(uri,arrayOf(OpenableColumns.DISPLAY_NAME,OpenableColumns.SIZE),null,null,null)?.use{c->
                        if(c.moveToFirst()){suggested=c.getString(0);if(!c.isNull(1))size=c.getLong(1).takeIf{it>0}}
                    }
                    val name=suggested?.takeIf{raw->runCatching{CopyRules.name(raw);CopyRules.mime(raw,claimed!!)}.isSuccess}
                        ?:"LensFlow_result_${UUID.randomUUID()}.$ext"
                    require(budget>0 && (size==null||size!!<=budget)){"选中内容过大"}
                    val photo=pub.publish(name,claimed!!,"undated",expectedBytes=size,tree=destination,origin="derivative",cancelled={cancelled.get()},
                        onBytes={count->if(count>budget)throw IOException("批量内容超过容量限制")}){contentResolver.openInputStream(uri)?:throw IOException("没有读取授权")}
                    success++;budget-=photo.bytes
                    runOnUiThread{if(!isDestroyed){savedIds.add(photo.id);output.text="已保存 $success / ${uris.size} 个新文件"}}
                }
                runOnUiThread{if(!isDestroyed){output.text=if(cancelled.get())"已停止。已保存 $success 个文件。" else "已导入 $success 个新文件，原图未修改。";resultsButton.isEnabled=savedIds.isNotEmpty()}}
            }catch(e:Exception){runOnUiThread{if(!isDestroyed){output.text="已保存 $success 个文件，其余未确认。请查看本地相册后再重试。";resultsButton.isEnabled=savedIds.isNotEmpty()}}}
        },"lensflow-import").apply{start()}
    }
    override fun onSaveInstanceState(out:Bundle){out.putBoolean("started",importing);super.onSaveInstanceState(out)}
    override fun onDestroy(){cancelled.set(true);thread?.interrupt();super.onDestroy()}
}
