package dev.lensflow.app.ui
import org.junit.Assert.*
import org.junit.Test

class LensUiLogicTest {
    private val jpeg=LensMember("j","DUP.JPG",Format.JPEG,saved=true,verifiedBackup=true,protected=false,deleteAllowed=true)
    private val raw=LensMember("r","DUP.CR3",Format.RAW,protected=false,deleteAllowed=true)
    private val group=LensPhoto("pair","DUP",listOf(jpeg,raw),favorite=true)
    private val other=LensPhoto("single","DUP",listOf(jpeg.copy(id="j2")),origin=LocalOrigin.IMPORT)
    @Test fun savedOnlyIncludesSavedPhysicalMembers(){assertEquals(listOf(group.copy(members=listOf(jpeg)),other),listOf(group,other).filterPhotos(Filter.SAVED,"",false))}
    @Test fun filenamesDoNotDetermineIdentity(){assertEquals(listOf("j2"),selectedMembers(listOf(group,other),setOf("single")).map{it.id})}
    @Test fun queryFindsHiddenPairMember(){assertEquals(listOf(group.copy(members=listOf(raw))),listOf(group,other).filterPhotos(Filter.RAW,"cr3",false))}
    @Test fun originIsExplicit(){assertEquals(listOf(other),listOf(group,other).filterPhotos(Filter.IMPORTS,"",false))}
    @Test fun initialOrderSupportsReversal(){assertEquals(listOf(other,group),listOf(group,other).filterPhotos(Filter.ALL," Dup ",true))}
    @Test fun differentSelectionInvalidatesReview(){val r=DeleteReview("t",Source.CAMERA,listOf(raw),"",true);assertFalse(r.canSubmit(setOf("j"),true))}
    @Test fun uncheckedBackupRiskBlocks(){val r=DeleteReview("t",Source.CAMERA,listOf(jpeg,raw),"",true);assertFalse(r.canSubmit(setOf("j","r"),false));assertTrue(r.canSubmit(setOf("j","r"),true))}
    @Test fun protectionCannotBeOverridden(){for(p in listOf<Boolean?>(true,null)) {val r=DeleteReview("t",Source.CAMERA,listOf(raw.copy(protected=p)),"",true);assertFalse(r.canSubmit(setOf("r"),true))}}
    @Test fun locallyProtectedMetadataNotRequiredForLocalOnly(){val r=DeleteReview("t",Source.LOCAL,listOf(raw.copy(protected=null)),"",true);assertTrue(r.canSubmit(setOf("r"),false))}
    @Test fun refusalAndExpiredReviewCannotBeOverridden(){val r=DeleteReview("t",Source.CAMERA,listOf(raw),"",false);assertFalse(r.canSubmit(setOf("r"),true));assertFalse(r.copy(allowed=true,token="").canSubmit(setOf("r"),true))}
    @Test fun rawReviewCannotSilentlyAddJpeg(){val f=listOf(group).filterPhotos(Filter.RAW,"",false);assertEquals(listOf(raw),selectedMembers(f,setOf("pair")))}
    @Test fun queryAndFilterIntersectOnSameMember(){assertTrue(listOf(group).filterPhotos(Filter.RAW,".JPG",false).isEmpty());assertEquals(listOf(raw),selectedMembers(listOf(group).filterPhotos(Filter.ALL,".CR3",false),setOf("pair")))}
    @Test fun duplicateReceiptMembersAreBlocked(){assertFalse(DeleteReview("t",Source.LOCAL,listOf(jpeg,jpeg),"",true).canSubmit(setOf("j"),true))}
    @Test fun jpegAndUnsavedFiltersRemainMemberScoped(){assertEquals(listOf(jpeg),selectedMembers(listOf(group).filterPhotos(Filter.JPEG,"",false),setOf("pair")));assertEquals(listOf(raw),selectedMembers(listOf(group).filterPhotos(Filter.UNSAVED,"",false),setOf("pair")))}
    @Test fun hidingAfterSubmitCannotCancelThePendingDelete(){assertNull(deleteSheetCloseSignal(true,true));assertSame(LensAction.DismissDelete,deleteSheetCloseSignal(true,false));assertNull(deleteSheetCloseSignal(false,false))}
    @Test fun laterLoadedPairMembersAndRowsNeverExpandFrozenSelection(){val first=snapshotMembers(emptyMap(),listOf(group.copy(members=listOf(jpeg))),setOf("pair"));assertEquals(mapOf("pair" to setOf("j")),snapshotMembers(first,listOf(group,other),setOf("pair")));assertTrue(snapshotMembers(first,listOf(group.copy(members=listOf(raw))),setOf("pair")).isEmpty())}
    @Test fun eightExifOrientationsMapNonSymmetricPixel(){val want=listOf(2f to 1f,8f to 1f,8f to 5f,2f to 5f,1f to 2f,5f to 2f,5f to 8f,1f to 8f);for(e in 1..8)assertEquals(want[e-1],orientedPoint(10f,6f,e,2f,1f))}
    @Test fun allFourCornersStayOnOrientedBounds(){for(e in 1..8){val pts=listOf(0f to 0f,8f to 0f,0f to 6f,8f to 6f).map{orientedPoint(8f,6f,e,it.first,it.second)};val w=if(e>=5)6f else 8f;val h=if(e>=5)8f else 6f;assertEquals(setOf(0f to 0f,w to 0f,0f to h,w to h),pts.toSet())}}
    @Test fun collectionScopeNeverIncludesUnselectedPairOrSameName(){val matches=listOf(group,other).filterPhotos(Filter.PICKS,"",false,collectionIds=setOf("j2","r"));assertEquals(listOf("r","j2"),matches.flatMap{it.members}.map{it.id});assertTrue(listOf(group).filterPhotos(Filter.PICKS,"",false).isEmpty())}
    @Test fun burstFilterOnlyIncludesProvenMembers(){val matches=listOf(group,other).filterPhotos(Filter.BURST,"",false,burstIds=setOf("j"));assertEquals(listOf("j"),matches.flatMap{it.members}.map{it.id});assertTrue(listOf(group).filterPhotos(Filter.BURST,"",false,collectionIds=setOf("j")).isEmpty())}
    @Test fun collectionIsLocalOnlyAndBurstIsNotAConstantFilter(){assertTrue(Filter.PICKS in availableFilters(Source.LOCAL,CameraFamily.CANON_R50));assertFalse(Filter.PICKS in availableFilters(Source.CAMERA,CameraFamily.CANON_R50));assertFalse(Filter.BURST in availableFilters(Source.LOCAL,CameraFamily.CANON_R50))}
    @Test fun tileSamplerCapsDecodedPixelsAndAvoidsOversampling(){assertEquals(1,regionSample(901,201,1.3f));assertEquals(8,regionSample(900,201,.125f));val s=regionSample(8001,7001,1f);assertTrue(((8001+s-1)/s).toLong()*((7001+s-1)/s)<=2_500_000L)}
    @Test fun invertSelectionPreservesHiddenMembersAndFlipsVisibleOnly(){
        val initial=changeVisibleSelection(emptyMap(),listOf(group),setOf("pair"))
        val jpegOnly=listOf(group,other).filterPhotos(Filter.JPEG,"",false)
        val flipped=invertVisibleSelection(initial,jpegOnly)
        assertEquals(setOf("r"),flipped["pair"])
        assertEquals(setOf("j2"),flipped["single"])
    }
    @Test fun unsavedAndSummaryHelpersReflectPhysicalMembers(){
        val unsaved=unsavedPhotoIds(listOf(group,other))
        assertEquals(setOf("pair"),unsaved)
        val summary=listOf(group,other).summarize()
        assertEquals(2,summary.items)
        assertEquals(3,summary.members)
        assertEquals(1,summary.favorites)
    }
    @Test fun quickMetaPillsSurfaceFormatAndResolutionBounded(){
        val rich=group.copy(pixelWidth=6000,pixelHeight=4000,members=listOf(jpeg.copy(bytes=4_200_000L),raw.copy(bytes=24_000_000L)))
        val pills=rich.quickMetaPills()
        assertEquals(listOf("RAW + JPEG","6000×4000","28.2 MB"),pills)
    }
}
