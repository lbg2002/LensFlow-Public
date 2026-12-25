package dev.lensflow.app.bridge

/** No user media URI, text, or grant is involved in target discovery. */
internal data class ShareSelectionShape(val action:String,val mime:String) {
    companion object {
        internal val ALLOWED=setOf("image/jpeg","image/png","image/webp","image/x-canon-cr3","image/x-adobe-dng","video/mp4","video/quicktime")
        fun of(mimes:List<String>):ShareSelectionShape {
            require(mimes.size in 1..32 && mimes.all{it in ALLOWED})
            val type=mimes.distinct().singleOrNull()
                ?:mimes.map{it.substringBefore('/')}.distinct().singleOrNull()?.let{"$it/*"}?:"*/*"
            return ShareSelectionShape(if(mimes.size==1)"android.intent.action.SEND" else "android.intent.action.SEND_MULTIPLE",type)
        }
    }
}
