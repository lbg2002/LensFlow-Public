package dev.lensflow.ace

import java.security.MessageDigest

/** Device matching is separate from the camera's own authorization check. */
object AcePairing {
    const val PREF = "ace-paired-v1"
    private val format = Regex("[0-9a-f]{64}")
    fun valid(key:String?) = key != null && format.matches(key)
    fun fingerprint(serial:String):String {
        require(serial.isNotBlank() && serial.trim() != "-")
        val bytes = MessageDigest.getInstance("SHA-256")
            .digest("lensflow/ace-pro/v1\u0000$serial".toByteArray(Charsets.UTF_8))
        return bytes.joinToString("") { "%02x".format(it) }
    }
    fun accepts(expected:String?, actual:String?) =
        valid(actual) && (expected == null || expected == actual)
}
