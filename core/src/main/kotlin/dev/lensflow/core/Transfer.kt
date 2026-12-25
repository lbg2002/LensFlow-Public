package dev.lensflow.core

import java.io.*
import java.security.MessageDigest

/** Allocate a unique private/pending object; publish never overwrites an existing original. */
interface PendingStage {
    fun openWrite():OutputStream
    fun openRead():InputStream
    fun publish():String
    /** May discard only a still-private, unpublished object belonging exclusively to this job. */
    fun abandon()
}
/** Optional durable destination: commit the verified result and its journal as one logical step.
 * A thrown commit can mean visible bytes; the caller must reconcile, never blindly retry. */
interface VerifiedPendingStage : PendingStage {
    fun publishVerified(bytes:Long, sha256:String, proof:Proof):String
    override fun publish():String = error("verified commit required")
}

enum class Proof { LENGTH_AND_LOCAL_READBACK, RECEIPT_AND_LOCAL_READBACK, SOURCE_MATCH }
enum class TransferFailure { SOURCE_CHANGED, INVALID_SIZE, SHORT_OR_INCOMPLETE, LIMIT, CANCELLED, READBACK_MISMATCH, SOURCE_DIGEST_MISMATCH, IO }
sealed class TransferResult {
    data class Saved(val uri:String,val bytes:Long,val sha256:String,val proof:Proof):TransferResult()
    data class Failed(val reason:TransferFailure):TransferResult()
    /** Target may already be visible. Reconcile with the store, never blindly publish again. */
    object NeedsReconcile:TransferResult()
}
private class Abort(val why:TransferFailure):IOException()
private val HEX="0123456789abcdef".toCharArray()
internal fun ByteArray.hex():String = buildString(size*2) {
    for(b in this@hex){val i=b.toInt() and 255;append(HEX[i ushr 4]);append(HEX[i and 15])}
}
private fun sameVersion(a:Asset,b:Asset?):Boolean = b!=null && a.ref==b.ref && a.revision==b.revision &&
    a.name==b.name && a.kind==b.kind && a.bytes==b.bytes && a.sourceSha256.equals(b.sourceSha256,true)

object TransferEngine {
    /** Blocking: run off UI thread, once per active source. Caller provides durable operation journal. */
    fun copy(asset:Asset,source:SourcePort,stage:PendingStage,quotaBytes:Long,
             cancelled:()->Boolean={false},onBytes:(Long)->Unit={}):TransferResult {
        var publishing=false
        fun checkCancelled(){if(cancelled())throw Abort(TransferFailure.CANCELLED)}
        return try {
            require(quotaBytes>=0)
            checkCancelled()
            // A successful photo original cannot be empty, even if transport EOF is clean.
            if (asset.bytes==0L) throw Abort(TransferFailure.INVALID_SIZE)
            if (source !is VerifiedOriginalSource && !sameVersion(asset,source.stat(asset.ref))) throw Abort(TransferFailure.SOURCE_CHANGED)
            if (asset.bytes!=null && asset.bytes>quotaBytes) throw Abort(TransferFailure.LIMIT)
            val md=MessageDigest.getInstance("SHA-256")
            var count=0L
            val receipt=stage.openWrite().buffered(128*1024).use { out ->
                val sink=object:OutputStream(){
                    override fun write(b:Int){write(byteArrayOf(b.toByte()),0,1)}
                    override fun write(b:ByteArray,off:Int,len:Int){
                        checkCancelled()
                        if(len<0 || off<0 || off>b.size-len) throw IndexOutOfBoundsException()
                        if(len.toLong()>quotaBytes-count)throw Abort(TransferFailure.LIMIT)
                        if(asset.bytes!=null && len.toLong()>asset.bytes-count)throw Abort(TransferFailure.INVALID_SIZE)
                        out.write(b,off,len);md.update(b,off,len);count+=len;onBytes(count)
                    }
                }
                if(source is VerifiedOriginalSource)source.copyVerifiedOriginal(asset,sink) else source.copyOriginal(asset.ref,sink)
            }
            checkCancelled()
            if (count==0L) throw Abort(TransferFailure.INVALID_SIZE)
            if (!receipt.complete || receipt.bytes!=count || (asset.bytes!=null && count!=asset.bytes))
                throw Abort(TransferFailure.SHORT_OR_INCOMPLETE)
            if (source !is VerifiedOriginalSource && !sameVersion(asset,source.stat(asset.ref))) throw Abort(TransferFailure.SOURCE_CHANGED)
            val hash=md.digest().hex()
            if(asset.sourceSha256!=null && !hash.equals(asset.sourceSha256,true))throw Abort(TransferFailure.SOURCE_DIGEST_MISMATCH)
            val check=MessageDigest.getInstance("SHA-256");var read=0L
            stage.openRead().buffered(128*1024).use { input ->
                val buf=ByteArray(128*1024)
                while(true){checkCancelled();val n=input.read(buf);if(n<0)break
                    if(n==0 || n.toLong()>count-read)throw Abort(TransferFailure.READBACK_MISMATCH)
                    check.update(buf,0,n);read+=n}
            }
            if (read!=count || check.digest().hex()!=hash)throw Abort(TransferFailure.READBACK_MISMATCH)
            checkCancelled();publishing=true
            val proof=when { asset.sourceSha256!=null -> Proof.SOURCE_MATCH
                asset.bytes!=null -> Proof.LENGTH_AND_LOCAL_READBACK
                else -> Proof.RECEIPT_AND_LOCAL_READBACK }
            val uri=if(stage is VerifiedPendingStage)stage.publishVerified(count,hash,proof) else stage.publish()
            if(uri.isBlank())return TransferResult.NeedsReconcile
            TransferResult.Saved(uri,count,hash,proof)
        } catch(e:Exception){
            if(publishing)TransferResult.NeedsReconcile else{
                try{stage.abandon()}catch(_:Exception){/* Persistent store owner reclaims its own stage only. */}
                TransferResult.Failed((e as? Abort)?.why ?: if(e is SourceChangedException)TransferFailure.SOURCE_CHANGED else if(e is java.util.concurrent.CancellationException||cancelled()||Thread.currentThread().isInterrupted)TransferFailure.CANCELLED else TransferFailure.IO)
            }
        }
    }
}
