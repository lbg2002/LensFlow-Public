package dev.lensflow.camera

data class UsbCameraChoice(val key:String,val label:String,val granted:Boolean)

/** App-selected resource budgets for the Android USB read API, not camera capabilities. */
object CameraLimits {
    const val MAX_ASSETS=25_000
    const val MAX_OBJECTS=65_536
    const val MAX_DIRECTORIES=4_096
    const val MAX_DEPTH=32
    const val MAX_THUMB=2*1024*1024
    const val MAX_IMPORT=512L*1024*1024
    const val RESERVE=64L*1024*1024
}
