package dev.lensflow.core

import org.junit.Test
import org.junit.Assert.*

class VisiblePreviewSchedulerTest {
    @Test fun visibleQueueFocusDedupAndScrollDrop(){
        val q=VisiblePreviewScheduler<String>(maxVisible=3)
        q.updateVisible(listOf("a","b","b","c","d"),"c")
        assertEquals(3,q.visibleCount())
        val r=q.poll()!!;assertEquals("c",r.key);assertNull(q.poll())
        q.updateVisible(listOf("d","e"))
        assertFalse(q.isCurrent(r));assertFalse(q.complete(r,VisiblePreviewScheduler.Outcome.SUCCESS))
        val d=q.poll()!!;assertEquals("d",d.key);assertTrue(q.complete(d,VisiblePreviewScheduler.Outcome.SUCCESS))
        val e=q.poll()!!;assertEquals("e",e.key);q.complete(e,VisiblePreviewScheduler.Outcome.SUCCESS)
        assertNull(q.poll())
    }
    @Test fun retryBoundedByEventsAndCacheResetReissuesSameViewport(){
        var now=100L;val q=VisiblePreviewScheduler<String>(maxAttempts=2,clockMs={now})
        q.updateVisible(listOf("x"))
        val a=q.poll()!!;q.complete(a,VisiblePreviewScheduler.Outcome.RETRYABLE)
        assertEquals(250L,q.nextRetryAtMs());assertNull(q.poll());now=250
        val b=q.poll()!!;assertEquals(2,b.attempt);q.complete(b,VisiblePreviewScheduler.Outcome.RETRYABLE)
        assertNull(q.poll());assertNull(q.nextRetryAtMs())
        q.invalidate();val c=q.poll()!!;assertEquals("x",c.key);assertEquals(1,c.attempt)
        q.invalidate();assertNull(q.poll());assertFalse(q.complete(c,VisiblePreviewScheduler.Outcome.SUCCESS))
        assertNotNull(q.poll())
    }
    @Test fun sizeBucketsAndSeparateVersionKeys(){
        assertEquals(192,PreviewSize.bucket(90));assertEquals(256,PreviewSize.bucket(225))
        assertEquals(768,PreviewSize.bucket(701));assertEquals(768,PreviewSize.bucket(1600))
        assertNotEquals(PreviewKey("session1","rev",PreviewRepresentation.THUMBNAIL,256),
            PreviewKey("session2","rev",PreviewRepresentation.THUMBNAIL,256))
    }
}
