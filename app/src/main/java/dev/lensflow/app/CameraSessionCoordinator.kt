package dev.lensflow.app

import java.util.concurrent.atomic.AtomicLong
/** The generation is an authorization fence, not a persistent camera identity.
 * Each Activity's coordinator starts fresh; all previously issued actions are invalidated on close. */
internal class CameraSessionCoordinator {
    val generation=AtomicLong()
    fun invalidate():Long=generation.incrementAndGet()
    fun current(id:Long)=generation.get()==id
}
