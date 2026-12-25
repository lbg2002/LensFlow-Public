package dev.lensflow.core

import org.junit.Test
import org.junit.Assert.*
class GalleryIndexTest {
    private val e=Epoch("rig","session","card")
    private fun a(n:Int,kind:Kind,time:Long?=n.toLong(),capture:String?=null,stem:String="IMG$n",dir:String="DCIM",epoch:Epoch=e)=
        Asset(Ref(epoch,"SD",dir,"$kind-$n"),stem+if(kind==Kind.RAW)".cr3" else ".jpg",kind,"r1",capturedAtMs=time,captureId=capture)
    @Test fun incrementalEqualsAuthoritativePairingWithAmbiguityAndUpdates(){
        val input=List(700){ i->a(i,if(i%2==0)Kind.JPEG else Kind.RAW,
            time=(i/2).toLong(),capture=if(i%31==0)null else "g${i/2}",stem="S${i/2}",dir="D${i/100}") }
        val idx=GalleryIndex();val map=LinkedHashMap<Ref,Asset>()
        for(page in input.chunked(19)){
            page.forEach{map[it.ref]=it};idx.upsert(page)
            assertEquals(pairAssets(map.values.toList()).sortedByDescending{it.members.first().capturedAtMs?:0},idx.shots())
        }
        val u=input[2].copy(revision="r2",captureId=null,name="new.jpg")
        map[u.ref]=u;val delta=idx.upsert(listOf(u))
        assertTrue(delta.removedShots.any{it.members.any{m->m.ref==u.ref&&m.revision=="r1"}})
        assertEquals(pairAssets(map.values.toList()).sortedByDescending{it.members.first().capturedAtMs?:0},idx.shots())
        assertEquals(0,idx.upsert(listOf(u)).repairedPhysicalRows)
    }
    @Test fun lateConflictUnpairsKnownMembersAndDoesNotAutoPairWeakStem(){
        val idx=GalleryIndex();val jpg=a(1,Kind.JPEG,3,"cap","X");val raw=a(2,Kind.RAW,3,"cap","X")
        idx.upsert(listOf(jpg));idx.upsert(listOf(raw));assertEquals(2,idx.shots().single().members.size)
        val third=a(3,Kind.JPEG,3,"cap","Y")
        val change=idx.upsert(listOf(third))
        assertEquals(1,change.removedShots.size);assertEquals(3,change.changed.size)
        assertTrue(idx.shots().all{it.members.size==1})
        val weak1=a(4,Kind.JPEG,5,null,"W");val weak2=a(5,Kind.RAW,5,null,"W")
        idx.upsert(listOf(weak1,weak2));assertTrue(idx.shots().all{it.members.size==1})
    }
    @Test fun authoritativeRemovalAndMixedScopeProtection(){
        val idx=GalleryIndex();val x=a(1,Kind.JPEG);val y=a(2,Kind.RAW)
        idx.upsert(listOf(x,y));idx.upsert(listOf(x));assertEquals(2,idx.physicalCount())
        val d=idx.replaceAll(listOf(x));assertEquals(setOf(y.ref),d.removed);assertEquals(1,idx.physicalCount())
        assertThrows(IllegalArgumentException::class.java){idx.upsert(listOf(x.copy(ref=x.ref.copy(epoch=e.copy(session="other")))))}
        idx.clear();idx.upsert(listOf(x.copy(ref=x.ref.copy(epoch=e.copy(session="other")))))
        assertEquals(1,idx.physicalCount())
    }
    @Test fun filteredWindowReusesPairsAndNeverExpandsSibling(){
        val x=a(1,Kind.JPEG,8,"cap");val y=a(2,Kind.RAW,8,"cap")
        val idx=GalleryIndex();idx.upsert(listOf(x,y))
        val w=idx.window(CatalogQuery(kind=Kind.RAW,savedOnly=true),saved=setOf(x.ref),complete=false)
        assertEquals(0,w.size)
        val p=idx.window(CatalogQuery(kind=Kind.RAW,savedOnly=true),saved=setOf(y.ref),complete=false).page()
        assertEquals(listOf(y),p.items.single().members);assertFalse(p.indexComplete)
    }
}
