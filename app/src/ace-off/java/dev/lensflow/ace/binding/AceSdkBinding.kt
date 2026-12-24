package dev.lensflow.ace.binding
import android.app.Activity
import dev.lensflow.ace.AuthorizedAceWifi
import java.io.Closeable

// The normal dependency graph only includes this leaf. No eager SDK startup or silent discovery.
object AceSdkBinding {
    val available:Boolean get()=false
    fun connect(activity:Activity,reply:(Result<AuthorizedAceWifi>)->Unit):Closeable {
        reply(Result.failure(IllegalStateException("此构建不包含影石官方无线模块")))
        return Closeable{}
    }
}
