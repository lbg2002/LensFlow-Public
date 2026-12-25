package dev.lensflow.app

import android.content.Context
import android.provider.OpenableColumns
import android.provider.MediaStore
import dev.lensflow.app.bridge.*
import dev.lensflow.app.ui.MediaAvailability

/** Receipts are permanent evidence of publication, not a promise that a provider remains accessible.
 * Metadata enumeration is indexed; provider checks are limited to the initial window and visible IDs.
 * No Activity reference and no writes/deletes in this repository. */
internal class LibraryRepository(context:Context) {
    private val app=context.applicationContext
    data class Row(val receipt:PublishedPhoto,val availability:MediaAvailability)
    fun revision()=PublishLedger.open(app).snapshotRevision()
    fun page(after:PublishCursor?,limit:Int=80)=PhotoPublisher(app).listPublishedPage(after,limit)
    fun inspect(p:PublishedPhoto):MediaAvailability=try{
        val columns=if(p.uri.authority==MediaStore.AUTHORITY)arrayOf(OpenableColumns.SIZE,MediaStore.MediaColumns.IS_TRASHED,MediaStore.MediaColumns.IS_PENDING) else arrayOf(OpenableColumns.SIZE)
        app.contentResolver.query(p.uri,columns,null,null,null)?.use{c->
            if(!c.moveToFirst())MediaAvailability.CHANGED
            else if(!c.isNull(0)&&c.getLong(0)!=p.bytes)MediaAvailability.CHANGED
            else if(columns.size>1&&(c.getInt(1)!=0||c.getInt(2)!=0))MediaAvailability.CHANGED
            else MediaAvailability.AVAILABLE
        }?:MediaAvailability.NEEDS_PERMISSION
    }catch(_:SecurityException){MediaAvailability.NEEDS_PERMISSION}catch(_:Exception){MediaAvailability.NEEDS_PERMISSION}
}
