package dev.lensflow.app

import dev.lensflow.ace.AceWirelessReadPort
import dev.lensflow.ace.AcePairing
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.net.LinkProperties
import dev.lensflow.ace.binding.AceSdkBinding
import dev.lensflow.ace.AceDirectorySession
import android.app.AlertDialog
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.provider.OpenableColumns
import android.provider.MediaStore
import androidx.compose.runtime.*
import dev.lensflow.app.bridge.*
import dev.lensflow.app.ui.*
import dev.lensflow.camera.*
import dev.lensflow.core.Asset
import dev.lensflow.core.Kind
import dev.lensflow.core.Protection
import dev.lensflow.core.SourcePort
import dev.lensflow.core.DemoDeleteSandbox
import dev.lensflow.core.pairAssets
import java.io.*
import java.security.MessageDigest
import java.time.*
import java.util.UUID
import java.util.concurrent.*
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import org.json.JSONArray

internal class LensController(private val act:MainActivity,private val pick:()->Unit,private val treePicker:()->Unit,private val acePicker:()->Unit,private val repairPicker:()->Unit){
    private val app=act.applicationContext
    private val main=Handler(Looper.getMainLooper())
    private val io=Executors.newSingleThreadExecutor()
    private val libraryIo=Executors.newSingleThreadExecutor()
    private val libraryChecksIo=Executors.newSingleThreadExecutor()
    private val library=LibraryRepository(app)
    private val thumbs=ThreadPoolExecutor(1,1,20,TimeUnit.SECONDS,ArrayBlockingQueue(24),ThreadPoolExecutor.AbortPolicy())
    private val prefs=app.getSharedPreferences("preferences-v1",Context.MODE_PRIVATE)
    private val sessions=CameraSessionCoordinator()
    private val sessionGeneration=sessions.generation
    private val stop=AtomicBoolean()
    @Volatile private var foreground=false
    private val db=SessionCache(app)
    private val transferOwner=TransferCoordinator.shared(app)
    private val book get()=transferOwner.book
    private var usb:UsbPhotoSession?=null
    private var usbGrant:Closeable?=null
    private var usbKey:String?=null
    private val visibleOnly=ConcurrentHashMap.newKeySet<String>()
    private var radioPausedAt:Long?=null
    private val releaseIdleRadio=object:Runnable{
        override fun run(){
            if(foreground||stop.get()||aceRadio==null)return
            if(cancellation.isNotEmpty())main.postDelayed(this,60_000L) else reset()
        }
    }
    private fun clearRadioTimeout(){main.removeCallbacks(releaseIdleRadio);radioPausedAt=null}
    fun resumeForeground(){
        if(radioPausedAt?.let{AceSessionPolicy.expired(SystemClock.elapsedRealtime()-it,cancellation.isNotEmpty())}==true && aceRadio!=null)reset()
        clearRadioTimeout()
        if(!foreground){autoAce.resume();searched=false};foreground=true;ReleaseDownload.observer=updateObserver;renderDownload();watchAce();if(!stop.get()){if(reader!=null)visiblePreviews(visiblePreviewIds);pumpLocalChecks()}}
    fun pauseForeground(){foreground=false;videoTicket++;state.playback?.stream?.close();stopAceWatch();burstEpoch.incrementAndGet();if(state.burstLoading)state=state.copy(burstLoading=false,burstMessage="已停止候选读取，请重新请求");stopPreviewRequests(true);localTrashFence.invalidate();if(visibleOnly.isNotEmpty()){val a=aceSession;if(a!=null)Thread({a.cancelRead()},"LensFlow-pause-copy").start()};if(state.playback!=null)state=state.copy(playback=null);if(aceRadio!=null && !aceLinking && state.connection.online){
            radioPausedAt=SystemClock.elapsedRealtime()
            main.removeCallbacks(releaseIdleRadio)
            main.postDelayed(releaseIdleRadio,AceSessionPolicy.IDLE_MS)
            val port=aceRadio
            if(cancellation.isEmpty() && detailPending.isEmpty())Thread({port?.stopPreview()},"LensFlow-pause-preview").start()
        }else if(wifiResource.get()!=null||wifiForegroundAttempt||aceRadio!=null||aceLinking)reset()
        if(aceRadio==null)visibleOnly.forEach{id->cancellation[id]?.let{token->if(transferOwner.cancel(id,token))queuedCancelled(id)}}}
    private var wifiForegroundAttempt=false
    private val wifiResource=java.util.concurrent.atomic.AtomicReference<Closeable?>(null)
    private var wifiSession:WifiAlbum?=null
    // Only accessed on main, except the per-request future. Never persist or pass passwords via intents.
    private var cancelLogin:(()->Unit)?=null
    private fun login(g:Long,authority:String):Pair<CharArray,CharArray>?{
        val reply=CompletableFuture<Pair<CharArray,CharArray>?>()
        var dialog:AlertDialog?=null
        val cancel={reply.complete(null);dialog?.dismiss();Unit}
        main.post{
            if(!valid(g)||reply.isDone||!act.hasWindowFocus()||act.isFinishing||act.isDestroyed)reply.complete(null)
            else {
                cancelLogin=cancel
                runCatching{dialog=promptCameraLogin(act,authority,{reply.complete(null)},{u,p->
                    if(!valid(g)||!reply.complete(u to p)){u.fill(0.toChar());p.fill(0.toChar())}
                })}.onFailure{reply.complete(null)}
            }
        }
        return try{reply.get(90,TimeUnit.SECONDS)}catch(e:Exception){
            if(!reply.complete(null))reply.getNow(null)?.let{it.first.fill(0.toChar());it.second.fill(0.toChar())}
            null
        }finally{main.post{if(cancelLogin===cancel)cancelLogin=null;dialog?.dismiss()}}
    }
    private fun stopWifi(){cancelLogin?.invoke();cancelLogin=null;wifiForegroundAttempt=false;wifiSession=null;wifiResource.getAndSet(null)?.let{r->Thread({runCatching{r.close()}},"LensFlow-wifi-close").start()}}
    @Volatile private var aceSession:AceDirectorySession?=null
    private var aceRadio:AceWirelessReadPort?=null
    private var aceHandshake:Closeable?=null
    private var aceLinking=false
    private var currentAceKey:String?=null
    private var acePageVisible=false
    private val autoAce=AceAutoConnect()
    private val connectivity by lazy { app.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager }
    private var listener:ConnectivityManager.NetworkCallback?=null
    private fun pairedKey()=prefs.getString(AcePairing.PREF,null)?.takeIf(AcePairing::valid)
    private fun stopAceWatch(){
        listener?.let { runCatching { connectivity.unregisterNetworkCallback(it) } }
        listener=null
    }
    private var searchingFromPage=false
    private var searched=false
    private var chooser:AlertDialog?=null
    private fun nearbyPermissions()=buildList {
        add("android.permission.BLUETOOTH_SCAN")
        add("android.permission.BLUETOOTH_CONNECT")
        if(android.os.Build.VERSION.SDK_INT>=33)add("android.permission.NEARBY_WIFI_DEVICES")
        else {add("android.permission.ACCESS_COARSE_LOCATION");add("android.permission.ACCESS_FINE_LOCATION")}
    }.filter{app.checkSelfPermission(it)!=android.content.pm.PackageManager.PERMISSION_GRANTED}
    @android.annotation.SuppressLint("MissingPermission")
    private fun bluetoothOn()=runCatching{app.getSystemService(android.bluetooth.BluetoothManager::class.java)?.adapter?.isEnabled==true}.getOrDefault(false)
    private fun watchAce(){
        if(!foreground || !acePageVisible || stop.get() || !state.aceMayConnectWifi() ||
            !aceAllowed() || pairedKey()==null || autoAce.paused || pendingAcePicker!=null ||
            CameraWifi(app).permissionNeeded()!=null) {
            stopAceWatch()
            return
        }
        if(!searched && act.wifiOn() && nearbyPermissions().isEmpty() && bluetoothOn() && cancellation.isEmpty() &&
            runCatching{AceHotspot.select(connectivity,true)==null}.getOrDefault(false)){
            searched=true
            connectAce(expected=pairedKey(),discovery=true)
            return
        }
        if(listener!=null)return
        val callback=object:ConnectivityManager.NetworkCallback(){
            override fun onLinkPropertiesChanged(network:Network,lp:LinkProperties){
                if(listener!==this || !foreground || !acePageVisible || stop.get() ||
                    !state.aceMayConnectWifi() || !aceAllowed() || pendingAcePicker!=null ||
                    cancellation.isNotEmpty() || !AceHotspot.matches(lp))return
                // Query the current network after the framework callback, then recheck ownership.
                main.post {
                    if(listener!==this || !foreground || !acePageVisible || !state.aceMayConnectWifi() ||
                        stop.get() || cancellation.isNotEmpty() || pendingAcePicker!=null || !aceAllowed())return@post
                    val key=pairedKey() ?: return@post
                    if(runCatching{AceHotspot.select(connectivity,true)}.getOrNull()!=network)return@post
                    if(autoAce.begin(network.networkHandle))connectAce(expected=key,automatic=network)
                }
            }
            override fun onLost(network:Network){
                if(listener===this)autoAce.lost(network.networkHandle)
            }
        }
        val request=NetworkRequest.Builder().addTransportType(NetworkCapabilities.TRANSPORT_WIFI).build()
        listener=callback
        try{connectivity.registerNetworkCallback(request,callback,main)}
        catch(e:RuntimeException){listener=null}
    }
    private fun forgetAce(){
        prefs.edit().remove(AcePairing.PREF).apply()
        autoAce.pause()
        stopAceWatch()
        state=state.copy(aceRemembered=false)
    }
    private val handshakeLimit=155_000L
    private var aceTimeout:Runnable?=null
    private fun stopRadio(){
        clearRadioTimeout()
        chooser?.dismiss();chooser=null
        currentAceKey=null
        aceTimeout?.let(main::removeCallbacks);aceTimeout=null;aceLinking=false
        val pending=aceHandshake;val radio=aceRadio;aceHandshake=null;aceRadio=null
        if(pending!=null || radio!=null)Thread({runCatching{pending?.close()};runCatching{radio?.close()}},"LensFlow-radio-close").start()
    }
    private var aceConsentDialog:AlertDialog?=null
    private fun aceAllowed()=AcePrivacyPolicy.allowed(BuildConfig.PRIVATE_CAMERA_EDITION,AceSdkBinding.available,prefs.getInt(AcePrivacyPolicy.PREF_KEY,0))
    private fun showAcePrivacy(onAccepted:(()->Unit)?=null){
        if(!BuildConfig.PRIVATE_CAMERA_EDITION||!AceSdkBinding.available||act.isFinishing||act.isDestroyed||aceConsentDialog?.isShowing==true)return
        val accepted=aceAllowed()
        fun rememberDecision(allow:Boolean){
            val edit=prefs.edit().putInt(AcePrivacyPolicy.SEEN_KEY,AcePrivacyPolicy.NOTICE_REVISION)
            if(allow)edit.putInt(AcePrivacyPolicy.PREF_KEY,AcePrivacyPolicy.NOTICE_REVISION)else edit.remove(AcePrivacyPolicy.PREF_KEY)
            // Gate uses in-memory SharedPreferences immediately. Never accept without explicit choice.
            edit.apply()
            if(!allow){forgetAce();if(aceRadio!=null||aceLinking)reset()}
            if(allow&&onAccepted!=null){main.post{if(foreground&&!stop.get())onAccepted()};return}
            say(if(allow)"已记录影石 SDK 同意。仅在您主动连接时启动。" else "影石 SDK 功能未启用；目录和其他相机功能仍可用。")
        }
        val msg=AcePrivacyPolicy.DISCLOSURE+(if(accepted)"\n\n当前已同意。若撤回，将清除记住的相机并关闭正在使用的影石无线会话；如需立即停止已初始化 SDK 的整个进程，请退出并通过系统停止本应用。" else "\n\n只有选择同意后才允许启动影石 SDK，不同意也可继续使用其他功能。")
        val dialog=AlertDialog.Builder(act).setTitle("影石 SDK 隐私与用户选择").setMessage(msg)
            .setNeutralButton("阅读影石隐私政策",null)
        if(accepted){
            dialog.setNegativeButton("关闭",null).setPositiveButton("撤回并断开"){_,_->rememberDecision(false)}
        }else{
            dialog.setNegativeButton("不同意，继续使用"){_,_->rememberDecision(false)}
                .setPositiveButton("同意影石 SDK 隐私"){_,_->rememberDecision(true)}
                .setOnCancelListener{rememberDecision(false)}
        }
        val shown=dialog.create();aceConsentDialog=shown
        shown.setOnDismissListener{if(aceConsentDialog===shown)aceConsentDialog=null}
        shown.show()
        shown.getButton(AlertDialog.BUTTON_NEUTRAL).setOnClickListener{
            runCatching{act.startActivity(Intent(Intent.ACTION_VIEW,Uri.parse(AcePrivacyPolicy.PRIVACY_URL)).addCategory(Intent.CATEGORY_BROWSABLE))}
                .onFailure{say("无法打开浏览器。请手动访问影石官网隐私政策。")}
        }
    }
    private fun connectAce(remember:Boolean=false,expected:String?=null,automatic:Network?=null,discovery:Boolean=false){
        if(!foreground || cancellation.isNotEmpty() || !state.aceMayConnectWifi())return
        if(!aceAllowed()){
            val generation=sessionGeneration.get()
            if(automatic==null&&!discovery)showAcePrivacy{if(valid(generation))connectAce(remember,expected)}
            return
        }
        if(!act.wifiOn()&&automatic==null&&!discovery){
            val generation=sessionGeneration.get()
            searched=true
            stopAceWatch()
            act.enableWifi{enabled->
                if(valid(generation)&&foreground&&state.aceMayConnectWifi()){
                    if(enabled&&act.wifiOn())connectAce(remember,expected)
                    else say("连接相机需要开启 Wi-Fi")
                }
            }
            return
        }
        stopAceWatch()
        searched=true
        val g=reset();aceLinking=true;searchingFromPage=acePageVisible
        state=state.copy(status=null,connection=state.connection.copy(name="Insta360 Ace Pro",busy=true,
            status="正在准备连接",detail=""))
        fun failure(reason:String){
            if(valid(g)){autoAce.pause();reset();state=state.copy(connectionFailure=true,status=reason)}
        }
        val timeout=Runnable{if(valid(g)&&aceLinking)failure(
            if(aceRadio==null)"相机连接超时，请确认机身授权" else "读取首屏目录超时，请检查相机和存储卡后重试"
        )}
        aceTimeout=timeout;main.postDelayed(timeout,handshakeLimit)
        fun launch(){
            if(!valid(g))return
            if(!foreground || !aceAllowed() || CameraWifi(app).permissionNeeded()!=null ||
                (automatic!=null && (pairedKey()!=expected || !acePageVisible))){
                failure("未取得影石无线连接授权");return
            }
            try {
                val selected=AceHotspot.select(connectivity,true)
                if(automatic!=null && automatic!=selected){failure("相机热点已断开");return}
                if(selected==null){
                    val missing=nearbyPermissions()
                    if(missing.isNotEmpty()){
                        if(discovery){failure("需要附近设备权限");return}
                        act.requestNearby(missing.toTypedArray()){ok->
                            if(ok&&nearbyPermissions().isEmpty())launch() else failure("请允许访问附近设备，或手动连接相机热点")
                        }
                        return
                    }
                    if(!bluetoothOn()){
                        if(discovery){failure("请打开蓝牙");return}
                        act.enableBluetooth{if(it&&bluetoothOn())launch() else failure("请打开蓝牙，或手动连接相机热点")}
                        return
                    }
                }else autoAce.mark(selected.networkHandle)
                aceHandshake=AceRadioClient(app,selected,
                    {step->if(valid(g)&&aceLinking)state=state.copy(connection=state.connection.copy(status=step))},
                    {names,answer->
                        if(valid(g)&&foreground&&aceLinking){
                            chooser=AlertDialog.Builder(act).setTitle("选择相机")
                                .setItems(names.toTypedArray()){_,i->answer(i)}
                                .setOnCancelListener{if(valid(g)){autoAce.pause();reset()}}.show()
                        }
                    },expected){result->
                    val link=result.getOrNull()
                    val key=link?.fingerprint
                    if(!valid(g) || !foreground || !aceAllowed() || !AcePairing.accepts(expected,key) || link==null){
                        link?.close()
                        failure(result.exceptionOrNull()?.message ?: "相机身份或授权已变化")
                    }else{
                        // Keep the deadline until the first verified catalog has arrived.
                        val session=AceWirelessReadPort(link)
                        aceRadio=session;reader=session;currentAceKey=key
                        session.setOnLost{main.post{if(valid(g)&&aceRadio===session){
                            reset();say("影石无线连接或存储卡已变化，已停止读取");watchAce()
                        }}}
                        state=state.copy(connection=state.connection.copy(busy=true,online=true,status="已授权，只读",detail="正在读取相机目录"))
                        radioPage(session,g,true,if(remember)key else null)
                    }
                }.bind()
            }catch(e:Exception){failure("无法启动无线连接，请检查 Wi-Fi 和局域网权限")}
        }
        val perm=CameraWifi(app).permissionNeeded()
        if(perm==null)launch()
        else if(automatic!=null)failure("局域网权限已失效，请手动连接")
        else try{act.requestLan(perm){if(it)launch() else failure("未授权局域网访问")}}
        catch(e:RuntimeException){failure("无法申请局域网权限，请检查系统设置")}
    }
    /** Worker-owned incremental catalog presentation. Re-evaluate the affected pairing closure
     * only; keep untouched row metadata and stable render IDs. Never infer missing rows from a partial page. */
    private fun mergePage(cache:PagePresentation,items:List<Asset>,wifi:Boolean=false,ace:AceDirectorySession?=null,radio:Boolean=false):List<LensPhoto>{
        val delta=cache.index.upsert(items)
        items.forEach{cache.ids[it.ref]=assetId(it)}
        val impacted=(delta.removedShots+delta.affected).flatMap{it.members}.map(::assetId).toSet()
        impacted.mapNotNull{cache.owners[it]}.toSet().forEach{cache.photos.remove(it)}
        impacted.forEach{cache.owners.remove(it)}
        val affected=delta.affected.flatMap{it.members}.distinctBy{it.ref}
        present(affected,false,wifi,ace,radio).forEach{p->cache.photos[p.id]=p;p.members.forEach{m->cache.owners[m.id]=p.id}}
        return cache.index.shots().asSequence().flatMap{it.members.asSequence()}
            .mapNotNull{cache.ids[it.ref]?.let(cache.owners::get)}.distinct().mapNotNull{cache.photos[it]}.toList()
    }
    private fun pageCamera(source:SourcePort,usbSource:UsbPhotoSession?,g:Long,first:Boolean=false){
        val paged=source as? dev.lensflow.core.PagedCameraCatalog?:return
        if(!valid(g)||(!first&&(reader!==source||state.connection.busy||!state.aceHasMore)))return
        state=state.copy(connection=state.connection.copy(busy=true,detail="读取目录页"))
        val prior=if(first)emptyMap() else camera
        val p=pagePresentation
        work{try{
            val page=paged.nextCatalogPage(64)
            if(!valid(g))return@work
            val replaced=page.items.mapTo(hashSetOf()){it.ref};val all=LinkedHashMap(prior.filterValues{it.ref !in replaced});page.items.forEach{all[assetId(it)]=it}
            val isWifi=source is WifiAlbum;val photos=mergePage(p,page.items,wifi=isWifi)
            if(page.complete)db.save(photos)
            ui{if(valid(g)){
                reader=source;usb=usbSource;wifiSession=source as? WifiAlbum;camera=all
                state=state.copy(camera=photos,cameraRevision=state.cameraRevision+1,aceHasMore=page.hasMore,
                    connection=LensConnection(if(isWifi)"Wi-Fi 相机" else "USB 相机","已连接 · 只读",true,false,false,
                        if(page.complete)"目录读取完成 · 不支持写卡" else "仅已读取 ${all.size} 个文件 · 目录未完全覆盖",BuildConfig.PRIVATE_CAMERA_EDITION,true,ApprovedWifiProfiles.active!=null))
            }}
        }catch(e:Exception){ui{if(valid(g)){reset();say("目录读取中断；已保存文件保留，请重新连接")}}}}
    }
    private fun moreCamera(){
        val g=sessionGeneration.get();val current=reader
        when{
            aceRadio!=null->aceRadio?.let{radioPage(it,g)}
            aceSession!=null->aceSession?.let{acePage(it,g)}
            current is dev.lensflow.core.PagedCameraCatalog->pageCamera(current,usb,g)
            offlineCursor!=null&&offlineRevision!=null&&!state.connection.busy->{
                val cursor=offlineCursor!!;val revision=offlineRevision!!
                state=state.copy(connection=state.connection.copy(busy=true))
                work{try{
                    val page=db.readPage(cursor,80,revision)
                    val photos=page.items.map{it.copy(previewUri=previewFiles.find(it.id)?.let{f->Uri.fromFile(f).toString()},favorite=it.id in favorites())}
                    ui{if(valid(g)&&reader==null&&offlineCursor==cursor&&offlineRevision==revision){offlineCursor=page.nextPosition;state=state.copy(camera=state.camera+photos,aceHasMore=offlineCursor!=null,connection=state.connection.copy(busy=false))}}
                }catch(e:Exception){ui{if(valid(g)){offlineCursor=null;state=state.copy(aceHasMore=false,connection=state.connection.copy(busy=false));say("离线目录已更新，请重新连接")}}}}
            }
        }
    }
    private fun radioPage(s:AceWirelessReadPort,g:Long,first:Boolean=false,rememberKey:String?=null){
        if(!valid(g)||aceRadio!==s||(!first&&(!state.aceHasMore||state.connection.busy)))return
        state=state.copy(connection=state.connection.copy(busy=true))
        val prior=camera;val p=pagePresentation
        work{try{
            val page=s.nextPage(36);val replaced=page.items.mapTo(hashSetOf()){it.ref};val all=LinkedHashMap(prior.filterValues{it.ref !in replaced});for(a in page.items)all[assetId(a)]=a
            val photos=mergePage(p,page.items,radio=true);val more=page.more&&all.size<3600
            ui{if(valid(g) && aceRadio===s && aceAllowed()){
                if(first){
                    aceTimeout?.let(main::removeCallbacks)
                    aceTimeout=null
                    aceLinking=false
                }
                if(rememberKey!=null && rememberKey==currentAceKey){
                    prefs.edit().putString(AcePairing.PREF,rememberKey).apply()
                    autoAce.enable()
                    state=state.copy(aceRemembered=true)
                }
                camera=all;state=state.copy(camera=photos,aceHasMore=more,cameraRevision=state.cameraRevision+1,
                connection=state.connection.copy(online=true,busy=false,status="已授权，只读",detail="Ace Pro · 只读 Wi-Fi"),
                status=if(page.capped||page.more&&!more)"目录达到本轮安全上限" else null)}}
        }catch(e:Exception){ui{if(valid(g)){reset();state=state.copy(connectionFailure=true,status="连接已中断，请重试");watchAce()}}}}
    }
    private var pendingAcePicker:Long?=null
    private var aceTree:Uri?=null
    private fun stopAce(){
        stopRadio();aceTree=null;pendingAcePicker=null;val old=aceSession;aceSession=null
        if(old!=null)Thread({runCatching{old.close()}},"LensFlow-directory-close").start()
    }
    private fun chooseFamily(family:CameraFamily){
        if(family==state.cameraFamily)return
        if(cancellation.isNotEmpty()){say("请先完成或取消当前传输");return}
        stopAceWatch();reset();state=state.copy(cameraFamily=family,camera=emptyList(),status=null)
        prefs.edit().putString("cameraFamily",family.name).apply()
    }
    private fun pickAce(){
        if(state.cameraFamily!=CameraFamily.INSTA_ACE_PRO || cancellation.isNotEmpty() || state.connection.busy)return
        stopAceWatch();pendingAcePicker=sessionGeneration.get();acePicker()
    }
    fun onAceDirectoryPicked(uri:Uri?){
        val gen=pendingAcePicker;pendingAcePicker=null
        if(uri==null||gen==null||!valid(gen)||state.cameraFamily!=CameraFamily.INSTA_ACE_PRO)return
        openAce(uri)
    }
    private fun openAce(uri:Uri){
        val g=reset();aceTree=uri
        state=state.copy(camera=emptyList(),connection=state.connection.copy(busy=true))
        // Creating a session only validates the URI and allocates metadata. The first provider query runs on I/O.
        try{val session=AceDirectorySession.open(app.contentResolver,uri);aceSession=session;reader=session
            state=state.copy(aceFolderLabel="已授权文件夹");acePage(session,g,true)
        }catch(e:Exception){reset();say("无法读取所选目录，请重新选择")}
    }
    private fun acePage(s:AceDirectorySession,g:Long,first:Boolean=false){
        if(!valid(g)||aceSession!==s||(!first&&(!state.aceHasMore||state.connection.busy)))return
        state=state.copy(connection=state.connection.copy(busy=true))
        val prior=camera;val p=pagePresentation
        work{try{
            val page=s.nextPage(36);val replaced=page.items.mapTo(hashSetOf()){it.ref};val all=LinkedHashMap(prior.filterValues{it.ref !in replaced})
            for(a in page.items)all[assetId(a)]=a
            val photos=mergePage(p,page.items,ace=s);val more=page.hasMore && all.size<3600
            ui{if(valid(g)){camera=all;state=state.copy(camera=photos,aceHasMore=more,cameraRevision=state.cameraRevision+1,
                connection=state.connection.copy(online=false,busy=false,status="目录已就绪",detail="只读素材目录"),
                status=if(page.truncated || page.hasMore&&!more)"目录过大或仅部分可读，可选择更具体的子目录" else null)}}
        }catch(e:Exception){ui{if(valid(g)){reset();state=state.copy(camera=emptyList());say("无法继续读取目录，请重新选择")}}}}
    }
    @Volatile private var videoTicket=0L
    private fun play(e:LensAction.PlayLocalVideo){
        val g=sessionGeneration.get();val a=camera[e.photoId];val local=copies[e.photoId];val sess=aceSession
        val radio=aceRadio
        if(e.source==Source.CAMERA && radio!=null && a!=null && !e.preferProxy && a.name.substringAfterLast('.').lowercase() in setOf("mp4","mov")){
            if(cancellation.isNotEmpty()||detailPending.isNotEmpty())return say("请等待当前传输完成")
            val token=++videoTicket
            stopPreviewRequests(true)
            say(if(e.cache)"正在缓存原片，完成后自动播放…" else "正在读取视频…")
            work{
                val stream=runCatching{
                    val video=AceVideoSource(radio,a.ref){valid(g)&&foreground&&token==videoTicket}
                    if(AceSessionPolicy.tryCache(video.size,e.cache,!e.cache && video.seekable())){
                        ui{if(valid(g)&&token==videoTicket)say("正在缓存视频 · "+SizeText(video.size))}
                        if(!video.cache(AceSessionPolicy.MANUAL_LIMIT)&&e.cache){video.close();error("Cache unavailable")}
                    }
                    if(video.localFd!=null)runCatching{
                        val image=video.cover()
                        if(image!=null&&valid(g)&&token==videoTicket){
                            val dir=thumbnailDir().apply{mkdirs()}
                            val target=File(dir,e.photoId+".thumb")
                            val tmp=File.createTempFile("cover-",".part",dir)
                            try{
                                tmp.writeBytes(image)
                                if(tmp.renameTo(target)){
                                    val removed=previewFiles.record(target,setOf(e.photoId))
                                    ui{if(valid(g)){
                                        removed.forEach{cached.remove(it);previewSchedule.evict(it)}
                                        if(e.photoId !in removed)cached[e.photoId]=Uri.fromFile(target).toString()
                                        state=state.copy(cameraPreviews=cached.toMap())
                                    }}
                                }
                            }finally{tmp.delete()}
                        }
                    }
                    video
                }.getOrNull()
                val reason=if(stream==null && e.cache)radio.fileIssue().ifBlank{"原片缓存未完成，请检查可用空间和相机连接"} else "相机未返回视频大小"
                ui{
                    if(!valid(g)||!foreground||token!=videoTicket)stream?.close()
                    else if(stream==null){say(reason);visiblePreviews(visiblePreviewIds)}
                    else state=state.copy(playback=LensPlayback("",a.name,false,stream),status=null)
                }
            }
            return
        }
        work{val uri=if(e.source==Source.LOCAL)local?.takeIf{it.mime.startsWith("video/")}?.uri
            else if(a!=null&&sess!=null)sess.playbackUri(a.ref,e.preferProxy) else null
            ui{if(valid(g)&&act.hasWindowFocus()){
                if(uri?.scheme=="content")state=state.copy(playback=LensPlayback(uri.toString(),if(e.source==Source.LOCAL)local?.name.orEmpty() else a?.name.orEmpty(),e.source!=Source.LOCAL&&e.preferProxy))
                else say("当前视频不可读取，请重新选择素材")
            }}
        }
    }
    private var reader:SourcePort?=null
    private var demo:DemoDeleteSandbox?=null
    private var camera=emptyMap<String,Asset>()
    @Volatile private var copies=emptyMap<String,PublishedPhoto>()
    @Volatile private var libraryReceipts=emptyMap<String,PublishedPhoto>()
    @Volatile private var loadedLibraryRevision=-1L
    private val checkedLocal=ConcurrentHashMap.newKeySet<String>()
    @Volatile private var localVisibleDesired=emptyList<String>()
    private var localCheckActive=false
    @Volatile private var localAvailability=ConcurrentHashMap<String,MediaAvailability>()
    private val shareTargetEpoch=AtomicLong()
    private val burstEpoch=AtomicLong()
    private var pendingImportedIds=emptySet<String>()
    fun viewImportedBatch(ids:List<String>){pendingImportedIds=ids.distinct().take(12).filter{runCatching{UUID.fromString(it)}.isSuccess}.toSet()}
    private val localGen=AtomicLong()
    private val saved=ConcurrentHashMap<String,String>()
    // Link the exact bytes displayed during this session. Never trust a name or a thumbnail.
    private data class FullJpeg(val file:File,val sha:String)
    private val fullJpegs=ConcurrentHashMap<String,FullJpeg>()
    private val manualPairs=ConcurrentHashMap<String,String>()
    private val splitPairs=ConcurrentHashMap.newKeySet<String>()
    private val cached=ConcurrentHashMap<String,String>()
    private class PagePresentation {
        val index=dev.lensflow.core.GalleryIndex()
        val photos=HashMap<String,LensPhoto>();val owners=HashMap<String,String>();val ids=HashMap<dev.lensflow.core.Ref,String>()
    }
    @Volatile private var pagePresentation=PagePresentation()
    private var offlineCursor:Int?=null
    private var offlineRevision:Long?=null
    private val requested=ConcurrentHashMap.newKeySet<String>()
    private val previewFiles=PreviewFileCache(File(app.cacheDir,"lens-thumbs"))
    private val previewSchedule=dev.lensflow.core.VisiblePreviewScheduler<String>(clockMs={SystemClock.elapsedRealtime()})
    private var previewRetry:Runnable?=null
    private var visiblePreviewIds=emptyList<String>()
    private val cacheEpoch=AtomicLong()
    private val cancellation=transferOwner.cancellation
    private val ownedTransfers=ConcurrentHashMap.newKeySet<String>()
    private fun queuedCancelled(id:String){
        ownedTransfers.remove(id);visibleOnly.remove(id)
        if(!stop.get())state=state.copy(transfers=state.transfers.map{if(it.id==id)it.copy(status="未开始，已取消",canCancel=false,phase=TransferPhase.CANCELLED)else it})
    }
    private fun cancelOwnedTransfers(){ownedTransfers.forEach{id->cancellation[id]?.let{token->if(transferOwner.cancel(id,token))queuedCancelled(id)}}}
    private val retryGroup=mutableMapOf<String,List<String>>()
    private val localTrashFence=dev.lensflow.core.ReviewFence({SystemClock.elapsedRealtime()})
    private var reviewGeneration=0L
    private var ticketDeadline=0L
    private var reviewedRevision=0L
    private val defaultPresets=listOf("自然精修","风景摄影","人像优化","杂乱元素去除","光影及色彩优化","朋友圈出片")
    private fun appPrompts():Map<String,String> = runCatching{val o=org.json.JSONObject(prefs.getString("appPrompts","{}")!!);o.keys().asSequence().associateWith{o.getString(it)}}.getOrDefault(emptyMap())
    private fun choices()=runCatching {val a=JSONArray(prefs.getString("presets",null)?:return defaultPresets);(0 until a.length()).map{a.getString(it)}}.getOrDefault(defaultPresets)
    private fun settings()=LensSettings(
        filterOrder=FilmLooks.ordered(prefs.getString("looks-order-v1",null).orEmpty().split(",")),
        hiddenFilters=prefs.getStringSet("looks-hidden-v1",emptySet()).orEmpty().intersect(FilmLooks.byId.keys),
        theme=runCatching { ThemeChoice.valueOf(prefs.getString("theme","SYSTEM")!!) }.getOrDefault(ThemeChoice.SYSTEM),
        glass=runCatching { GlassChoice.valueOf(prefs.getString("glass","AUTO")!!) }.getOrDefault(GlassChoice.AUTO),
        columns=prefs.getInt("cols",3).coerceIn(2,6), preset=prefs.getString("preset",defaultPresets.first()).orEmpty(),
        presets=choices(),promptByApp=appPrompts(),lastCameraAddress=prefs.getString("lastWifi",null),destination=tree()?.let{runCatching{android.provider.DocumentsContract.getTreeDocumentId(it).substringAfterLast('/').substringAfterLast(':')}.getOrNull()?.takeIf{it.isNotBlank()}?:"已授权目录"} ?: "本地相册（Pictures / Movies）",shareTarget=prefs.getString("app",null))
    var state by mutableStateOf(LensScreenState(pickCollectionIds=prefs.getStringSet("pickCollection-v1",emptySet()).orEmpty().toSet(),jpegPrivacyReady=true,aceSdkAvailable=AceSdkBinding.available,aceRemembered=pairedKey()!=null,cameraFamily=runCatching{CameraFamily.valueOf(prefs.getString("cameraFamily",if(BuildConfig.PRIVATE_CAMERA_EDITION)"CANON_R50" else "INSTA_ACE_PRO")!!)}.getOrDefault(CameraFamily.CANON_R50),demoAvailable=DemoArchive.enabled,settings=settings(),connection=LensConnection(usbEnabled=true,wifiEnabled=BuildConfig.PRIVATE_CAMERA_EDITION,wifiAlbumEnabled=ApprovedWifiProfiles.active!=null)))
        private set
    private fun ui(f:()->Unit){if(!stop.get()) main.post{if(!stop.get())f()}}
    private fun work(f:()->Unit){if(!stop.get()) io.execute {try{f()}catch(e:Exception){ui{say(e.message?.take(200)?:"操作未完成")}}}}
    private fun say(s:String){state=state.copy(status=s)}
    private fun pub()=PhotoPublisher(app)
    private fun assetId(a:Asset)=hash(listOf(a.ref.epoch.cameraId,a.ref.epoch.session,a.ref.epoch.card,a.ref.storage,a.ref.folder,a.ref.locator,a.revision).joinToString("\u0000"))
    private fun hex(bytes:ByteArray):String{val alphabet="0123456789abcdef";return buildString(bytes.size*2){for(x in bytes){val n=x.toInt() and 255;append(alphabet[n ushr 4]);append(alphabet[n and 15])}}}
    private fun hash(s:String)=hex(MessageDigest.getInstance("SHA-256").digest(s.toByteArray(Charsets.UTF_8)))
    private fun favorites()=prefs.getStringSet("favorites",emptySet()).orEmpty()
    private fun day(ms:Long?)=ms?.takeIf{it>0}?.let{Instant.ofEpochMilli(it).atZone(ZoneId.systemDefault()).toLocalDate().toString()}?:"undated"
    private fun tree()=prefs.getString("tree",null)?.let(Uri::parse)
    private fun valid(g:Long)=!stop.get() && g==sessionGeneration.get()
    private fun thumbnailDir()=File(app.cacheDir,"lens-thumbs")
    fun start(){work{
        val offlinePage=db.readPage()
        val offline=offlinePage.items.map{p->p.copy(previewUri=previewFiles.find(p.id)?.let{Uri.fromFile(it).toString()})}
        ui{if(state.cameraFamily==CameraFamily.CANON_R50&&sessionGeneration.get()==0L&&state.camera.isEmpty()){
            offlineCursor=offlinePage.nextPosition;offlineRevision=offlinePage.snapshotRevision
            state=state.copy(camera=offline.map{p->p.copy(favorite=p.id in favorites())},aceHasMore=offlineCursor!=null)
        }}
        // Startup reports uncertain work, but expensive digest verification is user-triggered.
        // The first offline window is displayed before opening the potentially large job ledger.
        val publisher=pub();val interrupted=publisher.recover()
        val rows=book.all();val awaiting=rows.filter{it.state in setOf(dev.lensflow.core.JobState.QUEUED,dev.lensflow.core.JobState.NEEDS_RECONCILE)}.takeLast(50)
        val recentBatch=rows.filter{it.state==dev.lensflow.core.JobState.DONE&&it.batchId!=null}.maxByOrNull{it.completedAtMs?:0L}?.batchId
        val recent=recentBatch?.let{bid->rows.filter{it.batchId==bid&&it.state==dev.lensflow.core.JobState.DONE}.mapNotNull{publisher.publishedFor(it.publishedReceiptId?:it.id)?.id}.toSet().takeIf{it.isNotEmpty()}?.let{LensSavedBatch(bid.toString(),it,it.size)}}
        ui{
            val knownJobs=rows.map{it.id.toString()}.toSet()
            val other=interrupted.filter{it.id !in knownJobs}.take(50).map{notice->
                LensTransfer(notice.id,"上次保存 · "+notice.displayName,"需核对；不会自动重发",0,null,canReconcile=true)
            }
            if(awaiting.isNotEmpty()||recent!=null||other.isNotEmpty())state=state.copy(lastSavedBatch=state.lastSavedBatch?:recent,transfers=awaiting.groupBy{it.batchId?:it.id}.map{(batch,items)->
                LensTransfer(batch.toString(),"上次传输 · ${items.size} 个文件",if(items.any{it.state==dev.lensflow.core.JobState.NEEDS_RECONCILE})"需核对是否已保存" else "未执行；重新连接并明确选择",0,null,canReconcile=items.any{it.state==dev.lensflow.core.JobState.NEEDS_RECONCILE})
            }+other+state.transfers)
            if(interrupted.isNotEmpty())say("有 ${interrupted.size} 项保存结果需核对，未自动重试。")
        }
    }}
    private fun presentLocal(p:PublishedPhoto,access:MediaAvailability,all:Map<String,PublishedPhoto>,marks:Set<String>):LensPhoto {
        val fmt=if(p.name.endsWith(".cr3",true)||p.name.endsWith(".dng",true))Format.RAW else if(p.mime.startsWith("video/"))Format.VIDEO else if(p.mime=="image/jpeg")Format.JPEG else Format.OTHER
        val readable=access==MediaAvailability.AVAILABLE
        val member=LensMember(p.id,p.name,fmt,p.bytes,true,p.sourceVerified,null,readable,readable&&canTrash(p.uri),availability=access)
        val info=listOf("来源" to when(p.origin){"derivative"->"第三方导入结果";"import"->"用户导入";"ace-wifi"->"已授权的影石无线相机";"ace-directory"->"已授权的影石素材目录";else->"相机保存"},"大小" to "${p.bytes} B","格式" to p.mime)+listOfNotNull(p.createdAtMs?.let{"入库日期" to day(it)},prefs.getString("originOf:"+p.id,null)?.let{all[it]}?.name?.let{"关联原图" to it})
        val label=when(access){MediaAvailability.NEEDS_PERMISSION->"需要重新授权目录";MediaAvailability.CHANGED->"文件缺失或已变化";MediaAvailability.CHECKING->"待检查访问权限";else->if(fmt==Format.RAW)"RAW 原始文件 · 无预览" else "本地文件"}
        val image=p.uri.toString().takeIf{readable&&(fmt==Format.JPEG||fmt==Format.OTHER)}
        return LensPhoto(p.id,p.name,listOf(member),date=p.createdAtMs?.let{day(it)}?:"日期未知",previewUri=image,detailUri=image,videoUri=p.uri.toString().takeIf{readable&&fmt==Format.VIDEO},previewLabel=label,favorite=p.id in marks,origin=when(p.origin){"derivative"->LocalOrigin.DERIVATIVE;"import","ace-directory"->LocalOrigin.IMPORT;"ace-wifi","camera"->LocalOrigin.CAMERA_DOWNLOAD;else->LocalOrigin.UNKNOWN},info=info)
    }
    private fun localPairRows(rows:List<LensPhoto>):List<LensPhoto>{
        val byId=rows.associateBy{it.id};val seen=HashSet<String>()
        return buildList{
            for(row in rows){
                if(!seen.add(row.id))continue
                val otherId=prefs.getString("pairedReceipt:"+row.id,null)
                val other=otherId?.let(byId::get)
                if(other!=null&&other.id !in seen&&ReceiptPairPolicy.valid(row.id,other.id,row.members.single().format,other.members.single().format){prefs.getString("pairedReceipt:"+it,null)}){
                    seen.add(other.id)
                    val jpeg=if(row.members.single().format==Format.JPEG)row else other
                    val raw=if(jpeg===row)other else row
                    add(jpeg.copy(members=jpeg.members+raw.members,favorite=jpeg.favorite||raw.favorite,info=jpeg.info+("原件关系" to "JPEG + RAW · 已保存成员")))
                }else add(row)
            }
        }
    }
    private fun refreshLocalRow(row:LensPhoto,all:Map<String,PublishedPhoto>,access:Map<String,MediaAvailability>,marks:Set<String>):LensPhoto{
        val single=row.members.mapNotNull{m->all[m.id]?.let{presentLocal(it,access[m.id]?:MediaAvailability.CHECKING,all,marks)}}
        return localPairRows(single).firstOrNull{it.id==row.id}?:row
    }
    private fun splitLocalPair(memberId:String):Boolean{
        val row=state.local.firstOrNull{it.members.size==2&&it.members.any{m->m.id==memberId}}?:return false
        val editor=prefs.edit();row.members.forEach{editor.remove("pairedReceipt:"+it.id)};editor.apply()
        // Only association metadata changes. Both actual receipt rows and media remain intact.
        loadedLibraryRevision=-1L;reloadLocal();say("已拆分本地原件关系，文件未移动或删除")
        return true
    }
    fun reloadLocal(){
        if(stop.get())return
        val gen=localGen.incrementAndGet()
        val previous=state.local
        val validate=if(previous.isEmpty())emptySet() else localVisibleDesired.toSet()
        val access=ConcurrentHashMap<String,MediaAvailability>()
        localAvailability=access;checkedLocal.clear()
        state=state.copy(localLoading=true)
        libraryIo.execute{try{
            val revision=library.revision()
            val all=linkedMapOf<String,PublishedPhoto>()
            val warm=previous.isNotEmpty() && loadedLibraryRevision==revision
            var page:PublishedPage?=null
            if(warm)all.putAll(libraryReceipts) else{
                page=library.page(null,80);page.items.forEach{all[it.id]=it}
            }
            if(previous.isEmpty()){
                val initial=all.toMap();val rows=initial.values.map{presentLocal(it,MediaAvailability.CHECKING,initial,favorites())}
                ui{if(localGen.get()==gen){libraryReceipts=initial;copies=emptyMap();state=state.copy(local=localPairRows(rows),localLoading=true);pumpLocalChecks()}}
            }
            // First-screen metadata is available even while additional receipt pages are being read.
            // Visible provider I/O is dispatched to a separate, single-worker queue.
            while(page?.next!=null){
                if(stop.get()||localGen.get()!=gen)return@execute
                page=library.page(page.next,80);page.items.forEach{all[it.id]=it}
            }
            val required=(all.keys.take(24)+validate).distinct().take(80)
            for(id in required){
                if(stop.get()||localGen.get()!=gen)return@execute
                if(checkedLocal.add(id))all[id]?.let{access[id]=library.inspect(it)}
            }
            val marks=favorites();val snapshot=all.toMap();val stableRevision=revision.takeIf{library.revision()==it}?:-1L
            val rows=snapshot.values.map{presentLocal(it,access[it.id]?:MediaAvailability.CHECKING,snapshot,marks)}
            ui{if(localGen.get()==gen){
                libraryReceipts=snapshot;loadedLibraryRevision=stableRevision
                copies=snapshot.filterKeys{access[it]==MediaAvailability.AVAILABLE}
                val stable=localPairRows(rows.map{row->val current=access[row.id]?:MediaAvailability.CHECKING
                    if(row.members.first().availability==current)row else presentLocal(snapshot.getValue(row.id),current,snapshot,marks)})
                val changed=state.local.map{it.id}!=stable.map{it.id}
                val imported=pendingImportedIds.filter{snapshot[it]?.origin=="derivative"}.toSet();pendingImportedIds=emptySet()
                state=state.copy(local=stable,localLoading=false,localRevision=state.localRevision+(if(changed)1 else 0),
                    lastSavedBatch=if(imported.isNotEmpty())LensSavedBatch("imported-"+UUID.randomUUID(),imported,imported.size,openOnArrival=true,isDerivative=true)else state.lastSavedBatch)
                refreshSavedLabels();pumpLocalChecks()
            }}
        }catch(e:Exception){ui{if(localGen.get()==gen){state=state.copy(localLoading=false);say("本地目录暂不可读取，保留上次记录")}}}}
    }
    private fun validateLocalVisibility(ids:List<String>){
        localVisibleDesired=ids.distinct().take(80)
        pumpLocalChecks()
    }
    private fun pumpLocalChecks(){
        if(stop.get()||!foreground||localCheckActive)return
        val g=localGen.get();val access=localAvailability
        val all=libraryReceipts
        val desired=localVisibleDesired.toSet()
        val selected=desired.filter{it in all&&it !in checkedLocal}
        if(selected.isEmpty())return
        localCheckActive=true
        libraryChecksIo.execute{
            val result=ArrayList<Pair<PublishedPhoto,MediaAvailability>>()
            try{for(id in selected){
                if(g!=localGen.get()||stop.get()||!foreground)break
                if(id !in localVisibleDesired)continue
                val p=all[id]?:continue
                result.add(p to library.inspect(p))
            }}finally{
                ui{
                    localCheckActive=false
                    if(g==localGen.get()){
                        val current=libraryReceipts
                        val known=result.filter{(p,_)->current[p.id]==p}
                        known.forEach{(p,status)->access[p.id]=status;checkedLocal.add(p.id)}
                        if(checkedLocal.size>240){checkedLocal.retainAll(localVisibleDesired.toSet())}
                        val byId=known.associate{it.first.id to it.second}
                        val next=copies.toMutableMap();known.forEach{(p,status)->if(status==MediaAvailability.AVAILABLE)next[p.id]=p else next.remove(p.id)}
                        copies=next.toMap();val marks=favorites()
                        state=state.copy(local=state.local.map{p->if(p.members.any{it.id in byId})refreshLocalRow(p,current,access,marks)else p})
                    }
                    pumpLocalChecks()
                }
            }
        }
    }
    private fun reconcileTransfers(){
        if(cancellation.isNotEmpty())return say("请先完成当前传输")
        work{
            val publisher=pub();var settled=0
            for(record in book.all().filter{it.state==dev.lensflow.core.JobState.NEEDS_RECONCILE}){
                if(stop.get())break
                val p=publisher.publishedFor(record.id)?:runCatching{publisher.reconcileMedia(record.id.toString())}.getOrNull()
                if(p!=null&&verifyLocal(p){stop.get()}){book.settle(record.id,true);settled++}
            }
            // Incoming/import operations also have a publisher receipt, not necessarily a camera queue record.
            val known=book.all().map{it.id.toString()}.toSet()
            for(notice in publisher.recover().filter{it.id !in known}){
                if(stop.get())break
                if(runCatching{publisher.reconcileMedia(notice.id)}.getOrNull()!=null)settled++
            }
            val remaining=book.all().count{it.state==dev.lensflow.core.JobState.NEEDS_RECONCILE}+publisher.recover().count{it.id !in known}
            ui{reloadLocal();say("已核对 $settled 项；仍有 $remaining 项需核对。未自动重发或删除文件");if(remaining==0)state=state.copy(transfers=state.transfers.map{if(it.canReconcile)it.copy(canReconcile=false,status="已完成核对",phase=TransferPhase.DONE)else it})}
        }
    }
    private fun discardPrivateStages(){
        if(cancellation.isNotEmpty()||importBusy.get()||shareBusy.get())return say("请先完成当前读写任务")
        work{
            val publisher=pub()
            val eligible=publisher.recover().filter{it.state in setOf("FILE_STAGING","STAGED")}.map{it.id}
            ui{
                if(eligible.isEmpty()){say("没有确认尚未分配公开目标的私有暂存");return@ui}
                AlertDialog.Builder(act).setTitle("清理未发布的私有暂存？")
                    .setMessage("将核对并清理 ${eligible.size} 份应用私有中间文件；原始相机/本地相片和任何可能已经发布的文件均不动。任务不会自动重传。")
                    .setNegativeButton("取消",null).setPositiveButton("确认清理"){_,_->
                        if(cancellation.isNotEmpty()||importBusy.get()||shareBusy.get())return@setPositiveButton say("有活动任务，未清理")
                        work{
                            var count=0
                            for(id in eligible){
                                if(stop.get()||cancellation.isNotEmpty())break
                                if(publisher.discardInterruptedPrivateStage(id)){
                                    count++
                                    book.all().firstOrNull{it.id.toString()==id&&it.state==dev.lensflow.core.JobState.NEEDS_RECONCILE}?.let{book.settle(it.id,false)}
                                }
                            }
                            ui{say("已清理 $count 项私有暂存，原始与已发布文件未修改");reconcileTransfers()}
                        }
                    }.show()
            }
        }
    }
    private fun reset():Long {
        localTrashFence.invalidate()
        videoTicket++;state.playback?.stream?.close()
        val g=sessions.invalidate();burstEpoch.incrementAndGet();stopPreviewRequests(false);pagePresentation=PagePresentation();offlineCursor=null;offlineRevision=null;stopAce();stopWifi();usbGrant?.close();usbGrant=null
        cancelOwnedTransfers();requested.clear();cached.clear();saved.clear();fullJpegs.clear();manualPairs.clear();splitPairs.clear();retryGroup.clear()
        val prior=usb;usb=null;usbKey=null;reader=null;demo=null;camera=emptyMap()
        if(prior!=null)work {prior.close()}
        state=state.copy(connectionFailure=false,aceFolderLabel=null,aceHasMore=false,cameraPreviews=emptyMap(),burstCandidateIds=if(state.burstSource==Source.CAMERA)emptySet()else state.burstCandidateIds,burstLoading=false,playback=null,connection=LensConnection(usbEnabled=true,wifiEnabled=BuildConfig.PRIVATE_CAMERA_EDITION,wifiAlbumEnabled=ApprovedWifiProfiles.active!=null),deleteReview=null,cameraRevision=state.cameraRevision+1,cameraEpoch=state.cameraEpoch+1,camera=if(state.cameraFamily==CameraFamily.INSTA_ACE_PRO)emptyList() else state.camera.map{ it.copy(previewLabel="离线缓存",members=it.members.map{m->m.copy(readable=false,deleteAllowed=false)}) })
        return g
    }
    private fun favoriteKey(a:Asset)=a.sourceSha256?.lowercase()?.let{"sha256:$it"}?:assetId(a)
    private fun rememberSaved(a:Asset,p:PublishedPhoto){
        // The hint does not prove identity: it is never used for deduplication or deletion.
        a.weakIdentityHint?.let{prefs.edit().putString("saveHint:$it",p.id).apply()}
    }
    private fun changePair(first:String,second:String?){
        if(cancellation.isNotEmpty())return say("请先结束当前传输")
        val current=camera;val a=current[first]?:return say("文件已变化")
        if(second==null){
            val group=state.camera.firstOrNull{p->p.members.any{it.id==first}}?:return
            if(group.members.size<2)return say("此项未配对")
            group.members.forEach{splitPairs.add(it.id);manualPairs.remove(it.id)}
        }else{
            val b=current[second]?:return say("文件已变化")
            val pair=dev.lensflow.core.weakPairCandidates(current.values.toList()).singleOrNull{setOf(it.jpeg,it.raw)==setOf(a,b)}
                ?:return say("不能确认这一组文件：目录或元数据已变化")
            if(dev.lensflow.core.confirmedPair(pair,current.values.toList())==null)return say("配对证据已失效")
            val x=assetId(pair.jpeg);val y=assetId(pair.raw);manualPairs[x]=y;splitPairs.remove(x);splitPairs.remove(y)
        }
        val g=sessionGeneration.get();val src=reader;val directory=aceSession;val demoActive=state.connection.demo
        work{val rows=present(current.values.toList(),demoActive,src is WifiAlbum,ace=directory,wirelessAce=src is AceWirelessReadPort)
            if(valid(g)){val p=pagePresentation;p.photos.clear();p.owners.clear();rows.forEach{row->p.photos[row.id]=row;row.members.forEach{p.owners[it.id]=row.id}}};ui{if(valid(g)&&camera===current)state=state.copy(camera=rows,cameraRevision=state.cameraRevision+1)}}
    }
    private fun present(list:List<Asset>,isDemo:Boolean,wifi:Boolean=false,ace:AceDirectorySession?=null,wirelessAce:Boolean=false):List<LensPhoto> {
        val marks=favorites()
        val candidates=dev.lensflow.core.weakPairCandidates(list)
        val candidateIds=candidates.flatMap{p->listOf(assetId(p.jpeg) to assetId(p.raw),assetId(p.raw) to assetId(p.jpeg))}.toMap()
        val manual=candidates.filter{manualPairs[assetId(it.jpeg)]==assetId(it.raw) && assetId(it.jpeg) !in splitPairs && assetId(it.raw) !in splitPairs}
        val paired=manual.flatMap{listOf(it.jpeg.ref,it.raw.ref)}.toSet()
        val groups=pairAssets(list).flatMap{shot->
            if(shot.members.any{assetId(it) in splitPairs})shot.members.map{dev.lensflow.core.Shot(listOf(it))} else listOf(shot)
        }.filterNot{it.members.any{a->a.ref in paired}}+manual.map{dev.lensflow.core.Shot(listOf(it.jpeg,it.raw))}
        return groups.sortedByDescending{it.members.first().capturedAtMs?:0}.map { shot->
            val mm=shot.members.map { a->val id=assetId(a);val prior=saved[id]?.let{copies[it]};val cp=prior?.takeIf{dev.lensflow.core.canReuseOriginalDigest(a,it.sha256)||wirelessAce&&saved[id]==it.id}; LensMember(id,a.name,when(a.kind){Kind.JPEG->Format.JPEG;Kind.RAW->Format.RAW;else->if((ace!=null||wirelessAce)&&a.name.substringAfterLast('.').lowercase() in setOf("mp4","mov"))Format.VIDEO else Format.OTHER},a.bytes,cp!=null,cp?.sourceVerified==true,when(a.protection){Protection.YES->true;Protection.NO->false;else->null},true,isDemo && a.protection==Protection.NO,possibleSaved=cp==null && (prior!=null||a.weakIdentityHint?.let{prefs.getString("saveHint:$it",null)}!=null)) }
            val id=mm.first().id;val a=shot.members.first();val jr=mm.firstOrNull{it.format==Format.JPEG&&it.saved}?.id?.let{saved[it]}?.let{copies[it]}
            LensPhoto(id,a.name,mm,day(a.capturedAtMs),jr?.uri?.toString(),jr?.uri?.toString(),if(isDemo)"合成样片" else if(jr!=null)"本地原件" else if(wirelessAce)"无线相册 · 只读" else if(ace!=null)"目录缩略图" else "相机缩略图",favoriteKey(a) in marks || id in marks,
                pairCandidateId=if(mm.size==1)candidateIds[id] else null,proxyAvailable=ace?.hasProxy(a.ref)==true,info=listOf("来源" to if(isDemo)"模拟设备" else if(wirelessAce)"影石 Ace Pro · 无线" else if(ace!=null)"已授权素材目录" else if(wifi)"Wi-Fi 相机" else "USB 相机","成员" to mm.joinToString(" + "){it.format.name}),demoArt=if(isDemo)a.ref.locator.toIntOrNull() else null)
        }
    }
    private fun scan(g:Long,session:UsbPhotoSession):UsbCatalog{
        var count=0;var last=0L
        return session.catalog(onBatch={assets->
            if(!valid(g))throw java.util.concurrent.CancellationException()
            count+=assets.size
            if(count==assets.size){
                val first=present(assets,false).map{p->p.copy(previewLabel="目录正在载入",members=p.members.map{it.copy(readable=false,deleteAllowed=false)})}
                ui{if(valid(g))state=state.copy(camera=first,connection=state.connection.copy(busy=true,detail="已读取首批 ${first.size} 项，完成前仅供预览"))}
            }else if(SystemClock.elapsedRealtime()-last>700L){last=SystemClock.elapsedRealtime();val n=count
                ui{if(valid(g))state=state.copy(connection=state.connection.copy(detail="正在读取目录：$n 个文件"))}}
        })
    }
    private fun setCatalog(g:Long,s:UsbPhotoSession?,source:SourcePort,list:List<Asset>,isDemo:Boolean,complete:Boolean){
        if(!valid(g))return
        val liveMap=list.associateBy(::assetId);val isWifi=source is WifiAlbum;val photos=present(list,isDemo,isWifi);if(complete&&!isDemo)db.save(photos)
        ui{if(!valid(g)){if(s!=null)work{s.close()};return@ui}
            reader=source;usb=s;wifiSession=source as? WifiAlbum;camera=liveMap;if(isDemo)demo=DemoDeleteSandbox(list.first().ref.epoch,list)
            state=state.copy(camera=photos,cameraRevision=state.cameraRevision+1,connection=LensConnection(if(isDemo)"合成样机" else if(isWifi)"Wi-Fi 相机" else "USB 相机","已连接",true,false,isDemo,if(isDemo)"仅模拟数据" else if(isWifi)if(complete)"只读 Wi-Fi 会话 · 不支持写卡" else "只读 Wi-Fi · 仅显示本轮预算内已列出的文件" else if(complete)"只读 USB 会话 · 不支持写卡" else "只读 USB 会话 · 目录尚不完整",BuildConfig.PRIVATE_CAMERA_EDITION,true,ApprovedWifiProfiles.active!=null))
        }
    }
    private fun connect(method:ConnectMethod,address:String?){
        if(cancellation.isNotEmpty()||!state.canConnect(method))return say("当前来源或操作不可连接；请先完成现有任务")
        val g=reset();state=state.copy(connection=state.connection.copy(status="连接中",busy=true))
        when(method){
            ConnectMethod.DEMO->if(DemoArchive.enabled) work {val (list,s)=DemoArchive.create();setCatalog(g,null,s,list,true,true)} else fail(g,"正式构建无模拟相机")
            ConnectMethod.USB->work {val host=UsbCameraHost(app);val ds=host.devices();ui{
                if(!valid(g))return@ui
                fun select(key:String){try{usbKey=key;usbGrant=host.requestAccess(key){allowed->
                    if(valid(g))if(!allowed)ui{fail(g,"未获得 USB 授权")}else work{
                        var session:UsbPhotoSession?=null
                        try{val live=host.open(key){ui{if(valid(g)){reset();say("USB 已拔出")}}};session=live
                            if(valid(g))ui{if(valid(g)){usb=live;reader=live;pageCamera(live,live,g,true)}else work{live.close()}} else live.close()}
                        catch(e:Exception){session?.close();ui{fail(g,e.message?:"无法读取 USB 相机")}}
                    }
                }}catch(e:Exception){fail(g,e.message?:"连接已失效")}}
                when(ds.size){0->fail(g,"未发现 USB 相机，请检查数据线和相机导入模式");1->select(ds.first().key);else->AlertDialog.Builder(act).setTitle("选择 USB 相机").setItems(ds.map{it.label}.toTypedArray()){_,i->select(ds[i].key)}.setOnCancelListener{fail(g,"已取消")}.show()}
            }}
            ConnectMethod.WIFI_DIAGNOSTIC->if(BuildConfig.PRIVATE_CAMERA_EDITION)probeWifi(g,address) else fail(g,"公开版不包含厂商无线模块")
            ConnectMethod.WIFI_READ_ONLY->connectWifiAlbum(g,address)
        }
    }
    private fun fail(g:Long,s:String){if(valid(g)){wifiForegroundAttempt=false;state=state.copy(connectionFailure=true,connection=state.connection.copy(busy=false,online=false,status="未连接",detail=s),status=s)}}
    private val detailPending=ConcurrentHashMap.newKeySet<String>()
    private fun loadInfo(source:Source,photoId:String){
        val current=if(source==Source.LOCAL)state.local else state.camera
        val shot=current.find{it.id==photoId}?:return
        val uri=shot.detailUri?.let(Uri::parse)?:return
        if(shot.info.any{it.first=="EXIF"})return
        work{val ex=try{
            val desc=if(uri.scheme=="content")app.contentResolver.openFileDescriptor(uri,"r") else {
                val dir=File(app.cacheDir,"lens-detail").canonicalFile
                val file=File(uri.path?:"").canonicalFile
                if(uri.scheme=="file" && file.parentFile==dir && file.name==photoId+".jpg")android.os.ParcelFileDescriptor.open(file,android.os.ParcelFileDescriptor.MODE_READ_ONLY)else null
            }
            desc?.use{d->val x=android.media.ExifInterface(d.fileDescriptor);listOf("相机" to "Model","镜头" to "LensModel","感光度" to "PhotographicSensitivity","光圈" to "FNumber","曝光时长（秒）" to "ExposureTime","焦距（毫米）" to "FocalLength","拍摄时间" to "DateTimeOriginal").mapNotNull{(key,tag)->x.getAttribute(tag)?.trim()?.takeIf{v->v.isNotEmpty()}?.let{v->key to v.take(120)}}}.orEmpty()
        }catch(_:Exception){emptyList()}
            ui{fun enrich(p:LensPhoto)=if(p.id==photoId&&p.detailUri==uri.toString()&&p.info.none{it.first=="EXIF"})p.copy(info=p.info+("EXIF" to if(ex.isEmpty())"无可读取字段"else "本地文件")+ex)else p
                state=if(source==Source.LOCAL)state.copy(local=state.local.map(::enrich))else state.copy(camera=state.camera.map(::enrich))}
        }
    }
    private fun detail(photoId:String){
        val shot=state.camera.firstOrNull{it.id==photoId}?:return say("照片已变化")
        val a=shot.members.firstOrNull{it.format==Format.JPEG&&it.readable}?.id?.let{camera[it]}?:return say("该组没有可读取的 JPEG")
        val src=reader?:return say("需要重新连接");val gen=sessionGeneration.get();val cg=cacheEpoch.get()
        if(src is AceDirectorySession){work{val u=src.originalUri(a.ref);ui{if(valid(gen)&&u!=null)state=state.copy(camera=state.camera.map{if(it.id==photoId)it.copy(detailUri=u.toString(),previewLabel="JPEG 原件 · 只读预览")else it})}};return}
        if((a.bytes?:0)>128L*1024*1024)return say("该原图超过临时预览上限，请使用保存原图")
        if(src is AceWirelessReadPort && cancellation.isNotEmpty())return say("正在保存，请稍后查看原图")
        if(!detailPending.add(photoId))return
        if(src is AceWirelessReadPort)stopPreviewRequests(true)
        say("正在读取原图…")
        work{try{
            val dir=File(app.cacheDir,"lens-detail").apply{mkdirs()};val file=File(dir,"$photoId.jpg")
            if(!file.isFile){
                withVerifiedStage(a,src,{!valid(gen)||cg!=cacheEpoch.get()},{n->require(n<=128L*1024*1024){"预览超过大小上限"}}){stage,digest->
                    validateImport(stage,"image/jpeg",a.name)
                    val temp=File.createTempFile("detail-",".part",dir)
                    try{stage.inputStream().use{ins->temp.outputStream().use{out->ins.copyTo(out)}};check(valid(gen)&&cg==cacheEpoch.get()&&temp.renameTo(file));if(src is AceWirelessReadPort)fullJpegs[assetId(a)]=FullJpeg(file,digest)}
                    finally{temp.delete()}
                }
            }
            val existing=dir.listFiles().orEmpty().filter{it.isFile}.sortedBy{it.lastModified()};var occupied=existing.sumOf{it.length()}
            for(old in existing){if(occupied<=256L*1024*1024)break;val size=old.length();if(old!=file&&old.delete())occupied-=size}
            ui{if(valid(gen)&&cg==cacheEpoch.get())state=state.copy(camera=state.camera.map{p->if(p.id==photoId)p.copy(detailUri=Uri.fromFile(file).toString(),previewLabel="JPEG 原件 · 临时预览")else if(p.detailUri?.startsWith("file:")==true && !File(Uri.parse(p.detailUri).path?:"").isFile)p.copy(detailUri=null)else p},status="原图已就绪")}
        }finally{detailPending.remove(photoId);ui{if(valid(gen)&&foreground&&src is AceWirelessReadPort)visiblePreviews(visiblePreviewIds)}}}
    }
    private fun stopPreviewRequests(keep:Boolean){
        previewRetry?.let(main::removeCallbacks);previewRetry=null
        previewSchedule.invalidate(keep);if(keep)previewSchedule.updateVisible(emptyList())
        if(!keep)visiblePreviewIds=emptyList()
    }
    private var previewFocus:String?=null
    private fun visiblePreviews(ids:List<String>,focused:String?=null){
        if(focused!=previewFocus && focused!=null && !cached.containsKey(focused))previewSchedule.evict(focused)
        previewFocus=focused
        visiblePreviewIds=(ids+listOfNotNull(focused)).distinct().filter{it in camera}.take(128)
        previewSchedule.updateVisible(visiblePreviewIds,focused)
        pumpPreviews()
    }
    private fun thumb(id:String){if(id in camera)visiblePreviews(listOf(id)+visiblePreviewIds,id)}
    private fun pumpPreviews(){
        if(stop.get()||!foreground||state.playback?.stream!=null||(aceRadio!=null&&(cancellation.isNotEmpty()||detailPending.isNotEmpty())))return
        previewRetry?.let(main::removeCallbacks);previewRetry=null
        val request=previewSchedule.poll()
        if(request==null){
            previewSchedule.nextRetryAtMs()?.let{at->val r=Runnable{pumpPreviews()};previewRetry=r;main.postDelayed(r,(at-SystemClock.elapsedRealtime()).coerceAtLeast(1))}
            return
        }
        val id=request.key;val radio=aceRadio
        val a=if(radio==null)camera[id] else state.camera.firstOrNull{it.id==id}?.members?.firstOrNull{it.format==Format.JPEG||it.format==Format.VIDEO}?.let{camera[it.id]}
        val usbSource=usb;val wifi=wifiSession;val ace=aceSession
        val g=sessionGeneration.get();val cg=cacheEpoch.get();val pinned=visiblePreviewIds.toSet()
        try{thumbs.execute{
            var outcome=if(a==null)dev.lensflow.core.VisiblePreviewScheduler.Outcome.UNSUPPORTED else dev.lensflow.core.VisiblePreviewScheduler.Outcome.RETRYABLE
            var failure="相机未返回可用预览";var uri:String?=null;var evicted=emptyList<String>()
            try{
                if(foreground&&valid(g)&&previewSchedule.isCurrent(request)&&a!=null){
                    var f=previewFiles.find(id)
                    if(f==null){
                        if(usbSource==null&&wifi==null&&ace==null&&radio==null) outcome=dev.lensflow.core.VisiblePreviewScheduler.Outcome.UNSUPPORTED
                        else {
                            val data=if(radio!=null && a.kind==Kind.OTHER){
                                outcome=dev.lensflow.core.VisiblePreviewScheduler.Outcome.RETRYABLE
                                failure="封面不可用，可尝试播放原片"
                                AceVideoSource(radio,a.ref){foreground&&valid(g)&&previewSchedule.isCurrent(request)}.use{it.cover()}
                            }else usbSource?.thumbnail(a.ref)?:wifi?.thumbnail(a.ref)?:ace?.thumbnail(a.ref)?:radio?.thumbnail(a.ref)
                            if(data==null||data.size !in 1..8*1024*1024)outcome=dev.lensflow.core.VisiblePreviewScheduler.Outcome.UNSUPPORTED
                            else if(foreground&&valid(g)&&cg==cacheEpoch.get()&&previewSchedule.isCurrent(request)){
                                val dir=thumbnailDir().apply{mkdirs()};val target=File(dir,"$id.thumb")
                                val tmp=File.createTempFile("thumb-",".part",dir)
                                try{tmp.writeBytes(data);if(foreground&&valid(g)&&cg==cacheEpoch.get()&&previewSchedule.isCurrent(request)&&tmp.renameTo(target)){
                                    if(valid(g)&&cg==cacheEpoch.get()){evicted=previewFiles.record(target,pinned);f=target.takeUnless{id in evicted}} else target.delete()
                                }}finally{tmp.delete()}
                            }
                        }
                    }
                    if(f!=null){uri=Uri.fromFile(f).toString();outcome=dev.lensflow.core.VisiblePreviewScheduler.Outcome.SUCCESS}
                }
            }catch(e:Exception){
                if(a?.kind==Kind.JPEG)failure=when(e){
                    is java.net.SocketTimeoutException->"照片预览超时"
                    is java.net.UnknownServiceException->"系统限制相机网络"
                    is java.net.ConnectException->"无法访问相机热点"
                    else->"照片读取失败，请尝试查看原图"
                }
            }finally{
                val current=previewSchedule.complete(request,outcome)
                ui{
                    if(valid(g)&&cg==cacheEpoch.get()){
                        evicted.forEach{cached.remove(it);previewSchedule.evict(it)}
                        if(current&&uri!=null)cached[id]=uri!!
                        if(current&&radio!=null&&uri==null&&id==previewFocus&&state.status==null&&
                            (request.attempt>=3||outcome==dev.lensflow.core.VisiblePreviewScheduler.Outcome.UNSUPPORTED))say(failure)
                        if(evicted.isNotEmpty()||(current&&uri!=null))state=state.copy(cameraPreviews=cached.toMap())
                    }
                    pumpPreviews()
                }
            }
        }}catch(_:RejectedExecutionException){previewSchedule.complete(request,dev.lensflow.core.VisiblePreviewScheduler.Outcome.RETRYABLE)}
    }
    private fun canTrash(uri:Uri)=uri.scheme=="content"&&uri.authority==MediaStore.AUTHORITY
    private fun wirelessError(e:Exception)=when(e){
        is javax.net.ssl.SSLException->"连接未建立：系统无法验证机身 HTTPS 证书。请核对机身地址与证书，或使用 USB；不会降级明文。"
        is java.net.SocketTimeoutException->"相机未在时限内响应，请检查连接后重试。"
        else->e.message?.take(150)?:"未能建立无线相册"
    }
    private fun connectWifiAlbum(g:Long,address:String?){
        val profile=ApprovedWifiProfiles.active?:return fail(g,"本版本未启用机型读取配置")
        if(address.isNullOrBlank())return fail(g,"请输入机身显示的实际地址")
        if(runCatching{CameraAddress.parse(address).uri.scheme}.getOrNull()!="https")return fail(g,"请输入机身实际显示的 HTTPS 地址。如果机身只有 HTTP，本版本不访问明文相册，可改用 USB。")
        wifiForegroundAttempt=true
        val wifi=CameraWifi(app)
        val go={work{
            var owner:Closeable?=null
            try{if(!valid(g))return@work
                val wire=wifi.openReadTransport(address,{authority->login(g,authority)}){ui{if(valid(g)){reset();say("相机 Wi-Fi 已断开")}}};val bundle=wire;owner=bundle
                if(!valid(g)||!wifiResource.compareAndSet(null,bundle)){bundle.close();return@work}
                if(!valid(g)){if(wifiResource.compareAndSet(bundle,null))bundle.close();return@work}
                val session=profile.open(CameraAddress.parse(address),wire)
                ui{if(valid(g)){prefs.edit().putString("lastWifi",address).apply();state=state.copy(settings=settings())}}
                if(valid(g))ui{if(valid(g)){wifiSession=session;reader=session;pageCamera(session,null,g,true)}}
            }catch(e:Exception){owner?.let{if(wifiResource.compareAndSet(it,null))it.close()}
                ui{fail(g,wirelessError(e))}}
        }}
        val perm=wifi.permissionNeeded();if(perm!=null)act.requestLan(perm){if(it)go() else fail(g,"未授权局域网访问")}else go()
    }
    private fun probeWifi(g:Long,address:String?){
        if(address.isNullOrBlank()){fail(g,"请在系统 Wi-Fi 设置连接相机，然后输入机身显示的 CCAPI 地址");return}
        val wifi=CameraWifi(app)
        val probe={ work {
            try{val r=wifi.inspect(address);ui{if(valid(g)){
                prefs.edit().putString("lastWifi",address).apply();state=state.copy(settings=settings());fail(g,r.message)
            }}}catch(e:Exception){ui{fail(g,wirelessError(e))}}
        }}
        val perm=wifi.permissionNeeded();if(perm!=null) act.requestLan(perm){if(it)probe() else fail(g,"未授权本地网络")} else probe()
    }
    private fun updateShareTargets(ts:List<ShareTarget>?){state=state.copy(shareApps=ts.orEmpty().map{ShareApp(it.packageName,it.label)})}
    private fun queryShareTargets(source:Source,ids:List<String>){
        val ticket=shareTargetEpoch.incrementAndGet()
        val key=shareTargetKey(source,ids)
        state=state.copy(shareApps=emptyList(),shareTargetKey=null,shareTargetLoading=true)
        val types=if(source==Source.LOCAL)ids.distinct().mapNotNull{libraryReceipts[it]?.mime}
            else ids.distinct().mapNotNull{camera[it]?.let{a->runCatching{mime(a)}.getOrNull()}}
        if(types.size!=ids.distinct().size||types.size !in 1..32){state=state.copy(shareTargetLoading=false);return}
        work{
            val targets=runCatching{AndroidShare(app).targetsForMimes(types)}.getOrDefault(emptyList())
            ui{if(ticket==shareTargetEpoch.get())state=state.copy(shareApps=targets.map{ShareApp(it.packageName,it.label)},shareTargetKey=key,shareTargetLoading=false)}
        }
    }
    private fun treeIdentity(uri:Uri?):TreeIdentity?=uri?.let{runCatching{TreeIdentity(it.authority?:return@runCatching null,android.provider.DocumentsContract.getTreeDocumentId(it))}.getOrNull()}
    private fun sameTree(a:Uri?,b:Uri?):Boolean=treeIdentity(a)?.let{it==treeIdentity(b)}==true
    private fun knownHistory():Set<Uri> {
        val recorded=prefs.getStringSet("historySaveTrees",emptySet()).orEmpty().map(Uri::parse).toSet()
        return recorded+libraryReceipts.values.mapNotNull{p->p.uri.takeIf{it.authority=="com.android.externalstorage.documents"}?.let{u->runCatching{
            android.provider.DocumentsContract.buildTreeDocumentUri(u.authority!!,android.provider.DocumentsContract.getTreeDocumentId(u))
        }.getOrNull()}}
    }
    private fun historicalReleaseAllowed(uri:Uri):Boolean=treeIdentity(uri)?.let{DirectoryGrantPolicy.canRelease(it,knownHistory().mapNotNull(::treeIdentity).toSet(),treeIdentity(tree()),treeIdentity(aceTree),cancellation.isNotEmpty()||detailPending.isNotEmpty()||state.playback!=null||shareBusy.get()||importBusy.get())}==true
    private val importBusy=AtomicBoolean()
    private val shareBusy=AtomicBoolean()
    private fun manageHistoricalDirectories(){
        if(cancellation.isNotEmpty())return say("请先完成当前传输")
        val old=runCatching{app.contentResolver.persistedUriPermissions.filter{perm->
            perm.uri.authority=="com.android.externalstorage.documents"&&perm.isReadPermission&&historicalReleaseAllowed(perm.uri)
        }}.getOrDefault(emptyList())
        if(old.isEmpty())return say("没有需要管理的历史保存目录授权")
        val labels=old.map{perm->runCatching{android.provider.DocumentsContract.getTreeDocumentId(perm.uri).substringAfterLast('/')}.getOrDefault("历史目录")}
        AlertDialog.Builder(act).setTitle("历史目录授权").setItems(labels.toTypedArray()){_,n->
            val entry=old[n]
            AlertDialog.Builder(act).setTitle("解除旧目录访问？").setMessage("文件不会移动或删除；已保存的记录仍可见，但可能需要重新授予读取权限。当前新文件保存位置不变。")
                .setNegativeButton("保留",null).setPositiveButton("解除授权"){_,_->
                    if(!historicalReleaseAllowed(entry.uri))return@setPositiveButton say("当前目录或任务已变化，未解除权限")
                    runCatching{val flags=(if(entry.isReadPermission)Intent.FLAG_GRANT_READ_URI_PERMISSION else 0) or (if(entry.isWritePermission)Intent.FLAG_GRANT_WRITE_URI_PERMISSION else 0);app.contentResolver.releasePersistableUriPermission(entry.uri,flags)}
                        .onSuccess{reloadLocal();say("已解除旧目录授权，未删除文件")}
                        .onFailure{say("无法解除授权，文件未修改")}
                }.show()
        }.setNegativeButton("关闭",null).show()
    }
    fun chooseTree(uri:Uri,repair:Boolean=false){
        if(cancellation.isNotEmpty())return say("请先完成当前传输，再修改新文件保存位置")
        if(uri.authority!="com.android.externalstorage.documents"){say("仅支持系统本机存储目录，避免将照片交给云端提供方");return}
        try{app.contentResolver.takePersistableUriPermission(uri,if(repair)Intent.FLAG_GRANT_READ_URI_PERMISSION else Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
            if(repair){reloadLocal();say("已重新授予读取权限，新文件保存位置不变");return}
            val roots=prefs.getStringSet("historySaveTrees",emptySet()).orEmpty().toMutableSet()
            tree()?.let{roots.add(it.toString())};roots.add(uri.toString())
            prefs.edit().putString("tree",uri.toString()).putStringSet("historySaveTrees",roots).apply() // historical access remains separate
            state=state.copy(settings=settings());say("新文件将保存到所选目录；旧文件与已授权的历史位置均保留");reloadLocal()
        }catch(_:SecurityException){say("所选目录不能持续读写，请重新选择")}
    }
    fun importUris(uris:List<Uri>){if(uris.isEmpty())return;if(uris.size>32){say("单批最多导入 32 张");return}
        val destination=tree()
        if(!importBusy.compareAndSet(false,true))return say("已有导入任务")
        work{try{var done=0;val publisher=pub();val failures=mutableListOf<String>()
            for(uri in uris.distinct()){ if(stop.get())break
                try{require(uri.scheme=="content" && uri.authority!=app.packageName+".files")
                    val display=app.contentResolver.query(uri,arrayOf(OpenableColumns.DISPLAY_NAME,OpenableColumns.SIZE),null,null,null)?.use{c->
                        require(c.moveToFirst());c.getString(0) to (if(c.isNull(1))null else c.getLong(1))
                    }?:error("文件提供方没有元数据")
                    val mime=app.contentResolver.getType(uri)?:if(display.first.endsWith(".cr3",true))"application/octet-stream" else error("格式未知")
                    publisher.publish(display.first,mime,"undated",display.second,tree=destination,origin="import",cancelled={stop.get()},validatePrivateStage={file->validateImport(file,mime,display.first)}){app.contentResolver.openInputStream(uri)?:error("无法读取所选文件")};done++
                }catch(e:Exception){failures.add(e.message?:"导入失败")}}
            ui{reloadLocal();say("已导入 $done / ${uris.distinct().size} 个文件"+(failures.firstOrNull()?.let{"；$it"}?:""))}
        }finally{importBusy.set(false)}}
    }
    private fun validateImport(file:File, mime:String, name:String){
        ImportContentValidator.validate(file,if(name.endsWith(".cr3",true))"image/x-canon-cr3" else mime)
    }
    private fun mime(a:Asset)=when(a.kind){Kind.JPEG->"image/jpeg";Kind.RAW->if(a.name.endsWith(".dng",true))"image/x-adobe-dng" else "image/x-canon-cr3";else->when(a.name.substringAfterLast('.').lowercase()){"mp4"->"video/mp4";"mov"->"video/quicktime";else->error("不支持的文件格式")}}
    private fun <T> withVerifiedStage(a:Asset,src:SourcePort,abort:()->Boolean,progress:(Long)->Unit,consume:(File,String)->T):T{
        val directory=File(app.cacheDir,"camera-stage").apply{mkdirs()};val f=File.createTempFile("transfer-",".tmp",directory)
        try{val stage=object:dev.lensflow.core.PendingStage{
            override fun openWrite():OutputStream=f.outputStream()
            override fun openRead():InputStream=f.inputStream()
            override fun publish()=f.toURI().toString()
            override fun abandon(){f.delete()}
        }
        val quota=minOf(512L*1024*1024,(directory.usableSpace/3-16L*1024*1024).coerceAtLeast(0))
        if(src is AceWirelessReadPort && a.kind==Kind.JPEG){
            val full=fullJpegs[assetId(a)]
            if(full!=null && PrivatePreviewFiles.resolve(app.cacheDir,full.file)!=null && full.file.length()<=quota){
                val check=full.file.inputStream().use{input->f.outputStream().use{out->CopyRules.copy(input,out,quota,abort,progress)}}
                if(check.sha==full.sha && check.size==f.length() && !abort())return consume(f,full.sha)
                fullJpegs.remove(assetId(a),full)
                if(abort())throw CancellationException()
            }
        }
        var tr=dev.lensflow.core.TransferEngine.copy(a,src,stage,quota,abort,progress)
        if(src is AceWirelessReadPort && a.kind==Kind.JPEG && !abort() &&
            tr==dev.lensflow.core.TransferResult.Failed(dev.lensflow.core.TransferFailure.IO) &&
            src.readStage in setOf("读取原件数据","原件数据不完整","相机响应超时")){
            tr=dev.lensflow.core.TransferEngine.copy(a,src.rangedPhotoSource(),stage,quota,abort,progress)
        }
        if(tr is dev.lensflow.core.TransferResult.Failed && src is AceWirelessReadPort){
            error(when(tr.reason){
                dev.lensflow.core.TransferFailure.IO -> src.fileIssue().ifBlank{when(val step=src.readStage){
                    "读取原件数据"->"原件传输中断，请重试"
                    "相机响应超时","相机热点不可达","系统限制相机网络","原件数据不完整"->step
                    else->"${step}失败，请重试"
                }}
                dev.lensflow.core.TransferFailure.SOURCE_CHANGED -> "相机文件发生变化，请刷新相册"
                dev.lensflow.core.TransferFailure.LIMIT -> "临时空间不足，请直接保存原件"
                dev.lensflow.core.TransferFailure.CANCELLED -> "已取消读取"
                else -> "原件校验失败，请重新读取"
            })
        }
        if(tr !is dev.lensflow.core.TransferResult.Saved)error("原件读取未完成，请重试")
        if(abort())throw CancellationException()
        return consume(f,tr.sha256)
        }finally{f.delete()}
    }
    private fun dispatchDownload(ids:List<String>){
        if(cancellation.isNotEmpty()){say("已有一批传输，完成或取消后再开始");return}
        val src=reader?:return say("未连接相机");val batch=ids.distinct().map{camera[it]?:return say("所选对象已变化，请重新选择")}
        if(batch.size !in 1..200)return say("每批请选择 1 至 200 个实际文件")
        val target=tree()
        if(src is AceDirectorySession && target!=null && aceTree?.let{it.authority==target.authority && android.provider.DocumentsContract.getTreeDocumentId(it)==android.provider.DocumentsContract.getTreeDocumentId(target)}==true)
            return say("保存位置与当前素材目录相同，请选择不同的目标目录")
        val g=sessionGeneration.get();val uuid=UUID.randomUUID().toString();val cancel=transferOwner.admit(uuid)?:return say("上一批传输正在完成或停止，请稍候")
        ownedTransfers.add(uuid)
        val members=batch.map{it.ref};val sandbox=demo
        val total=if(batch.all{it.bytes!=null})runCatching{batch.fold(0L){n,a->Math.addExact(n,a.bytes!!)}}.getOrNull() else null
        val job=LensTransfer(uuid,"原图 · ${batch.size} 个文件","前台传输",0,total,canCancel=true)
        state=state.copy(transfers=(listOf(job)+state.transfers).take(100),status="正在准备保存…")
        if(src is AceWirelessReadPort)stopPreviewRequests(true)
        val known=copies
        val selectedPairs=state.camera.mapNotNull{p->p.members.map{it.id}.takeIf{it.size==2&&it.all{member->member in ids}}}
        val execute:(TransferProgress?)->Unit={ fg ->
            val finished=mutableListOf<String>();val publishedIds=linkedSetOf<String>();val receiptByMember=HashMap<String,String>();var bytes=0L;var reportAt=0L;val startTime=SystemClock.elapsedRealtime()
            fun update(phase:TransferPhase,status:String,n:Long,retry:Boolean=false){fg?.report(if(total==null)n else n.coerceAtMost(total),total);ui{
                if(valid(g)&&src is AceWirelessReadPort){
                    say(when(phase){
                        TransferPhase.DONE->if(target==null)"已保存到手机相册 · LensFlow" else "已保存到所选目录"
                        TransferPhase.SAVING->if(finished.size==batch.size)"保存完成，正在核对…" else "正在保存 ${finished.size+1} / ${batch.size} · ${n/1024} KiB"
                        TransferPhase.VERIFYING->"正在校验原件…"
                        else->status.take(100)
                    })
                }
                val dt=(SystemClock.elapsedRealtime()-startTime).coerceAtLeast(1)
                val speed=if(n>0)n*1000/dt else 0
                state=state.copy(transfers=state.transfers.map{if(it.id==uuid)it.copy(bytes=n,status=status,rate=if(speed>0)"${speed/1024} KiB/s" else null,eta=if(speed>0&&total!=null&&total>n)"${(total-n)/speed}s" else null,canCancel=phase.active,canRetry=retry,canReconcile=phase==TransferPhase.NEEDS_RECONCILE,phase=phase)else it})
            }}
            fun abort()=cancel.get()||!valid(g)||fg?.cancelled()==true||Thread.currentThread().isInterrupted
            var uncertain=false;var publishedBeforeLedger=false;var running:dev.lensflow.core.JobRecord?=null
            val queue=mutableListOf<dev.lensflow.core.JobRecord>()
            try{val publisher=pub()
                val destination=hash(target?.toString()?:"Pictures/LensFlow")
                queue.addAll(book.enqueueBatch(batch,destination,UUID.fromString(uuid)))
                for((idx,a) in batch.withIndex()){
                    if(abort())throw CancellationException()
                    val rec=queue[idx]
                    if(rec.state!=dev.lensflow.core.JobState.QUEUED){uncertain=true;error("存在未核对任务")}
                    book.start(rec.id,a);running=rec
                    val id=assetId(a);val previous=saved[id]?.let{known[it]};val matches=previous!=null && dev.lensflow.core.canReuseOriginalDigest(a,previous.sha256) && sameDestination(previous,target,day(a.capturedAtMs)) && src.stat(a.ref)==a && verifyLocal(previous,::abort)
                    if(matches){val p=requireNotNull(previous);book.record(rec.id,dev.lensflow.core.TransferResult.Saved(p.uri.toString(),p.bytes,p.sha256,dev.lensflow.core.Proof.LENGTH_AND_LOCAL_READBACK),UUID.fromString(p.id));running=null;finished.add(id);publishedIds.add(p.id);receiptByMember[id]=p.id;bytes+=p.bytes;continue}
                    var lastFileBytes=0L
                    val p=if(src is AceDirectorySession || (src is AceWirelessReadPort && a.kind!=Kind.JPEG))publisher.publishCameraOriginal(a,src,mime(a),day(a.capturedAtMs),target,rec.id,::abort,{n->
                        lastFileBytes=maxOf(lastFileBytes,n);val now=SystemClock.elapsedRealtime();if(now-reportAt>=180){reportAt=now;update(TransferPhase.SAVING,"正在保存 "+a.name,bytes+n)}
                    },{update(TransferPhase.VERIFYING,"本地回读校验 "+a.name,bytes+lastFileBytes)},wireless=src is AceWirelessReadPort)
                    else withVerifiedStage(a,src,::abort,{n->val now=SystemClock.elapsedRealtime();if(now-reportAt>=180){reportAt=now;update(TransferPhase.READING,"正在读取 "+a.name,bytes+n)}}){f,digest->
                        update(TransferPhase.VERIFYING,"正在写入并校验 "+a.name,bytes+f.length())
                        val existing=known.values.firstOrNull{it.origin in setOf("camera","ace-wifi") && it.bytes==f.length() && it.sha256==digest && sameDestination(it,target,day(a.capturedAtMs)) && verifyLocal(it,::abort)}
                        existing?:publisher.publishVerifiedCameraStage(a.name,mime(a),day(a.capturedAtMs),f,digest,a.sourceSha256,target,rec.id,::abort)
                    }
                    publishedBeforeLedger=true
                    dev.lensflow.core.finishPublished { book.record(rec.id,dev.lensflow.core.TransferResult.Saved(p.uri.toString(),p.bytes,p.sha256,if(p.sourceVerified)dev.lensflow.core.Proof.SOURCE_MATCH else dev.lensflow.core.Proof.LENGTH_AND_LOCAL_READBACK),UUID.fromString(p.id)) };running=null;publishedBeforeLedger=false
                    if(valid(g))saved[id]=p.id
                    rememberSaved(a,p)
                    finished.add(id);publishedIds.add(p.id);receiptByMember[id]=p.id;bytes+=p.bytes;update(TransferPhase.SAVING,"已保存 ${finished.size}/${batch.size}",bytes)
                }
                update(TransferPhase.DONE,"已完成 ${finished.size} 个文件",bytes)
            }catch(e:Exception){
                uncertain=uncertain||publishedBeforeLedger||e is dev.lensflow.core.CommittedButUnrecorded||e is PublishUncertain||e is ExistingPublishOperation
                running?.let {rec->runCatching{book.record(rec.id,if(uncertain)dev.lensflow.core.TransferResult.NeedsReconcile else dev.lensflow.core.TransferResult.Failed(if(abort())dev.lensflow.core.TransferFailure.CANCELLED else dev.lensflow.core.TransferFailure.IO))}}
                queue.filter{it.state==dev.lensflow.core.JobState.QUEUED}.forEach{rec->runCatching{book.cancelQueued(rec.id)}}
                val remaining=ids.distinct()-finished.toSet()
                ui{if(valid(g)&&!uncertain)retryGroup[uuid]=remaining}
                update(if(uncertain)TransferPhase.NEEDS_RECONCILE else if(abort())TransferPhase.CANCELLED else TransferPhase.FAILED,if(uncertain)"结果需核对，禁止自动重试" else if(abort())"已中止；已保存 ${finished.size} 个" else "部分完成 ${finished.size}/${batch.size}："+(e.message?:"失败"),bytes,!uncertain&&valid(g)&&remaining.isNotEmpty())
            }finally{
                // Preserve only groups whose two actual members were both selected and have receipts.
                val pairs=prefs.edit();ReceiptPairPolicy.savedPairs(selectedPairs,ids.toSet(),receiptByMember).forEach{(x,y)->pairs.putString("pairedReceipt:$x",y);pairs.putString("pairedReceipt:$y",x)};pairs.apply()
                members.forEach{sandbox?.setBusy(it,false)};transferOwner.finish(uuid,cancel);ownedTransfers.remove(uuid);visibleOnly.remove(uuid);ui{if(publishedIds.isNotEmpty())state=state.copy(lastSavedBatch=LensSavedBatch(uuid,publishedIds.toSet(),publishedIds.size));reloadLocal();if(valid(g)){refreshSavedLabels();if(src is AceWirelessReadPort&&foreground)visiblePreviews(visiblePreviewIds)}}}
        }
        fun runClaimed(progress:TransferProgress?){
            if(!transferOwner.begin(uuid,cancel)){ownedTransfers.remove(uuid);visibleOnly.remove(uuid)
                ui{state=state.copy(transfers=state.transfers.map{if(it.id==uuid)it.copy(status="未开始，已取消",canCancel=false,phase=TransferPhase.CANCELLED)else it})};return}
            // Every successfully begun transfer goes through execute's unconditional finally.
            try{members.forEach{sandbox?.setBusy(it,true)};execute(progress)}finally{
                runCatching{members.forEach{sandbox?.setBusy(it,false)}}
                transferOwner.finish(uuid,cancel);ownedTransfers.remove(uuid);visibleOnly.remove(uuid)
            }
        }
        fun foreground(){visibleOnly.add(uuid);work{runClaimed(null)}}
        val device=usbKey?.let{runCatching{UsbCameraHost(app).authorizedDevice(it)}.getOrNull()}
        if(device==null || (batch.size<3 && (total?:0)<64L*1024*1024)){foreground();return}
        val start=ConnectedTransferService.runWhileVisible(act,"相机原图传输",ActiveCameraLink.Usb(device),work={runClaimed(it)},done={ok,why->
            if(!ok&&transferOwner.abandonUnstarted(uuid,cancel)){
                ownedTransfers.remove(uuid);visibleOnly.remove(uuid)
                ui{state=state.copy(transfers=state.transfers.map{if(it.id==uuid)it.copy(status=why,canCancel=false,phase=TransferPhase.FAILED)else it});say(why)}
            }
        })
        if(start!=FgsStart.REQUESTED)foreground()
    }
    private fun sameDestination(p:PublishedPhoto,tree:Uri?,day:String):Boolean=try{
        if(tree!=null)p.uri.authority==tree.authority && android.provider.DocumentsContract.getTreeDocumentId(p.uri)==android.provider.DocumentsContract.getTreeDocumentId(tree)
        else p.uri.authority==MediaStore.AUTHORITY && app.contentResolver.query(p.uri,arrayOf(MediaStore.MediaColumns.RELATIVE_PATH),null,null,null)?.use{it.moveToFirst()&&it.getString(0)==(if(p.mime.startsWith("video/"))"Movies/LensFlow/$day/" else "Pictures/LensFlow/$day/")}==true
    }catch(_:Exception){false}
    private fun verifyLocal(p:PublishedPhoto,abort:()->Boolean):Boolean {return try{
        val md=MessageDigest.getInstance("SHA-256");val b=ByteArray(128*1024);var count=0L
        app.contentResolver.openInputStream(p.uri)?.use{input->while(true){if(abort())throw CancellationException();val n=input.read(b);if(n<0)break;if(n==0||count+n>p.bytes)throw IOException();md.update(b,0,n);count+=n}}?:return false
        count==p.bytes && hex(md.digest())==p.sha256
    }catch(_:Exception){false}}
    private fun refreshSavedLabels(){
        state=state.copy(camera=state.camera.map{p->val members=p.members.map{m->val prior=saved[m.id]?.let{copies[it]};val a=camera[m.id];val c=prior?.takeIf{a!=null&&(dev.lensflow.core.canReuseOriginalDigest(a,it.sha256)||aceRadio!=null&&saved[m.id]==it.id)};m.copy(bytes=c?.bytes?:m.bytes,saved=c!=null,verifiedBackup=c?.sourceVerified==true,possibleSaved=c==null&&(prior!=null||m.possibleSaved))}
            val jpeg=members.firstOrNull{it.format==Format.JPEG&&it.saved}?.id?.let{saved[it]}?.let{copies[it]}
            p.copy(members=members,detailUri=jpeg?.uri?.toString()?:p.detailUri?.takeIf{it.startsWith("file:") || (aceSession!=null && it.startsWith("content:"))},previewUri=jpeg?.uri?.toString()?:p.previewUri)})
    }
    private val shareEpoch=AtomicLong()
    fun cancelPendingShare(){shareEpoch.incrementAndGet()}
    private fun privateJpegCopy(sh:AndroidShare,photo:SharePhoto,cancelled:()->Boolean):SharePhoto{
        require(photo.mime=="image/jpeg"){"只支持JPEG元数据副本"}
        val dir=File(app.cacheDir,"privacy-copy").apply{check(isDirectory||mkdirs())}
        val out=File.createTempFile("privacy-",".jpg",dir)
        try{
            val stats=app.contentResolver.openInputStream(photo.uri)?.use{source->
                FileOutputStream(out).use{sink->JpegPrivacyCopy.process(source,sink,cancelled=cancelled).also{sink.fd.sync()}}
            }?:error("无法读取所选 JPEG")
            val verified=out.inputStream().use{JpegPrivacyCopy.process(it,null,verify=true,cancelled=cancelled)}
            check(stats.orientation==verified.orientation&&stats.scans==verified.scans){"元数据副本验证不一致"}
            val bounds=android.graphics.BitmapFactory.Options().apply{inJustDecodeBounds=true}
            android.graphics.BitmapFactory.decodeFile(out.path,bounds)
            require(bounds.outWidth>0&&bounds.outHeight>0&&bounds.outMimeType=="image/jpeg"){"JPEG副本无法识别"}
            if(cancelled())throw CancellationException()
            return sh.prepare("LensFlow_privacy_"+UUID.randomUUID()+".jpg","image/jpeg",out.length(),cancelled){out.inputStream()}
        }finally{out.delete()}
    }
    private val editingCopy=AtomicBoolean()
    private fun editCopy(request:LensAction.EditCopy){
        val cameraEdit=request.source==Source.CAMERA
        val gen=sessionGeneration.get()
        val src=reader
        val selected=camera[request.memberId]
        val local=copies[request.memberId]
        if(cameraEdit && (src==null || selected?.kind!=Kind.JPEG))return say("需要连接相机并选择 JPEG")
        if(!cameraEdit && local?.mime !in setOf("image/jpeg","image/png","image/webp"))return say("原图不可读取")
        if(cancellation.isNotEmpty()||!editingCopy.compareAndSet(false,true))return say("请等待当前保存完成")
        val dest=tree()
        if(cameraEdit && src is AceDirectorySession && sameTree(dest,aceTree)){
            editingCopy.set(false);return say("请选择相机目录以外的保存位置")
        }
        say("正在生成编辑副本…")
        work{
            fun abort()=stop.get() || cameraEdit&&!valid(gen)
            try{
                val output=File.createTempFile("edited-",".jpg",app.cacheDir)
                try{
                    if(cameraEdit){
                        withVerifiedStage(requireNotNull(selected),requireNotNull(src),::abort,{} ){file,_->
                            request.edit.export(android.graphics.ImageDecoder.createSource(file),output)
                        }
                    }else{
                        val photo=requireNotNull(local)
                        require(verifyLocal(photo,::abort)){"本地原图已变化"}
                        request.edit.export(android.graphics.ImageDecoder.createSource(app.contentResolver,photo.uri),output)
                    }
                    val result=pub().publish("LensFlow_"+System.currentTimeMillis()+".jpg","image/jpeg",
                        day(System.currentTimeMillis()),output.length(),tree=dest,origin="derivative",cancelled=::abort){output.inputStream()}
                    if(!cameraEdit)prefs.edit().putString("originOf:"+result.id,request.memberId).apply()
                    ui{reloadLocal();say("已保存编辑副本 · 可在本地查看")}
                }finally{output.delete()}
            }catch(_:OutOfMemoryError){ui{say("内存不足，未生成副本")}}
            catch(e:Exception){ui{say("副本保存失败 · "+(e.message?.take(80)?:"请重试"))}}
            finally{editingCopy.set(false)}
        }
    }
    private fun share(a:LensAction.Share){
        if(a.memberIds.distinct().size !in 1..32)return say("请在一次分享中选择 1 至 32 个文件")
        val src=reader;val g=sessionGeneration.get();val cc=camera;val local=copies
        val onCamera=a.source==Source.CAMERA
        if(a.stripExifGps){
            val selected=a.memberIds.distinct()
            val permitted=selected.all{id->
                if(onCamera)cc[id]?.let{it.kind==Kind.JPEG&&(it.bytes?:saved[id]?.let{key->local[key]?.bytes})?.let{n->n in 1..JpegPrivacyCopy.MAX_BYTES}==true}==true
                else local[id]?.let{it.mime=="image/jpeg"&&it.bytes in 1..JpegPrivacyCopy.MAX_BYTES}==true
            }
            if(!permitted)return say("照片已变化或不支持清理元数据；请重新选择 JPEG，或明确取消清理")
        }
        if(onCamera && src is AceWirelessReadPort && cancellation.isNotEmpty())return say("正在保存，完成后即可分享")
        if(onCamera && (src==null || a.memberIds.any{it !in cc}))return say("相机或照片已变化，请重新选择")
        if(!onCamera && a.memberIds.any{it !in local})return say("本地照片已变化，请刷新")
        if(!shareBusy.compareAndSet(false,true))return say("已有分享准备任务，请稍候")
        val ticket=shareEpoch.incrementAndGet()
        fun abandoned()=stop.get() || shareEpoch.get()!=ticket || onCamera&&!valid(g)
        say("正在准备选中的文件")
        work{
            val sh=AndroidShare(app);val photos=ArrayList<SharePhoto>()
            try {
                for(id in a.memberIds.distinct()){
                    if(abandoned())throw CancellationException()
                    val p=if(onCamera)saved[id]?.let{local[it]} else local[id]
                    if(!onCamera && (p==null||library.inspect(p)!=MediaAvailability.AVAILABLE))error("本地文件已变化或失去读取权限，请重新授权")
                    if(onCamera && src !is AceWirelessReadPort){
                        val selected=cc[id]?:error("对象失效")
                        require(!abandoned()&&src?.stat(selected.ref)==selected){"相机对象已变化，请刷新后重新分享"}
                    }
                    val photo=if(p!=null && (!onCamera || (src is AceWirelessReadPort && saved[id]==p.id) || (cc[id]?.let{dev.lensflow.core.canReuseOriginalDigest(it,p.sha256)}==true && verifyLocal(p,::abandoned))))sh.published(p,::abandoned)
                    else{
                        val asst=cc[id]?:error("原始文件不可用")
                        if(src is AceWirelessReadPort && asst.kind==Kind.OTHER && (src.inspectOriginal(asst.ref)?.bytes?:0)>CopyRules.MAX_BYTES)
                            error("视频超过 512 MiB，请保存到手机后再分享")
                        if(src is AceDirectorySession){
                            // Never forward a tree document capability. Exact single-item cache lease.
                            sh.prepare(asst.name,mime(asst),asst.bytes,::abandoned){
                                val uri=requireNotNull(src.originalUri(asst.ref)){"原件已变化，请刷新"}
                                app.contentResolver.openInputStream(uri)?:error("所选原件不可读取")
                            }.also {prepared->
                                if(src.stat(asst.ref)!=asst){sh.discard(listOf(prepared));throw IOException("相机原件已变化")}
                            }
                        }else withVerifiedStage(asst,requireNotNull(src),::abandoned,{}){f,digest->sh.prepare(asst.name,mime(asst),f.length(),::abandoned,expectedSha256=digest){f.inputStream()}}
                    }
                    photos.add(photo)
                    if(a.stripExifGps){
                        val clean=privateJpegCopy(sh,photo,::abandoned)
                        sh.discard(listOf(photo));photos[photos.lastIndex]=clean
                    }
                }
                if(abandoned())throw CancellationException()
            }catch(e:Exception){
                sh.discard(photos);shareBusy.set(false)
                if(!abandoned())ui{if(!abandoned())say("无法分享："+(e.message?.take(150)?:"所选文件不可读取"))}
                return@work
            }
            // The Compose modal owns window focus until dismissal. Give it time to release, but
            // only for the same foreground user action. Activity.onPause invalidates the ticket.
            val deadline=SystemClock.elapsedRealtime()+2000
            fun cleanup(){shareBusy.set(false);runCatching{io.execute{sh.discard(photos)}}}
            val launch=object:Runnable{
                override fun run(){
                    if(abandoned()||act.isFinishing||act.isDestroyed||
                        !act.lifecycle.currentState.isAtLeast(androidx.lifecycle.Lifecycle.State.RESUMED)){
                        cleanup();return
                    }
                    if(!act.hasWindowFocus()){
                        if(SystemClock.elapsedRealtime()<deadline){main.postDelayed(this,40);return}
                        cleanup();say("分享窗口尚未取得前台焦点，请返回后重新点击分享");return
                    }
                    if(!onCamera && a.memberIds.any{copies[it]!=local[it]}){
                        cleanup();say("本地文件列表已变化，请重新选择");return
                    }
                    val result=sh.launch(act,photos,a.prompt,a.appId);shareBusy.set(false)
                    if(result==ShareLaunch.NO_HANDLER||result==ShareLaunch.INVALID_SELECTION||result==ShareLaunch.TARGET_UNAVAILABLE)cleanup()
                    say(when(result){ShareLaunch.OPENED_TARGET->"已交给目标应用，请在目标应用中确认";ShareLaunch.OPENED_CHOOSER->"已交给系统分享，请自行选择接收应用";ShareLaunch.NO_HANDLER->"未找到可接收所选格式的应用";ShareLaunch.TARGET_UNAVAILABLE->"目标应用无法接收本次文件；请重新选择系统分享（不会转交该应用专用文字）";else->"所选文件不可分享"})
                }
            }
            main.post(launch)
        }
    }
    private fun review(a:LensAction.ReviewDelete){
        localTrashFence.invalidate();reviewGeneration++
        val rev=if(a.source==Source.LOCAL)state.localRevision else state.cameraRevision
        val rows=if(a.source==Source.LOCAL)state.local else state.camera
        val ids=a.memberIds.distinct();if(a.revision!=rev || ids.size !in 1..200 || ids.size!=a.memberIds.size)return say("选择失效，请重新选择")
        val byId=rows.flatMap{it.members}.associateBy{it.id};val members=ids.map{byId[it]?:return say("文件不再存在")}
        val sandbox=demo
        val ticket=if(a.source==Source.CAMERA && sandbox!=null){ val assts=ids.map{camera[it]?:return say("模拟对象已变化")};sandbox.prepare(assts)?.id }else null
        val can=if(a.source==Source.LOCAL)members.all{it.deleteAllowed} else ticket!=null
        ticketDeadline=SystemClock.elapsedRealtime()+60000;reviewedRevision=rev
        val reviewToken=ticket?:UUID.randomUUID().toString()
        if(can && a.source==Source.LOCAL)localTrashFence.issue(reviewToken,rev,sessionGeneration.get())
        state=state.copy(deleteReview=dev.lensflow.app.ui.DeleteReview(reviewToken,a.source,members,
            if(a.source==Source.LOCAL)"将所选本地文件移到系统回收站" else if(sandbox!=null)"仅删除合成演示项目" else "相机 SD 卡删除已锁定",
            can,if(can)"" else if(a.source==Source.CAMERA)"尚未完成 R50 专用测试卡验收，或所选文件受保护/正在传输。" else "此来源不支持可确认的系统回收站操作，可在系统文件管理器处理。"))
    }
    private fun confirm(token:String){
        val r=state.deleteReview ?:return
        val expectedReview=++reviewGeneration;val expires=ticketDeadline;val rev=reviewedRevision
        state=state.copy(deleteReview=null)
        if(token!=r.token || !r.allowed || SystemClock.elapsedRealtime()>=ticketDeadline || reviewedRevision!=(if(r.source==Source.CAMERA)state.cameraRevision else state.localRevision))return say("确认已过期，请重新选择")
        if(r.source==Source.CAMERA){val s=demo?:return say("真实相机写入已锁定");val refs=r.items.map{camera[it.id]?.ref?:return say("对象失效")};val result=s.confirm(token,refs,true)
            val rows=s.available();camera=rows.associateBy(::assetId);state=state.copy(camera=present(rows,true),cameraRevision=state.cameraRevision+1)
            say("仅模拟数据：已处理 ${result.count{it.state==dev.lensflow.core.DeleteState.VERIFIED_DEMO_DELETE}}/${refs.size} 个文件")
        }else{val claim=localTrashFence.claim(token,rev,sessionGeneration.get())?:return say("确认已失效，请重新选择");val entries=r.items.map{copies[it.id]?.takeIf{p->canTrash(p.uri)}?:return say("本地对象已变化")};work{if(!entries.all{verifyLocal(it){stop.get()}})ui{say("本地原件已改变，未请求移入回收站");reloadLocal()}else ui{if(localTrashFence.consume(claim,state.localRevision,sessionGeneration.get(),act.hasWindowFocus()) && reviewGeneration==expectedReview && state.localRevision==rev && SystemClock.elapsedRealtime()<expires && act.hasWindowFocus())act.trash(entries.map{it.uri})else say("页面或文件已经变化，请重新确认")}}}
    }
    private fun updatePickCollection(ids:List<String>,add:Boolean){
        val snapshot=libraryReceipts.keys.toSet()
        work{
            val stored=prefs.getStringSet("pickCollection-v1",emptySet()).orEmpty().toSet()
            val next=PickCollectionPolicy.update(stored,ids,snapshot,add)
            check(prefs.edit().putStringSet("pickCollection-v1",next).commit()){"待挑选记录未能保存"}
            ui{state=state.copy(pickCollectionIds=next);say(if(add)"已加入待挑选；未复制或移动文件" else "已移出待挑选；原件未修改")}
        }
    }
    private fun localBurstEvidence(p:PublishedPhoto):BurstEvidencePolicy.LocalEvidence?{
        if(p.mime!="image/jpeg"||library.inspect(p)!=MediaAvailability.AVAILABLE)return null
        return runCatching{
            app.contentResolver.openInputStream(p.uri)?.use{JpegBurstExif.read(p.id,it)}
        }.getOrNull()
    }
    private fun findBurst(source:Source,photoId:String){
        if(!foreground)return
        val ticket=burstEpoch.incrementAndGet();val g=sessionGeneration.get()
        state=state.copy(burstCandidateIds=emptySet(),burstSource=source,burstMessage=null,burstLoading=true)
        val cameraRows=camera
        val receiptRows=libraryReceipts
        val group=(if(source==Source.CAMERA)state.camera else state.local).firstOrNull{it.id==photoId}
        val jpegId=group?.members?.firstOrNull{it.format==Format.JPEG&&it.readable}?.id
        if(jpegId==null){state=state.copy(burstLoading=false,burstMessage="当前没有可读取的 JPEG；请手动选择对比");return}
        work{
            var candidates:Set<String> = emptySet()
            var explanation="缺少可信的拍摄亚秒时间或同来源证据；可手动选择对比。"
            if(source==Source.CAMERA){
                val seed=cameraRows[jpegId]
                if(seed!=null&&valid(g)&&seed.reliableSubsecondTime&&seed.capturedAtMs!=null){
                    val near=BurstEvidencePolicy.cameraCandidates(seed,cameraRows.values)
                    if(near.isNotEmpty()){candidates=near.map(::assetId).toSet()+jpegId;explanation="同会话、同目录、可靠亚秒时间差≤2秒的 ${near.size} 张候选。不是同拍认证，不自动选择。"}
                    else explanation="本次已读取目录没有符合亚秒时间范围的其他 JPEG。"
                }
            }else{
                val seedReceipt=receiptRows[jpegId]
                val seed=seedReceipt?.let(::localBurstEvidence)
                if(seed!=null){
                    val ids=receiptRows.keys.toList();val at=ids.indexOf(jpegId)
                    val window=if(at<0)emptyList() else ids.subList((at-16).coerceAtLeast(0),(at+17).coerceAtMost(ids.size))
                    val evidence=ArrayList<BurstEvidencePolicy.LocalEvidence>()
                    for(id in window){
                        if(stop.get()||!foreground||burstEpoch.get()!=ticket)break
                        if(id!=jpegId)receiptRows[id]?.let(::localBurstEvidence)?.let(evidence::add)
                    }
                    val near=BurstEvidencePolicy.localCandidates(seed,evidence)
                    if(near.isNotEmpty()){candidates=near+jpegId;explanation="相邻最多32条记录中，同 EXIF 机身标识、严格时区与亚秒字段、时间差≤2秒的 ${near.size} 张候选。非同拍认证，不自动选择。"}
                    else explanation="当前相邻记录没有满足同机身EXIF及亚秒时间范围的JPEG；可手动对比。"
                }
            }
            ui{if(burstEpoch.get()==ticket&&(source!=Source.CAMERA||valid(g)))
                state=state.copy(burstCandidateIds=candidates,burstSource=source,burstMessage=explanation,burstLoading=false)}
        }
    }
    fun dispatch(e:LensAction){try{when(e){
        is LensAction.ChooseCamera->chooseFamily(e.family)
        LensAction.ReconnectAce->pairedKey()?.let{connectAce(expected=it)}
        is LensAction.ConnectAceWifi->connectAce(remember=e.remember)
        LensAction.ForgetAce->{if(!state.connection.busy){forgetAce();say("已忘记相机，自动连接已关闭")}}
        is LensAction.AcePageVisible->{acePageVisible=e.visible;if(!e.visible&&searchingFromPage&&aceLinking&&aceRadio==null){reset()};watchAce()}
        LensAction.OpenDirectorySource->{if(cancellation.isEmpty()&&!state.connection.busy){chooseFamily(CameraFamily.INSTA_ACE_PRO);pickAce()}else say("请先完成当前任务")}
        LensAction.ConnectUsbSource->{if(cancellation.isEmpty()&&!state.connection.busy){chooseFamily(CameraFamily.CANON_R50);connect(ConnectMethod.USB,null)}else say("请先完成当前任务")}
        LensAction.ReconcileTransfers->reconcileTransfers()
        LensAction.DiscardInterruptedPrivateStages->discardPrivateStages()
        LensAction.RestoreDefaultDestination->{if(cancellation.isNotEmpty())say("请先完成当前传输")else{prefs.edit().remove("tree").apply();state=state.copy(settings=settings());say("新文件恢复保存至本地相册，旧目录和文件保留")}}
        is LensAction.ValidateLocalVisibility->validateLocalVisibility(e.memberIds)
        is LensAction.VisibleCameraPreviews->visiblePreviews(e.photoIds,e.focusedPhotoId)
        is LensAction.QueryShareTargets->queryShareTargets(e.source,e.memberIds)
        is LensAction.SetPickCollection->updatePickCollection(e.memberIds,e.value)
        is LensAction.FindBurstCandidates->findBurst(e.source,e.photoId)
        is LensAction.ConfirmPair->changePair(e.firstMemberId,e.secondMemberId)
        is LensAction.SplitPair->if(!splitLocalPair(e.memberId))changePair(e.memberId,null)
        LensAction.PickAceDirectory->pickAce()
        LensAction.MoreAce->moreCamera()
        is LensAction.PlayLocalVideo->play(e)
        LensAction.ClosePlayback->{videoTicket++;state.playback?.stream?.close();state=state.copy(playback=null);if(aceRadio!=null)visiblePreviews(visiblePreviewIds)}
        is LensAction.LinkDerivative->{val original=copies[e.originalMemberId];val derivative=copies[e.derivativeMemberId]
            if(original==null||derivative==null||original.id==derivative.id||derivative.origin!="derivative"||original.origin=="derivative")say("请选择一份已有的本地原图和一份独立处理结果")
            else{prefs.edit().putString("originOf:"+derivative.id,original.id).apply();reloadLocal();say("已关联，仅更新资料，未修改原图或结果文件")}}
        is LensAction.Connect->connect(e.method,e.address); LensAction.Disconnect->{if(state.cameraFamily==CameraFamily.INSTA_ACE_PRO){autoAce.pause();stopAceWatch()};reset();say("已断开")}
        LensAction.Refresh->{val current=usb;val w=wifiSession;val g=sessionGeneration.get()
            if(state.cameraFamily==CameraFamily.INSTA_ACE_PRO){if(cancellation.isEmpty()&&!state.connection.busy)if(aceRadio!=null){val key=currentAceKey;reset();if(key!=null)connectAce(expected=key)} else aceTree?.let{openAce(it)}?:pickAce()} else if(current!=null&&cancellation.isEmpty()){connect(ConnectMethod.USB,null)} else if(w!=null&&cancellation.isEmpty()){reset();say("已断开旧无线会话，请重新选择连接并确认")} else reloadLocal()}
        LensAction.ImportLocal->pick();is LensAction.Thumbnail->thumb(e.photoId);is LensAction.RequestDetail->detail(e.photoId);is LensAction.LoadInfo->loadInfo(e.source,e.photoId)
        is LensAction.Open->if(e.source==Source.CAMERA)thumb(e.photoId)else Unit
        is LensAction.Favorite->{
            val inScope=(if(e.source==Source.LOCAL)state.local else state.camera).mapTo(HashSet()){it.id}
            val ids=e.photoIds.filter{it in inScope}
            val keys=ids.map{if(e.source==Source.CAMERA)camera[it]?.let(::favoriteKey)?:it else it}
            val updated=favorites().toMutableSet()
            if(e.value)updated.addAll(keys)else{updated.removeAll(keys.toSet());updated.removeAll(ids.toSet())}
            prefs.edit().putStringSet("favorites",updated).apply()
            state=state.copy(camera=state.camera.map{it.copy(favorite=(camera[it.id]?.let(::favoriteKey)?:it.id) in updated||it.id in updated)},local=state.local.map{it.copy(favorite=it.id in updated)})
        }
        is LensAction.EditCopy->editCopy(e)
        is LensAction.Download->dispatchDownload(e.memberIds);is LensAction.Share->share(e)
        is LensAction.ReviewDelete->review(e);is LensAction.ConfirmDelete->confirm(e.token);LensAction.DismissDelete->{localTrashFence.invalidate();reviewGeneration++;state=state.copy(deleteReview=null)}
        is LensAction.TransferCommand->if(e.retry){retryGroup.remove(e.id)?.let(::dispatchDownload)}else{val active=cancellation[e.id];if(active!=null&&transferOwner.cancel(e.id,active))queuedCancelled(e.id);if(active!=null){val radio=aceRadio;if(radio!=null)Thread({radio.cancelRead()},"LensFlow-radio-cancel").start();val source=aceSession;if(source!=null)Thread({source.cancelRead()},"LensFlow-cancel-copy").start()};if(active!=null && wifiSession!=null)reset();say("正在停止，已完成的文件保留")}
        is LensAction.Theme->prefs.edit().putString("theme",e.value.name).apply();is LensAction.Glass->prefs.edit().putString("glass",e.value.name).apply()
        is LensAction.SetFilters->{
            prefs.edit().putString("looks-order-v1",e.order.joinToString(",")).putStringSet("looks-hidden-v1",e.hidden.toSet()).apply()
            state=state.copy(settings=settings())
        }
        is LensAction.Columns->prefs.edit().putInt("cols",e.value.coerceIn(2,6)).apply()
        is LensAction.PresetList->{val v=e.values.map{it.trim().take(2000)}.filter{it.isNotEmpty()}.distinct().take(50);prefs.edit().putString("presets",JSONArray(v).toString()).putString("preset",e.default.takeIf{it in v}?:"").apply()}
        is LensAction.SetTargetPrompt->{if(e.packageName.length<=255 && e.packageName.isNotBlank()){val m=appPrompts().toMutableMap();if(e.prompt.isNullOrBlank())m.remove(e.packageName)else m[e.packageName]=e.prompt.take(2000);prefs.edit().putString("appPrompts",org.json.JSONObject(m.toMap()).toString()).apply();state=state.copy(settings=settings())}}
        is LensAction.SetDefaultTarget->prefs.edit().putString("app",e.id).apply()
        LensAction.ChooseDirectory->treePicker()
        LensAction.RepairDirectoryAccess->{if(cancellation.isNotEmpty())say("请先完成当前传输")else repairPicker()}
        LensAction.ManageHistoricalDirectories->manageHistoricalDirectories()
        LensAction.ClearCache->work{cacheEpoch.incrementAndGet();fullJpegs.clear();val hd=File(app.cacheDir,"lens-detail");hd.listFiles()?.filter{it.isFile&&it.canonicalFile.parentFile==hd.canonicalFile}?.forEach{it.delete()};previewFiles.clear();AndroidShare(app).cleanExpired(false);ui{cached.clear();stopPreviewRequests(true);state=state.copy(cameraPreviews=emptyMap(),camera=state.camera.map{p->p.copy(previewUri=p.detailUri?.takeUnless{it.startsWith("file:")},detailUri=p.detailUri?.takeUnless{it.startsWith("file:")})},cacheStatus="已清理缩略图；公开原图和有效分享不变");say("缓存已清理");visiblePreviews(visiblePreviewIds)}}
        LensAction.DismissUpdate->dismissUpdate()
        LensAction.OpenReleases->{dismissUpdate();act.startActivity(Intent(Intent.ACTION_VIEW,Uri.parse(ReleaseUpdates.PAGE)).addCategory(Intent.CATEGORY_BROWSABLE))}
        LensAction.LocalPackage->{dismissUpdate();act.pickUpdate()}
        LensAction.DownloadRelease->offered?.let{asset->
            dismissUpdate()
            if(LocalApkUpdates(app).canRequestInstall())downloadUpdate(asset)
            else{
                pendingRelease=asset
                runCatching{act.requestInstallAccess()}.onFailure{pendingRelease=null;say("无法打开系统授权设置")}
            }
        }
        LensAction.CheckUpdate->checkRelease()
        LensAction.AcePrivacy->showAcePrivacy()
        LensAction.ClearStatus->state=state.copy(status=null)
    };if(e is LensAction.Theme||e is LensAction.Glass||e is LensAction.Columns||e is LensAction.PresetList||e is LensAction.SetDefaultTarget)state=state.copy(settings=settings())
    }catch(ex:Exception){say(ex.message?.take(200)?:"操作未完成")}}
    /** Style only LensFlow-owned confirmation dialogs. OS permission/settings/installer screens
     * continue to use the platform UI and unchanged security flow. */
    private fun updateDialogBuilder():AlertDialog.Builder {
        val dark=when(state.settings.theme){
            ThemeChoice.DARK->true
            ThemeChoice.LIGHT->false
            ThemeChoice.SYSTEM->(act.resources.configuration.uiMode and android.content.res.Configuration.UI_MODE_NIGHT_MASK)==android.content.res.Configuration.UI_MODE_NIGHT_YES
        }
        return AlertDialog.Builder(act,if(dark)R.style.LensUpdateDialogDark else R.style.LensUpdateDialogLight)
    }
    private var offered:ReleaseAsset?=null
    private var checkEpoch=0L
    private var pendingRelease:ReleaseAsset?=null
    private fun dismissUpdate(){
        checkEpoch++
        offered=null
        state=state.copy(updatePanel=null)
    }
    private fun checkRelease(){
        if(act.isDestroyed||act.isFinishing||state.updatePanel!=null||ReleaseDownload.task!=null||pendingRelease!=null)return
        val edition=ReleaseAssetRules.edition(BuildConfig.PRIVATE_CAMERA_EDITION,app.packageName)
        val ticket=++checkEpoch
        state=state.copy(updatePanel=UpdatePanel("正在检查更新","",checking=true))
        work{
            val r=ReleaseUpdates.query(BuildConfig.VERSION_NAME,edition)
            ui{
                if(ticket!=checkEpoch||act.isDestroyed||act.isFinishing)return@ui
                val asset=r.asset?.takeIf{ReleaseAssetRules.validFor(it,edition)}
                offered=asset
                state=state.copy(updatePanel=if(asset==null)UpdatePanel("软件更新",r.text)
                    else UpdatePanel("LensFlow "+asset.tag,releaseCopy(r.notes),"%.1f MB".format(java.util.Locale.ROOT,asset.bytes/1_000_000.0)))
            }
        }
    }
    fun onInstallAccessResult(){
        val asset=pendingRelease?:return
        pendingRelease=null
        if(LocalApkUpdates(app).canRequestInstall())downloadUpdate(asset)
        else say("未获得安装授权，更新已取消")
    }
    private fun downloadUpdate(asset:ReleaseAsset){
        val edition=ReleaseAssetRules.edition(BuildConfig.PRIVATE_CAMERA_EDITION,app.packageName)
        if(!ReleaseAssetRules.validFor(asset,edition)||ReleaseDownload.task!=null||act.isFinishing||act.isDestroyed)return
        ReleaseDownload.start(asset,LocalApkUpdates(app))
    }
    private var progressDialog:AlertDialog?=null
    private val updateObserver:()->Unit={renderDownload()}
    fun pauseUpdates(){
        if(ReleaseDownload.observer===updateObserver)ReleaseDownload.observer=null
        progressDialog?.dismiss()
        progressDialog=null
    }
    private fun renderDownload(){
        val t=ReleaseDownload.task?:return
        if(act.isFinishing||act.isDestroyed||stop.get())return
        if(t.error!=null||t.cancelled.get()){
            progressDialog?.dismiss()
            progressDialog=null
            if(t.candidate!=null||t.error!=null){
                ReleaseDownload.discard(t)
                say(if(t.cancelled.get())"已取消下载" else t.error?:"更新未完成")
            }
            return
        }
        val asset=t.asset
        val dialog=progressDialog?:updateDialogBuilder().setTitle("正在下载 ${asset.tag}")
            .setMessage("正在等待下载…").setNegativeButton("取消"){_,_->t.cancelled.set(true)}
            .setOnCancelListener{t.cancelled.set(true)}.show().also{progressDialog=it}
        if(t.candidate==null){
            dialog.setMessage("%.2f / %.2f MB（%d%%）".format(java.util.Locale.ROOT,t.bytes/1_000_000.0,asset.bytes/1_000_000.0,(100*t.bytes/asset.bytes).toInt()))
            return
        }
        dialog.setMessage("正在核验安装包…")
        ReleaseDownload.prepare(t){intent->
            dialog.dismiss()
            progressDialog=null
            runCatching{
                check(!act.isFinishing&&!act.isDestroyed)
                act.startActivity(intent)
            }.onFailure{
                ReleaseDownload.discard(t)
                say("系统未能打开安装界面")
            }
        }
    }
    fun inspectUpdate(uri:Uri){work{
        val updates=LocalApkUpdates(app);val selected=updates.inspect(uri)
        ui{confirmLocalUpdate(updates,selected)}
    }}
    private fun confirmLocalUpdate(updates:LocalApkUpdates,selected:UpdateCandidate){
        if(act.isFinishing||act.isDestroyed){work{updates.discard(selected)};return}
        val msg="同包名、同签名、版本递增：${selected.versionName}（${selected.versionCode}）。已检查本地 APK。最终由 Android 系统确认安装。"
        val dialog=updateDialogBuilder().setTitle("核对更新包").setMessage(msg)
            .setNegativeButton("取消"){_,_->work{updates.discard(selected)}}.setOnCancelListener{work{updates.discard(selected)}}
            .setPositiveButton("交给系统安装器",null).show()
        val install=dialog.getButton(AlertDialog.BUTTON_POSITIVE)
        install.setOnClickListener{
            if(!updates.canRequestInstall()){
                updateDialogBuilder().setTitle("需要系统安装授权")
                    .setMessage("请在系统设置中允许 LensFlow 请求安装应用，返回这里后再次点击安装。不会自动授权或安装。")
                    .setNegativeButton("取消",null).setPositiveButton("打开系统设置"){_,_->runCatching{
                        act.startActivity(Intent(android.provider.Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,Uri.parse("package:"+app.packageName)))
                    }.onFailure{say("无法打开系统授权设置")}}.show()
            }else{
                install.isEnabled=false
                work{
                    val result=runCatching{updates.prepareInstall(selected)}
                    ui{
                        install.isEnabled=true
                        result.onSuccess{intent->if(dialog.isShowing&&!act.isFinishing&&!act.isDestroyed)runCatching{act.startActivity(intent)}.onSuccess{dialog.dismiss()}.onFailure{say("系统未能打开安装界面")}}
                            .onFailure{say(it.message?.take(160)?:"无法核验更新包");dialog.setMessage(msg+"\n安装准备失败："+(it.message?.take(120)?:"未知错误"))}
                    }
                }
            }
        }
    }
    fun close(){state.playback?.stream?.close();pauseUpdates();foreground=false;stopAceWatch();stopPreviewRequests(false);aceConsentDialog?.dismiss();aceConsentDialog=null;stopAce();stopWifi();localTrashFence.invalidate();stop.set(true);sessions.invalidate();cancelOwnedTransfers();usbGrant?.close();val s=usb;usb=null
        thumbs.shutdownNow();io.shutdownNow();libraryIo.shutdownNow();libraryChecksIo.shutdownNow();Thread({runCatching{s?.close()};runCatching{db.close()}},"LensFlow-close").start()}
}

// One process-wide download. Only a resumed screen observes it. State changes run on
// the main thread except for the cancellation flag and the worker's local variables.
private object ReleaseDownload {
    private val main=Handler(Looper.getMainLooper())
    private val worker=Executors.newSingleThreadExecutor()
    class Task(val asset:ReleaseAsset,val updates:LocalApkUpdates){
        val cancelled=AtomicBoolean()
        var bytes=0L
        var candidate:UpdateCandidate?=null
        var preparing=false
        var error:String?=null
    }
    var task:Task?=null
        private set
    var observer:(()->Unit)?=null

    fun start(asset:ReleaseAsset,updates:LocalApkUpdates){
        if(task!=null)return
        val t=Task(asset,updates)
        task=t
        worker.execute{
            val result=runCatching{updates.inspectDownload(asset,t.cancelled::get){n->
                main.post{if(task===t){t.bytes=n;observer?.invoke()}}
            }}
            main.post{
                t.candidate=result.getOrNull()
                if(result.isFailure)t.error=result.exceptionOrNull()?.message?.take(160)?:"更新未完成"
                observer?.invoke()
            }
        }
        observer?.invoke()
    }

    fun prepare(t:Task,launch:(Intent)->Unit){
        val candidate=t.candidate?:return
        if(t.preparing)return
        t.preparing=true
        val screen=observer
        worker.execute{
            val result=runCatching{t.updates.prepareInstall(candidate)}
            main.post{
                t.preparing=false
                if(task!==t)return@post
                val intent=result.getOrNull()
                if(intent==null)t.error=result.exceptionOrNull()?.message?.take(160)?:"更新未完成"
                if(intent!=null && !t.cancelled.get() && screen!=null && screen===observer){
                    task=null
                    launch(intent)
                }else observer?.invoke()
            }
        }
    }

    fun discard(t:Task){
        if(task===t)task=null
        t.candidate?.let{worker.execute{t.updates.discard(it)}}
    }
}
