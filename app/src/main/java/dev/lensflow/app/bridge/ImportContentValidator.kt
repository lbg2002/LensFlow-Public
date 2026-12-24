package dev.lensflow.app.bridge

import android.graphics.BitmapFactory
import java.io.File

/** Validate untrusted, user-selected SAF inputs before placing anything in a public directory.
 * Structural recognition only, not proof that every pixel is intact or a RAW sensor decode. */
object ImportContentValidator {
    fun validate(file:File,mime:String) {
        require(file.length() in 1..CopyRules.MAX_BYTES)
        if(mime=="image/x-canon-cr3"){
            val header=ByteArray(16)
            file.inputStream().use { java.io.DataInputStream(it).readFully(header) }
            require(CopyRules.matchCrxFamily(header,file.length())){"无法验证 CR3 容器头；未保存"}
            return // CR3 and CRM can share this brand; never use this to assert sensor mode.
        }
        require(mime in setOf("image/jpeg","image/png","image/webp"))
        val info=BitmapFactory.Options().apply{inJustDecodeBounds=true}
        BitmapFactory.decodeFile(file.absolutePath,info)
        require(mime==info.outMimeType && info.outWidth>0 && info.outHeight>0 &&
            info.outWidth.toLong()*info.outHeight<=128_000_000L){"文件内容、格式或尺寸不符；未保存"}
    }
}
