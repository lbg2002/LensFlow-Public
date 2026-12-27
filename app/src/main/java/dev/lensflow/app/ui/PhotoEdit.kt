package dev.lensflow.app.ui

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.ImageDecoder
import android.graphics.Paint
import androidx.compose.foundation.Image
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlin.math.*

data class PhotoEdit(
    val turns:Int=0,val mirror:Boolean=false,val square:Boolean=false,
    val lookId:String="",val strength:Float=1f,
    val mono:Boolean=false,val brightness:Float=0f,val contrast:Float=1f
) {
    init { require((lookId.isEmpty() || lookId in FilmLooks.byId) && strength in 0f..1f);require(turns in 0..3 && brightness in -1f..1f && contrast in .5f..1.5f) }
    fun dimensions(w:Int,h:Int):Pair<Int,Int>{
        require(w>0 && h>0)
        return when{
            square->min(w,h) to min(w,h)
            turns%2==1->h to w
            else->w to h
        }
    }
    fun colorTransform():ColorMatrix{
        val delta=128f*(1f-contrast)+brightness*96f
        val c=contrast
        val colors=ColorMatrix()
        FilmLooks.byId[lookId]?.let{colors.postConcat(ColorMatrix(it.matrix(strength)))}
        if(mono)colors.postConcat(ColorMatrix().apply{setSaturation(0f)})
        colors.postConcat(ColorMatrix(floatArrayOf(
            c,0f,0f,0f,delta, 0f,c,0f,0f,delta, 0f,0f,c,0f,delta, 0f,0f,0f,1f,0f
        )))
        return colors
    }
    fun render(input:Bitmap):Bitmap{
        val (w,h)=dimensions(input.width,input.height)
        val out=Bitmap.createBitmap(w,h,Bitmap.Config.ARGB_8888)
        val colors=colorTransform()
        val paint=Paint(Paint.FILTER_BITMAP_FLAG).apply{colorFilter=ColorMatrixColorFilter(colors)}
        Canvas(out).apply{
            drawColor(android.graphics.Color.WHITE)
            translate(w/2f,h/2f)
            if(mirror)scale(-1f,1f)
            rotate(turns*90f)
            drawBitmap(input,-input.width/2f,-input.height/2f,paint)
        }
        return out
    }
    fun export(source:ImageDecoder.Source,file:File){
        val input=ImageDecoder.decodeBitmap(source){decoder,info,_->
            val w=info.size.width
            val h=info.size.height
            require(w>0&&h>0&&w.toLong()*h<=128_000_000L)
            val budget=min(12_000_000L,Runtime.getRuntime().maxMemory()/32L)
            val factor=minOf(1.0,4096.0/max(w,h),sqrt(budget.toDouble()/w/h))
            decoder.setTargetSize(max(1,(w*factor).toInt()),max(1,(h*factor).toInt()))
            decoder.allocator=ImageDecoder.ALLOCATOR_SOFTWARE
        }
        val output=try{render(input)}finally{input.recycle()}
        try{file.outputStream().use{check(output.compress(Bitmap.CompressFormat.JPEG,95,it))}}
        finally{output.recycle()}
    }
}

@Composable internal fun EditDialog(p:LensPhoto,rev:Long,settings:LensSettings,dismiss:()->Unit,save:(PhotoEdit)->Unit){
    var plan by remember(p.id){mutableStateOf(PhotoEdit())}
    val looks=remember(settings){FilmLooks.visible(settings.filterOrder,settings.hiddenFilters)}
    var filters by remember{mutableStateOf(looks.isNotEmpty())}
    var contrast by remember{mutableStateOf(false)}
    var original by remember{mutableStateOf(false)}
    val ctx=LocalContext.current
    val uri=p.detailUri?:p.previewUri
    var unavailable by remember(uri,p.id){mutableStateOf(false)}
    val input by produceState<Bitmap?>(null,uri,p.id){
        value=uri?.let{LensBitmaps.get(ctx,it,"edit:$rev:"+p.id,1024)}
            ?:p.previewUri?.let{LensBitmaps.get(ctx,it,"edit:$rev:"+p.id,1024)}
        unavailable=value==null
    }
    val base=input
    // Geometry changes require a new raster. Sliders only change the display matrix.
    val geometry=PhotoEdit(turns=plan.turns,mirror=plan.mirror,square=plan.square)
    val preview by produceState<Bitmap?>(null,base,geometry){
        if(base!=null){
            value=if(geometry==PhotoEdit())base else withContext(Dispatchers.Default){geometry.render(base)}
        }
    }
    val effect=remember(plan){
        ColorFilter.colorMatrix(androidx.compose.ui.graphics.ColorMatrix(plan.colorTransform().array))
    }
    Dialog(onDismissRequest=dismiss,properties=DialogProperties(usePlatformDefaultWidth=false)){
        Column(Modifier.fillMaxSize().background(Color(0xff101114)).safeDrawingPadding().padding(12.dp),
            horizontalAlignment=Alignment.CenterHorizontally){
            Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically){
                TextButton(onClick=dismiss){Text("取消",color=Color.White)}
                Spacer(Modifier.weight(1f))
                TextButton(onClick={original=!original}){Text(if(original)"看效果" else "看原图",color=Color.White)}
                Spacer(Modifier.weight(1f))
                Button(onClick={save(plan)},enabled=preview!=null && plan!=PhotoEdit()){Text("保存副本")}
            }
            Box(Modifier.fillMaxWidth().weight(1f),contentAlignment=Alignment.Center){
                val image=if(original)base else preview
                if(image!=null)Image(image.asImageBitmap(),null,Modifier.fillMaxSize(),contentScale=ContentScale.Fit,colorFilter=if(original)null else effect)
                else Text(if(unavailable)"预览不可用，请重新读取高清" else "正在载入预览…",color=Color.LightGray)
            }
            if(looks.isNotEmpty())Row(verticalAlignment=Alignment.CenterVertically){
                TextButton(onClick={filters=true}){Text("滤镜",color=if(filters)Color.White else Color.Gray)}
                TextButton(onClick={filters=false}){Text("调整",color=if(filters)Color.Gray else Color.White)}
                TextButton(onClick={original=false;plan=PhotoEdit()}){Text("重置",color=Color.LightGray)}
            }
            if(filters && looks.isNotEmpty()){
                var group by remember{mutableStateOf("全部")}
                Row(Modifier.horizontalScroll(rememberScrollState())){
                    for(label in listOf("全部")+looks.map{it.family}.distinct()){
                        TextButton(onClick={group=label}){
                            Text(label,color=if(label==group)Color(0xff78baff) else Color.LightGray)
                        }
                    }
                }
                key(group){
                    LazyRow(horizontalArrangement=Arrangement.spacedBy(8.dp)){
                        items(listOf("")+looks.filter{group=="全部"||it.family==group}.map{it.id},key={it}){id->
                            val look=FilmLooks.byId[id]
                            val active=plan.lookId==id
                            val color=if(active)Color(0xff78baff) else Color.White
                            val shape=RoundedCornerShape(12.dp)
                            val sampleEffect=remember(id){look?.let{ColorFilter.colorMatrix(androidx.compose.ui.graphics.ColorMatrix(it.matrix(1f)))}}
                            Column(Modifier.clickable{
                                original=false
                                plan=plan.copy(lookId=id,strength=1f)
                            },horizontalAlignment=Alignment.CenterHorizontally){
                                Box(Modifier.size(60.dp).clip(shape).border(2.dp,if(active)color else Color.Transparent,shape)){
                                    preview?.let{Image(it.asImageBitmap(),null,Modifier.fillMaxSize(),contentScale=ContentScale.Crop,colorFilter=sampleEffect)}
                                }
                                Text(look?.name?:"原色",color=color,style=MaterialTheme.typography.labelMedium)
                            }
                        }
                    }
                }
                Row(verticalAlignment=Alignment.CenterVertically){
                    Text("强度",color=Color.White)
                    Slider(value=plan.strength,enabled=plan.lookId.isNotEmpty(),modifier=Modifier.weight(1f),
                        onValueChange={original=false;plan=plan.copy(strength=it)})
                    Text(if(plan.lookId.isEmpty())"—" else (plan.strength*100).roundToInt().toString(),color=Color.White)
                }
            }else{
                Row(Modifier.horizontalScroll(rememberScrollState())){
                    @Composable fun tool(name:String,on:Boolean,change:()->Unit){
                        TextButton(onClick={original=false;change()}){
                            Text(name,color=if(on)Color(0xff78baff) else Color.White)
                        }
                    }
                    tool("旋转",plan.turns!=0){plan=plan.copy(turns=(plan.turns+1)%4)}
                    tool("镜像",plan.mirror){plan=plan.copy(mirror=!plan.mirror)}
                    tool("方裁",plan.square){plan=plan.copy(square=!plan.square)}
                    tool("黑白",plan.mono){plan=plan.copy(mono=!plan.mono)}
                    if(looks.isEmpty())tool("重置",false){plan=PhotoEdit()}
                }
                Row(verticalAlignment=Alignment.CenterVertically){
                    TextButton(onClick={contrast=false}){Text("亮度",color=if(!contrast)Color.White else Color.Gray)}
                    TextButton(onClick={contrast=true}){Text("对比度",color=if(contrast)Color.White else Color.Gray)}
                    Text((if(contrast)(plan.contrast-1)*200 else plan.brightness*100).roundToInt().toString(),color=Color.White)
                }
                Slider(value=if(contrast)(plan.contrast-1)*2 else plan.brightness,valueRange=-1f..1f,onValueChange={
                    original=false
                    plan=if(contrast)plan.copy(contrast=1+it/2) else plan.copy(brightness=it)
                })
            }
        }
    }
}

@Composable internal fun FilterManager(settings:LensSettings,dismiss:()->Unit,save:(LensAction.SetFilters)->Unit){
    var order by remember{mutableStateOf(settings.filterOrder)}
    var hidden by remember{mutableStateOf(settings.hiddenFilters)}
    Dialog(onDismissRequest=dismiss,properties=DialogProperties(usePlatformDefaultWidth=false)){
        Surface(Modifier.fillMaxSize()){
            Column(Modifier.safeDrawingPadding().padding(horizontal=12.dp)){
                Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.SpaceBetween){
                    TextButton(onClick=dismiss){Text("取消")}
                    Text("滤镜管理",style=MaterialTheme.typography.titleMedium)
                    TextButton(onClick={save(LensAction.SetFilters(order,hidden))}){Text("完成")}
                }
                Row(verticalAlignment=Alignment.CenterVertically){
                    Text("显示 "+(order.size-hidden.size)+" / "+order.size,Modifier.weight(1f))
                    TextButton(onClick={hidden=if(hidden.isEmpty())order.toSet() else emptySet()}){
                        Text(if(hidden.isEmpty())"全不选" else "全选")
                    }
                    TextButton(onClick={order=FilmLooks.ids;hidden=emptySet()}){Text("恢复默认")}
                }
                LazyColumn(Modifier.weight(1f)){
                    itemsIndexed(order,key={_,id->id}){i,id->
                        val look=FilmLooks.byId.getValue(id)
                        Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically){
                            Checkbox(id !in hidden,{hidden=if(it)hidden-id else hidden+id})
                            Column(Modifier.weight(1f)){
                                Text(look.name)
                                Text(look.family,style=MaterialTheme.typography.labelSmall,color=MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                            TextButton(enabled=i>0,onClick={order=FilmLooks.move(order,i,0)}){Text("置顶")}
                            IconButton(enabled=i>0,onClick={order=FilmLooks.move(order,i,i-1)}){Text("↑",style=MaterialTheme.typography.titleLarge)}
                            IconButton(enabled=i<order.lastIndex,onClick={order=FilmLooks.move(order,i,i+1)}){Text("↓",style=MaterialTheme.typography.titleLarge)}
                        }
                    }
                }
            }
        }
    }
}
