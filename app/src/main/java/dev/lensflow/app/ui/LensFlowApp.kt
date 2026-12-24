package dev.lensflow.app.ui

import android.content.Context
import android.os.PowerManager
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.*
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.*
import androidx.compose.ui.draw.clip
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import kotlinx.coroutines.launch
import androidx.compose.ui.graphics.*
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.*
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.*

internal enum class Sheet { CONNECTION, FILTER, TASKS, SHARE, DELETE, MEMBERS, INFO, PRESETS, THEME, GLASS, DEFAULT_APP, CACHE }
@Composable fun LensFlowApp(model:LensScreenState,onAction:(LensAction)->Unit) {
    val ctx=LocalContext.current
    val systemDark=isSystemInDarkTheme()
    val dark=when(model.settings.theme){ThemeChoice.SYSTEM->systemDark;ThemeChoice.DARK->true;ThemeChoice.LIGHT->false}
    val power=rememberConstrainedPower(ctx) || androidx.compose.ui.platform.LocalDensity.current.fontScale>=1.5f
    val ink=palette(dark,power || model.settings.glass==GlassChoice.SAVER)
    val scheme=if(dark) darkColorScheme(primary=ink.accent,onPrimary=ink.onAccent,background=ink.bg,onBackground=ink.fg,surface=ink.panel,onSurface=ink.fg)
    else lightColorScheme(primary=ink.accent,onPrimary=ink.onAccent,background=ink.bg,onBackground=ink.fg,surface=ink.panel,onSurface=ink.fg)
    MaterialTheme(colorScheme=scheme) {
        CompositionLocalProvider(LocalInk provides ink){LensBody(model,onAction)}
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

@Composable private fun LensBody(m:LensScreenState,send:(LensAction)->Unit){
    var tab by rememberSaveable { mutableStateOf(Tab.CAMERA) }
    var filter by rememberSaveable { mutableStateOf(Filter.ALL) }
    var query by rememberSaveable { mutableStateOf("") }
    var reverse by rememberSaveable { mutableStateOf(false) }
    var viewer by rememberSaveable { mutableStateOf<String?>(null) }
    var selected by remember { mutableStateOf<Set<String>>(emptySet()) }
    var pickedMembers by remember{mutableStateOf<Map<String,Set<String>>>(emptyMap())}
    var selecting by remember { mutableStateOf(false) }
    var compare by remember { mutableStateOf(false) }
    var sheet by remember { mutableStateOf<Sheet?>(null) }
    var hint by remember { mutableStateOf<String?>(null) }
    var deviceMenu by remember { mutableStateOf(false) }
    var pendingDevice by remember { mutableStateOf<CameraFamily?>(null) }
    var dateMenu by remember { mutableStateOf(false) }
    var dockHeight by remember { mutableIntStateOf(0) }
    var batchMore by remember { mutableStateOf(false) }
    val dockInset=with(LocalDensity.current){dockHeight.toDp()}
    val scope=rememberCoroutineScope()
    val src=if(tab==Tab.LOCAL) Source.LOCAL else Source.CAMERA
    val rev=if(src==Source.CAMERA)m.cameraRevision else m.localRevision
    val photos=if(src==Source.CAMERA)m.camera else m.local
    val list=remember(photos,filter,query,reverse){photos.filterPhotos(filter,query,reverse)}
    val focus=list.firstOrNull{it.id==viewer}
    val currentIds=focus?.let{setOf(it.id)}?:selected
    val members=remember(list,currentIds,focus,pickedMembers){
        val current=selectedMembers(list,currentIds)
        if(focus!=null)current else {val frozen=pickedMembers.values.flatten().toSet();current.filter{it.id in frozen}}
    }
    val cameraGrid=key(m.cameraFamily){rememberLazyGridState()}; val localGrid=rememberLazyGridState()
    fun finishSheet(submitted:Boolean){deleteSheetCloseSignal(sheet==Sheet.DELETE,submitted)?.let(send);sheet=null}
    fun dismiss(){finishSheet(false)}
    fun assign(ids:Set<String>){
        pickedMembers=snapshotMembers(pickedMembers,list,ids)
        selected=pickedMembers.keys
    }
    fun clearSel(){selected=emptySet();pickedMembers=emptyMap();selecting=false;compare=false;batchMore=false}
    fun switchDevice(f:CameraFamily){deviceMenu=false;pendingDevice=null;clearSel();viewer=null;compare=false;filter=Filter.ALL;query="";reverse=false;dismiss();send(LensAction.ChooseCamera(f))}
    fun goto(t:Tab){if(t==tab)return;tab=t; filter=Filter.ALL;query="";reverse=false;viewer=null;clearSel();dismiss()}
    fun leave(){when{dateMenu->dateMenu=false;sheet!=null->dismiss();compare->compare=false;viewer!=null->viewer=null;selecting->clearSel();tab!=Tab.CAMERA->goto(Tab.CAMERA)}}
    fun open(p:LensPhoto){viewer=p.id;send(LensAction.Open(src,p.id))}
    fun shift(delta:Int){val i=list.indexOfFirst{it.id==viewer};list.getOrNull(i+delta)?.let(::open)}
    fun toggle(p:LensPhoto){selecting=true;assign(if(p.id in selected)selected-p.id else selected+p.id)}
    fun choose(s:Sheet){if(members.isEmpty()) hint="请先选择文件" else sheet=s}
    val action:String.()->Unit = { when(this) {
        "detail"->if(focus!=null && m.mayRequestImage(src,focus) && focus.detailUri==null && focus.members.any{it.format==Format.JPEG && it.readable}) send(LensAction.RequestDetail(focus.id))
        "download"->choose(Sheet.MEMBERS); "share"->choose(Sheet.SHARE);"delete"->choose(Sheet.DELETE)
        "favorite"->if(currentIds.isNotEmpty())send(LensAction.Favorite(src,currentIds.toList(),!photos.filter{it.id in currentIds}.all{it.favorite}))
        "compare"->if(selected.size==2 && photos.filter{it.id in selected}.none{it.isVideo})compare=true else hint="请选择两张照片进行对比"
        "play","proxy"->focus?.let{if(m.canPlayVideo(src))send(LensAction.PlayLocalVideo(src,it.id,this=="proxy"))}
        else -> Unit
    }}
    FollowThemeSystemBars(I.dark || focus!=null || compare)
    ViewerSystemBars(focus!=null || compare)
    BackHandler(enabled=dateMenu||sheet!=null || compare || viewer!=null || selecting || tab!=Tab.CAMERA){leave()}
    LaunchedEffect(src,rev,m.cameraFamily){if(src==Source.CAMERA)clearSel() else if(selecting)assign(selected); if(sheet==Sheet.DELETE){dismiss()}; if(photos.none{it.id==viewer})viewer=null}
    Box(Modifier.fillMaxSize().background(if(focus!=null||compare)Color(0xff101117) else I.bg).statusBarsPadding().navigationBarsPadding()){
        when {
            compare&&selected.size==2->ComparePage(list.filter{it.id in selected},rev,::leave)
            focus!=null->PhotoViewer(focus,rev,src==Source.CAMERA,m.mayRequestImage(src,focus) && focus.detailUri==null && focus.members.any{it.format==Format.JPEG && it.readable},::leave,{shift(it)},{sheet=Sheet.INFO},{it.action()},canPlay=m.canPlayVideo(src),index=list.indexOf(focus),count=list.size)
            tab==Tab.SETTINGS->SettingsPage(m,{sheet=it},send,dockInset)
            else->{
                Column(Modifier.fillMaxSize()){
                    Row(Modifier.fillMaxWidth().padding(start=16.dp,end=12.dp,top=8.dp),verticalAlignment=Alignment.CenterVertically){
                        if(selecting) {
                            Column(Modifier.weight(1f)){Heading("已选 "+selected.size+" 项");Micro(if((src==Source.LOCAL&&m.localLoading)||(src==Source.CAMERA&&m.aceHasMore))"仅当前已载入素材" else "共 "+members.size+" 个原件")}
                            Chip("全选",false){assign(list.map{it.id}.toSet())}
                            Chip("取消",false){clearSel()}
                        } else {
                            Column(Modifier.weight(1f)) {
                                if(tab==Tab.CAMERA)Box{
                                    Row(Modifier.clickable(role=Role.Button){deviceMenu=true}.semantics{contentDescription="切换相机，当前 "+m.cameraFamily.title}.heightIn(min=48.dp),verticalAlignment=Alignment.CenterVertically){
                                        Text(if(m.cameraFamily==CameraFamily.INSTA_ACE_PRO)"Ace Pro" else m.cameraFamily.title,Modifier.weight(1f,fill=false),fontWeight=FontWeight.SemiBold,fontSize=27.sp,lineHeight=32.sp,maxLines=1,overflow=TextOverflow.Ellipsis,color=I.fg)
                                        Glyph("down",I.sub,Modifier.padding(horizontal=5.dp).size(16.dp))
                                    }
                                    DropdownMenu(expanded=deviceMenu,onDismissRequest={deviceMenu=false}){
                                        CameraFamily.values().forEach{family->DropdownMenuItem(text={Text(family.title)},trailingIcon={if(family==m.cameraFamily)Text("✓")},onClick={
                                            deviceMenu=false
                                            if(family!=m.cameraFamily){if(m.switchNeedsConfirmation())pendingDevice=family else switchDevice(family)}
                                        })}
                                    }
                                } else Heading("本地相册")
                            }
                            if(tab==Tab.CAMERA)Chip(if(m.cameraFamily==CameraFamily.INSTA_ACE_PRO)m.aceSourceStatus() else if(m.connection.demo)"演示相机" else m.connection.status,m.sourceReadable()){sheet=Sheet.CONNECTION}
                            else IconAct("plus","导入素材",{send(LensAction.ImportLocal)})
                            if(list.isNotEmpty())Chip("选择",false){selecting=true}
                        }
                    }
                    if(photos.isNotEmpty() || query.isNotBlank() || filter!=Filter.ALL) {
                        Row(Modifier.fillMaxWidth().padding(horizontal=12.dp),verticalAlignment=Alignment.CenterVertically) {
                            Row(Modifier.weight(1f).horizontalScroll(rememberScrollState())){
                                val quick=if(src==Source.LOCAL||m.cameraFamily==CameraFamily.INSTA_ACE_PRO)listOf(Filter.ALL,Filter.PHOTOS,Filter.VIDEOS,Filter.STARS) else listOf(Filter.ALL,Filter.RAW,Filter.JPEG,Filter.STARS)
                                quick.forEach{f->Chip(filterTitle(f),filter==f){clearSel();filter=f}}
                                if(filter !in quick)Chip(filterTitle(filter),true){clearSel();filter=Filter.ALL}
                                if(query.isNotBlank())Chip("搜索",true){query="";clearSel()}
                            }
                            IconAct("filter","筛选与排序",{sheet=Sheet.FILTER},selected=filter!=Filter.ALL||query.isNotBlank()||reverse)
                            if(list.isNotEmpty())IconAct("search","按日期定位",{dateMenu=true})
                        }
                    }
                    if(src==Source.LOCAL && m.localLoading) Micro("正在载入本地素材 · 全选仅含当前已载入的结果",Modifier.padding(start=18.dp,bottom=5.dp))
                    if(src==Source.CAMERA && m.cameraFamily==CameraFamily.CANON_R50 && !m.connection.online && photos.isNotEmpty())
                        Micro("离线目录  ·  未核对相机当前状态",Modifier.padding(start=18.dp,bottom=5.dp))
                    val ace=src==Source.CAMERA && m.cameraFamily==CameraFamily.INSTA_ACE_PRO
                    if(list.isEmpty() && ace) EmptyPage(
                        if(m.connection.busy)"正在读取素材" else if(!m.sourceReadable())"浏览 Ace Pro 素材" else if(filter!=Filter.ALL||query.isNotBlank())"本页没有匹配素材" else "未找到可管理的素材",
                        m.aceFolderLabel ?: if(m.aceWireless())"相机只读相册" else if(m.aceSdkAvailable)"连接相机 Wi-Fi，或选择素材文件夹。" else "选择手机或读卡器中的拍摄目录。",
                        if(m.aceHasMore)"载入更多" else if(photos.isNotEmpty())"清除筛选" else if(m.sourceReadable())"刷新来源" else "选择来源",
                        enabled=!m.connection.busy,icon="camera",loading=m.connection.busy,bottom=dockInset
                    ){ when{m.aceHasMore->send(LensAction.MoreAce);photos.isNotEmpty()->{filter=Filter.ALL;query=""};m.sourceReadable()->send(LensAction.Refresh);else->sheet=Sheet.CONNECTION} }
                    else if(list.isEmpty()) EmptyPage(
                        if(photos.isNotEmpty())"没有匹配照片" else if(tab==Tab.LOCAL && m.localLoading)"正在读取本地相册" else if(tab==Tab.LOCAL)"本地相册为空" else if(m.connection.busy)"正在连接相机" else if(m.connection.online)"未读取到照片" else "连接你的 EOS R50",
                        if(photos.isNotEmpty())"调整筛选条件，再看看。" else if(tab==Tab.LOCAL)"导入或下载后，断开相机也能阅片。" else if(m.demoAvailable)"连接相机，或打开明确标记的演示图库。" else "连接相机，按需查看卡中照片。",
                        if(photos.isNotEmpty())"清除筛选" else if(tab==Tab.LOCAL)"导入素材" else "相机连接",enabled=!(if(tab==Tab.LOCAL)m.localLoading else m.connection.busy),icon=if(tab==Tab.LOCAL)"local" else "camera",loading=if(tab==Tab.LOCAL)m.localLoading else m.connection.busy,bottom=dockInset){
                            when {photos.isNotEmpty()->{filter=Filter.ALL;query=""};tab==Tab.LOCAL->send(LensAction.ImportLocal);else->sheet=Sheet.CONNECTION}
                        }
                    else PhotoGrid(list,m.settings.columns,if(src==Source.CAMERA)cameraGrid else localGrid,selected,selecting,rev,
                        {if(selecting)toggle(it) else open(it)},::toggle,{send(LensAction.Columns(it))},m.connection.demo && src==Source.CAMERA,dockInset,ace&&m.aceHasMore,!m.connection.busy&&!selecting,{send(LensAction.MoreAce)},{if(m.mayRequestImage(src,it))send(LensAction.Thumbnail(it.id))},{items,wanted->selecting=true;assign(if(wanted) selected+items else selected-items)})
                }
            }
        }
        if(focus==null&&!compare) {
            Column(Modifier.align(Alignment.BottomCenter).widthIn(max=530.dp).fillMaxWidth().onSizeChanged{dockHeight=it.height}.padding(horizontal=16.dp,vertical=8.dp),horizontalAlignment=Alignment.CenterHorizontally){
                if(!selecting && m.transfers.any{it.canCancel} && tab!=Tab.SETTINGS){
                    val j=m.transfers.firstOrNull{it.canCancel}?:m.transfers.first()
                    Glass(Modifier.padding(bottom=5.dp),20){Chip("传输 · "+j.status+" · "+transferProgress(j),false){sheet=Sheet.TASKS}}
                }
                Glass(radius=30){
                    Row(Modifier.fillMaxWidth().padding(horizontal=6.dp,vertical=5.dp),verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(2.dp)){
                        if(selecting){
                            if(src==Source.CAMERA) IconAct("download","下载",{"download".action()},Modifier.weight(1f),caption=true,enabled=selected.isNotEmpty()&&m.sourceReadable())
                            IconAct("heart","收藏",{"favorite".action()},Modifier.weight(1f),caption=true,enabled=selected.isNotEmpty())
                            IconAct("share","分享",{"share".action()},Modifier.weight(1f),caption=true,enabled=selected.isNotEmpty())
                            Box(Modifier.weight(1f)){
                                IconAct("more","更多",{batchMore=true},Modifier.fillMaxWidth(),caption=true,enabled=selected.isNotEmpty())
                                DropdownMenu(expanded=batchMore,onDismissRequest={batchMore=false}){
                                    DropdownMenuItem(text={Text("两图对比")},enabled=selected.size==2&&photos.filter{it.id in selected}.none{it.isVideo},onClick={batchMore=false;"compare".action()})
                                    DropdownMenuItem(text={Text("删除文件")},enabled=selected.isNotEmpty()&&(src==Source.LOCAL||members.any{it.deleteAllowed}),onClick={batchMore=false;"delete".action()})
                                }
                            }
                        } else {
                            listOf(Triple(Tab.CAMERA,"camera","相机"),Triple(Tab.LOCAL,"local","本地"),Triple(Tab.SETTINGS,"settings","设置")).forEach{(t,k,l)->IconAct(k,l,{goto(t)},Modifier.weight(1f),selected=tab==t,caption=true)}
                        }
                    }
                }
            }
        }
        (hint?:m.status)?.let { msg ->
            Glass(Modifier.align(if(focus!=null||compare)Alignment.TopCenter else Alignment.BottomCenter).padding(bottom=if(focus!=null||compare)0.dp else dockInset+4.dp).padding(8.dp),16){Row(Modifier.widthIn(max=460.dp).padding(start=12.dp),verticalAlignment=Alignment.CenterVertically){Text(msg,Modifier.weight(1f,false),fontSize=13.sp,color=I.fg);IconAct("close","关闭消息",{hint=null;send(LensAction.ClearStatus)})}}
        }
        if(dateMenu){
            val dates=remember(list){list.groupBy{it.date}.map{it.key to it.value.size}}
            var dateQuery by remember{mutableStateOf("")};var datePage by remember{mutableIntStateOf(0)}
            val hits=dates.filter{dateQuery.isBlank()||dateTitle(it.first).contains(dateQuery)}
            AlertDialog(onDismissRequest={dateMenu=false},title={Text("定位拍摄日期")},text={
                Column(Modifier.verticalScroll(rememberScrollState())){OutlinedTextField(dateQuery,{dateQuery=it;datePage=0},singleLine=true,label={Text("日期")})
                    hits.drop(datePage*12).take(12).forEach{(d,n)->Chip("${dateTitle(d)} · $n 项",false){
                        val i=dates.takeWhile{it.first!=d}.sumOf{it.second+1}
                        val g=if(src==Source.CAMERA)cameraGrid else localGrid
                        dateMenu=false;scope.launch{g.scrollToItem(i)}
                    }}
                    Row{if(datePage>0)Chip("上一页",false){datePage--};if((datePage+1)*12<hits.size)Chip("下一页",false){datePage++}}
                }
            },confirmButton={TextButton(onClick={dateMenu=false}){Text("关闭")}})
        }
        pendingDevice?.let { next ->
            AlertDialog(onDismissRequest={pendingDevice=null},title={Text("切换到 "+next.title+"？")},text={Text("当前来源会关闭，进行中的读取或传输可能中断。")},
                confirmButton={TextButton(onClick={switchDevice(next)}){Text("切换来源")}},
                dismissButton={TextButton(onClick={pendingDevice=null}){Text("保留当前来源")}})
        }
        m.playback?.let{item->key(item){PlaybackDialog(item){send(LensAction.ClosePlayback)}}}
        sheet?.let { panel ->
            LensSheet(panel,m,src,rev,members,focus,query,reverse,filter,{q,r,f->query=q;reverse=r;filter=f;clearSel()},{dismiss()},{finishSheet(true)},send,{goto(Tab.LOCAL)})
        }
    }
}
@Composable internal fun EmptyPage(title:String,description:String,action:String,enabled:Boolean=true,icon:String="camera",loading:Boolean=false,bottom:Dp=0.dp,click:()->Unit){
    Box(Modifier.fillMaxSize().padding(start=28.dp,end=28.dp,bottom=bottom),contentAlignment=Alignment.Center){
        Column(horizontalAlignment=Alignment.CenterHorizontally){
            if(loading)CircularProgressIndicator(Modifier.size(36.dp),color=I.accent,strokeWidth=3.dp)
            else SolidPanel(Modifier.size(68.dp),22){Box(Modifier.fillMaxSize(),contentAlignment=Alignment.Center){Glyph(icon,I.accent,Modifier.size(35.dp))}}
            Spacer(Modifier.height(16.dp));Text(title,color=I.fg,fontSize=22.sp,fontWeight=FontWeight.SemiBold,textAlign=androidx.compose.ui.text.style.TextAlign.Center)
            Text(description,Modifier.padding(vertical=12.dp),color=I.sub,fontSize=14.sp,textAlign=androidx.compose.ui.text.style.TextAlign.Center)
            if(!loading)Act(action,click,enabled=enabled,primary=true)
        }
    }
}
@OptIn(ExperimentalFoundationApi::class)
@Composable private fun PhotoGrid(photos:List<LensPhoto>,n:Int,grid:LazyGridState,selected:Set<String>,selecting:Boolean,rev:Long,click:(LensPhoto)->Unit,long:(LensPhoto)->Unit,change:(Int)->Unit,demo:Boolean,bottom:Dp,hasMore:Boolean,moreEnabled:Boolean,more:()->Unit,requestThumb:(LensPhoto)->Unit,selectRange:(Set<String>,Boolean)->Unit){
    val cols=n.coerceIn(2,6)
    val groups=remember(photos){photos.groupBy{it.date}}
    val changeRange by rememberUpdatedState(selectRange);val liveSelected by rememberUpdatedState(selected)
    val drag=if(selecting) Modifier.pointerInput(grid){
        fun at(p:Offset):String?=grid.layoutInfo.visibleItemsInfo.firstOrNull{i->p.x>=i.offset.x && p.y>=i.offset.y && p.x<i.offset.x+i.size.width && p.y<i.offset.y+i.size.height}?.key?.toString()?.takeIf{it.startsWith("p:")}?.removePrefix("p:")
        val seen=mutableSetOf<String>();var wanted=true
        detectDragGesturesAfterLongPress(onDragStart={p->seen.clear();at(p)?.let{id->wanted=id !in liveSelected;seen+=id;changeRange(setOf(id),wanted)}},onDrag={ev,_->at(ev.position)?.let{id->if(seen.add(id))changeRange(setOf(id),wanted)};ev.consume()})
    } else Modifier
    LazyVerticalGrid(columns=GridCells.Fixed(cols),state=grid,modifier=Modifier.fillMaxSize().then(drag).pointerInput(cols){
        awaitEachGesture{
            awaitFirstDown(requireUnconsumed=false)
            var zoom=1f;var done=false
            do {
                val e=awaitPointerEvent()
                if(e.changes.count{it.pressed}>=2){zoom*=e.calculateZoom();e.changes.forEach{it.consume()};if(!done&&(zoom>1.24f||zoom<.8f)){change((cols+if(zoom>1)-1 else 1).coerceIn(2,6));done=true}}
            } while(e.changes.any{it.pressed})
        }
    },contentPadding=PaddingValues(start=7.dp,end=7.dp,bottom=bottom+8.dp),verticalArrangement=Arrangement.spacedBy(4.dp),horizontalArrangement=Arrangement.spacedBy(4.dp)){
        groups.forEach { (date,ps)->
            item(key="date:"+date,span={GridItemSpan(maxLineSpan)}){
                Row(Modifier.padding(horizontal=8.dp,vertical=7.dp),verticalAlignment=Alignment.CenterVertically){Text(dateTitle(date),Modifier.weight(1f),fontWeight=FontWeight.Bold,color=I.fg,fontSize=14.sp);if(selecting){val all=ps.all{it.id in selected};Chip(if(all)"取消当日" else "选择当日",all){selectRange(ps.map{it.id}.toSet(),!all)}}else Micro(ps.size.toString()+" 项")}
            }
            items(ps,key={ "p:"+it.id },contentType={ "shot" }){p->
                LaunchedEffect(p.id,rev){if(p.previewUri==null && p.demoArt==null)requestThumb(p)}
                val chosen=p.id in selected
                Box(Modifier.fillMaxWidth().aspectRatio(1f).clip(RoundedCornerShape(4.dp)).combinedClickable(onClick={click(p)},onLongClick=if(selecting)null else ({long(p)})).semantics{ this.selected=chosen;contentDescription=p.name+(if(demo)" · 演示" else ""); customActions=listOf(CustomAccessibilityAction(if(chosen)"取消选择" else "选择素材"){long(p);true},CustomAccessibilityAction("增大缩略图"){change((cols-1).coerceAtLeast(2));true},CustomAccessibilityAction("缩小缩略图"){change((cols+1).coerceAtMost(6));true}) }){
                    GalleryCover(p,rev,Modifier.fillMaxSize())
                    if(chosen) Box(Modifier.fillMaxSize().background(I.accent.copy(alpha=.22f)).border(2.dp,I.accent,RoundedCornerShape(4.dp)))
                    if(selecting) Text(if(chosen)"✓" else "○",Modifier.align(Alignment.TopEnd).padding(3.dp).background(Color.Black.copy(alpha=.68f),RoundedCornerShape(10.dp)).padding(horizontal=5.dp),color=Color.White,fontSize=13.sp)
                    val badge=if(p.members.map{it.format}.toSet().containsAll(listOf(Format.RAW,Format.JPEG)))"RAW + J" else if(p.isVideo)p.videoBadge() else if(p.members.firstOrNull()?.format==Format.JPEG)"" else p.members.firstOrNull()?.format?.name?:""
                    if(p.favorite||badge.isNotBlank())Text((if(p.favorite)"♥  " else "")+badge,Modifier.align(Alignment.BottomStart).padding(4.dp).background(Color.Black.copy(alpha=.62f),RoundedCornerShape(3.dp)).padding(horizontal=3.dp),color=Color.White,fontSize=9.sp)
                }
            }
        }
        if(hasMore)item(key="ace:more",span={GridItemSpan(maxLineSpan)}){
            Box(Modifier.fillMaxWidth().padding(8.dp),contentAlignment=Alignment.Center){Act(if(selecting)"选择限当前已载入项" else "载入更多素材",more,enabled=moreEnabled)}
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
    else Box(modifier.background(Color(0xff253335)),contentAlignment=Alignment.Center) {
        Column(Modifier.padding(6.dp),horizontalAlignment=Alignment.CenterHorizontally){
            Glyph("play",Color.White.copy(alpha=.8f),Modifier.size(24.dp).semantics { contentDescription="视频" })
            Text(p.name,color=Color.White,fontSize=11.sp,maxLines=2,overflow=TextOverflow.Ellipsis,textAlign=androidx.compose.ui.text.style.TextAlign.Center)
        }
    }
}
