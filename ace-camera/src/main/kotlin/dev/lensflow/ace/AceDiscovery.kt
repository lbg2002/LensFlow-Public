package dev.lensflow.ace

object AceDiscovery {
    private val model=Regex("""^(?:insta360[ _-]*)?ace[ _-]*pro(?:[ _-]+(?!2(?:[ _-]|$))[a-z0-9_-]+)?$""",RegexOption.IGNORE_CASE)
    fun match(name:String?)=name!=null && name.length<=64 && model.matches(name.trim())
    fun validNetwork(ssid:String,password:String)=ssid.isNotBlank() && ssid.toByteArray().size<=32 &&
        ssid.none{it.isISOControl()} && password.length in 8..63 && password.all{it.code in 32..126}
}
