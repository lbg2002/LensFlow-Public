package dev.lensflow.app.ui

import android.content.Context
import android.os.PowerManager
import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.*
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateCentroid
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.*
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.*
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.*
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.*
import dev.lensflow.app.BuildConfig
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch

private data class GalleryReturn(val filter:Filter,val query:String,val reverse:Boolean,val index:Int,val offset:Int)
internal enum class Sheet { CONNECTION, FILTER, TASKS, SHARE, DELETE, MEMBERS, INFO, PRESETS, THEME, GLASS, DEFAULT_APP, CACHE, DENSITY, DESTINATION }

@Composable fun LensFlowApp(model:LensScreenState,onAction:(LensAction)->Unit) {
    val ctx=LocalContext.current
    val systemDark=isSystemInDarkTheme()
    val dark=when(model.settings.theme){ThemeChoice.SYSTEM->systemDark;ThemeChoice.DARK->true;ThemeChoice.LIGHT->false}
    val power=rememberConstrainedPower(ctx) || LocalDensity.current.fontScale>=1.5f
    val ink=palette(dark,power || model.settings.glass==GlassChoice.SAVER)
    val scheme=if(dark) darkColorScheme(primary=ink.accent,onPrimary=ink.onAccent,background=ink.bg,onBackground=ink.fg,surface=ink.panel,onSurface=ink.fg)
    else lightColorScheme(primary=ink.accent,onPrimary=ink.onAccent,background=ink.bg,onBackground=ink.fg,surface=ink.panel,onSurface=ink.fg)
    MaterialTheme(colorScheme=scheme) {
        CompositionLocalProvider(LocalInk provides ink){LensBody(model,onAction);model.updatePanel?.let{UpdateWindow(it,onAction)}}
    }
}

// Observe system power/thermal changes only while the Activity is visible. No polling or service.
@Composable private fun rememberConstrainedPower(context:Context):Boolean{
    val pm=remember(context){context.getSystemService(Context.POWER_SERVICE) as? PowerManager}
    fun constrained()=pm?.let{it.isPowerSaveMode || it.currentThermalStatus>=PowerManager.THERMAL_STATUS_SEVERE}?:false
    var limited by remember(pm){mutableStateOf(constrained())}
    DisposableEffect(context,pm){
        val owner=generateSequence(context){(it as? android.content.ContextWrapper)?.baseContext?.takeIf{base->base!==it}}.filterIsInstance<androidx.lifecycle.LifecycleOwner>().firstOrNull()
        var hasBroadcast=false;var hasThermal=false;var hasCallbacks=false;var pressure=false
        fun update(){limited=pressure || constrained()}
        val callbacks=object:android.content.ComponentCallbacks2{
            override fun onConfigurationChanged(c:android.content.res.Configuration){}
            override fun onLowMemory(){pressure=true;LensBitmaps.clear();update()}
            override fun onTrimMemory(level:Int){if(level==android.content.ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW||level==android.content.ComponentCallbacks2.TRIM_MEMORY_RUNNING_CRITICAL||level>=android.content.ComponentCallbacks2.TRIM_MEMORY_BACKGROUND)onLowMemory()}
        }
        val receiver=object:android.content.BroadcastReceiver(){override fun onReceive(c:Context?,i:android.content.Intent?){update()}}
        val thermal=PowerManager.OnThermalStatusChangedListener{update()}
        fun observe(){
            pressure=false;update()
            if(!hasCallbacks)hasCallbacks=runCatching{context.registerComponentCallbacks(callbacks);true}.getOrDefault(false)
            if(!hasBroadcast)hasBroadcast=runCatching{
                androidx.core.content.ContextCompat.registerReceiver(context,receiver,android.content.IntentFilter(PowerManager.ACTION_POWER_SAVE_MODE_CHANGED),androidx.core.content.ContextCompat.RECEIVER_NOT_EXPORTED);true
            }.getOrDefault(false)
            if(pm!=null&&!hasThermal)hasThermal=runCatching{pm.addThermalStatusListener(context.mainExecutor,thermal);true}.getOrDefault(false)
        }
        fun stop(){if(hasCallbacks){runCatching{context.unregisterComponentCallbacks(callbacks)};hasCallbacks=false};if(hasBroadcast){runCatching{context.unregisterReceiver(receiver)};hasBroadcast=false};if(hasThermal){runCatching{pm?.removeThermalStatusListener(thermal)};hasThermal=false}}
        val ob=androidx.lifecycle.LifecycleEventObserver { _,ev -> when(ev){
            androidx.lifecycle.Lifecycle.Event.ON_START->observe();androidx.lifecycle.Lifecycle.Event.ON_STOP->stop();else->Unit
        }}
        if(owner!=null)owner.lifecycle.addObserver(ob) else observe()
        onDispose{owner?.lifecycle?.removeObserver(ob);stop()}
    }
    return limited
}

@Composable private fun ViewerSystemBars(active:Boolean){
    val context=LocalContext.current
    val decor=androidx.compose.ui.platform.LocalView.current
    DisposableEffect(active,context,decor){
        val activity=generateSequence(context){(it as? android.content.ContextWrapper)?.baseContext?.takeIf{base->base!==it}}.filterIsInstance<android.app.Activity>().firstOrNull()
        val manager=context.getSystemService(Context.ACCESSIBILITY_SERVICE) as? android.view.accessibility.AccessibilityManager
        val bars=androidx.core.view.WindowInsetsCompat.Type.systemBars()
        val controller=activity?.let{androidx.core.view.WindowCompat.getInsetsController(it.window,decor)}
        val previous=controller?.systemBarsBehavior
        val initial=androidx.core.view.ViewCompat.getRootWindowInsets(decor)
        val statusType=androidx.core.view.WindowInsetsCompat.Type.statusBars();val navType=androidx.core.view.WindowInsetsCompat.Type.navigationBars()
        val hide=active && manager?.isTouchExplorationEnabled!=true
        if(hide && controller!=null){controller.systemBarsBehavior=androidx.core.view.WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE;controller.hide(bars)}
        onDispose{if(hide && controller!=null){if(initial?.isVisible(statusType)!=false) controller.show(statusType);if(initial?.isVisible(navType)!=false) controller.show(navType);if(previous!=null) controller.systemBarsBehavior=previous}}
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable private fun LensBody(m:LensScreenState,send:(LensAction)->Unit){
    var tab by rememberSaveable { mutableStateOf(Tab.CAMERA) }
    var filter by rememberSaveable { mutableStateOf(Filter.ALL) }
    var query by rememberSaveable { mutableStateOf("") }
    var reverse by rememberSaveable { mutableStateOf(false) }
    var viewer by rememberSaveable { mutableStateOf<String?>(null) }
    var searchOpen by rememberSaveable { mutableStateOf(false) }
    var cameraFilter by rememberSaveable { mutableStateOf(Filter.ALL) }
    var cameraQuery by rememberSaveable { mutableStateOf("") }
    var cameraReverse by rememberSaveable { mutableStateOf(false) }
    var localFilter by rememberSaveable { mutableStateOf(Filter.ALL) }
    var localQuery by rememberSaveable { mutableStateOf("") }
    var localReverse by rememberSaveable { mutableStateOf(false) }
    var activeBatch by remember { mutableStateOf<LensSavedBatch?>(null) }
    var batchReturn by remember { mutableStateOf<GalleryReturn?>(null) }
    var seenBatch by rememberSaveable { mutableStateOf<String?>(null) }
    var pickedMembers by remember{mutableStateOf<Map<String,Set<String>>>(emptyMap())}
    var selecting by remember { mutableStateOf(false) }
    var compare by remember { mutableStateOf(false) }
    var wirelessPrompt by remember(m.cameraFamily){mutableStateOf(false)}
    var sheet by remember { mutableStateOf<Sheet?>(null) }
    var hint by remember { mutableStateOf<String?>(null) }
    var deviceMenu by remember { mutableStateOf(false) }
    var pendingDevice by remember { mutableStateOf<CameraFamily?>(null) }
    var dateMenu by remember { mutableStateOf(false) }
    var dockHeight by remember { mutableIntStateOf(0) }
    var cameraAnchor by remember { mutableStateOf(0 to 0) }
    var localAnchor by remember { mutableStateOf(0 to 0) }
    val searchFocus=remember{FocusRequester()}
    val keyboard=LocalSoftwareKeyboardController.current
    var batchMore by remember { mutableStateOf(false) }
    val dockInset=with(LocalDensity.current){dockHeight.toDp()}
    val scope=rememberCoroutineScope()
    val src=if(tab==Tab.LOCAL) Source.LOCAL else Source.CAMERA
    val rev=if(src==Source.CAMERA)m.cameraRevision else m.localRevision
    val photos=if(src==Source.CAMERA)m.camera else m.local
    val scopedPhotos=remember(photos,activeBatch,src){ if(src==Source.LOCAL&&activeBatch!=null)photos.mapNotNull{p->val ms=p.members.filter{it.id in activeBatch!!.memberIds};if(ms.isEmpty())null else p.copy(members=ms)} else photos }
    val collectionIds=if(filter==Filter.PICKS&&src==Source.LOCAL)m.pickCollectionIds else emptySet()
    val burstIds=if(filter==Filter.BURST&&m.burstSource==src)m.burstCandidateIds else emptySet()
    val list=remember(scopedPhotos,filter,query,reverse,collectionIds,burstIds){scopedPhotos.filterPhotos(filter,query,reverse,collectionIds,burstIds)}
    val summary=remember(list){list.summarize()}
    val visibleById=remember(list){list.associateBy{it.id}}
    val selected=remember(list,pickedMembers){visiblePickedIds(list,pickedMembers)}
    val frozenCount=remember(pickedMembers){pickedMembers.values.sumOf{it.size}}
    val focus=list.firstOrNull{it.id==viewer}?.let{if(src==Source.CAMERA)it.copy(previewUri=m.cameraPreviews[it.id]?:it.previewUri)else it}
    val currentIds=focus?.let{setOf(it.id)}?:selected
    val members=remember(list,currentIds,focus,pickedMembers){
        if(focus!=null)focus.members else selectedFrozenMembers(list,pickedMembers)
    }
    val hiddenCount=(frozenCount-selectedFrozenMembers(list,pickedMembers).size).coerceAtLeast(0)
    val cameraGrid=key(m.cameraFamily){rememberLazyGridState()}; val localGrid=rememberLazyGridState()
    val activeGrid=if(src==Source.CAMERA)cameraGrid else localGrid
    val thresholdPx=with(LocalDensity.current){48.dp.roundToPx()}
    val compactHeader by remember(activeGrid,thresholdPx){derivedStateOf{activeGrid.firstVisibleItemIndex>0||activeGrid.firstVisibleItemScrollOffset>thresholdPx}}
    val titleSizeSp by animateFloatAsState(if(compactHeader)21f else 30f,tween(if(I.saver)0 else 160),label="titleSize")

    fun stopSearch(){
        query="";searchOpen=false;keyboard?.hide()
        val pos=if(src==Source.CAMERA)cameraAnchor else localAnchor
        scope.launch{if(activeGrid.layoutInfo.totalItemsCount>0)activeGrid.scrollToItem(pos.first.coerceAtMost(activeGrid.layoutInfo.totalItemsCount-1),pos.second)}
    }
    fun beginSearch(){
        val pos=activeGrid.firstVisibleItemIndex to activeGrid.firstVisibleItemScrollOffset
        if(src==Source.CAMERA)cameraAnchor=pos else localAnchor=pos
        searchOpen=true
    }
    fun finishSheet(submitted:Boolean){deleteSheetCloseSignal(sheet==Sheet.DELETE,submitted)?.let(send);sheet=null}
    fun dismiss(){finishSheet(false)}
    fun assign(ids:Set<String>){pickedMembers=changeVisibleSelection(pickedMembers,list,ids)}
    fun invertSel(){selecting=true;pickedMembers=invertVisibleSelection(pickedMembers,list)}
    fun selectUnsaved(){
        val ids=unsavedPhotoIds(list)
        if(ids.isEmpty()) hint="当前列表均已保存" else {selecting=true;assign(ids)}
    }
    fun clearSel(){pickedMembers=emptyMap();selecting=false;compare=false;batchMore=false}
    fun switchDevice(f:CameraFamily){deviceMenu=false;pendingDevice=null;send(LensAction.ChooseCamera(f))}
    fun goto(t:Tab){if(t==tab)return
        if(tab==Tab.CAMERA){cameraFilter=if(filter==Filter.BURST)Filter.ALL else filter;cameraQuery=query;cameraReverse=reverse}
        if(tab==Tab.LOCAL){localFilter=if(filter==Filter.BURST)Filter.ALL else filter;localQuery=query;localReverse=reverse}
        tab=t;filter=if(t==Tab.LOCAL)localFilter else cameraFilter;query=if(t==Tab.LOCAL)localQuery else cameraQuery;reverse=if(t==Tab.LOCAL)localReverse else cameraReverse
        searchOpen=false;keyboard?.hide();viewer=null;activeBatch=null;clearSel();dismiss()
    }
    fun showBatch(batch:LensSavedBatch){
        goto(Tab.LOCAL)
        if(activeBatch==null)batchReturn=GalleryReturn(filter,query,reverse,localGrid.firstVisibleItemIndex,localGrid.firstVisibleItemScrollOffset)
        filter=Filter.ALL;query="";reverse=false;activeBatch=batch;seenBatch=batch.batchId;clearSel()
        scope.launch{withFrameNanos{};localGrid.scrollToItem(0)}
    }
    fun closeBatch(){
        val restore=batchReturn;activeBatch=null;batchReturn=null;clearSel()
        if(restore!=null){filter=restore.filter;query=restore.query;reverse=restore.reverse
            scope.launch{withFrameNanos{};if(localGrid.layoutInfo.totalItemsCount>0)localGrid.scrollToItem(restore.index.coerceAtMost(localGrid.layoutInfo.totalItemsCount-1),restore.offset)}
        }
    }
    fun leave(){when{dateMenu->dateMenu=false;sheet!=null->dismiss();compare->compare=false;viewer!=null->viewer=null;searchOpen->stopSearch();selecting->clearSel();activeBatch!=null->closeBatch();tab!=Tab.CAMERA->goto(Tab.CAMERA)}}
    fun open(p:LensPhoto){viewer=p.id;send(LensAction.Open(src,p.id))}
    fun openBurst(){
        if(m.burstSource!=src||m.burstCandidateIds.isEmpty())return
        activeBatch=null;batchReturn=null;viewer=null;clearSel();dismiss();filter=Filter.BURST;query="";searchOpen=false
        scope.launch{withFrameNanos{};if(activeGrid.layoutInfo.totalItemsCount>0)activeGrid.scrollToItem(0)}
    }
    fun pickCollection(add:Boolean){
        if(src!=Source.LOCAL)return
        val ids=members.map{it.id}.distinct().filter{(it in m.pickCollectionIds)!=add}
        if(ids.size>200){hint="每次最多处理200个原件";return}
        if(ids.isNotEmpty())send(LensAction.SetPickCollection(ids,add))
        if(filter==Filter.PICKS&&!add){viewer=null;clearSel()}
    }
    fun shift(delta:Int){val i=list.indexOfFirst{it.id==viewer};list.getOrNull(i+delta)?.let(::open)}
    fun changeRange(ids:Set<String>,wanted:Boolean){selecting=true;val subset=ids.mapNotNull{visibleById[it]};pickedMembers=changeVisibleSelection(pickedMembers,subset,if(wanted)ids else emptySet())}
    fun toggle(p:LensPhoto){changeRange(setOf(p.id),p.id !in selected)}
    fun choose(s:Sheet){if(members.isEmpty()) hint="请先选择文件" else sheet=s}
    val action:ViewerAction.()->Unit = { when(this) {
        ViewerAction.DETAIL->if(focus!=null && m.mayRequestImage(src,focus) && focus.detailUri==null && focus.members.any{it.format==Format.JPEG && it.readable}) send(LensAction.RequestDetail(focus.id))
        ViewerAction.DOWNLOAD->{
            hint=null
            if(focus!=null && src==Source.CAMERA && m.aceWireless() && members.size==1 && members.single().readable && !members.single().saved)
                send(LensAction.Download(listOf(members.single().id)))
            else choose(Sheet.MEMBERS)
        }; ViewerAction.SHARE->{
            hint=null
            if(focus!=null && src==Source.CAMERA && m.aceWireless() && members.size==1 && members.single().readable &&
                !m.shareNeedsLocalOriginal(src,members) && m.settings.shareTarget==null && m.settings.preset.isBlank())
                send(LensAction.Share(src,listOf(members.single().id),null,null))
            else choose(Sheet.SHARE)
        };ViewerAction.DELETE->choose(Sheet.DELETE)
        ViewerAction.FAVORITE->if(currentIds.isNotEmpty()){
            val value=!photos.filter{it.id in currentIds}.all{it.favorite}
            if(focus!=null && filter==Filter.STARS && !value){val i=list.indexOfFirst{it.id==focus.id};viewer=(list.getOrNull(i+1)?:list.getOrNull(i-1))?.id}
            send(LensAction.Favorite(src,currentIds.toList(),value))
        }
        ViewerAction.COMPARE->if(selected.size==2 && photos.filter{it.id in selected}.none{it.isVideo})compare=true else hint="请选择两张照片进行对比"
        ViewerAction.PLAY,ViewerAction.PROXY->focus?.let{if(m.canPlayVideo(src))send(LensAction.PlayLocalVideo(src,it.id,this==ViewerAction.PROXY))}
    }}
    FollowThemeSystemBars(I.dark || focus!=null || compare)
    ViewerSystemBars(focus!=null || compare)
    BackHandler(enabled=dateMenu||sheet!=null || compare || viewer!=null || searchOpen||selecting||activeBatch!=null||tab!=Tab.CAMERA){leave()}
    LaunchedEffect(tab,sheet,viewer,compare,m.cameraFamily) {
        send(LensAction.AcePageVisible(tab==Tab.CAMERA && sheet==null && viewer==null && !compare &&
            m.cameraFamily==CameraFamily.INSTA_ACE_PRO))
    }
    LaunchedEffect(m.cameraEpoch,m.cameraFamily){if(src==Source.CAMERA){clearSel();viewer=null;filter=Filter.ALL;query="";searchOpen=false;dismiss()}}
    LaunchedEffect(src,rev){if(sheet==Sheet.DELETE)dismiss();if(src==Source.CAMERA||!m.localLoading){
        pickedMembers=pruneFrozenMembers(pickedMembers,photos)
        if(viewer!=null&&photos.none{it.id==viewer})viewer=null
    }}
    LaunchedEffect(viewer,src,tab,m.cameraEpoch,compare){
        if(src==Source.LOCAL&&focus!=null)send(LensAction.ValidateLocalVisibility(focus.members.map{it.id}))
        if(tab!=Tab.CAMERA)send(LensAction.VisibleCameraPreviews(emptyList()))
        else if(viewer!=null && list.size<=1)send(LensAction.VisibleCameraPreviews(listOfNotNull(focus?.id),focus?.id))
        else if(compare)send(LensAction.VisibleCameraPreviews(selected.toList().take(2)))
    }
    LaunchedEffect(searchOpen){if(searchOpen){searchFocus.requestFocus();keyboard?.show()}}
    LaunchedEffect(m.lastSavedBatch?.batchId){m.lastSavedBatch?.takeIf{it.openOnArrival&&it.batchId!=seenBatch}?.let{showBatch(it)}}
    LaunchedEffect(hint?:m.status){val message=hint?:m.status;if(message!=null&&(message=="原图已就绪"||message.startsWith("已交给")||message.startsWith("已打开")||message.startsWith("已保存"))){delay(4500);hint=null;send(LensAction.ClearStatus)}}

    Box(Modifier.fillMaxSize().background(if(focus!=null||compare)Color(0xff08090c) else I.bg).statusBarsPadding().navigationBarsPadding()){
        when {
            compare&&selected.size==2->ComparePage(list.filter{it.id in selected}.map{if(src==Source.CAMERA)it.copy(previewUri=m.cameraPreviews[it.id]?:it.previewUri)else it},if(src==Source.CAMERA)m.cameraEpoch else 0L,::leave)
            focus!=null->PhotoViewer(
                filterSettings=m.settings,
                p=focus,rev=if(src==Source.CAMERA)m.cameraEpoch else 0L,camera=src==Source.CAMERA,
                canDetail=m.mayRequestImage(src,focus) && focus.detailUri==null && focus.members.any{it.format==Format.JPEG && it.readable},
                back=::leave,shift={shift(it)},info={sheet=Sheet.INFO},action={it.action()},
                canPlay=m.canPlayVideo(src),index=list.indexOfFirst{it.id==focus.id},count=list.size,
                previous=list.getOrNull(list.indexOfFirst{it.id==focus.id}-1)?.let{if(src==Source.CAMERA)it.copy(previewUri=m.cameraPreviews[it.id]?:it.previewUri)else it},
                next=list.getOrNull(list.indexOfFirst{it.id==focus.id}+1)?.let{if(src==Source.CAMERA)it.copy(previewUri=m.cameraPreviews[it.id]?:it.previewUri)else it},
                onRepair={sheet=Sheet.DESTINATION},
                items=list.map{if(src==Source.CAMERA)it.copy(previewUri=m.cameraPreviews[it.id]?:it.previewUri)else it},
                onStrip={ids->if(src==Source.CAMERA)send(LensAction.VisibleCameraPreviews(ids,focus.id))},
                onEdit={id,edit->hint=null;send(LensAction.EditCopy(src,id,edit))},
                onJump=::open
            )
            tab==Tab.SETTINGS->SettingsPage(m,{sheet=it},send,dockInset)
            else->{
                Column(Modifier.fillMaxSize()){
                    // Apple-style collapsing navigation header
                    Row(Modifier.fillMaxWidth().padding(start=16.dp,end=12.dp,top=8.dp,bottom=4.dp),verticalAlignment=Alignment.CenterVertically){
                        if(selecting) {
                            Column(Modifier.weight(1f)){
                                Text("已选 ${selected.size} 项",color=I.fg,fontSize=24.sp,fontWeight=FontWeight.Bold,style=TabularStyle)
                                Micro("${members.size} 个原件 · "+sizeSummary(members))
                            }
                            Chip("全选",selected.size==list.size && list.isNotEmpty()){assign(list.map{it.id}.toSet())}
                            Chip("反选",false){invertSel()}
                            Chip("取消",false){clearSel()}
                        } else {
                            Column(Modifier.weight(1f)) {
                                if(tab==Tab.CAMERA){
                                    Box{
                                        Row(Modifier.clickable(role=Role.Button){deviceMenu=true}.semantics{contentDescription="切换相机，当前 "+m.cameraFamily.title}.heightIn(min=40.dp),verticalAlignment=Alignment.CenterVertically){
                                            Text(
                                                if(!BuildConfig.PRIVATE_CAMERA_EDITION&&!m.sourceReadable())"相机" else if(m.aceFolderLabel!=null)"素材文件夹" else if(m.cameraFamily==CameraFamily.INSTA_ACE_PRO)"Ace Pro" else m.cameraFamily.title,
                                                Modifier.weight(1f,fill=false),fontWeight=FontWeight.Bold,fontSize=titleSizeSp.sp,lineHeight=(titleSizeSp+6f).sp,maxLines=1,overflow=TextOverflow.Ellipsis,color=I.fg,letterSpacing=(-0.3).sp
                                            )
                                            Glyph("down",I.sub,Modifier.padding(horizontal=5.dp).size(16.dp))
                                        }
                                        DropdownMenu(expanded=deviceMenu,onDismissRequest={deviceMenu=false}){
                                            DropdownMenuItem(text={Text("素材文件夹")},onClick={deviceMenu=false;send(LensAction.OpenDirectorySource)})
                                            DropdownMenuItem(text={Text("连接 USB")},onClick={deviceMenu=false;send(LensAction.ConnectUsbSource)})
                                            if(BuildConfig.PRIVATE_CAMERA_EDITION)CameraFamily.values().forEach{family->DropdownMenuItem(text={Text(family.title)},trailingIcon={if(family==m.cameraFamily)Text("✓")},onClick={
                                                deviceMenu=false
                                                if(family!=m.cameraFamily){if(m.switchNeedsConfirmation())pendingDevice=family else switchDevice(family)}
                                            })}
                                        }
                                    }
                                    // Live two-line Apple status subtitle (tappable to manage connection)
                                    val statusText=if(m.aceFolderLabel!=null)"只读 · ${m.aceFolderLabel}" else if(m.cameraFamily==CameraFamily.INSTA_ACE_PRO)m.aceSourceStatus() else if(m.connection.demo)"演示相机 · 只读" else m.connection.status
                                    val dotColor=when{m.connection.busy->I.accent;m.sourceReadable()->I.safe;else->I.sub.copy(alpha=.6f)}
                                    Row(Modifier.clip(CircleShape).clickable(role=Role.Button){sheet=Sheet.CONNECTION}.padding(vertical=2.dp,horizontal=2.dp),verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(6.dp)){
                                        StatusDot(dotColor)
                                        Text(statusText,color=I.sub,fontSize=12.sp,fontWeight=FontWeight.Medium,maxLines=1,overflow=TextOverflow.Ellipsis)
                                    }
                                } else if(activeBatch!=null){
                                    Text((if(activeBatch!!.isDerivative)"本次导入结果 · " else "本次保存 · ")+activeBatch!!.successCount,color=I.fg,fontWeight=FontWeight.Bold,fontSize=22.sp,maxLines=1,style=TabularStyle)
                                } else {
                                    Text("本地",color=I.fg,fontWeight=FontWeight.Bold,fontSize=titleSizeSp.sp,lineHeight=(titleSizeSp+6f).sp,letterSpacing=(-0.3).sp)
                                }
                            }
                            if(tab==Tab.LOCAL && activeBatch!=null) IconAct("close","关闭本批",{closeBatch()})
                            else if(tab==Tab.LOCAL) IconAct("plus","导入素材",{send(LensAction.ImportLocal)})
                            if(photos.isNotEmpty()) IconAct("search","查找素材",{beginSearch()})
                            if(list.isNotEmpty()) Chip("选择",false){selecting=true}
                        }
                    }

                    if(searchOpen){
                        Row(Modifier.fillMaxWidth().padding(horizontal=16.dp,vertical=4.dp),verticalAlignment=Alignment.CenterVertically){
                            OutlinedTextField(query,{query=it},Modifier.weight(1f).focusRequester(searchFocus),placeholder={Text("搜索文件名或日期")},singleLine=true,shape=CircleShape)
                            Spacer(Modifier.width(6.dp))
                            Chip("取消",false){stopSearch()}
                        }
                        Micro("已载入 ${scopedPhotos.size} 项中找到 ${list.size} 项",Modifier.padding(horizontal=18.dp,vertical=3.dp))
                    }
                    if(selecting && hiddenCount>0) Row(Modifier.padding(horizontal=16.dp),verticalAlignment=Alignment.CenterVertically){
                        Micro("另 $hiddenCount 个原件隐藏",Modifier.weight(1f));Chip("查看全部已选",false){filter=Filter.ALL;query="";activeBatch=null;batchReturn=null;searchOpen=false;keyboard?.hide()}
                    }

                    // Apple Photos segmented filter bar + quick utility strip
                    if(photos.isNotEmpty() || query.isNotBlank() || filter!=Filter.ALL) {
                        val quick=if(src==Source.LOCAL||m.cameraFamily==CameraFamily.INSTA_ACE_PRO)listOf(Filter.ALL,Filter.PHOTOS,Filter.VIDEOS,Filter.STARS) else listOf(Filter.ALL,Filter.RAW,Filter.JPEG,Filter.STARS)
                        Column(Modifier.fillMaxWidth().padding(horizontal=16.dp,vertical=4.dp),verticalArrangement=Arrangement.spacedBy(4.dp)){
                            SegmentedPillBar(
                                items=quick.map{it to filterTitle(it)},
                                selected=filter.takeIf{it in quick},
                                onSelect={filter=it},
                                modifier=Modifier.fillMaxWidth()
                            )
                            Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically){
                                Row(Modifier.weight(1f).horizontalScroll(rememberScrollState()),verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(6.dp)){
                                    Micro("${summary.items} 项 · ${summary.sizeText}"+(if(summary.favorites>0)" · ♥ ${summary.favorites}" else ""))
                                    if(filter !in quick) Chip(filterTitle(filter)+" ×",true){filter=Filter.ALL}
                                    if(selecting && src==Source.CAMERA) Chip("仅选未保存",false){selectUnsaved()}
                                }
                                IconAct("sort",if(reverse)"最早在前" else "最新在前",{reverse=!reverse},selected=reverse)
                                IconAct("grid","网格密度",{sheet=Sheet.DENSITY})
                                IconAct("filter","筛选与排序",{sheet=Sheet.FILTER},selected=filter!=Filter.ALL||query.isNotBlank()||reverse)
                                if(list.isNotEmpty()) IconAct("calendar","按日期定位",{dateMenu=true})
                            }
                        }
                    }

                    if(src==Source.LOCAL && m.localLoading) Micro("正在载入本地素材 · 全选仅含当前已载入的结果",Modifier.padding(start=18.dp,bottom=4.dp))
                    if(src==Source.CAMERA && m.cameraFamily==CameraFamily.CANON_R50 && !m.connection.online && photos.isNotEmpty())
                        Micro("离线目录 · 未核对相机当前状态",Modifier.padding(start=18.dp,bottom=4.dp))

                    val ace=src==Source.CAMERA && m.cameraFamily==CameraFamily.INSTA_ACE_PRO
                    if(src==Source.CAMERA && photos.isEmpty() && BuildConfig.PRIVATE_CAMERA_EDITION && (!m.sourceReadable()||m.connection.busy)) {
                        CameraLanding(m,dockInset,{sheet=Sheet.CONNECTION},{
                            if(m.aceMayConnectWifi()&&m.aceRemembered)send(LensAction.ReconnectAce) else if(m.aceMayConnectWifi())wirelessPrompt=true else sheet=Sheet.CONNECTION
                        },{send(LensAction.Disconnect)})
                    }
                    else if(list.isEmpty() && src==Source.CAMERA && !BuildConfig.PRIVATE_CAMERA_EDITION && !m.sourceReadable()&&!m.connection.busy && photos.isEmpty()) EmptyPage("浏览相机素材","选择手机或读卡器中的拍摄目录，或通过 USB 连接相机。","选择素材文件夹",icon="camera",bottom=dockInset,secondary="连接 USB",onSecondary={send(LensAction.ConnectUsbSource)}){send(LensAction.OpenDirectorySource)}
                    else if(list.isEmpty() && ace) EmptyPage(
                        if(m.connection.busy)"正在读取素材" else if(!m.sourceReadable())"浏览 Ace Pro 素材" else if(filter!=Filter.ALL||query.isNotBlank())"本页没有匹配素材" else "未找到可管理的素材",
                        m.aceFolderLabel ?: if(m.aceWireless())"相机只读相册" else if(m.aceSdkAvailable)"连接相机 Wi-Fi，或选择素材文件夹。" else "选择手机或读卡器中的拍摄目录。",
                        if(m.aceHasMore)"载入更多" else if(photos.isNotEmpty())"清除筛选" else if(m.sourceReadable())"刷新来源" else "选择来源",
                        enabled=!m.connection.busy,icon="camera",loading=m.connection.busy,bottom=dockInset
                    ){ when{m.aceHasMore->send(LensAction.MoreAce);photos.isNotEmpty()->{filter=Filter.ALL;query=""};m.aceWireless()->sheet=Sheet.CONNECTION;m.sourceReadable()->send(LensAction.Refresh);else->sheet=Sheet.CONNECTION} }
                    else if(list.isEmpty()) EmptyPage(
                        if(photos.isNotEmpty())"没有匹配照片" else if(tab==Tab.LOCAL && m.localLoading)"正在读取本地相册" else if(tab==Tab.LOCAL)"本地相册为空" else if(m.connection.busy)"正在连接相机" else if(m.connection.online)"未读取到照片" else "连接你的 EOS R50",
                        if(photos.isNotEmpty())"调整筛选条件，再看看。" else if(tab==Tab.LOCAL)"" else if(m.demoAvailable)"连接相机，或打开明确标记的演示图库。" else "连接相机，按需查看卡中照片。",
                        if(src==Source.CAMERA&&m.aceHasMore)"继续读取" else if(photos.isNotEmpty())"清除筛选" else if(tab==Tab.LOCAL)"导入素材" else "相机连接",enabled=!(if(tab==Tab.LOCAL)m.localLoading else m.connection.busy),icon=if(tab==Tab.LOCAL)"local" else "camera",loading=if(tab==Tab.LOCAL)m.localLoading else m.connection.busy,bottom=dockInset){
                            when {src==Source.CAMERA&&m.aceHasMore->send(LensAction.MoreAce);photos.isNotEmpty()->{filter=Filter.ALL;query=""};tab==Tab.LOCAL->send(LensAction.ImportLocal);else->sheet=Sheet.CONNECTION}
                        }
                    else PhotoGrid(list,m.settings.columns,if(src==Source.CAMERA)cameraGrid else localGrid,selected,selecting,if(src==Source.CAMERA)m.cameraEpoch else 0L,
                        {if(selecting)toggle(it) else open(it)},::toggle,{send(LensAction.Columns(it))},m.connection.demo && src==Source.CAMERA,dockInset,src==Source.CAMERA&&m.aceHasMore,!m.connection.busy,{send(LensAction.MoreAce)},::changeRange,validateVisible={ids->if(src==Source.LOCAL)send(LensAction.ValidateLocalVisibility(ids))},local=src==Source.LOCAL,dateClick={dateMenu=true},previewMap=if(src==Source.CAMERA)m.cameraPreviews else emptyMap(),visibleCamera={ids->if(src==Source.CAMERA)send(LensAction.VisibleCameraPreviews(ids))})
                }
            }
        }

        // Bottom Liquid Glass floating dock + contextual transfer/batch pill
        if(focus==null&&!compare) {
            Column(Modifier.align(Alignment.BottomCenter).widthIn(max=520.dp).fillMaxWidth().onSizeChanged{dockHeight=it.height}.padding(horizontal=18.dp,vertical=10.dp),horizontalAlignment=Alignment.CenterHorizontally){
                if(m.transfers.any{it.canCancel||it.canReconcile} && tab!=Tab.SETTINGS){
                    val j=m.transfers.firstOrNull{it.canCancel||it.canReconcile}?:m.transfers.first()
                    Glass(Modifier.padding(bottom=6.dp),22){
                        Row(Modifier.clickable{sheet=Sheet.TASKS}.padding(horizontal=16.dp,vertical=10.dp),verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(8.dp)){
                            StatusDot(if(j.canReconcile)Color(0xffff9f0a) else I.accent)
                            Text(j.status+" · "+transferProgress(j),color=I.fg,fontSize=13.sp,fontWeight=FontWeight.Medium,style=TabularStyle)
                        }
                    }
                }
                m.lastSavedBatch?.takeIf{it.batchId!=seenBatch && it.successCount>0}?.let{batch->
                    if(tab!=Tab.SETTINGS)Glass(Modifier.padding(bottom=6.dp).fillMaxWidth(),24){
                        Row(Modifier.clickable{showBatch(batch)}.padding(horizontal=14.dp).heightIn(min=50.dp),verticalAlignment=Alignment.CenterVertically){
                            Box(Modifier.size(24.dp).clip(CircleShape).background(I.safe),contentAlignment=Alignment.Center){
                                Glyph("check",Color.White,Modifier.size(14.dp))
                            }
                            Spacer(Modifier.width(10.dp))
                            Text((if(batch.isDerivative)"已导入 " else "已保存 ")+batch.successCount+" 个原件",Modifier.weight(1f),color=I.fg,fontWeight=FontWeight.SemiBold,fontSize=14.sp,style=TabularStyle)
                            Text("查看本批 ›",color=I.accent,fontSize=14.sp,fontWeight=FontWeight.SemiBold)
                        }
                    }
                }
                Glass(radius=32){
                    Row(Modifier.fillMaxWidth().padding(horizontal=6.dp,vertical=6.dp),verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(4.dp)){
                        if(selecting){
                            if(src==Source.CAMERA) Act("保存原件",{ViewerAction.DOWNLOAD.action()},modifier=Modifier.weight(1.7f).heightIn(min=48.dp),enabled=members.isNotEmpty()&&members.all{it.readable}&&m.sourceReadable(),primary=true)
                            IconAct("heart","收藏",{ViewerAction.FAVORITE.action()},Modifier.weight(1f),caption=true,enabled=selected.isNotEmpty())
                            IconAct("share","分享",{ViewerAction.SHARE.action()},Modifier.weight(1f),caption=true,enabled=members.isNotEmpty()&&members.all{it.readable})
                            if(src==Source.LOCAL&&selected.size==2&&photos.filter{it.id in selected}.none{it.isVideo})IconAct("compare","对比",{ViewerAction.COMPARE.action()},Modifier.weight(1f),caption=true)
                            Box(Modifier.weight(1f)){
                                IconAct("more","更多",{batchMore=true},Modifier.fillMaxWidth(),caption=true,enabled=selected.isNotEmpty())
                                DropdownMenu(expanded=batchMore,onDismissRequest={batchMore=false}){
                                    DropdownMenuItem(text={Text("两图对比 / 卷帘")},enabled=selected.size==2&&photos.filter{it.id in selected}.none{it.isVideo},onClick={batchMore=false;ViewerAction.COMPARE.action()})
                                    DropdownMenuItem(text={Text("反选当前列表")},onClick={batchMore=false;invertSel()})
                                    if(src==Source.CAMERA) DropdownMenuItem(text={Text("仅选未保存")},onClick={batchMore=false;selectUnsaved()})
                                    if(src==Source.LOCAL){
                                        DropdownMenuItem(text={Text("加入待挑选")},enabled=members.any{it.id !in m.pickCollectionIds},onClick={batchMore=false;pickCollection(true)})
                                        DropdownMenuItem(text={Text("移出待挑选")},enabled=members.any{it.id in m.pickCollectionIds},onClick={batchMore=false;pickCollection(false)})
                                    }
                                    DropdownMenuItem(text={Text("删除文件")},enabled=selected.isNotEmpty()&&(src==Source.LOCAL||members.any{it.deleteAllowed}),onClick={batchMore=false;ViewerAction.DELETE.action()})
                                }
                            }
                        } else {
                            listOf(Triple(Tab.CAMERA,"camera","相机"),Triple(Tab.LOCAL,"local","本地"),Triple(Tab.SETTINGS,"settings","设置")).forEach{(t,k,l)->IconAct(k,l,{goto(t)},Modifier.weight(1f),selected=tab==t,caption=true)}
                        }
                    }
                }
            }
        }

        if(wirelessPrompt && m.aceMayConnectWifi()) WirelessChoice({wirelessPrompt=false}){
            wirelessPrompt=false
            send(LensAction.ConnectAceWifi(it))
        }
        LaunchedEffect(m.connection.busy,tab){if(m.connection.busy||tab!=Tab.CAMERA)wirelessPrompt=false}
        if(tab==Tab.CAMERA && focus==null && !compare) LinkFeedback(m,Modifier.align(Alignment.Center))
        (hint?:m.status)?.let { msg ->
            Glass(Modifier.align(if(focus!=null||compare)Alignment.TopCenter else Alignment.BottomCenter).padding(top=if(focus!=null)72.dp else 0.dp,bottom=if(focus!=null||compare)0.dp else dockInset+6.dp).padding(10.dp),22){
                Row(Modifier.widthIn(max=460.dp).padding(start=14.dp,end=4.dp),verticalAlignment=Alignment.CenterVertically){
                    Text(msg,Modifier.weight(1f,false),fontSize=13.sp,color=I.fg)
                    IconAct("close","关闭消息",{hint=null;send(LensAction.ClearStatus)})
                }
            }
        }

        // Apple-style bottom sheet for Date Jump (replaces cramped AlertDialog)
        if(dateMenu){
            val dates=remember(list){list.groupBy{it.date}.map{it.key to it.value.size}}
            var dateQuery by remember{mutableStateOf("")}
            val hits=dates.filter{dateQuery.isBlank()||dateTitle(it.first).contains(dateQuery,true)||it.first.contains(dateQuery,true)}
            val dateSheetState=rememberModalBottomSheetState(skipPartiallyExpanded=true)
            ModalBottomSheet(onDismissRequest={dateMenu=false},sheetState=dateSheetState,containerColor=I.panel,contentColor=I.fg,shape=RoundedCornerShape(topStart=28.dp,topEnd=28.dp)){
                Column(Modifier.fillMaxWidth().imePadding().verticalScroll(rememberScrollState()).padding(start=20.dp,end=20.dp,bottom=28.dp),verticalArrangement=Arrangement.spacedBy(10.dp)){
                    Row(verticalAlignment=Alignment.CenterVertically){
                        Text(if(src==Source.LOCAL)"定位入库日期" else "按拍摄日期定位",Modifier.weight(1f),color=I.fg,fontSize=22.sp,fontWeight=FontWeight.Bold)
                        Box(Modifier.size(34.dp).clip(CircleShape).background(I.line.copy(alpha=.35f)).clickable(role=Role.Button){dateMenu=false},contentAlignment=Alignment.Center){
                            Glyph("close",I.fg,Modifier.size(16.dp))
                        }
                    }
                    OutlinedTextField(dateQuery,{dateQuery=it},singleLine=true,placeholder={Text("搜索日期，如 12 月 20 日")},modifier=Modifier.fillMaxWidth(),shape=CircleShape)
                    if(hits.isEmpty()) Micro("没有匹配的日期分组")
                    else SolidPanel(Modifier.fillMaxWidth(),18){
                        Column{
                            hits.take(24).forEachIndexed{idx,(d,n)->
                                Row(
                                    Modifier.fillMaxWidth().clickable{
                                        val i=dates.takeWhile{it.first!=d}.sumOf{it.second+1}
                                        val g=if(src==Source.CAMERA)cameraGrid else localGrid
                                        dateMenu=false;scope.launch{g.scrollToItem(i)}
                                    }.heightIn(min=50.dp).padding(horizontal=16.dp,vertical=10.dp),
                                    verticalAlignment=Alignment.CenterVertically
                                ){
                                    Text(dateTitle(d),Modifier.weight(1f),color=I.fg,fontSize=15.sp,fontWeight=FontWeight.Medium)
                                    Text("$n 项",color=I.sub,fontSize=13.sp,style=TabularStyle)
                                    Spacer(Modifier.width(6.dp))
                                    Glyph("next",I.sub.copy(alpha=.65f),Modifier.size(14.dp))
                                }
                                if(idx<hits.take(24).lastIndex)HorizontalDivider(Modifier.padding(start=16.dp),color=I.line.copy(alpha=.45f))
                            }
                        }
                    }
                }
            }
        }

        pendingDevice?.let { next ->
            AlertDialog(onDismissRequest={pendingDevice=null},title={Text("切换到 "+next.title+"？")},text={Text("当前来源会关闭，进行中的读取或传输可能中断。")},
                confirmButton={TextButton(onClick={switchDevice(next)}){Text("切换来源")}},
                dismissButton={TextButton(onClick={pendingDevice=null}){Text("保留当前来源")}})
        }
        m.playback?.let{item->key(item){PlaybackDialog(item,retry={
            send(LensAction.ClosePlayback)
            focus?.let{send(LensAction.PlayLocalVideo(src,it.id,false,true))}
        }){send(LensAction.ClosePlayback)}}}
        sheet?.let { panel ->
            LensSheet(panel,m,src,rev,members,focus,query,reverse,filter,{q,r,f->query=q;reverse=r;filter=f},{dismiss()},{finishSheet(true)},send,{goto(Tab.LOCAL)},onBurst=::openBurst,onPick=::pickCollection)
        }
    }
}

@Composable internal fun EmptyPage(title:String,description:String,action:String,enabled:Boolean=true,icon:String="camera",loading:Boolean=false,bottom:Dp=0.dp,secondary:String?=null,onSecondary:()->Unit={},click:()->Unit){
    Box(Modifier.fillMaxSize().padding(start=28.dp,end=28.dp,bottom=bottom),contentAlignment=Alignment.Center){
        Column(horizontalAlignment=Alignment.CenterHorizontally){
            if(loading)CircularProgressIndicator(Modifier.size(36.dp),color=I.accent,strokeWidth=3.dp)
            else SolidPanel(Modifier.size(72.dp),22){Box(Modifier.fillMaxSize(),contentAlignment=Alignment.Center){Glyph(icon,I.accent,Modifier.size(34.dp))}}
            Spacer(Modifier.height(16.dp))
            Text(title,color=I.fg,fontSize=22.sp,fontWeight=FontWeight.Bold,textAlign=TextAlign.Center)
            if(description.isBlank())Spacer(Modifier.height(16.dp)) else Text(description,Modifier.padding(vertical=12.dp),color=I.sub,fontSize=14.sp,lineHeight=20.sp,textAlign=TextAlign.Center)
            if(!loading){
                Act(action,click,enabled=enabled,primary=true)
                secondary?.let{Spacer(Modifier.height(8.dp));TextButton(onClick=onSecondary){Text(it,color=I.accent,fontWeight=FontWeight.Medium)}}
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class,kotlinx.coroutines.FlowPreview::class)
@Composable private fun PhotoGrid(photos:List<LensPhoto>,n:Int,grid:LazyGridState,selected:Set<String>,selecting:Boolean,rev:Long,click:(LensPhoto)->Unit,long:(LensPhoto)->Unit,change:(Int)->Unit,demo:Boolean,bottom:Dp,hasMore:Boolean,moreEnabled:Boolean,more:()->Unit,selectRange:(Set<String>,Boolean)->Unit,validateVisible:(List<String>)->Unit={},local:Boolean=false,dateClick:()->Unit={},previewMap:Map<String,String> = emptyMap(),visibleCamera:(List<String>)->Unit={}){
    val groups=remember(photos){photos.groupBy{it.date}}
    val entries=remember(photos){photos.associateBy{it.id}}
    val liveEntries by rememberUpdatedState(entries)
    val changeRange by rememberUpdatedState(selectRange);val liveSelected by rememberUpdatedState(selected)
    val visibleSchedule by rememberUpdatedState(visibleCamera);val validator by rememberUpdatedState(validateVisible)
    val scope=rememberCoroutineScope()
    val haptic=LocalHapticFeedback.current
    var anchor by remember{mutableStateOf<Pair<Int,Int>?>(null)}
    fun at(point:Offset):String?=grid.layoutInfo.visibleItemsInfo.firstOrNull{i->point.x>=i.offset.x && point.y>=i.offset.y && point.x<i.offset.x+i.size.width && point.y<i.offset.y+i.size.height}?.key?.toString()?.takeIf{it.startsWith("p:")}?.removePrefix("p:")
    LaunchedEffect(grid,local,rev){
        snapshotFlow{grid.layoutInfo.visibleItemsInfo.mapNotNull{it.key.toString().takeIf{key->key.startsWith("p:")}?.removePrefix("p:")}}
            .distinctUntilChanged().debounce(90).collect{ids->
                val visible=ids.mapNotNull{liveEntries[it]}
                if(local)validator(visible.flatMap{it.members}.map{it.id}.distinct().take(96))
                else visibleSchedule(visible.map{it.id}.take(72))
            }
    }
    BoxWithConstraints(Modifier.fillMaxSize()){
        val cols=effectiveGridColumns(n,maxWidth.value,LocalDensity.current.fontScale)
        LaunchedEffect(cols){anchor?.let{(i,off)->if(grid.layoutInfo.totalItemsCount>0)grid.scrollToItem(i.coerceAtMost(grid.layoutInfo.totalItemsCount-1),off.coerceAtLeast(0));anchor=null}}
        var edgeJob by remember{mutableStateOf<Job?>(null)}
        val tapGuard=remember(grid){LongPressTapGuard()}
        val drag=Modifier.pointerInput(grid){
            val seen=mutableSetOf<String>();var wanted=true;var point=Offset.Zero
            fun visit(p:Offset){point=p;at(p)?.let{id->if(seen.add(id))changeRange(setOf(id),wanted)}}
            fun start(p:Offset){
                seen.clear();tapGuard.begin(at(p));at(p)?.let{id->wanted=id !in liveSelected};visit(p)
                edgeJob?.cancel()
                edgeJob=scope.launch {while(true){delay(32);val info=grid.layoutInfo;val zone=44.dp.toPx();val y=point.y
                    val delta=when{y<zone->-14.dp.toPx();y>info.viewportSize.height-zone->14.dp.toPx();else->0f}
                    if(delta!=0f){grid.scrollBy(delta);visit(point)}
                }}
            }
            fun end(){edgeJob?.cancel();edgeJob=null}
            try{detectDragGesturesAfterLongPress(onDragStart={p->start(p)},onDragEnd={end()},onDragCancel={end()},onDrag={ev,_->visit(ev.position);ev.consume()})}finally{end()}
        }.then(if(selecting)Modifier.pointerInput(grid){
            val seen=mutableSetOf<String>();var wanted=true;var point=Offset.Zero
            fun visit(p:Offset){point=p;at(p)?.let{id->if(seen.add(id))changeRange(setOf(id),wanted)}}
            fun end(){edgeJob?.cancel();edgeJob=null}
            try{detectHorizontalDragGestures(onDragStart={p->
                seen.clear();at(p)?.let{id->wanted=id !in liveSelected};visit(p)
                edgeJob?.cancel();edgeJob=scope.launch{while(true){delay(32);val zone=44.dp.toPx();val viewport=grid.layoutInfo.viewportSize.height
                    val delta=when{point.y<zone->-14.dp.toPx();point.y>viewport-zone->14.dp.toPx();else->0f}
                    if(delta!=0f){grid.scrollBy(delta);visit(point)}
                }}
            },onDragEnd={end()},onDragCancel={end()},onHorizontalDrag={ev,_->visit(ev.position);ev.consume()})}finally{end()}
        }else Modifier)
        LazyVerticalGrid(columns=GridCells.Fixed(cols),state=grid,modifier=Modifier.fillMaxSize().pointerInput(grid){
            awaitEachGesture{
                awaitFirstDown(requireUnconsumed=false,pass=PointerEventPass.Initial)
                tapGuard.newGesture()
                do {val event=awaitPointerEvent(PointerEventPass.Final)}while(event.changes.any{it.pressed})
            }
        }.then(drag).pointerInput(cols){
            awaitEachGesture{
                awaitFirstDown(requireUnconsumed=false)
                var zoom=1f;var done=false
                do {
                    val e=awaitPointerEvent()
                    if(e.changes.count{it.pressed}>=2){zoom*=e.calculateZoom();val center=e.calculateCentroid(useCurrent=true);e.changes.forEach{it.consume()}
                        if(!done&&(zoom>1.24f||zoom<.8f)){
                            val next=(cols+if(zoom>1)-1 else 1).coerceIn(2,6)
                            if(next!=cols){val item=grid.layoutInfo.visibleItemsInfo.firstOrNull{center.x>=it.offset.x&&center.x<it.offset.x+it.size.width&&center.y>=it.offset.y&&center.y<it.offset.y+it.size.height};anchor=(item?.index?:grid.firstVisibleItemIndex) to 0;change(next);haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)}
                            done=true
                        }
                    }
                } while(e.changes.any{it.pressed})
            }
        },contentPadding=PaddingValues(start=6.dp,end=6.dp,bottom=bottom+12.dp),verticalArrangement=Arrangement.spacedBy(3.dp),horizontalArrangement=Arrangement.spacedBy(3.dp)){
            groups.forEach { (date,ps)->
                item(key="date:"+date,span={GridItemSpan(maxLineSpan)}){
                    Row(Modifier.padding(horizontal=10.dp,vertical=4.dp),verticalAlignment=Alignment.CenterVertically){
                        Text(dateTitle(date),Modifier.weight(1f).clickable{dateClick()}.heightIn(min=44.dp).wrapContentHeight(Alignment.CenterVertically),fontWeight=FontWeight.Bold,color=I.fg,fontSize=17.sp)
                        if(selecting){val all=ps.all{it.id in selected};Chip(if(all)"取消当日" else "选择当日",all){selectRange(ps.map{it.id}.toSet(),!all)}}
                        else Micro(if(local)"按入库日期 · ${ps.size}" else "${ps.size} 项")
                    }
                }
                items(ps,key={ "p:"+it.id },contentType={ "shot" }){p->
                    val chosen=p.id in selected
                    val pair=p.members.map{it.format}.toSet().containsAll(listOf(Format.RAW,Format.JPEG))
                    val badge=if(pair)"RAW + J" else if(p.isVideo)p.videoBadge() else if(p.members.firstOrNull()?.format==Format.JPEG)"" else p.members.firstOrNull()?.format?.name?:""
                    val tileShape=RoundedCornerShape(4.dp)
                    Box(Modifier.fillMaxWidth().aspectRatio(1f).clip(tileShape).clickable(onClick={if(tapGuard.allowTap(p.id))click(p)}).semantics{this.selected=chosen;contentDescription=p.name+" · "+p.members.size+" 个原件"+(if(badge.isNotBlank())" · "+badge else "")+(if(demo)" · 演示" else "");customActions=listOf(CustomAccessibilityAction(if(chosen)"取消选择" else "选择素材"){long(p);true},CustomAccessibilityAction("增大缩略图"){change((cols-1).coerceAtLeast(2));true},CustomAccessibilityAction("缩小缩略图"){change((cols+1).coerceAtMost(6));true})}){
                        GalleryCover(p.copy(previewUri=previewMap[p.id]?:p.previewUri),rev,Modifier.fillMaxSize())
                        if(chosen)Box(Modifier.fillMaxSize().background(I.accent.copy(alpha=.16f)).border(2.dp,I.accent,tileShape))
                        if(selecting)Box(
                            Modifier.align(Alignment.TopEnd).padding(6.dp).size(24.dp).clip(CircleShape)
                                .background(if(chosen)I.accent else Color.Black.copy(alpha=.48f))
                                .border(1.5.dp,Color.White.copy(alpha=.9f),CircleShape),
                            contentAlignment=Alignment.Center
                        ){
                            if(chosen)Glyph("check",I.onAccent,Modifier.size(14.dp))
                        }
                        if((p.favorite||badge.isNotBlank())&&cols<=4){
                            Row(
                                Modifier.align(Alignment.BottomStart).padding(5.dp).clip(RoundedCornerShape(6.dp)).background(Color.Black.copy(alpha=.68f)).padding(horizontal=6.dp,vertical=2.dp),
                                verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(4.dp)
                            ){
                                if(p.favorite)Glyph("heart_filled",Color(0xffff5c77),Modifier.size(11.dp))
                                if(badge.isNotBlank())Text(badge,color=Color.White,fontSize=11.sp,fontWeight=FontWeight.SemiBold,maxLines=1)
                            }
                        }
                        if(p.members.any{it.possibleSaved}&&cols<=4){
                            Text("可能已保存",Modifier.align(Alignment.BottomEnd).padding(5.dp).clip(RoundedCornerShape(6.dp)).background(Color.Black.copy(alpha=.72f)).padding(horizontal=5.dp,vertical=2.dp),color=Color.White,fontSize=10.sp,fontWeight=FontWeight.Medium,maxLines=1)
                        }
                    }
                }
            }
            if(hasMore)item(key="ace:more",span={GridItemSpan(maxLineSpan)}){
                Box(Modifier.fillMaxWidth().padding(10.dp),contentAlignment=Alignment.Center){Act("载入更多素材",more,enabled=moreEnabled)}
            }
        }
    }
}

internal fun transferProgress(t:LensTransfer):String {
    val total=t.total
    return if(total!=null && total>0)((t.bytes.toDouble()/total*100).toInt().coerceIn(0,100)).toString()+"%" else if(t.bytes>0)SizeText(t.bytes) else "大小待定"
}
internal fun SizeText(v:Long?)=when {
    v==null->"大小未知";v<1024->"$v B";v<1024*1024->"%.1f KiB".format(v/1024.0);v<1024L*1024*1024->"%.1f MiB".format(v/1048576.0);else->"%.2f GiB".format(v/1073741824.0)
}

@Composable private fun GalleryCover(p:LensPhoto,revision:Long,modifier:Modifier) {
    if(!p.isVideo) ShotImage(p,"$revision:"+p.id,modifier)
    else Box(modifier.background(Brush.verticalGradient(listOf(Color(0xff232d38),Color(0xff14181f)))),contentAlignment=Alignment.Center) {
        VideoCover(p,revision,Modifier.fillMaxSize())
        Box(Modifier.size(36.dp).clip(CircleShape).background(Color.Black.copy(alpha=.46f)).border(0.75.dp,Color.White.copy(alpha=.35f),CircleShape),contentAlignment=Alignment.Center){
            Glyph("play",Color.White,Modifier.size(16.dp).semantics { contentDescription="视频" })
        }
        Text(
            p.name,
            Modifier.align(Alignment.BottomCenter).fillMaxWidth().background(Brush.verticalGradient(listOf(Color.Transparent,Color.Black.copy(alpha=.72f)))).padding(horizontal=6.dp,vertical=4.dp),
            color=Color.White.copy(alpha=.92f),fontSize=10.sp,maxLines=1,overflow=TextOverflow.Ellipsis,textAlign=TextAlign.Center
        )
    }
}
