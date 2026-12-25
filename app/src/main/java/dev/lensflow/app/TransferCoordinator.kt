package dev.lensflow.app
import android.content.Context
import dev.lensflow.core.QueueBook
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean

/** Application-scoped sole transfer-admission owner. No Activity, window, provider permission or
 * source port is retained across recreation. Old work must relinquish its slot before a new batch.
 * Cancellation is cooperative; durable reconciliation remains in QueueBook/PublishLedger. */
internal class TransferCoordinator private constructor(context:Context) {
    private val app=context.applicationContext
    val book by lazy { QueueBook.shared(File(app.noBackupFilesDir,"transfer-book")) }
    val cancellation=ConcurrentHashMap<String,AtomicBoolean>()
    @Synchronized fun admit(batchId:String):AtomicBoolean? {
        if(cancellation.isNotEmpty())return null
        return AtomicBoolean().also{cancellation[batchId]=it}
    }
    companion object {
        @Volatile private var instance:TransferCoordinator?=null
        fun shared(c:Context)=instance?:synchronized(this){instance?:TransferCoordinator(c.applicationContext).also{instance=it}}
    }
}
