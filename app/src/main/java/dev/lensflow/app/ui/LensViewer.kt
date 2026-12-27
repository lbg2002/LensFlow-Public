package dev.lensflow.app.ui

import android.content.ContentResolver
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.BitmapRegionDecoder
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.RectF
import android.media.ExifInterface
import android.net.Uri
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.*
import androidx.compose.foundation.gestures.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.*
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.withContext
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlin.math.*

private data class Look(val z:Float=1f,val x:Float=.5f,val y:Float=.5f)
private data class Header(val w:Int,val h:Int,val exif:Int,val jpeg:Boolean){
    val ow:Int get()=if(exif in 5..8)h else w
    val oh:Int get()=if(exif in 5..8)w else h
    fun orient():Matrix{
        val W=w.toFloat();val H=h.toFloat()
        val a=orientedPoint(W,H,exif,0f,0f);val b=orientedPoint(W,H,exif,W,0f);val c=orientedPoint(W,H,exif,0f,H)
        val to=floatArrayOf(a.first,a.second,b.first,b.second,c.first,c.second)
        return Matrix().apply{setPolyToPoly(floatArrayOf(0f,0f,W,0f,0f,H),0,to,0,3)}
    }
}
private data class ViewMap(val scale:Float,val left:Float,val top:Float,val h:Header) {
    val orientedRect get()=RectF(left,top,left+scale*h.ow,top+scale*h.oh)
    fun matrix():Matrix=h.orient().apply{postScale(scale,scale);postTranslate(left,top)}
}
private fun viewMap(h:Header,size:IntSize,look:Look):ViewMap{
    val w=size.width.coerceAtLeast(1).toFloat();val vh=size.height.coerceAtLeast(1).toFloat()
    val s=min(w/h.ow,vh/h.oh)*look.z
    fun pos(view:Float,img:Float,center:Float):Float=if(img<=view)(view-img)/2 else (view/2-center*img).coerceIn(view-img,0f)
    return ViewMap(s,pos(w,h.ow*s,look.x),pos(vh,h.oh*s,look.y),h)
}
private suspend fun header(ctx:Context,uri:String):Header?=withContext(Dispatchers.IO) {
    try {
        val u=Uri.parse(uri)
        val opts=BitmapFactory.Options().apply{inJustDecodeBounds=true}
        LensInputs.stream(ctx,u)?.use { BitmapFactory.decodeStream(it,null,opts) }
        if(opts.outWidth<=0 || opts.outHeight<=0 || opts.outWidth.toLong()*opts.outHeight>300_000_000L)return@withContext null
        var exif=1
        if(opts.outMimeType=="image/jpeg"){
            LensInputs.descriptor(ctx,u)?.use{p->exif=ExifInterface(p.fileDescriptor).getAttributeInt(ExifInterface.TAG_ORIENTATION,1)}
        }
        Header(opts.outWidth,opts.outHeight,exif.coerceIn(1,8),opts.outMimeType=="image/jpeg")
    } catch(_:Exception){null}
}
private data class Tile(val rect:Rect,val bitmap:Bitmap)
private val tileSlots=Semaphore(2)
@Suppress("DEPRECATION")
private suspend fun tile(ctx:Context,uri:String,h:Header,v:ViewMap,s:IntSize):Tile?=withContext(Dispatchers.IO){
    tileSlots.withPermit{
        try{
            val inverse=Matrix();if(!v.matrix().invert(inverse))return@withPermit null
            val r=RectF(-8f,-8f,s.width+8f,s.height+8f);inverse.mapRect(r)
            val rc=Rect(floor(r.left).toInt().coerceIn(0,h.w),floor(r.top).toInt().coerceIn(0,h.h),ceil(r.right).toInt().coerceIn(0,h.w),ceil(r.bottom).toInt().coerceIn(0,h.h))
            if(rc.isEmpty)return@withPermit null
            val sample=regionSample(rc.width(),rc.height(),v.scale)
            LensInputs.descriptor(ctx,Uri.parse(uri))?.use { fd->
                val d=BitmapRegionDecoder.newInstance(fd.fileDescriptor,false)?:return@use null
                try{d.decodeRegion(rc,BitmapFactory.Options().apply{inSampleSize=sample;inPreferredConfig=Bitmap.Config.ARGB_8888})?.let{Tile(rc,it)}}finally{d.recycle()}
            }
        }catch(_:Exception){null}catch(_:OutOfMemoryError){null}
    }
}

@Composable private fun Stage(p:LensPhoto,rev:Long,look:Look,move:(Look)->Unit,modifier:Modifier=Modifier,tap:()->Unit={},flick:(Int)->Unit={},up:()->Unit={},down:()->Unit={},previous:LensPhoto?=null,next:LensPhoto?=null,allowPage:Boolean=true,interactive:Boolean=true){
    val ctx=LocalContext.current.applicationContext
    val blocked=availabilityLabel(p.members)
    val uri=if(blocked!=null)null else p.detailUri?:p.previewUri
    var size by remember{mutableStateOf(IntSize(1,1))}
    val hi by produceState<Header?>(null,p.id,uri,rev){value=null;if(uri!=null)value=header(ctx,uri)}
    val bitmap by produceState<Bitmap?>(null,p.id,uri,rev){
        value=null
        if(blocked==null)p.previewUri?.let{value=LensBitmaps.get(ctx,it,"$rev:"+p.id,384)}
        if(uri!=null)LensBitmaps.get(ctx,uri,"$rev:"+p.id,1536)?.let{value=it}
    }
    val h=hi?:bitmap?.let{Header(it.width,it.height,1,false)}?:Header(720,480,1,false)
    val map=viewMap(h,size,look)
    val visible by produceState<Tile?>(null,p.id,uri,look,size,h,rev){
        value=null
        if(uri!=null&&hi!=null&&h.jpeg&&look.z>1.03f&&size.width>1) { delay(65);value=tile(ctx,uri,h,map,size) }
    }
    val currentLook by rememberUpdatedState(look);val setLook by rememberUpdatedState(move)
    val tapped by rememberUpdatedState(tap);val swiped by rememberUpdatedState(flick);val info by rememberUpdatedState(up);val exit by rememberUpdatedState(down)
    val scope=rememberCoroutineScope();val saver=I.saver
    var slideX by remember(p.id){mutableFloatStateOf(0f)};var slideY by remember(p.id){mutableFloatStateOf(0f)}
    var rebound by remember{mutableStateOf<Job?>(null)}
    fun settle(){
        rebound?.cancel()
        if(saver||!android.animation.ValueAnimator.areAnimatorsEnabled()){slideX=0f;slideY=0f;return}
        val x=slideX;val y=slideY
        rebound=scope.launch{val start=withFrameNanos{it};var elapsed=0f
            while(elapsed<1f){elapsed=withFrameNanos{((it-start)/145_000_000f).coerceIn(0f,1f)};val f=(1f-elapsed)*(1f-elapsed);slideX=x*f;slideY=y*f}
            slideX=0f;slideY=0f
        }
    }
    DisposableEffect(p.id){onDispose{rebound?.cancel()}}
    val gestureMod=if(!interactive) Modifier else Modifier
        .pointerInput(p.id,h,size){
            detectTapGestures(onTap={tapped()},onDoubleTap={pt->
                val v=currentLook
                if(v.z>1.01f)setLook(Look()) else {
                    val r=viewMap(h,size,Look()).orientedRect
                    val native=if(hi!=null)1f/viewMap(h,size,Look()).scale else 2f
                    val z=native.coerceIn(1.1f,16f)
                    val map2=viewMap(h,size,Look(z))
                    setLook(Look(z,focalCenter(((pt.x-r.left)/r.width()).coerceIn(0f,1f),pt.x,h.ow*map2.scale,size.width.toFloat()),focalCenter(((pt.y-r.top)/r.height()).coerceIn(0f,1f),pt.y,h.oh*map2.scale,size.height.toFloat())))
                }
            })
        }.pointerInput(p.id,h,size){
            awaitEachGesture {
                awaitFirstDown(requireUnconsumed=false)
                rebound?.cancel();slideX=0f;slideY=0f
                var v=currentLook;var dx=0f;var dy=0f;var multi=false;var axis=0
                val startedZoom=v.z>1.01f
                do{
                    val e=awaitPointerEvent(); val pan=e.calculatePan(); val delta=e.calculateZoom()
                    if(e.changes.count{it.pressed}>=2){multi=true;slideX=0f;slideY=0f}
                    if(multi || v.z>1.01f) {
                        val old=viewMap(h,size,v);val z=(v.z*delta).coerceIn(1f,16f)
                        val centroid=e.calculateCentroid(useCurrent=true)
                        if(centroid.x.isFinite()&&centroid.y.isFinite() && (pan.x!=0f ||pan.y!=0f||delta!=1f)){
                            val x=(centroid.x-pan.x-old.left)/(h.ow*old.scale)
                            val y=(centroid.y-pan.y-old.top)/(h.oh*old.scale)
                            val next=viewMap(h,size,Look(z,.5f,.5f))
                            fun center(f:Float,c:Float,extent:Float,screen:Int)=if(extent<=screen).5f else (f+(screen*.5f-c)/extent).coerceIn(screen/(2*extent),1f-screen/(2*extent))
                            v=if(z<=1.01f)Look() else Look(z,center(x,centroid.x,h.ow*next.scale,size.width),center(y,centroid.y,h.oh*next.scale,size.height))
                            setLook(v);e.changes.forEach{it.consume()}
                        }
                    }else if(allowPage){
                        dx+=pan.x;dy+=pan.y
                        if(axis==0&&(abs(dx)>viewConfiguration.touchSlop||abs(dy)>viewConfiguration.touchSlop)) axis=if(abs(dx)>abs(dy)*1.2f)1 else if(abs(dy)>abs(dx)*1.2f)2 else 0
                        if(axis!=0){
                            if(axis==1)slideX=if((dx<0&&next==null)||(dx>0&&previous==null))dx*.22f else dx.coerceIn(-size.width.toFloat(),size.width.toFloat())
                            else slideY=if(dy>0)dy*.72f else dy*.22f
                            e.changes.forEach{it.consume()}
                        }
                    }
                }while(e.changes.any{it.pressed})
                if(allowPage&&!multi&&!startedZoom&&v.z<=1.01f){
                    val threshold=max(52.dp.toPx(),size.width*.22f)
                    when{
                        axis==1&&abs(dx)>threshold&&((dx<0&&next!=null)||(dx>0&&previous!=null))->{slideX=0f;slideY=0f;swiped(if(dx<0)1 else -1)}
                        axis==2&&dy < -64.dp.toPx()->{slideX=0f;slideY=0f;info()}
                        axis==2&&dy > 96.dp.toPx()->{slideX=0f;slideY=0f;exit()}
                        else->settle()
                    }
                }else settle()
            }
        }
    Box(modifier.background(Color(0xff08090c)).onSizeChanged{size=it}
        .semantics{contentDescription=p.name+"，"+p.previewLabel;customActions=listOf(CustomAccessibilityAction("显示或隐藏工具栏"){tapped();true})}
        .then(gestureMod)){
        if(allowPage && abs(slideX)>2f){
            val adjacent=if(slideX<0)next else previous
            if(adjacent!=null&&!adjacent.isVideo)ShotImage(adjacent,"$rev:"+adjacent.id,Modifier.fillMaxSize().graphicsLayer{translationX=slideX+if(slideX<0)size.width.toFloat() else -size.width.toFloat()},fit=true)
        }
        Box(Modifier.fillMaxSize().graphicsLayer{translationX=slideX;translationY=slideY}){
            if(bitmap!=null && uri!=null){
                Canvas(Modifier.fillMaxSize()){drawIntoCanvas { can->
                    val n=can.nativeCanvas;val paint=Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
                    bitmap?.let{n.drawBitmap(it,null,map.orientedRect,paint)}
                    visible?.let{t->val save=n.save();n.concat(map.matrix());n.drawBitmap(t.bitmap,null,RectF(t.rect),paint);n.restoreToCount(save)}
                }}
            }else if(p.demoArt!=null){
                Box(Modifier.fillMaxSize(),contentAlignment=Alignment.Center){DemoLandscape(p.demoArt,Modifier.fillMaxWidth().aspectRatio(1.5f).graphicsLayer{scaleX=look.z;scaleY=look.z;translationX=(.5f-look.x)*size.width*look.z;translationY=(.5f-look.y)*size.height*look.z})}
            }else Text(blocked?:if(uri==null)"暂无可用预览" else "正在读取或暂无可解码预览",Modifier.align(Alignment.Center),color=Color.LightGray,fontSize=14.sp)
        }
    }
}

@Composable internal fun PhotoViewer(
    filterSettings:LensSettings=LensSettings(),
    p:LensPhoto,rev:Long,camera:Boolean,canDetail:Boolean,back:()->Unit,shift:(Int)->Unit,info:()->Unit,action:(ViewerAction)->Unit,
    canPlay:Boolean=true,index:Int=0,count:Int=1,previous:LensPhoto?=null,next:LensPhoto?=null,onRepair:()->Unit={},
    items:List<LensPhoto> = emptyList(),onStrip:(List<String>)->Unit={},onEdit:(String,PhotoEdit)->Unit={_,_->},onJump:(LensPhoto)->Unit={}
){
    var shown by remember(p.isVideo){mutableStateOf(true)}
    val ctx=LocalContext.current
    val accessibility=ctx.getSystemService(Context.ACCESSIBILITY_SERVICE) as? android.view.accessibility.AccessibilityManager
    val alwaysShow=accessibility?.isTouchExplorationEnabled==true
    var look by remember(p.id,rev){mutableStateOf(Look())}
    val chromeVisible=shown||alwaysShow||p.isVideo
    val animMs=if(I.saver)0 else 180
    val stripState=rememberLazyListState()
    var editing by remember(p.id){mutableStateOf(false)}
    val editable=p.members.firstOrNull{it.readable && (it.format==Format.JPEG || (!camera && it.format==Format.OTHER))}
    val report by rememberUpdatedState(onStrip)
    LaunchedEffect(stripState,p.id,chromeVisible,camera){
        if(camera)snapshotFlow{
            (listOf(p.id)+stripState.layoutInfo.visibleItemsInfo.mapNotNull{
                it.key.toString().takeIf{k->k.startsWith("strip:")}?.removePrefix("strip:")
            }).distinct().take(20)
        }.distinctUntilChanged().collect{report(it)}
    }
    if(editing && editable!=null)EditDialog(p,rev,filterSettings,{editing=false}){editing=false;onEdit(editable.id,it)}
    LaunchedEffect(index,items.size){
        if(items.size>1 && index in items.indices){
            stripState.animateScrollToItem((index-2).coerceAtLeast(0))
        }
    }
    CompositionLocalProvider(LocalInk provides palette(true,I.saver)){
        Box(Modifier.fillMaxSize().background(Color(0xff08090c))){
            if(p.isVideo) Column(
                Modifier.fillMaxSize()
                    .background(Brush.verticalGradient(listOf(Color(0xff14191f),Color(0xff08090c))))
                    .pointerInput(p.id){var x=0f;var y=0f;detectDragGestures(onDragStart={x=0f;y=0f},onDrag={ev,delta->x+=delta.x;y+=delta.y;ev.consume()},onDragEnd={if(abs(x)>size.width*.22f&&abs(x)>abs(y)*1.3f){if(x<0&&next!=null)shift(1)else if(x>0&&previous!=null)shift(-1)}else if(y>96.dp.toPx()&&abs(y)>abs(x)*1.4f)back()})}.padding(24.dp),
                horizontalAlignment=Alignment.CenterHorizontally,verticalArrangement=Arrangement.Center
            ){
                if(p.previewUri?.endsWith(".thumb")==true || p.videoUri!=null) VideoCover(p,rev,Modifier.fillMaxWidth().height(200.dp),true)
                else Glass(Modifier.size(84.dp),42){Box(Modifier.fillMaxSize(),contentAlignment=Alignment.Center){Glyph("play",I.accent,Modifier.size(34.dp))}}
                Spacer(Modifier.height(16.dp))
                Text(p.name,color=I.fg,fontSize=17.sp,fontWeight=FontWeight.SemiBold,maxLines=2,overflow=TextOverflow.Ellipsis)
                Text(SizeText(p.members.firstOrNull{it.format==Format.VIDEO}?.bytes),Modifier.padding(top=6.dp,bottom=18.dp),color=I.sub,fontSize=13.sp,style=TabularStyle)
                Row(horizontalArrangement=Arrangement.spacedBy(10.dp)){
                    if(canPlay)videoActions(p).forEach{proxy->Act(if(proxy)"播放代理" else "播放原片",{action(if(proxy)ViewerAction.PROXY else ViewerAction.PLAY)},primary=proxy||!p.proxyAvailable)} else Act("保存后到本地播放",{action(ViewerAction.DOWNLOAD)},primary=true)
                }
            }else Stage(p,rev,look,{look=it},Modifier.fillMaxSize(),{if(!alwaysShow)shown=!shown},shift,info,back,previous,next)

            if(!camera&&p.members.any{it.availability==MediaAvailability.NEEDS_PERMISSION}){
                Act("恢复文件读取授权",onRepair,primary=true,modifier=Modifier.align(Alignment.Center).padding(top=96.dp))
            }

            // Top floating glass header + live zoom indicator pill
            AnimatedVisibility(
                visible=chromeVisible,
                enter=fadeIn(tween(animMs))+slideInVertically(tween(animMs)){-it/3},
                exit=fadeOut(tween(animMs))+slideOutVertically(tween(animMs)){-it/3},
                modifier=Modifier.align(Alignment.TopCenter).fillMaxWidth()
            ){
                Column(Modifier.fillMaxWidth().padding(horizontal=12.dp,vertical=8.dp),horizontalAlignment=Alignment.CenterHorizontally){
                    Glass(Modifier.fillMaxWidth(),24){
                        Row(Modifier.padding(horizontal=4.dp,vertical=2.dp),verticalAlignment=Alignment.CenterVertically){
                            IconAct("back","返回",back)
                            Column(Modifier.weight(1f).padding(horizontal=4.dp),horizontalAlignment=Alignment.CenterHorizontally){
                                Text(dateTitle(p.date).takeIf{it!="日期未知"}?:p.name,color=I.fg,fontSize=15.sp,fontWeight=FontWeight.SemiBold,maxLines=1,overflow=TextOverflow.Ellipsis)
                                Text("${index+1} / $count  ·  ${p.previewLabel}",color=I.sub,fontSize=12.sp,maxLines=1,style=TabularStyle)
                            }
                            if(editable!=null && p.demoArt==null && (p.detailUri!=null||p.previewUri!=null))
                                TextButton(onClick={editing=true}){Text("编辑",color=I.accent)}
                            IconAct("info","文件信息",info)
                        }
                    }
                    if(!p.isVideo && look.z>1.05f){
                        Spacer(Modifier.height(8.dp))
                        Glass(Modifier.clickable(role=Role.Button){look=Look()},20){
                            Text(String.format(java.util.Locale.ROOT,"%.1f×  ·  点按复位",look.z),Modifier.padding(horizontal=14.dp,vertical=6.dp),color=I.accent,fontSize=12.sp,fontWeight=FontWeight.SemiBold,style=TabularStyle)
                        }
                    }
                }
            }

            // Bottom floating metadata pills, filmstrip scrubber and Liquid Glass action dock
            AnimatedVisibility(
                visible=chromeVisible,
                enter=fadeIn(tween(animMs))+slideInVertically(tween(animMs)){it/3},
                exit=fadeOut(tween(animMs))+slideOutVertically(tween(animMs)){it/3},
                modifier=Modifier.align(Alignment.BottomCenter).widthIn(max=540.dp).fillMaxWidth()
            ){
                Column(Modifier.fillMaxWidth().padding(horizontal=12.dp,vertical=10.dp),horizontalAlignment=Alignment.CenterHorizontally,verticalArrangement=Arrangement.spacedBy(8.dp)){
                    if(canDetail) Act("读取高清 JPEG",{action(ViewerAction.DETAIL)},primary=true)
                    val pills=remember(p){p.quickMetaPills()}
                    if(pills.isNotEmpty()){
                        Row(
                            Modifier.clip(CircleShape).background(Color.Black.copy(alpha=.52f)).border(0.5.dp,Color.White.copy(alpha=.16f),CircleShape).clickable(role=Role.Button,onClick=info).padding(horizontal=12.dp,vertical=5.dp),
                            horizontalArrangement=Arrangement.spacedBy(8.dp),verticalAlignment=Alignment.CenterVertically
                        ){
                            pills.forEachIndexed{i,label->
                                if(i>0)Text("·",color=I.sub.copy(alpha=.6f),fontSize=11.sp)
                                Text(label,color=I.fg.copy(alpha=.92f),fontSize=11.sp,fontWeight=FontWeight.Medium,style=TabularStyle,maxLines=1)
                            }
                        }
                    }
                    if(items.size>1){
                        LazyRow(
                            state=stripState,
                            modifier=Modifier.fillMaxWidth().height(44.dp),
                            horizontalArrangement=Arrangement.spacedBy(5.dp,Alignment.CenterHorizontally),
                            contentPadding=PaddingValues(horizontal=12.dp),
                            verticalAlignment=Alignment.CenterVertically
                        ){
                            itemsIndexed(items,key={_,item->"strip:"+item.id}){idx,item->
                                val current=idx==index
                                Box(
                                    Modifier
                                        .size(width=if(current)44.dp else 36.dp,height=if(current)42.dp else 34.dp)
                                        .clip(RoundedCornerShape(6.dp))
                                        .border(if(current)2.dp else 0.5.dp,if(current)I.accent else Color.White.copy(alpha=.2f),RoundedCornerShape(6.dp))
                                        .clickable{if(!current)onJump(item)}
                                ){
                                    if(!item.isVideo) ShotImage(item,"$rev:"+item.id,Modifier.fillMaxSize())
                                    else Box(Modifier.fillMaxSize().background(Color(0xff232a33)),contentAlignment=Alignment.Center){
                                        VideoCover(item,rev,Modifier.fillMaxSize())
                                        Box(Modifier.size(18.dp).clip(CircleShape).background(Color.Black.copy(alpha=.5f)),contentAlignment=Alignment.Center){
                                            Glyph("play",Color.White,Modifier.size(10.dp))
                                        }
                                    }
                                }
                            }
                        }
                    }
                    BoxWithConstraints(Modifier.fillMaxWidth()){
                        val compact=maxWidth<335.dp || LocalDensity.current.fontScale>=1.3f
                        Glass(radius=30){
                            Row(Modifier.fillMaxWidth().padding(horizontal=6.dp,vertical=5.dp),verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(2.dp)){
                                if(!compact)IconAct("back","上一张",{shift(-1)},Modifier.weight(1f),enabled=index>0,caption=true)
                                if(camera)IconAct("download","保存",{action(ViewerAction.DOWNLOAD)},Modifier.weight(1f),caption=true)
                                IconAct("heart","收藏",{action(ViewerAction.FAVORITE)},Modifier.weight(1f),selected=p.favorite,caption=true)
                                IconAct("share","分享",{action(ViewerAction.SHARE)},Modifier.weight(1f),caption=true)
                                Box(Modifier.weight(1f)){
                                    var more by remember { mutableStateOf(false) }
                                    IconAct("more","更多",{more=true},Modifier.fillMaxWidth(),caption=true)
                                    DropdownMenu(expanded=more,onDismissRequest={more=false}){
                                        if(compact){
                                            DropdownMenuItem(text={Text("上一张")},enabled=index>0,onClick={more=false;shift(-1)})
                                            DropdownMenuItem(text={Text("下一张")},enabled=index+1<count,onClick={more=false;shift(1)})
                                        }
                                        if(!p.isVideo){
                                            DropdownMenuItem(text={Text(if(look.z>1.01f)"恢复适屏 (1×)" else "放大查看 (2×)")},onClick={more=false;look=if(look.z>1.01f)Look() else Look(2f)})
                                            DropdownMenuItem(text={Text("放大细节 (4×)")},onClick={more=false;look=Look(4f)})
                                        }
                                        DropdownMenuItem(text={Text("文件信息")},onClick={more=false;info()})
                                        DropdownMenuItem(text={Text("删除文件")},enabled=p.members.any{it.deleteAllowed&&it.readable},onClick={more=false;action(ViewerAction.DELETE)})
                                    }
                                }
                                if(!compact)IconAct("next","下一张",{shift(1)},Modifier.weight(1f),enabled=index+1<count,caption=true)
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable internal fun ComparePage(ps:List<LensPhoto>,rev:Long,back:()->Unit){
    var linked by remember{mutableStateOf(true)}
    var splitMode by remember{mutableStateOf(false)}
    var splitFraction by remember(ps.map{it.id}){mutableFloatStateOf(0.5f)}
    var a by remember(ps.map{it.id}){mutableStateOf(Look())}
    var b by remember(ps.map{it.id}){mutableStateOf(Look())}
    CompositionLocalProvider(LocalInk provides palette(true,I.saver)){
        Column(Modifier.fillMaxSize().background(Color(0xff08090c))){
            Glass(Modifier.fillMaxWidth().padding(horizontal=12.dp,vertical=8.dp),24){
                Row(Modifier.fillMaxWidth().padding(horizontal=4.dp,vertical=2.dp),verticalAlignment=Alignment.CenterVertically){
                    IconAct("back","返回",back)
                    Column(Modifier.weight(1f).padding(horizontal=4.dp)){
                        Text("二图对比",color=I.fg,fontSize=15.sp,fontWeight=FontWeight.SemiBold,maxLines=1)
                        Text(if(splitMode)"卷帘模式 · 左右拖动中线" else if(linked)"并排模式 · 联动缩放" else "并排模式 · 独立缩放",color=I.sub,fontSize=11.sp,maxLines=1)
                    }
                    Chip(if(splitMode)"卷帘" else "并排",splitMode){splitMode=!splitMode;if(splitMode){linked=true;b=a}}
                    if(!splitMode) Chip(if(linked)"联动" else "独立",linked){linked=!linked;if(linked)b=a}
                    Chip("复位",false){a=Look();b=Look();splitFraction=0.5f}
                }
            }
            if(ps.size==2) BoxWithConstraints(Modifier.fillMaxSize()){
                if(splitMode){
                    var boxWidth by remember{mutableFloatStateOf(1f)}
                    Box(Modifier.fillMaxSize().onSizeChanged{boxWidth=it.width.coerceAtLeast(1).toFloat()}){
                        // Left / base photo (A)
                        Stage(ps[0],rev,a,{pos->a=pos;b=pos},Modifier.fillMaxSize(),allowPage=false)
                        // Right / overlaid photo (B) clipped to right of splitFraction
                        Box(Modifier.fillMaxSize().drawWithContent{
                            clipRect(left=size.width*splitFraction){this@drawWithContent.drawContent()}
                        }){
                            Stage(ps[1],rev,a,{},Modifier.fillMaxSize(),allowPage=false,interactive=false)
                        }
                        // Draggable split divider line + circular Apple-style handle
                        val lineX=with(LocalDensity.current){(boxWidth*splitFraction).toDp()}
                        Box(
                            Modifier
                                .offset(x=(lineX-22.dp).coerceAtLeast(0.dp))
                                .width(44.dp)
                                .fillMaxHeight()
                                .pointerInput(Unit){
                                    detectHorizontalDragGestures{change,dragAmount->
                                        change.consume()
                                        splitFraction=(splitFraction+dragAmount/boxWidth).coerceIn(0.06f,0.94f)
                                    }
                                },
                            contentAlignment=Alignment.Center
                        ){
                            Box(Modifier.width(2.dp).fillMaxHeight().background(Color.White.copy(alpha=.88f)))
                            Glass(Modifier.size(38.dp),19){
                                Box(Modifier.fillMaxSize(),contentAlignment=Alignment.Center){
                                    Glyph("split",I.accent,Modifier.size(18.dp))
                                }
                            }
                        }
                        // Left & Right caption badges
                        Text("左 · ${ps[0].name}",Modifier.align(Alignment.BottomStart).padding(10.dp).clip(CircleShape).background(Color.Black.copy(alpha=.68f)).padding(horizontal=10.dp,vertical=5.dp),fontSize=11.sp,color=Color.White,maxLines=1)
                        Text("右 · ${ps[1].name}",Modifier.align(Alignment.BottomEnd).padding(10.dp).clip(CircleShape).background(Color.Black.copy(alpha=.68f)).padding(horizontal=10.dp,vertical=5.dp),fontSize=11.sp,color=Color.White,maxLines=1)
                    }
                }else{
                    val pane:@Composable (Int,Modifier)->Unit={index,mod->
                        val p=ps[index]
                        Box(mod){
                            Stage(p,rev,if(index==0)a else b,{pos->if(index==0||linked)a=pos;if(index==1||linked)b=pos},Modifier.fillMaxSize(),allowPage=false)
                            Text(p.name+" · "+p.previewLabel,Modifier.align(Alignment.BottomStart).padding(8.dp).clip(CircleShape).background(Color.Black.copy(alpha=.68f)).padding(horizontal=10.dp,vertical=5.dp),fontSize=11.sp,color=Color.White,maxLines=1)
                        }
                    }
                    if(maxWidth>maxHeight) Row(horizontalArrangement=Arrangement.spacedBy(2.dp)){pane(0,Modifier.weight(1f).fillMaxHeight());pane(1,Modifier.weight(1f).fillMaxHeight())}
                    else Column(verticalArrangement=Arrangement.spacedBy(2.dp)){pane(0,Modifier.weight(1f).fillMaxWidth());pane(1,Modifier.weight(1f).fillMaxWidth())}
                }
            }
        }
    }
}
