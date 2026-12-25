package dev.lensflow.core

import java.io.InputStream
import java.security.MessageDigest
import java.util.Locale
import java.util.UUID

data class CatalogQuery(val text:String="",val kind:Kind?=null,val ascending:Boolean=false,
                        val favoritesOnly:Boolean=false,val savedOnly:Boolean=false)
class PageMark internal constructor(internal val id:UUID,internal val offset:Int)
data class ShotPage(val items:List<Shot>,val next:PageMark?,val indexComplete:Boolean)

/** Immutable bounded paging cursor. Build a fresh window on filter/scan change, off the UI thread.
 * Partial indexes explicitly report incomplete; a camera adapter may emit incremental windows.
 * The persistent SQLite index remains the authority for installed Android use. */
class CatalogWindow private constructor(private val ordered:List<Shot>,private val complete:Boolean){
    private val id=UUID.randomUUID()
    val size:Int get()=ordered.size
    fun page(token:PageMark?=null,limit:Int=64):ShotPage{
        require(limit in 1..256 && (token==null || token.id==id))
        val from=token?.offset?:0
        require(from in 0..ordered.size)
        val to=from+minOf(limit,ordered.size-from)
        return ShotPage(ordered.subList(from,to).toList(),if(to<ordered.size) PageMark(id,to) else null,complete)
    }
    companion object {
        fun create(assets:List<Asset>,query:CatalogQuery=CatalogQuery(),favorites:Set<Ref> = emptySet(),
                   saved:Set<Ref> = emptySet(),complete:Boolean=true):CatalogWindow =
            fromShots(pairAssets(assets),query,favorites,saved,complete)

        /** Filtering a known paired presentation does not repeat the physical pairing pass.
         * Caller supplies an immutable same-generation GalleryIndex snapshot on a worker. */
        fun fromShots(shots:List<Shot>,query:CatalogQuery=CatalogQuery(),favorites:Set<Ref> = emptySet(),
                      saved:Set<Ref> = emptySet(),complete:Boolean=true):CatalogWindow {
            val term=query.text.trim().lowercase(Locale.ROOT)
            val filtered=shots.mapNotNull{g->
                // At least one physical member must satisfy every active filter; no unrelated sibling
                // can turn a JPEG-only download into a supposedly saved RAW match.
                val visible=g.members.filter{a->(query.kind==null || a.kind==query.kind) &&
                    (!query.favoritesOnly || a.ref in favorites) && (!query.savedOnly || a.ref in saved) &&
                    (term.isEmpty() || a.name.lowercase(Locale.ROOT).contains(term))}
                if(visible.isEmpty())null else Shot(visible) // never expose a filtered-out sibling to bulk deletion
            }
            fun date(s:Shot)=s.members.firstNotNullOfOrNull{it.capturedAtMs}
            val dates=Comparator<Shot>{a,b->
                val x=date(a);val y=date(b)
                when {x==null && y==null -> 0;x==null->1;y==null->-1
                    query.ascending->x.compareTo(y);else->y.compareTo(x)}
            }
            val comparator=dates.thenBy { it.members[0].ref.epoch.cameraId }
                    .thenBy { it.members[0].ref.epoch.session }.thenBy { it.members[0].ref.epoch.card }
                    .thenBy { it.members[0].ref.storage }.thenBy { it.members[0].ref.folder }
                    .thenBy { it.members[0].ref.locator }
            return CatalogWindow(filtered.sortedWith(comparator),complete)
        }
    }
}

data class BackupRecord(val ref:Ref,val revision:String,val bytes:Long,val digestSha256:String,
                        val original:Boolean,val proof:Proof)
enum class BackupState { NO_MATCH, LOCALLY_SAVED, INDEPENDENTLY_VERIFIED }

/** Reopen the actual public original just before reuse or presenting a backup as verified.
 * No metadata-only deduplication and no hash-based deletion API. Failed reads never imply deletion. */
object BackupVerifier {
    fun check(asset:Asset,record:BackupRecord,open:()->InputStream):BackupState {
        if(!record.original || asset.ref!=record.ref || asset.revision!=record.revision ||
            record.bytes<0 || (asset.bytes!=null && asset.bytes!=record.bytes) ||
            (asset.sourceSha256!=null && !asset.sourceSha256.equals(record.digestSha256,true)))
            return BackupState.NO_MATCH
        return try {
            var n=0L;val md=MessageDigest.getInstance("SHA-256");val buf=ByteArray(128*1024)
            open().use { input ->
                while(true){val r=input.read(buf);if(r<0) break
                    if(r==0 || r.toLong()>record.bytes-n)return BackupState.NO_MATCH
                    md.update(buf,0,r);n+=r}
            }
            if(n!=record.bytes || !md.digest().hex().equals(record.digestSha256,true)) BackupState.NO_MATCH
            else if(record.proof==Proof.SOURCE_MATCH) BackupState.INDEPENDENTLY_VERIFIED else BackupState.LOCALLY_SAVED
        }catch(_:Exception){BackupState.NO_MATCH}
    }
}
