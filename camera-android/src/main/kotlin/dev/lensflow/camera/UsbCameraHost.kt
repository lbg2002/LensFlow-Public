package dev.lensflow.camera

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.hardware.usb.UsbConstants
import android.hardware.usb.UsbDevice
import android.hardware.usb.UsbManager
import android.mtp.MtpDevice
import android.os.Build
import android.os.Handler
import android.os.Looper
import java.io.Closeable
import java.io.IOException
import java.util.UUID
import java.util.concurrent.atomic.AtomicBoolean

class UsbCameraHost(context: Context) {
    private val ctx = context.applicationContext
    private val manager get() = ctx.getSystemService(Context.USB_SERVICE) as? UsbManager ?: throw IOException("设备不支持 USB Host")

    // A standard still-image interface is necessary here; unrecognised vendor classes are not force-claimed.
    private fun choices() = manager.deviceList.values.filter { d ->
        (0 until d.interfaceCount).any { d.getInterface(it).interfaceClass == UsbConstants.USB_CLASS_STILL_IMAGE }
    }
    private fun key(d: UsbDevice) = "${d.deviceName}:${d.deviceId}:${d.vendorId}:${d.productId}"
    fun devices(): List<UsbCameraChoice> = choices().map {
        UsbCameraChoice(key(it), runCatching { it.productName }.getOrNull()?.take(90) ?: "USB 相机", manager.hasPermission(it))
    }
    private fun device(k: String) = choices().firstOrNull { key(it) == k } ?: throw IOException("所选 USB 相机不在当前连接中")
    /** Momentary reference only; the system can revoke permission on a subsequent detach. */
    fun authorizedDevice(key: String): UsbDevice? = try {
        device(key).takeIf { manager.hasPermission(it) }
    } catch (_: IOException) { null } catch (_: SecurityException) { null }

    fun requestAccess(key: String, onResult: (Boolean) -> Unit): Closeable {
        val d = device(key)
        if (manager.hasPermission(d)) { onResult(true); return Closeable { } }
        val action = "${ctx.packageName}.permission.USB.${UUID.randomUUID()}"
        val handler = Handler(Looper.getMainLooper())
        val finished = AtomicBoolean(false)
        lateinit var receiver: BroadcastReceiver
        lateinit var pending: PendingIntent
        lateinit var timeout: Runnable
        fun finish(notify: Boolean) {
            if (!finished.compareAndSet(false, true)) return
            handler.removeCallbacks(timeout)
            runCatching { ctx.unregisterReceiver(receiver) }
            pending.cancel()
            if (notify) onResult(runCatching { manager.hasPermission(device(key)) }.getOrDefault(false))
        }
        receiver = object : BroadcastReceiver() {
            override fun onReceive(c: Context, i: Intent) { if (i.action == action) finish(true) }
        }
        timeout = Runnable { finish(true) }
        pending = PendingIntent.getBroadcast(ctx, 0, Intent(action).setPackage(ctx.packageName),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_ONE_SHOT)
        // Do not depend on mutable fill-in extras or a broadcast sender's claimed grant.
        if (Build.VERSION.SDK_INT >= 33) ctx.registerReceiver(receiver, IntentFilter(action), Context.RECEIVER_NOT_EXPORTED)
        else @Suppress("DEPRECATION") ctx.registerReceiver(receiver, IntentFilter(action))
        handler.postDelayed(timeout, 60_000)
        try { manager.requestPermission(d, pending) } catch (e: Exception) { finish(false); throw e }
        return Closeable { finish(false) }
    }

    /** Blocking. Owner closes on disconnect/lifecycle end. Callback is notification only, never reopens. */
    fun open(key: String, onDetached: () -> Unit = {}): UsbPhotoSession {
        check(Looper.myLooper() != Looper.getMainLooper()) { "USB 打开不能在主线程执行" }
        val d = device(key)
        check(manager.hasPermission(d)) { "请先批准本次 USB 连接" }
        val connection = manager.openDevice(d) ?: throw IOException("相机无法打开，可能已被其他应用占用")
        val mtp = MtpDevice(d)
        val opened = try { mtp.open(connection) } catch (e: Exception) { connection.close(); throw e }
        // MtpDevice.open takes ownership on success AND closes the descriptor on failure.
        if (!opened) throw IOException("未能建立 PTP/MTP 会话，请检查机身 USB 模式、数据线和占用")
        lateinit var session: UsbPhotoSession
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(c: Context, i: Intent) {
                if (i.action != UsbManager.ACTION_USB_DEVICE_DETACHED) return
                @Suppress("DEPRECATION") val gone = i.getParcelableExtra<UsbDevice>(UsbManager.EXTRA_DEVICE)
                if (gone != null && this@UsbCameraHost.key(gone) == key) {
                    // Invalidate refs immediately; a slow native call must not stall the broadcast thread.
                    session.invalidate()
                    Thread({ session.close() }, "LensFlow-usb-close").start()
                    onDetached()
                }
            }
        }
        session = UsbPhotoSession(ctx.cacheDir, d.vendorId, d.productId, mtp,
            isPresent = { runCatching { manager.hasPermission(device(key)) }.getOrDefault(false) },
            releaseReceiver = { runCatching { ctx.unregisterReceiver(receiver) }; Unit })
        try {
            // USB detach is a protected platform broadcast; use only the selected device.
            if (Build.VERSION.SDK_INT >= 33)
                ctx.registerReceiver(receiver, IntentFilter(UsbManager.ACTION_USB_DEVICE_DETACHED), Context.RECEIVER_EXPORTED)
            else @Suppress("DEPRECATION") ctx.registerReceiver(receiver, IntentFilter(UsbManager.ACTION_USB_DEVICE_DETACHED))
            if (!manager.hasPermission(device(key))) throw IOException("建立会话期间 USB 已断开")
        } catch (e: Exception) { session.close(); throw e }
        return session
    }
}
