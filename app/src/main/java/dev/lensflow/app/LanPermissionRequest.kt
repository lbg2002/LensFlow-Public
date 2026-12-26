package dev.lensflow.app

/** Activity-result delivery can precede onResume. Keep exactly one owner until delivery. */
internal class LanPermissionRequest {
    private var owner:((Boolean)->Unit)?=null
    private var result:Boolean?=null
    private var resumed=false

    fun request(callback:(Boolean)->Unit, launch:()->Unit) {
        if(owner!=null){callback(false);return}
        owner=callback
        try { launch() }
        catch(e:RuntimeException) {
            if(owner!==callback)throw e
            owner=null
            result=null
            callback(false)
        }
    }

    fun receive(granted:Boolean) {
        if(owner==null || result!=null)return
        result=granted
        deliver()
    }
    fun pause(){resumed=false}
    fun resume(){resumed=true;deliver()}
    fun clear(){resumed=false;owner=null;result=null}

    private fun deliver(){
        if(!resumed)return
        val callback=owner?:return
        val granted=result?:return
        owner=null
        result=null
        callback(granted)
    }
}
