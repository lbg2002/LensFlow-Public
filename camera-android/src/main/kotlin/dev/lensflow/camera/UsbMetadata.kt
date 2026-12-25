package dev.lensflow.camera

import dev.lensflow.core.*

/** Copies device-reported metadata without upgrading coarse PTP timestamps or filename matches to proof. */
internal data class UsbMetadata(val storageId:Int,val parent:Int,val objectHandle:Int,val format:Int,
    val objectName:String?,val compressedSizeLong:Long,val dateCreated:Long,val dateModified:Long,val protectionStatus:Int) {
    fun toAsset(ref:Ref): Asset? {
        val name = objectName?.takeIf { it.isNotEmpty() && it.length <= 255 && it.none { c -> c == '/' || c == '\\' || c.isISOControl() } } ?: return null
        val kind = when (name.substringAfterLast('.', "").lowercase(java.util.Locale.ROOT)) {
            "jpeg","jpg" -> Kind.JPEG
            "cr3" -> Kind.RAW
            else -> return null
        }
        val bytes = compressedSizeLong.takeIf { it in 1..0xffff_fffeL }
        val cap = dateCreated.takeIf { it > 0 }
        val revision = listOf(storageId,parent,objectHandle,format,name.length,name,bytes,dateCreated,dateModified).joinToString("|")
        // Reported PTP protection (0 = unprotected, 1 = read-only). Never used as a write grant.
        val protection = when (protectionStatus) { 0 -> Protection.NO; 1 -> Protection.YES; else -> Protection.UNKNOWN }
        return Asset(ref,name,kind,revision,bytes,cap,null,protection,null,
            modifiedAtMs=dateModified.takeIf{it>0},
            weakIdentityHint=weakMediaHint("usb",storageId.toString(),parent.toString(),name,bytes?.toString(),dateCreated.toString(),dateModified.toString()))
    }
}
