package dev.lensflow.app.ui

import android.app.Activity
import android.content.ContextWrapper
import android.net.Uri
import android.view.Gravity
import android.widget.FrameLayout
import android.widget.MediaController
import android.widget.VideoView
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.*
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.DialogWindowProvider
import androidx.core.view.WindowCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.LifecycleOwner

/** Match system icon contrast to the app's effective theme, not just the device theme. */
@Composable internal fun FollowThemeSystemBars(dark:Boolean) {
    val view=LocalView.current
    DisposableEffect(view,dark) {
        val activity=generateSequence(view.context){ (it as? ContextWrapper)?.baseContext?.takeIf{next->next!==it} }.filterIsInstance<Activity>().firstOrNull()
        val window=generateSequence(view.parent){it.parent}.filterIsInstance<DialogWindowProvider>().firstOrNull()?.window?:activity?.window
        val decor=window?.decorView
        val controller=window?.let{WindowCompat.getInsetsController(it,it.decorView)}
        val owner=activity as? LifecycleOwner
        val status=controller?.isAppearanceLightStatusBars
        val navigation=controller?.isAppearanceLightNavigationBars
        var active=true
        fun applyContrast(){
            if(active){controller?.isAppearanceLightStatusBars = !dark;controller?.isAppearanceLightNavigationBars = !dark}
        }
        val queued=Runnable{applyContrast()}
        val focus=android.view.ViewTreeObserver.OnWindowFocusChangeListener{if(it)applyContrast()}
        val observer=LifecycleEventObserver{_,ev->if(ev==Lifecycle.Event.ON_RESUME){applyContrast();decor?.post(queued)}}
        val tree=decor?.viewTreeObserver
        applyContrast();decor?.post(queued)
        if(tree?.isAlive==true)tree.addOnWindowFocusChangeListener(focus)
        owner?.lifecycle?.addObserver(observer)
        onDispose {
            active=false;decor?.removeCallbacks(queued)
            if(tree?.isAlive==true)tree.removeOnWindowFocusChangeListener(focus)
            else decor?.viewTreeObserver?.takeIf{it.isAlive}?.removeOnWindowFocusChangeListener(focus)
            owner?.lifecycle?.removeObserver(observer)
            if(status!=null)controller?.isAppearanceLightStatusBars=status
            if(navigation!=null)controller?.isAppearanceLightNavigationBars=navigation
        }
    }
}

/** Only an explicitly requested, controller-validated content URI is accepted. No network URL,
 * fallback to original, auto-next, thumbnail decoding or background playback. */
@Composable internal fun PlaybackDialog(item:LensPlayback,retry:()->Unit={},dismiss:()->Unit){
    if(item.stream!=null){WirelessPlayer(item,retry,dismiss);return}
    val uri=remember(item.uri){ runCatching{ Uri.parse(item.uri) }.getOrNull()?.takeIf {
        it.scheme=="content" && !it.authority.isNullOrBlank() && it.userInfo==null
    }}
    var failed by remember(item.uri){mutableStateOf(uri==null)}
    val active=remember(item){booleanArrayOf(true)}
    val widget=remember(item){ arrayOfNulls<VideoView>(1) }
    val onDismiss by rememberUpdatedState(dismiss)
    val owner=generateSequence(LocalView.current.context){(it as? ContextWrapper)?.baseContext?.takeIf{b->b!==it}}.filterIsInstance<LifecycleOwner>().firstOrNull()
    DisposableEffect(item,owner){
        active[0]=true
        val observer=LifecycleEventObserver{_,event->if(event==Lifecycle.Event.ON_STOP){
            active[0]=false;widget[0]?.stopPlayback();onDismiss()
        }}
        owner?.lifecycle?.addObserver(observer)
        onDispose {
            active[0]=false;owner?.lifecycle?.removeObserver(observer)
            widget[0]?.setOnPreparedListener(null);widget[0]?.setOnErrorListener(null)
            widget[0]?.stopPlayback();widget[0]=null
        }
    }
    Dialog(onDismissRequest=dismiss,properties=DialogProperties(usePlatformDefaultWidth=false)){
        Surface(color=Color(0xff101516),contentColor=Color.White,modifier=Modifier.fillMaxSize()){
            Column(Modifier.fillMaxSize().safeDrawingPadding()){
                Row(Modifier.fillMaxWidth().padding(horizontal=12.dp),verticalAlignment=Alignment.CenterVertically){
                    Column(Modifier.weight(1f)){
                        Text(if(item.proxy)"代理预览 · LRV" else "原始视频",color=Color.LightGray,fontSize=12.sp)
                        Text(item.name,maxLines=1,overflow=TextOverflow.Ellipsis,fontSize=16.sp)
                    }
                    TextButton(onClick=dismiss){Text("关闭",color=Color.White)}
                }
                Box(Modifier.fillMaxWidth().weight(1f).background(Color.Black),contentAlignment=Alignment.Center){
                    if(failed||uri==null)Text("无法播放此文件。原件未更改。",color=Color.White)
                    else AndroidView(factory={ctx->
                        FrameLayout(ctx).apply{
                            val video=VideoView(ctx)
                            widget[0]=video
                            addView(video,FrameLayout.LayoutParams(-1,-2,Gravity.CENTER))
                            val controls=MediaController(ctx)
                            video.setMediaController(controls);controls.setAnchorView(video)
                            video.setOnErrorListener{_,_,_->if(active[0]){failed=true;video.stopPlayback()};true}
                            video.setOnPreparedListener{ if(active[0])video.start() }
                            runCatching{video.setVideoURI(uri)}.onFailure{failed=true}
                        }
                    },modifier=Modifier.fillMaxSize())
                }
            }
        }
    }
}

@Composable private fun WirelessPlayer(item:LensPlayback,retry:()->Unit,dismiss:()->Unit) {
    val source=item.stream as? dev.lensflow.app.AceVideoSource
    val cached=source?.localFd!=null
    val player=remember(item){android.media.MediaPlayer()}
    var ratio by remember(item){mutableFloatStateOf(16f/9f)}
    var running by remember(item){mutableStateOf(false)}
    var ready by remember(item){mutableStateOf(false)}
    var failed by remember(item){mutableStateOf(false)}
    DisposableEffect(player){
        player.setOnErrorListener{_,_,_->failed=true;true}
        player.setOnVideoSizeChangedListener{_,w,h->if(w>0&&h>0)ratio=w.toFloat()/h}
        player.setOnPreparedListener{it.start();ready=true;running=true}
        player.setOnCompletionListener{running=false}
        onDispose{
            item.stream?.close()
            player.setOnPreparedListener(null)
            player.setOnErrorListener(null)
            Thread({player.release()},"LensFlow-video-release").start()
        }
    }
    Dialog(onDismissRequest=dismiss,properties=DialogProperties(usePlatformDefaultWidth=false)){
        Column(Modifier.fillMaxSize().background(Color.Black).safeDrawingPadding(),horizontalAlignment=Alignment.CenterHorizontally){
            Row(Modifier.fillMaxWidth().padding(horizontal=16.dp),verticalAlignment=Alignment.CenterVertically){
                Text(item.name,Modifier.weight(1f),color=Color.White,maxLines=1,overflow=TextOverflow.Ellipsis)
                TextButton(onClick=dismiss){Text("关闭",color=Color.White)}
            }
            Box(Modifier.weight(1f).fillMaxWidth(),contentAlignment=Alignment.Center){
                if(failed)Column(horizontalAlignment=Alignment.CenterHorizontally){
                    Text(if(cached)"手机无法解码此视频" else "相机视频暂时无法在线播放",color=Color.White)
                    if(!cached && source?.canCache==true)Button(onClick=retry){Text("缓存后播放 · "+SizeText(source.size))}
                    else if(!cached)Text("请保存原片后查看",color=Color.LightGray)
                }
                else {
                    AndroidView(factory={ctx->android.view.SurfaceView(ctx).apply{
                        holder.addCallback(object:android.view.SurfaceHolder.Callback{
                            var started=false
                            override fun surfaceCreated(h:android.view.SurfaceHolder){
                                runCatching{
                                    player.setDisplay(h)
                                    if(!started){
                                        started=true
                                        if(cached)player.setDataSource(requireNotNull(source?.localFd)) else player.setDataSource(requireNotNull(item.stream))
                                        player.prepareAsync()
                                    }
                                }.onFailure{failed=true}
                            }
                            override fun surfaceChanged(h:android.view.SurfaceHolder,f:Int,w:Int,height:Int){}
                            override fun surfaceDestroyed(h:android.view.SurfaceHolder){runCatching{player.setDisplay(null)}}
                        })
                    }},modifier=Modifier.aspectRatio(ratio))
                    if(!ready)CircularProgressIndicator(color=Color.White)
                }
            }
            if(ready&&!failed)TextButton(onClick={
                runCatching{if(running)player.pause() else player.start();running=!running}.onFailure{failed=true}
            }){Text(if(running)"暂停" else "播放",color=Color.White)}
        }
    }
}
