package dev.lensflow.camera

import dev.lensflow.core.*
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.OutputStream
import java.net.URI
import java.util.Locale
import java.util.UUID
import org.json.JSONObject

/** Original read-only decoder. No vendor code, writable operation or credential flow is included. */
object CanonR50ReadProvider : WifiAlbumProvider {
    override fun open(address:CameraAddress, wire:WifiGetTransport):WifiAlbum {
        try {
            val r=BoundWifiReader(address,wire)
            val cap=r.obj(r.root)
            fun resource(version:String,name:String):URI {
                val arr=cap.optJSONArray(version) ?: bad()
                if(arr.length()>2048) bad()
                val path="/ccapi/$version/$name"
                val found=(0 until arr.length()).mapNotNull { arr.optJSONObject(it) }
                    .filter { it.opt("path")==path && it.opt("get")==true }
                if(found.size!=1) bad()
                return r.resolve(r.root,path)
            }
            val ident=resource("ver100","deviceinformation")
            val files=resource("ver120","contents")
            val info=r.obj(ident)
            if(info.opt("productname") !in setOf("Canon EOS R50","EOS R50")) bad()
            val version=(info.opt("firmwareversion") as? String)?.takeIf{it.matches(Regex("[0-9]{1,3}([.][0-9]{1,3}){2}"))} ?: bad()
            val (major,minor)=version.split('.').map{it.toInt()}
            if(major<1 || (major==1 && minor<1)) bad()
            return Album(r,files)
        } catch(e:Exception){wire.close();throw e}
    }
    private fun bad():Nothing = throw IOException("相机能力或元数据不满足 R50 只读契约")
    private fun BoundWifiReader.obj(u:URI):JSONObject = try {
        JSONObject(json(u).toString(Charsets.UTF_8))
    }catch(e:org.json.JSONException){bad()}
    private fun JSONObject.nonnegative(k:String):Long {
        val v=opt(k);return when(v){is Int->v.toLong();is Long->v;else->bad()}.takeIf{it>=0}?:bad()
    }
    private data class Entry(val link:URI,val a:Asset)
    private class Album(val r:BoundWifiReader,val content:URI):WifiAlbum,PagedCameraCatalog {
        // These random values are session scopes, NOT physical camera/card fingerprints.
        private val epoch=Epoch("r50-wifi",UUID.randomUUID().toString(),UUID.randomUUID().toString())
        @Volatile private var closed=false
        private val index=LinkedHashMap<Ref,Entry>()
        private var scan:Iterator<Entry?>?=null
        private var incomplete=false
        private var finished=false
        private fun live(){if(closed || Thread.currentThread().isInterrupted)throw IOException("相机会话已中止")}
        override fun close(){closed=true;r.close()}
        private fun json(u:URI):JSONObject {live();return r.obj(u)}
        private fun withQuery(u:URI,q:String):URI=r.resolve(u,u.rawPath+"?"+q)
        private fun list(u:URI,parent:URI,max:Int):List<URI> {
            val a=json(u).optJSONArray("path")?:bad()
            if(a.length()>max)bad()
            return (0 until a.length()).map { idx->
                val v=a.opt(idx) as? String?:bad()
                val expected=parent.rawPath+"/"
                if(!v.startsWith(expected))bad()
                val tail=v.substring(expected.length)
                if(!tail.matches(Regex("[A-Za-z0-9_. -]{1,180}")) || tail in setOf(".","..") || ' ' in tail)bad()
                r.resolve(parent,v)
            }.also{if(it.distinct().size!=it.size)bad()}
        }
        private fun meta(u:URI,ref:Ref,kind:Kind):Asset{
            val j=json(withQuery(u,"kind=info"))
            val size=j.nonnegative("filesize"); if(size<=0)bad()
            val stamp=(j.opt("lastmodifieddate") as? String)?.takeIf{it.length in 1..96 && it.none(Char::isISOControl)}?:bad()
            val p=when(j.opt("protect")){"enable"->Protection.YES;"disable"->Protection.NO;else->Protection.UNKNOWN}
            // Only a weak, observed version hint; identical-size, identical-time replacements are not detectable.
            return Asset(ref,u.rawPath.substringAfterLast('/'),kind,"observed:$size:$stamp",size,protection=p,
                weakIdentityHint=weakMediaHint("canon-ccapi",u.rawPath,size.toString(),stamp))
        }
        /** Existing documented one-based page endpoints. Lazy iterator pauses between UI requests. */
        private fun entries():Sequence<Entry?> = sequence {
            var directories=0;var pageReads=0;var accepted=0
            scan@ for(st in list(content,content,16))for(d in list(st,st,1024)){
                live()
                if(++directories>512){incomplete=true;break@scan}
                val total=json(withQuery(d,"kind=number"))
                val n=total.nonnegative("contentsnumber");val pages=total.nonnegative("pagenumber")
                if(n>1_000_000 || pages>10_000 || (n>0 && pages!=(n+99)/100) || (n==0L && pages !in 0..1))bad()
                if(n==0L){yield(null);continue}
                val seen=HashSet<URI>();var count=0L
                for(i in 1..pages.toInt()){
                    if(++pageReads>128){incomplete=true;break@scan}
                    val files=list(withQuery(d,"kind=list&page=$i"),d,100)
                    if(files.isEmpty())bad()
                    for(u in files){
                        live()
                        if(!seen.add(u))bad();count++
                        val ext=u.rawPath.substringAfterLast('.', "").lowercase(Locale.ROOT)
                        val kind=when(ext){"jpg","jpeg"->Kind.JPEG;"cr3"->Kind.RAW;else->{yield(null);continue}}
                        if(accepted>=CameraLimits.MAX_ASSETS){incomplete=true;break@scan}
                        val ref=Ref(epoch,st.rawPath,d.rawPath,UUID.randomUUID().toString())
                        val asset=meta(u,ref,kind);accepted++
                        yield(Entry(u,asset))
                    }
                }
                if(count!=n)bad()
            }
        }
        @Synchronized override fun nextCatalogPage(limit:Int):CameraCatalogPage{
            require(limit in 1..128);live()
            if(finished)return CameraCatalogPage(emptyList(),false,!incomplete)
            val iter=scan?:entries().iterator().also{scan=it}
            try{
                val result=ArrayList<Asset>(limit)
                var steps=0
                while(result.size<limit && steps<limit*4 && iter.hasNext()){
                    steps++
                    val e=iter.next()?:continue
                    check(index.put(e.a.ref,e)==null)
                    result+=e.a
                }
                val more=iter.hasNext()
                live()
                if(!more){finished=true;scan=null}
                return CameraCatalogPage(result,more,!more&&!incomplete)
            }catch(e:Exception){close();throw e}
        }
        @Synchronized override fun catalog(onBatch:(List<Asset>)->Unit):WifiCatalog {
            live()
            // Legacy full-scan client retains its previous 1,000-row request budget; callers
            // needing more explicitly use nextCatalogPage. Reset invalidates all prior refs.
            index.clear();scan=null;incomplete=false;finished=false
            while(index.size<1000){
                val page=nextCatalogPage(minOf(64,1000-index.size))
                if(page.items.isNotEmpty())onBatch(page.items)
                if(!page.hasMore)return WifiCatalog(index.values.map{it.a},page.complete)
            }
            return WifiCatalog(index.values.map{it.a},false)
        }
        private fun entry(ref:Ref):Entry {live();return index[ref]?:throw IOException("所选对象不是当前目录的成员")}
        @Synchronized override fun stat(ref:Ref):Asset? {
            val e=entry(ref);val fresh=meta(e.link,ref,e.a.kind)
            if(fresh!=e.a){close();throw IOException("文件属性已变化，需重新连接")}
            return fresh
        }
        @Synchronized override fun thumbnail(ref:Ref):ByteArray? {
            val a=stat(ref)?:bad();val b=ByteArrayOutputStream()
            r.bytes(withQuery(entry(ref).link,"kind=thumbnail"),"image/jpeg",b,CameraLimits.MAX_THUMB.toLong())
            if(stat(ref)!=a)bad()
            return b.toByteArray()
        }
        @Synchronized override fun copyOriginal(ref:Ref,out:OutputStream):ReadReceipt {
            val a=stat(ref)?:bad();val expected=a.bytes?:bad()
            if(expected>CameraLimits.MAX_IMPORT)throw IOException("原图超过传输上限")
            val mime=if(a.kind==Kind.JPEG)"image/jpeg, application/octet-stream" else "image/x-canon-cr3, application/octet-stream"
            val amount=r.bytes(entry(ref).link,mime,out,CameraLimits.MAX_IMPORT,expected)
            if(amount!=expected || stat(ref)!=a)bad()
            return ReadReceipt(amount,true)
        }
    }
}
