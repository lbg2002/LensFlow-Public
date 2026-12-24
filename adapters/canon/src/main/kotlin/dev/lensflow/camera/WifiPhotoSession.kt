package dev.lensflow.camera

import dev.lensflow.core.*
import java.io.*
import java.net.URI
import java.util.UUID

/** Normalized, codec-independent values, NOT Canon field names or R50 capabilities. */
enum class ReadFeature { CATALOG, METADATA, THUMBNAIL, ORIGINAL }
data class WifiDiscovery(val identity:String,val snapshot:String,val capabilities:Set<ReadFeature>,val first:String)
data class WifiItem(val key:String,val name:String,val kind:Kind,val revision:String,val bytes:Long?,
    val info:String,val original:String?,val thumbnail:String?,val folder:String="",val captureMs:Long?=null)
data class WifiPage(val identity:String,val snapshot:String,val items:List<WifiItem>,val next:String?)
data class WifiMeta(val identity:String,val snapshot:String,val item:WifiItem)
interface WifiReadProfile {
    /** Version/model compatibility and required-field checks belong to the explicitly compiled and approved codec. */
    fun discover(bytes:ByteArray):WifiDiscovery
    fun page(bytes:ByteArray):WifiPage
    fun metadata(bytes:ByteArray):WifiMeta
}
interface WifiGetTransport:Closeable {
    /** Single HTTPS GET. Receiver consumes response before return. Nothing is published here. */
    fun get(url:URI,accept:String,body:(mime:String,length:Long?,stream:InputStream)->Unit)
}
data class WifiCatalog(val assets:List<Asset>,val complete:Boolean)

class WifiPhotoSession private constructor(private val root:URI, private val wire:WifiGetTransport,
    private val profile:WifiReadProfile,private val d:WifiDiscovery):WifiAlbum {
    @Volatile private var closed=false
    private val epoch=Epoch("wifi",UUID.randomUUID().toString(),UUID.randomUUID().toString())
    private data class Entry(val asset:Asset,val item:WifiItem)
    private var entries=emptyMap<Ref,Entry>()
    private fun live(){check(!closed && !Thread.currentThread().isInterrupted){"会话已失效"}}
    private fun generation(id:String,snapshot:String){if(id!=d.identity || snapshot!=d.snapshot){close();throw IOException("相机或目录已变更，请重新连接")}}
    override fun close(){closed=true;wire.close()}
    private fun readDoc(u:URI):ByteArray{live();return doc(wire,u){live()}}
    /** Old refs become invalid even on failed refresh. No partial page is published as a complete catalog. */
    @Synchronized override fun catalog(onBatch:(List<Asset>)->Unit):WifiCatalog{
        live();entries=emptyMap()
        val nextEntries=LinkedHashMap<Ref,Entry>();val seen=HashSet<URI>();val keys=HashSet<String>()
        var target:URI?=resolve(root,root,d.first)
        try{
            while(target!=null){
                live();val here=target;require(seen.size<256 && seen.add(here)){"分页循环或页数超限"}
                val p=profile.page(readDoc(here));generation(p.identity,p.snapshot);require(p.items.size<=512)
                val batch=p.items.map{item->
                    require(nextEntries.size<10000 && keys.add(item.key));validItem(item)
                    val normalized=item.copy(info=resolve(root,here,item.info).toASCIIString(),
                        original=item.original?.let{resolve(root,here,it).toASCIIString()},thumbnail=item.thumbnail?.let{resolve(root,here,it).toASCIIString()})
                    val ref=Ref(epoch,"scope",item.folder,UUID.randomUUID().toString())
                    val asset=Asset(ref,item.name,item.kind,item.revision,item.bytes,item.captureMs,protection=Protection.UNKNOWN)
                    nextEntries[ref]=Entry(asset,normalized);asset
                }
                if(batch.isNotEmpty())onBatch(batch)
                target=p.next?.let{resolve(root,here,it)}
            }
            live();entries=nextEntries;return WifiCatalog(nextEntries.values.map{it.asset},true)
        }catch(e:Exception){close();throw e}
    }
    private fun validItem(i:WifiItem){require(i.key.length in 1..256 && i.name.length in 1..160 && !i.name.any{it<' '||it=='/'||it=='\\'} &&
        i.revision.length in 1..256&&i.folder.length<=256 && (i.bytes==null || i.bytes in 1..CameraLimits.MAX_IMPORT))}
    private fun entry(ref:Ref)=entries[ref]?:throw IOException("对象不属于当前目录")
    @Synchronized override fun stat(ref:Ref):Asset?{
        live();val e=entry(ref);val m=profile.metadata(readDoc(URI(e.item.info)));generation(m.identity,m.snapshot)
        val a=e.item;val b=m.item;validItem(b)
        val at=URI(a.info);val same=a.key==b.key && a.name==b.name && a.revision==b.revision && a.bytes==b.bytes && a.kind==b.kind && a.folder==b.folder &&
            resolve(root,at,b.info).toASCIIString()==a.info && b.original?.let{resolve(root,at,it).toASCIIString()}==a.original && b.thumbnail?.let{resolve(root,at,it).toASCIIString()}==a.thumbnail
        if(!same){close();throw IOException("相机对象已变化，请重新连接")};return e.asset
    }
    @Synchronized override fun thumbnail(ref:Ref):ByteArray?{
        val a=stat(ref)?:throw IOException("相机对象已变化");if(ReadFeature.THUMBNAIL !in d.capabilities)return null
        val u=entry(a.ref).item.thumbnail?:return null
        val sink=ByteArrayOutputStream()
        wire.get(URI(u),"image/jpeg"){mime,n,input->require(mime=="image/jpeg");pump(input,sink,CameraLimits.MAX_THUMB.toLong(),n){live()}}
        require(stat(ref)==a){"缩略图读取期间对象发生变化"};return sink.toByteArray()
    }
    @Synchronized override fun copyOriginal(ref:Ref,out:OutputStream):ReadReceipt{
        live();require(ReadFeature.ORIGINAL in d.capabilities){"设备未声明原件读取"}
        val a=stat(ref)?:throw IOException("相机对象已变化");val u=entry(ref).item.original?:throw IOException("无原件资源")
        require(a.kind!=Kind.OTHER)
        val types=if(a.kind==Kind.JPEG)setOf("image/jpeg","application/octet-stream") else setOf("image/x-canon-cr3","application/octet-stream")
        var count:Long?=null
        wire.get(URI(u),types.joinToString(", ")){mime,n,input->
            require(mime in types);require(a.bytes==null || n==null || a.bytes==n)
            val expected=a.bytes?:n?:throw IOException("原件长度无法证实")
            count=pump(input,out,CameraLimits.MAX_IMPORT,expected){live()}
        }
        require(count!=null && stat(ref)==a){"读取期间对象发生变化"};return ReadReceipt(requireNotNull(count),true)
    }
    companion object{
        fun open(address:CameraAddress,wire:WifiGetTransport,profile:WifiReadProfile):WifiPhotoSession{
            try{val root=address.uri;require(root.scheme=="https");val d=profile.discover(doc(wire,root){})
                require(d.identity.length in 1..256 && d.snapshot.length in 1..256 && setOf(ReadFeature.CATALOG,ReadFeature.METADATA).all{it in d.capabilities})
                resolve(root,root,d.first);return WifiPhotoSession(root,wire,profile,d.copy(capabilities=d.capabilities.toSet()))
            }catch(e:Exception){wire.close();throw e}
        }
        /** Resource references are data from the approved codec, not templates. Conservative subset, no ambiguity. */
        internal fun resolve(root:URI,here:URI,link:String):URI{
            require(link.length in 1..2048 && link.all{it.code in 33..126} && !link.startsWith("//") && '%' !in link && '\\' !in link)
            val raw=URI(link);require(raw.rawPath.orEmpty().split('/').none{it=="."||it==".."})
            val dest=here.resolve(raw)
            require(dest.scheme=="https" && dest.host==root.host && (if(dest.port<0)443 else dest.port)==(if(root.port<0)443 else root.port) &&
                dest.rawUserInfo==null && dest.rawFragment==null && !dest.rawPath.orEmpty().contains("//"))
            val base=root.path.trimEnd('/');require(dest.path==base||dest.path.startsWith("$base/"))
            return dest.normalize()
        }
        private fun doc(wire:WifiGetTransport,u:URI,live:()->Unit):ByteArray{
            val b=ByteArrayOutputStream();wire.get(u,"application/json"){mime,n,input->
                require(mime=="application/json");pump(input,b,CameraLimits.CAPABILITY_BYTES.toLong(),n,live)
            };return b.toByteArray()
        }
        private fun pump(i:InputStream,o:OutputStream,max:Long,expected:Long?,live:()->Unit):Long{
            require(expected==null||expected in 1..max);var total=0L;val buf=ByteArray(32*1024)
            while(true){live();val n=i.read(buf);if(n<0)break;require(n>0 && n<=(expected?:max)-total);o.write(buf,0,n);total+=n}
            live();require(total>0&&(expected==null||total==expected));return total
        }
    }
}
