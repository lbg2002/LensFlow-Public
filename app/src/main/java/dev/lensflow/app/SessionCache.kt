package dev.lensflow.app

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import android.content.ContentValues
import android.net.Uri
import dev.lensflow.app.ui.*
import org.json.JSONArray
import org.json.JSONObject

/** Last complete browse snapshot for offline viewing only. Never restores writable/live refs. */
internal class SessionCache(c:Context):SQLiteOpenHelper(c,"lensflow-catalog.db",null,1){
    override fun onCreate(db:SQLiteDatabase){db.execSQL("CREATE TABLE catalog(id TEXT PRIMARY KEY, position INTEGER UNIQUE, item TEXT NOT NULL)") }
    override fun onUpgrade(db:SQLiteDatabase,old:Int,new:Int){throw IllegalStateException("未提供数据迁移")}
    @Synchronized fun save(photos:List<LensPhoto>){
        val db=writableDatabase;db.beginTransaction()
        try{db.delete("catalog",null,null);photos.take(10000).forEachIndexed { index,p->
            val members=JSONArray();p.members.forEach{m->members.put(JSONObject().put("id",m.id).put("n",m.name).put("f",m.format.name).put("b",m.bytes))}
            val v=JSONObject().put("n",p.name).put("d",p.date).put("m",members)
            db.insertOrThrow("catalog",null,ContentValues().apply{put("id",p.id);put("position",index);put("item",v.toString())})
        };db.setTransactionSuccessful()}finally{db.endTransaction()}
    }
    @Synchronized fun read():List<LensPhoto> = readableDatabase.rawQuery("SELECT id,item FROM catalog ORDER BY position LIMIT 10000",null).use{c->buildList{
        while(c.moveToNext()){val j=JSONObject(c.getString(1));val a=j.getJSONArray("m");val members=(0 until a.length()).map{i-> val m=a.getJSONObject(i);LensMember(m.getString("id"),m.getString("n"),Format.valueOf(m.getString("f")),if(m.isNull("b"))null else m.getLong("b"),readable=false)}
        add(LensPhoto(c.getString(0),j.getString("n"),members,date=j.optString("d","日期未知"),previewLabel="离线目录"))}
    }}
}
