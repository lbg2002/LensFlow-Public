package dev.lensflow.camera

import java.net.URI
import java.io.*
import org.junit.Assert.*
import org.junit.Test

/** All response data invented for this test; no vendor SDK payloads or sample code. */
class CanonR50ReadProviderTest {
 private val root=CameraAddress.parse("https://192.168.5.7/ccapi")
 private val id="/ccapi/ver100/deviceinformation";private val c="/ccapi/ver120/contents"
 private val s="$c/testcard";private val d="$s/set1"
 private val jpg="$d/test.jpg";private val raw="$d/test.cr3"
 private fun arr(xs:List<String>)=xs.joinToString(",",prefix="{\"path\":[",postfix="]}"){ "\"${it}\"" }
 private fun oneShot()=Wire().apply {
   json("/ccapi","""{"ver100":[{"path":"$id","get":true}],"ver120":[{"path":"$c","get":true}]}""")
   json(id,"""{"productname":"Canon EOS R50","firmwareversion":"1.1.0"}""")
   json(c,arr(listOf(s)));json(s,arr(listOf(d)))
   json("$d?kind=number","""{"contentsnumber":2,"pagenumber":1}""")
   json("$d?kind=list&page=1",arr(listOf(jpg,raw)))
   for(x in listOf(jpg,raw)) {
    json("$x?kind=info","""{"filesize":4,"lastmodifieddate":"synthetic-t1","protect":"enable"}""")
    data[x]=("application/octet-stream" to byteArrayOf(44,55,66,77))
    data["$x?kind=thumbnail"]=("image/jpeg" to byteArrayOf(23,24))
   }
 }
 private class Wire:WifiGetTransport {
   val data=mutableMapOf<String,Pair<String,ByteArray>>();val calls=mutableListOf<String>();var closed=false
   fun json(k:String,v:String){data[k]="application/json" to v.toByteArray()}
   override fun get(url:URI,accept:String,body:(String,Long?,InputStream)->Unit){
    check(!closed);val key=url.rawPath+(url.rawQuery?.let{"?"+it}?:"");calls+=key
    val (mime,b)=data[key]?:throw IOException("fixture: unregistered request");body(mime,b.size.toLong(),b.inputStream())
   }
   override fun close(){closed=true}
 }
 @Test fun imagesUseRealReadPathButOnlyWeakVersionHints(){
   val w=oneShot();val a=CanonR50ReadProvider.open(root,w)
   val cat=a.catalog();assertTrue(cat.complete);assertEquals(2,cat.assets.size)
   for(asset in cat.assets){assertNull(asset.sourceSha256);assertNull(asset.captureId)
    assertArrayEquals(byteArrayOf(23,24),a.thumbnail(asset.ref));val b=ByteArrayOutputStream()
    assertEquals(4L,a.copyOriginal(asset.ref,b).bytes);assertArrayEquals(byteArrayOf(44,55,66,77),b.toByteArray())}
   a.close();assertTrue(w.closed)
 }
 @Test fun realTransportWithSyntheticConnectionReadsRaw() {
   val server=oneShot();val verbs=ArrayList<String>()
   val wire=WifiReadTransport(root,{uri->
      val key=uri.rawPath+(uri.rawQuery?.let{"?"+it}?:"")
      val (mime,body)=server.data[key]?:error("unexpected synthetic request")
      object:java.net.HttpURLConnection(uri.toURL()){
        override fun disconnect(){}
        override fun usingProxy()=false
        override fun connect(){}
        override fun getResponseCode():Int {verbs+=requestMethod;return 200}
        override fun getContentType()=mime
        override fun getHeaderField(n:String?)=if(n.equals("Content-Length",true))body.size.toString() else null
        override fun getInputStream()=body.inputStream()
      }
   },{true})
   CanonR50ReadProvider.open(root,wire).use{a->
      val ref=a.catalog().assets.last().ref;val out=ByteArrayOutputStream()
      assertEquals(4L,a.copyOriginal(ref,out).bytes);assertArrayEquals(byteArrayOf(44,55,66,77),out.toByteArray())
   };assertTrue(verbs.isNotEmpty() && verbs.all{it=="GET"})
 }
 @Test fun wrongModelVersionOrNonReadableDeclarationNeverLists(){
   for(v in listOf("other","old","no-get","unknown-version")){
     val w=oneShot();when(v){
       "other"->w.json(id,"""{"productname":"Canon EOS R50 V","firmwareversion":"1.1.0"}""")
       "old"->w.json(id,"""{"productname":"Canon EOS R50","firmwareversion":"1.0.0"}""")
       "no-get"->w.json("/ccapi",w.data["/ccapi"]!!.second.decodeToString().replace("true","false"))
       else->w.json("/ccapi",w.data["/ccapi"]!!.second.decodeToString().replace("ver120","ver140"))
     }
     assertThrows(Exception::class.java){CanonR50ReadProvider.open(root,w)};assertTrue(w.closed);assertFalse(c in w.calls)
   }
 }
 @Test fun rejectsAlienLinksAndTruncatedPage(){
   for(x in listOf("https://other.invalid/a","$s/../wrong","a/b",jpg)){val w=oneShot()
    w.json("$d?kind=list&page=1",arr(listOf(x)))
    val a=CanonR50ReadProvider.open(root,w);assertThrows(Exception::class.java){a.catalog()};assertTrue(w.closed)
   }
 }
 @Test fun rejectsStaleMetadataAndTruncatedObject(){
   val w=oneShot();val a=CanonR50ReadProvider.open(root,w);val ref=a.catalog().assets.first().ref
   w.data[jpg]="image/jpeg" to byteArrayOf(1,2,3)
   assertThrows(Exception::class.java){a.copyOriginal(ref,ByteArrayOutputStream())}
   w.json("$jpg?kind=info","""{"filesize":4,"lastmodifieddate":"synthetic-t2","protect":"enable"}""")
   assertThrows(Exception::class.java){a.stat(ref)};assertTrue(w.closed)
 }
 @Test fun incrementalPagesKeepAlreadyIssuedRefs(){
   val w=oneShot();val album=CanonR50ReadProvider.open(root,w)
   val pager=album as dev.lensflow.core.PagedCameraCatalog
   val first=pager.nextCatalogPage(1)
   assertTrue(first.hasMore);assertFalse(first.complete);assertEquals(1,first.items.size)
   val ref=first.items.single().ref
   val out=ByteArrayOutputStream();assertEquals(4L,album.copyOriginal(ref,out).bytes)
   val second=pager.nextCatalogPage(1)
   assertFalse(second.hasMore);assertTrue(second.complete);assertEquals(1,second.items.size)
   assertNotNull(album.stat(ref)) // append does not invalidate the first-page reference
   assertEquals(0,pager.nextCatalogPage(1).items.size)
   album.close()
 }
 @Test fun paginationIsOneBasedAndSkipsNonPhotoResources(){
   val w=oneShot();w.json("$d?kind=number","""{"contentsnumber":101,"pagenumber":2}""")
   w.json("$d?kind=list&page=1",arr((1..100).map{"$d/file$it.bin"}))
   w.json("$d?kind=list&page=2",arr(listOf(raw)));val a=CanonR50ReadProvider.open(root,w)
   assertEquals(1,a.catalog().assets.size);assertFalse(w.calls.any{it.contains("page=0")});a.close()
 }
}
