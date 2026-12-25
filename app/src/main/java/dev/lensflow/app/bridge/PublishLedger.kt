package dev.lensflow.app.bridge

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import org.json.JSONObject
import java.io.File

/** Embedded SQLite, one row per physical file operation. Indexed durable receipts instead of
 * reopening thousands of small JSON files on each album load. No daemon or network service. */
internal class PublishLedger private constructor(c:Context):SQLiteOpenHelper(c,
    File(c.noBackupFilesDir,"lensflow-publish-v1.db").absolutePath,null,1) {
    override fun onCreate(db:SQLiteDatabase){
        db.execSQL("CREATE TABLE job (id TEXT PRIMARY KEY NOT NULL, state TEXT NOT NULL, created INTEGER NOT NULL, payload TEXT NOT NULL)")
        db.execSQL("CREATE INDEX job_state_created ON job(state,created DESC,id DESC)")
    }
    override fun onUpgrade(db:SQLiteDatabase,oldVersion:Int,newVersion:Int){error("不支持的保存记录版本；未删除旧数据")}
    private val revision=java.util.concurrent.atomic.AtomicLong()
    fun snapshotRevision():Long=revision.get()
    fun claim(j:JSONObject):Boolean{
        val state="RESERVED";j.put("state",state)
        val v=ContentValues().apply{put("id",j.getString("id"));put("created",j.getLong("created"));put("state",state);put("payload",j.toString())}
        return (writableDatabase.insertWithOnConflict("job",null,v,SQLiteDatabase.CONFLICT_IGNORE)!=-1L).also{if(it)revision.incrementAndGet()}
    }
    fun put(j:JSONObject,state:String){
        j.put("state",state)
        val v=ContentValues().apply{
            put("id",j.getString("id"));put("created",j.getLong("created"));put("state",state);put("payload",j.toString())
        }
        check(writableDatabase.insertWithOnConflict("job",null,v,SQLiteDatabase.CONFLICT_REPLACE)!=-1L){"任务保存失败"}
        revision.incrementAndGet()
    }
    fun get(id:String)=query("id=?",arrayOf(id),"1").firstOrNull()
    fun finished():List<JSONObject> = query("state=?",arrayOf("PUBLISHED"),null)
    fun unfinished():List<JSONObject> = query("state NOT IN (?,?)",arrayOf("PUBLISHED","FAILED"),null)
    fun page(before:PublishCursor?,limit:Int):List<JSONObject>{
        require(limit in 1..250)
        return if(before==null) query("state=?",arrayOf("PUBLISHED"),limit.toString())
            else query("state=? AND (created<? OR (created=? AND id<?))",arrayOf("PUBLISHED",before.created.toString(),before.created.toString(),before.id),limit.toString())
    }
    private fun query(where:String,args:Array<String>,limit:String?):List<JSONObject>{
        val out=ArrayList<JSONObject>()
        readableDatabase.query("job",arrayOf("payload"),where,args,null,null,"created DESC,id DESC",limit).use{c->
            while(c.moveToNext())out+=JSONObject(c.getString(0))
        };return out
    }
    companion object{ @Volatile private var instance:PublishLedger?=null
        fun open(c:Context):PublishLedger = instance?:synchronized(this){instance?:PublishLedger(c.applicationContext).also {instance=it}}
    }
}
data class PublishCursor(val created:Long,val id:String)
data class PublishedPage(val items:List<PublishedPhoto>,val next:PublishCursor?)
