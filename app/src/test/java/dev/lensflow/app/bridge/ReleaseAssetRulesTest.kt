package dev.lensflow.app.bridge
import org.junit.Test
import org.junit.Assert.*
import java.io.*
import java.security.MessageDigest

class ReleaseAssetRulesTest {
    private val body="signed candidate bytes".toByteArray()
    private val hash=MessageDigest.getInstance("SHA-256").digest(body).joinToString(""){"%02x".format(it.toInt() and 255)}
    private val uri=ReleaseAssetRules.PAGE+"/download/v0.3.2/LensFlow-Public-0.3.2.apk"
    private fun asset(url:String=uri,digest:String="sha256:$hash",name:String="LensFlow-Public-0.3.2.apk",size:Long=body.size.toLong())=
        ReleaseAssetRules.asset("v0.3.2",name,url,size,digest)
    @Test fun exactOfficialFilenameAndPath(){
        assertNotNull(asset())
        for(url in listOf(uri.replace("github.com","github.com.evil.org"),uri.replace("/lbg2002/","/other/"),uri.replace("v0.3.2","v0.3.1"),uri+"?x=1",uri.replace("https:","http:"),uri.replace("LensFlow-Public","LensFlow")))assertNull(asset(url))
        assertNull(asset(name="LensFlow-private.apk"));assertNull(asset(digest=""));assertNull(asset(size=Long.MAX_VALUE))
    }
    @Test fun bothAssetsSelectOnlyInstalledEdition(){
        val fullName="LensFlow-Full-0.3.2-ARM64.apk"
        val full=ReleaseAssetRules.asset("v0.3.2",fullName,ReleaseAssetRules.PAGE+"/download/v0.3.2/"+fullName,body.size.toLong(),"sha256:$hash",ReleaseEdition.FULL)!!
        val pub=asset()!!
        val editions=listOf(pub,full)
        assertEquals(ReleaseEdition.FULL,ReleaseAssetRules.edition(true,"dev.lensflow.app.preview.compact.ace.sdk"))
        assertEquals(ReleaseEdition.PUBLIC,ReleaseAssetRules.edition(false,"dev.lensflow.app.community.preview"))
        assertNull(ReleaseAssetRules.edition(false,"dev.lensflow.app.preview.compact.ace.sdk"))
        assertNull(ReleaseAssetRules.edition(true,"dev.lensflow.app.community.preview"))
        assertEquals(pub,ReleaseAssetRules.select(editions,ReleaseEdition.PUBLIC))
        assertEquals(full,ReleaseAssetRules.select(editions,ReleaseEdition.FULL))
        assertNull(ReleaseAssetRules.select(editions,null))
        assertNull(ReleaseAssetRules.select(listOf(pub),ReleaseEdition.FULL))
        assertNull(ReleaseAssetRules.select(listOf(full),ReleaseEdition.PUBLIC))
        assertNull(ReleaseAssetRules.select(listOf(full,full),ReleaseEdition.FULL))
        assertFalse(ReleaseAssetRules.validFor(pub.copy(edition=ReleaseEdition.FULL),ReleaseEdition.FULL))
        assertFalse(ReleaseAssetRules.validFor(full.copy(edition=ReleaseEdition.PUBLIC),ReleaseEdition.PUBLIC))
        assertNull(ReleaseAssetRules.asset("v0.3.2",fullName,uri,body.size.toLong(),"sha256:$hash",ReleaseEdition.FULL))
    }
    @Test fun redirectAllowsOnlyExactHttpsCdn(){
        assertNotNull(ReleaseAssetRules.redirect("https://release-assets.githubusercontent.com/path?sig=opaque"))
        assertNotNull(ReleaseAssetRules.redirect("https://objects.githubusercontent.com/path?sig=opaque"))
        for(url in listOf("http://release-assets.githubusercontent.com/path","https://release-assets.githubusercontent.com.evil/path","https://evil@release-assets.githubusercontent.com/path","https://objects.githubusercontent.com:8443/path","https://objects.githubusercontent.com/path#frag","https://127.0.0.1/path","//objects.githubusercontent.com/path","https://github.com/other"))assertNull(ReleaseAssetRules.redirect(url))
    }
    @Test fun digestAndLengthMustMatch(){
        val a=asset()!!;val out=ByteArrayOutputStream()
        ReleaseAssetRules.copyExact(ByteArrayInputStream(body),out,a,{false},{})
        assertArrayEquals(body,out.toByteArray())
        for(b in listOf(body.copyOf(body.size-1),body.copyOf(body.size+1),body.copyOf().also{it[0]=0})){
            try{ReleaseAssetRules.copyExact(ByteArrayInputStream(b),ByteArrayOutputStream(),a,{false},{});fail("invalid payload")}catch(_:IllegalArgumentException){}
        }
    }
    @Test fun cancelledOrExpiredDownloadCannotComplete(){
        val a=asset()!!
        try{ReleaseAssetRules.copyExact(ByteArrayInputStream(body),ByteArrayOutputStream(),a,{true},{});fail("cancel ignored")}catch(_:InterruptedIOException){}
        var t=-181_000_000_000L
        try{ReleaseAssetRules.copyExact(ByteArrayInputStream(body),ByteArrayOutputStream(),a,{false},{}){t+=181_000_000_000L;t};fail("deadline ignored")}catch(_:IllegalArgumentException){}
    }
}
