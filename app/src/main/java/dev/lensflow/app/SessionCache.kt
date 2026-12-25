package dev.lensflow.app

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import android.content.ContentValues
import android.net.Uri
import dev.lensflow.app.ui.*
import org.json.JSONArray
import org.json.JSONObject

internal data class OfflineCatalogPage(
    val items:List<LensPhoto>, val nextPosition:Int?, val complete:Boolean, val snapshotRevision:Long
)

/** Last complete browse snapshot for offline viewing only. Never restores writable/live refs.
 * All methods must run on the catalog I/O worker. Position uses existing unique SQLite index;
 * no schema migration, no Provider probes, and JSON parsing is bounded to the requested page.
 */
internal class SessionCache(c:Context):SQLiteOpenHelper(c,"lensflow-catalog.db",null,1){
    override fun onCreate(db:SQLiteDatabase){db.execSQL("CREATE TABLE catalog(id TEXT PRIMARY KEY, position INTEGER UNIQUE, item TEXT NOT NULL)") }
    override fun onUpgrade(db:SQLiteDatabase,old:Int,new:Int){throw IllegalStateException("未提供数据迁移")}
    private var revision=0L
    @Synchronized fun save(photos:List<LensPhoto>){
        val db=writableDatabase;db.beginTransaction()
        try{db.delete("catalog",null,null);photos.take(10000).forEachIndexed { index,p->
            val members=JSONArray();p.members.forEach{m->members.put(JSONObject().put("id",m.id).put("n",m.name).put("f",m.format.name).put("b",m.bytes))}
            val v=JSONObject().put("n",p.name).put("d",p.date).put("m",members)
            db.insertOrThrow("catalog",null,ContentValues().apply{put("id",p.id);put("position",index);put("item",v.toString())})
        };db.setTransactionSuccessful()}finally{db.endTransaction()}
        revision++
    }
    private fun row(id:String,item:String):LensPhoto {
        val j=JSONObject(item);val a=j.getJSONArray("m")
        val members=(0 until a.length()).map{i->
            val m=a.getJSONObject(i)
            LensMember(m.getString("id"),m.getString("n"),Format.valueOf(m.getString("f")),if(m.isNull("b"))null else m.getLong("b"),readable=false)
        }
        return LensPhoto(id,j.getString("n"),members,date=j.optString("d","日期未知"),previewLabel="离线目录")
    }
    /** Keyset pagination on position. A save between reads invalidates a previous cursor.
     * A caller continuing a page sequence should pass its first page's snapshotRevision.
     */
    @Synchronized fun readPage(afterPosition:Int=-1,limit:Int=80,expectedRevision:Long?=null):OfflineCatalogPage {
        require(afterPosition in -1..9999 && limit in 1..256)
        check(expectedRevision==null || expectedRevision==revision){"离线目录快照已更新，请从第一页重新读取"}
        val items=ArrayList<LensPhoto>(limit);var last=afterPosition;var more=false
        readableDatabase.rawQuery("SELECT position,id,item FROM catalog WHERE position>? ORDER BY position LIMIT ?",arrayOf(afterPosition.toString(),(limit+1).toString())).use{c->
            while(c.moveToNext()){
                if(items.size==limit){more=true;break}
                last=c.getInt(0);items.add(row(c.getString(1),c.getString(2)))
            }
        }
        return OfflineCatalogPage(items,if(more)last else null,!more,revision)
    }
    /** Legacy compatibility for callers that explicitly need the whole stored snapshot. */
    @Synchronized fun read():List<LensPhoto> = buildList {
        var cursor=-1
        do {
            val page=readPage(cursor,256,revision);addAll(page.items)
            cursor=page.nextPosition?:break
        }while(true)
    }
}
