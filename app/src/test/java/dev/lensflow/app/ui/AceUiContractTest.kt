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
        assertFalse(online.canPlayVideo(Source.CAMERA))
        assertTrue(online.canPlayVideo(Source.LOCAL))
        assertTrue(online.shareNeedsLocalVideo(Source.CAMERA,listOf(mp4)))
        assertFalse(online.shareNeedsLocalVideo(Source.CAMERA,listOf(jpeg)))
        val folder=online.copy(aceFolderLabel="DCIM")
        assertFalse(folder.aceWireless())
        assertTrue(folder.canPlayVideo(Source.CAMERA))
        assertFalse(folder.shareNeedsLocalVideo(Source.CAMERA,listOf(mp4)))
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
    @Test fun filterRetainsOnlyExplicitPhysicalMembers(){
        val visible=listOf(frame,clip).filterPhotos(Filter.RAW,"",false)
        assertEquals(setOf("b"),snapshotMembers(emptyMap(),visible,setOf("p","v")).getValue("p"))
        assertEquals(listOf(raw),selectedMembers(visible,setOf("p")))
    }
}
