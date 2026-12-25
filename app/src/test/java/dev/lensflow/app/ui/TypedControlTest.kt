package dev.lensflow.app.ui
import org.junit.Test
import org.junit.Assert.*
class TypedControlTest{
 @Test fun connectionCapabilityPrecedesResetAndRejectsBusyOrUnsupportedSource(){
    val public=LensScreenState(cameraFamily=CameraFamily.CANON_R50,connection=LensConnection(usbEnabled=true))
    assertTrue(public.canConnect(ConnectMethod.USB))
    assertFalse(public.canConnect(ConnectMethod.WIFI_DIAGNOSTIC))
    assertFalse(public.canConnect(ConnectMethod.WIFI_READ_ONLY))
    assertFalse(public.canConnect(ConnectMethod.DEMO))
    assertFalse(public.copy(connection=public.connection.copy(busy=true)).canConnect(ConnectMethod.USB))
    assertFalse(public.copy(cameraFamily=CameraFamily.INSTA_ACE_PRO).canConnect(ConnectMethod.USB))
    assertFalse(public.copy(transfers=listOf(LensTransfer("1","test","arbitrary",canCancel=true))).canConnect(ConnectMethod.USB))
 }
 @Test fun transferPhaseDoesNotDeriveRecoveryFromDisplayLanguage(){
    assertTrue(TransferPhase.VERIFYING.active)
    assertFalse(TransferPhase.NEEDS_RECONCILE.active)
    val display=LensTransfer("x","batch","任意文案",canReconcile=true,phase=TransferPhase.NEEDS_RECONCILE)
    assertEquals(TransferPhase.NEEDS_RECONCILE,display.copy(status="translation changed").phase)
    assertTrue(display.copy(status="translation changed").canReconcile)
 }
}
