package dev.lensflow.app.ui

import org.junit.Assert.*
import org.junit.Test

class AceUiContractTest {
    private val jpeg=LensMember("a","IMG_01.JPG",Format.JPEG)
    private val raw=LensMember("b","IMG_01.DNG",Format.RAW)
    private val mp4=LensMember("c","VID_01.MP4",Format.VIDEO,bytes=5_368_709_120)
    private val frame=LensPhoto("p","IMG_01",listOf(jpeg,raw))
    private val clip=LensPhoto("v","VID_01",listOf(mp4),proxyAvailable=true)

    @Test fun photoAndVideoFiltersDoNotInventProxyFiles(){
        val all=listOf(frame,clip)
        assertEquals(listOf(frame),all.filterPhotos(Filter.PHOTOS,"",false))
        assertEquals(listOf(clip),all.filterPhotos(Filter.VIDEOS,"",false))
        assertTrue(all.filterPhotos(Filter.VIDEOS,".lrv",false).isEmpty())
        assertEquals(listOf("c"),selectedMembers(all.filterPhotos(Filter.VIDEOS,"",false),setOf("v")).map{it.id})
    }
    @Test fun previewActionsRequireActualReadableMembers(){
        assertEquals(listOf(true,false),videoActions(clip))
        assertEquals(listOf(false),videoActions(clip.copy(proxyAvailable=false)))
        assertEquals("MOV · LRV", clip.copy(members=listOf(mp4.copy(name="my_clip.mov"))).videoBadge())
        assertEquals("MP4",clip.copy(proxyAvailable=false).videoBadge())
        assertTrue(videoActions(frame).isEmpty())
        assertTrue(videoActions(clip.copy(members=listOf(mp4.copy(readable=false)))).isEmpty())
    }
    @Test fun folderIsNotAnOnlineCamera(){
        val s=LensScreenState(cameraFamily=CameraFamily.INSTA_ACE_PRO)
        assertFalse(s.sourceReadable())
        assertFalse(s.copy(connection=LensConnection(online=true)).sourceReadable())
        assertTrue(s.copy(aceFolderLabel="Camera01").sourceReadable())
        assertFalse(s.copy(cameraFamily=CameraFamily.CANON_R50,aceFolderLabel="Camera01").sourceReadable())
    }
    @Test fun aceFolderAllowsImageReadsWithoutWirelessButNeverDecodesAVideoAsAStill(){
        val state=LensScreenState(cameraFamily=CameraFamily.INSTA_ACE_PRO,aceFolderLabel="DCIM")
        assertTrue(state.mayRequestImage(Source.CAMERA,frame))
        assertFalse(state.mayRequestImage(Source.CAMERA,clip))
        assertFalse(state.mayRequestImage(Source.LOCAL,frame))
        assertFalse(state.copy(aceFolderLabel=null).mayRequestImage(Source.CAMERA,frame))
        assertFalse(state.copy(connection=LensConnection(demo=true)).mayRequestImage(Source.CAMERA,frame))
    }
    @Test fun wifiRequiresCompiledSourceAndEstablishedConnection(){
        val state=LensScreenState(cameraFamily=CameraFamily.INSTA_ACE_PRO,aceSdkAvailable=true)
        assertFalse(state.sourceReadable())
        val online=state.copy(connection=LensConnection(online=true))
        assertTrue(online.sourceReadable())
        assertTrue(online.canPlayVideo(Source.CAMERA))
        assertFalse(state.canPlayVideo(Source.CAMERA))
        assertFalse(online.copy(aceSdkAvailable=false).canPlayVideo(Source.CAMERA))
        assertTrue(online.canPlayVideo(Source.LOCAL))
        assertTrue(online.shareNeedsLocalOriginal(Source.CAMERA,listOf(mp4)))
        assertFalse(online.shareNeedsLocalOriginal(Source.CAMERA,listOf(jpeg)))
        assertFalse(online.shareNeedsLocalOriginal(Source.CAMERA,listOf(mp4.copy(saved=true))))
        assertFalse(online.shareNeedsLocalOriginal(Source.CAMERA,listOf(mp4.copy(bytes=128L shl 20))))
        assertTrue(online.shareNeedsLocalOriginal(Source.CAMERA,List(3){mp4.copy(bytes=180L shl 20)}))
        assertFalse(online.shareNeedsLocalOriginal(Source.CAMERA,listOf(raw)))
        assertFalse(online.shareNeedsLocalOriginal(Source.LOCAL,listOf(mp4)))
        val folder=online.copy(aceFolderLabel="DCIM")
        assertFalse(folder.aceWireless())
        assertTrue(folder.canPlayVideo(Source.CAMERA))
        assertFalse(folder.shareNeedsLocalOriginal(Source.CAMERA,listOf(mp4)))
        assertTrue(folder.switchNeedsConfirmation())
    }
    @Test fun wirelessConsentCannotBeUsedForAnExistingOrOtherSource(){
        val s=LensScreenState(cameraFamily=CameraFamily.INSTA_ACE_PRO,aceSdkAvailable=true)
        assertTrue(s.aceMayConnectWifi())
        assertFalse(s.copy(aceSdkAvailable=false).aceMayConnectWifi())
        assertFalse(s.copy(aceFolderLabel="DCIM").aceMayConnectWifi())
        assertFalse(s.copy(connection=LensConnection(online=true)).aceMayConnectWifi())
        assertFalse(s.copy(connection=LensConnection(busy=true)).aceMayConnectWifi())
        assertFalse(s.copy(cameraFamily=CameraFamily.CANON_R50).aceMayConnectWifi())
    }
    @Test fun switchingDoesNotImplicitlyConnect(){
        val s=LensScreenState()
        assertFalse(s.switchNeedsConfirmation())
        assertTrue(s.copy(connection=LensConnection(online=true)).switchNeedsConfirmation())
        assertTrue(s.copy(connection=LensConnection(busy=true)).switchNeedsConfirmation())
        assertTrue(s.copy(transfers=listOf(LensTransfer("q","x","拷贝中",canCancel=true))).switchNeedsConfirmation())
        assertFalse(s.copy(transfers=listOf(LensTransfer("q","x","已完成"))).switchNeedsConfirmation())
        assertEquals(CameraFamily.INSTA_ACE_PRO,LensAction.ChooseCamera(CameraFamily.INSTA_ACE_PRO).family)
    }
    @Test fun systemShareNeverAttachesUnselectedPreset(){
        val prefs=LensSettings(preset="自然精修",promptByApp=mapOf("explicit.app" to "用户指定"))
        assertEquals("",initialSharePrompt(null,prefs))
        assertEquals("",initialSharePrompt("other.app",prefs))
        assertEquals("用户指定",initialSharePrompt("explicit.app",prefs))
    }
    @Test fun wirelessShareOnlyDownloadsSelectedUnsavedOriginals(){
        assertEquals(listOf(mp4),originalsToSave(listOf(jpeg.copy(saved=true),mp4)))
        assertTrue(originalsToSave(listOf(jpeg.copy(saved=true))).isEmpty())
        assertTrue(originalsToSave(emptyList()).isEmpty())
        assertEquals(listOf(Filter.ALL,Filter.PHOTOS,Filter.VIDEOS,Filter.RAW,Filter.JPEG,Filter.STARS,Filter.PICKS,Filter.DOWNLOADS,Filter.IMPORTS,Filter.RESULTS),availableFilters(Source.LOCAL,CameraFamily.INSTA_ACE_PRO))
        assertEquals(listOf(Filter.ALL,Filter.PHOTOS,Filter.VIDEOS,Filter.RAW,Filter.JPEG,Filter.STARS,Filter.SAVED,Filter.UNSAVED),availableFilters(Source.CAMERA,CameraFamily.INSTA_ACE_PRO))
        assertFalse(Filter.BURST in availableFilters(Source.LOCAL,CameraFamily.INSTA_ACE_PRO))
        assertFalse(Filter.BURST in availableFilters(Source.CAMERA,CameraFamily.INSTA_ACE_PRO))
    }
    @Test fun filterRetainsOnlyExplicitPhysicalMembers(){
        val visible=listOf(frame,clip).filterPhotos(Filter.RAW,"",false)
        assertEquals(setOf("b"),snapshotMembers(emptyMap(),visible,setOf("p","v")).getValue("p"))
        assertEquals(listOf(raw),selectedMembers(visible,setOf("p")))
    }
    @Test fun updateAboutSeparatesEditionFromPublicReleaseChannel(){
        val publicCopy=updateAboutCopy(false)
        val privateCopy=updateAboutCopy(true)
        assertEquals("公开核心版",publicCopy.edition)
        assertTrue(publicCopy.action.contains("正式"))
        assertTrue(publicCopy.detail.contains("预览版"))
        assertTrue(publicCopy.detail.contains("验证签名"))
        assertTrue(publicCopy.detail.contains("仅匹配公开核心版"))
        assertTrue(publicCopy.detail.contains("本地 APK"))
        assertEquals("完整双相机版",privateCopy.edition)
        assertTrue(privateCopy.detail.contains("仅匹配完整双相机版"))
        assertTrue(privateCopy.detail.contains("预览版"))
        assertTrue(privateCopy.detail.contains("验证签名"))
        assertTrue(privateCopy.detail.contains("本地 APK"))
    }
    @Test fun filteringNeverLosesHiddenSelectionOrAddsLateRaw(){
        val both=changeVisibleSelection(emptyMap(),listOf(frame,clip),setOf("p"))
        val visible=listOf(frame).filterPhotos(Filter.JPEG,"",false)
        assertEquals(listOf(jpeg),selectedFrozenMembers(visible,both))
        assertEquals(both,changeVisibleSelection(both,visible,setOf("p")))
        val unticked=changeVisibleSelection(both,visible,emptySet())
        assertEquals(mapOf("p" to setOf("b")),unticked)
        val single=changeVisibleSelection(emptyMap(),visible,setOf("p"))
        assertEquals(listOf(jpeg),selectedFrozenMembers(listOf(frame),single))
        assertEquals(emptyMap<String,Set<String>>(),pruneFrozenMembers(single,listOf(clip)))
    }
    @Test fun imageFiltersAndDateSearchIncludeImportedOtherImages(){
        val other=LensPhoto("png","holiday",listOf(LensMember("z","holiday.png",Format.OTHER)),date="2026-12-20")
        assertEquals(listOf(other),listOf(other,clip).filterPhotos(Filter.PHOTOS,"2026-12-20",false))
        assertEquals("日期未知",dateTitle("undated"))
        val today=java.time.LocalDate.of(2026,12,25)
        assertEquals("今天",dateTitle("2026-12-25",today));assertEquals("昨天",dateTitle("2026-12-24",today))
    }
    @Test fun layoutBucketsMaintainTouchSizeAndHonestCapacity(){
        assertEquals(6,effectiveGridColumns(6,430f,1f))
        assertTrue(effectiveGridColumns(6,320f,2f)<=3)
        assertEquals(192,previewBucket(150));assertEquals(768,previewBucket(701))
        assertEquals("容量待定",sizeSummary(listOf(jpeg)))
        assertTrue(sizeSummary(listOf(jpeg,mp4)).contains("1 个大小未知"))
        assertEquals("需要重新授权",availabilityLabel(listOf(jpeg.copy(readable=false,availability=MediaAvailability.NEEDS_PERMISSION))))
    }
    @Test fun shareMatchingKeyIsExactAndOrderIndependent(){
        assertEquals(shareTargetKey(Source.LOCAL,listOf("a","b")),shareTargetKey(Source.LOCAL,listOf("b","a","a")))
        assertNotEquals(shareTargetKey(Source.LOCAL,listOf("a:b")),shareTargetKey(Source.LOCAL,listOf("a","b")))
        assertNotEquals(shareTargetKey(Source.LOCAL,listOf("a")),shareTargetKey(Source.CAMERA,listOf("a")))
    }
    @Test fun zoomCenterClampsEdgesButKeepsTouchWhenPossible(){
        assertEquals(.5f,focalCenter(.2f,40f,80f,100f),.001f)
        assertEquals(.45f,focalCenter(.4f,40f,200f,100f),.001f)
        assertEquals(.25f,focalCenter(0f,10f,200f,100f),.001f)
    }
    @Test fun privacyCopyDoesNotOfferUnsupportedFormatsOrUnknownSizes(){
        val small=jpeg.copy(bytes=1024L)
        assertTrue(canMakePrivacyCopies(true,listOf(small)))
        assertFalse(canMakePrivacyCopies(false,listOf(small)))
        assertFalse(canMakePrivacyCopies(true,listOf(small,raw)))
        assertFalse(canMakePrivacyCopies(true,listOf(jpeg)))
        assertFalse(canMakePrivacyCopies(true,listOf(small.copy(bytes=64L*1024*1024+1))))
    }
    @Test fun longPressSuppressesOnlyTheMatchingReleaseTap(){
        val guard=LongPressTapGuard()
        guard.begin("a")
        assertFalse(guard.allowTap("a"))
        assertTrue(guard.allowTap("b"))
        assertFalse(guard.allowTap("a"))
        guard.newGesture()
        assertTrue(guard.allowTap("a"))
    }
    @Test fun requestedPrivacyNeverSilentlyFallsBackToOriginal(){
        assertFalse(sharePrivacyCanSubmit(true,false))
        assertTrue(sharePrivacyCanSubmit(true,true))
        assertTrue(sharePrivacyCanSubmit(false,false))
    }
}
