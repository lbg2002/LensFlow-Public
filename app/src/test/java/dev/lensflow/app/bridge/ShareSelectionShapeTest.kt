package dev.lensflow.app.bridge
import org.junit.Assert.*
import org.junit.Test
class ShareSelectionShapeTest {
    @Test fun resolvesActualCountAndMime(){
        assertEquals(ShareSelectionShape("android.intent.action.SEND","image/jpeg"),ShareSelectionShape.of(listOf("image/jpeg")))
        assertEquals(ShareSelectionShape("android.intent.action.SEND_MULTIPLE","image/jpeg"),ShareSelectionShape.of(List(2){"image/jpeg"}))
        assertEquals("image/*",ShareSelectionShape.of(listOf("image/jpeg","image/x-canon-cr3")).mime)
        assertEquals("*/*",ShareSelectionShape.of(listOf("image/jpeg","video/mp4")).mime)
    }
    @Test fun emptyUnsupportedOversizedRejected(){
        listOf(emptyList(),listOf("text/plain"),List(33){"image/jpeg"}).forEach{
            assertTrue(runCatching{ShareSelectionShape.of(it)}.isFailure)
        }
    }
}
