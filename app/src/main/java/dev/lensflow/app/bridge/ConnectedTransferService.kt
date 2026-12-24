package dev.lensflow.app.bridge

import android.app.*
import android.content.*
import android.content.pm.ServiceInfo
import android.hardware.usb.*
import android.net.*
import android.os.*
import java.util.UUID
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference

sealed class ActiveCameraLink {
    data class Usb(val device:UsbDevice):ActiveCameraLink()
    data class Wifi(val network:Network):ActiveCameraLink()
}
enum class FgsStart { REQUESTED, USE_FOREGROUND_ONLY, BUSY }
interface TransferProgress {
    fun cancelled():Boolean
    /** Call with bytes actually consumed; null total renders indeterminate progress. */
    fun report(bytes:Long,total:Long?)
}
class ConnectedTransferService:Service() {
    private val main=Handler(Looper.getMainLooper())
    private var worker:Thread?=null
    private var running:Task?=null
    private var lastUpdate=0L
    private val timeout=Runnable {requestStop()}
    override fun onBind(i:Intent?)=null
    override fun onStartCommand(i:Intent?,flags:Int,startId:Int):Int {
        val task=pending.get()
        if(i?.action==STOP){if(task?.id==i.getStringExtra("id"))requestStop();if(running==null)stopSelf(startId);return START_NOT_STICKY}
        if(task==null || i?.getStringExtra("id")!=task.id){if(running==null)stopSelf(startId);return START_NOT_STICKY}
        if(running!=null)return START_NOT_STICKY
        running=task
        try{
            check(linkAvailable(this,task.link)){"外设连接已失效"}
            requireNotNull(getSystemService(NotificationManager::class.java)).createNotificationChannel(NotificationChannel(CHANNEL,"相机传输",NotificationManager.IMPORTANCE_LOW))
            startForeground(NOTICE,notification(task,null,null),ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE)
        }catch(e:Exception){finish(task,false,"未能在后台继续；请返回前台重试");return START_NOT_STICKY}
        val p=object:TransferProgress{
            override fun cancelled()=task.cancelled.get()||Thread.currentThread().isInterrupted
            override fun report(bytes:Long,total:Long?){
                require(bytes>=0 && (total==null || total>=bytes))
                val now=SystemClock.elapsedRealtime()
                if(now-lastUpdate<1000)return
                lastUpdate=now
                main.post{if(running===task&&!task.cancelled.get())getSystemService(NotificationManager::class.java)?.notify(NOTICE,notification(task,bytes,total))}
            }
        }
        worker=Thread({
            var ok=false
            try{ task.work(p);ok=!task.cancelled.get() }
            catch(_:Exception){ /* A task persists its own public commit receipt or interruption. */ }
            finally {val success=ok;main.post{if(running===task)finish(task,success,if(success)"任务已结束，请查看文件校验记录" else "任务中止，请核对已保存文件")}}
        },"lensflow-device-transfer").apply{start()}
        main.postDelayed(timeout,60L*60*1000)
        return START_NOT_STICKY
    }
    private fun notification(task:Task,bytes:Long?,total:Long?):Notification {
        val cancel=PendingIntent.getService(this,task.id.hashCode(),Intent(this,ConnectedTransferService::class.java).setAction(STOP).putExtra("id",task.id),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        return Notification.Builder(this,CHANNEL)
            .setSmallIcon(android.R.drawable.stat_sys_download)
            .setContentTitle(task.label)
            .setContentText(if(task.cancelled.get())"正在停止…" else if(bytes==null)"已启动用户选择的相机传输" else "已传 $bytes 字节")
            .setOngoing(true).setOnlyAlertOnce(true)
            .setProgress(100,if(total!=null&&total>0&&bytes!=null)(bytes.toDouble()/total*100).toInt().coerceIn(0,100) else 0,total==null||total<=0)
            .addAction(Notification.Action.Builder(null,"停止",cancel).build()).build()
    }
    private fun requestStop(){
        val task=running?:return
        task.cancelled.set(true);worker?.interrupt()
        getSystemService(NotificationManager::class.java)?.notify(NOTICE,notification(task,null,null))
    }
    private fun finish(task:Task,ok:Boolean,reason:String){
        main.removeCallbacks(timeout);running=null;worker=null;pending.compareAndSet(task,null)
        stopForeground(STOP_FOREGROUND_REMOVE);stopSelf();runCatching{task.done(ok,reason)}
    }
    override fun onDestroy(){
        main.removeCallbacks(timeout);running?.let{it.cancelled.set(true);worker?.interrupt();pending.compareAndSet(it,null)};running=null;super.onDestroy()
    }
    private data class Task(val id:String,val label:String,val link:ActiveCameraLink,val work:(TransferProgress)->Unit,
        val done:(Boolean,String)->Unit,val cancelled:AtomicBoolean=AtomicBoolean())
    companion object{
        private const val CHANNEL="lensflow-camera-transfer";private const val NOTICE=5184
        private const val STOP="dev.lensflow.app.STOP_TRANSFER"
        private val pending=AtomicReference<Task?>()
        private fun linkAvailable(c:Context,link:ActiveCameraLink):Boolean=when(link){
            is ActiveCameraLink.Usb->c.getSystemService(UsbManager::class.java)?.let{it.hasPermission(link.device)&&it.deviceList.values.any{d->d.deviceId==link.device.deviceId}}==true
            is ActiveCameraLink.Wifi->c.getSystemService(ConnectivityManager::class.java)?.getNetworkCapabilities(link.network)?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)==true
        }
        /** Never invoke at boot, from a background job, or just to keep the process alive.
         * Caller owns durable job state, an already-established session and cancellation-safe IO.
         * Never retain the Activity in callbacks. Background delivery remains device-dependent. */
        fun runWhileVisible(activity:Activity,label:String,link:ActiveCameraLink,work:(TransferProgress)->Unit,
            done:(Boolean,String)->Unit={_,_->}):FgsStart{
            if(activity.isFinishing||activity.isDestroyed||!activity.hasWindowFocus())return FgsStart.USE_FOREGROUND_ONLY
            val app=activity.applicationContext
            if(app.getSystemService(NotificationManager::class.java)?.areNotificationsEnabled()!=true||
                !runCatching{linkAvailable(app,link)}.getOrDefault(false))return FgsStart.USE_FOREGROUND_ONLY
            val t=Task(UUID.randomUUID().toString(),label.take(64),link,work,done)
            if(!pending.compareAndSet(null,t))return FgsStart.BUSY
            return try{app.startForegroundService(Intent(app,ConnectedTransferService::class.java).putExtra("id",t.id));FgsStart.REQUESTED}
            catch(_:Exception){pending.compareAndSet(t,null);FgsStart.USE_FOREGROUND_ONLY}
        }
    }
}
