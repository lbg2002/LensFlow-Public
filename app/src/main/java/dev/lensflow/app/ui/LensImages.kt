package dev.lensflow.app.ui

import android.content.ContentResolver
import android.content.Context
import android.graphics.Bitmap
import android.graphics.ImageDecoder
import android.net.Uri
import android.util.LruCache
import java.io.File
import java.io.InputStream
import android.os.ParcelFileDescriptor
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.*
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.sp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.style.TextAlign
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlin.math.*

/** Internal decode only. This helper never produces URI grants or intents. */
internal object LensInputs{
    private fun allowed(ctx:Context,u:Uri):File?{
        if(u.scheme!=ContentResolver.SCHEME_FILE || !u.authority.isNullOrEmpty() || u.query!=null || u.fragment!=null)return null
        return PrivatePreviewFiles.resolve(ctx.cacheDir,File(u.path?:return null))
    }
    fun decodeSource(ctx:Context,u:Uri):ImageDecoder.Source?=if(u.scheme==ContentResolver.SCHEME_CONTENT) ImageDecoder.createSource(ctx.contentResolver,u) else allowed(ctx,u)?.let{ImageDecoder.createSource(it)}
    fun stream(ctx:Context,u:Uri):InputStream?=if(u.scheme==ContentResolver.SCHEME_CONTENT) ctx.contentResolver.openInputStream(u) else allowed(ctx,u)?.inputStream()
    fun descriptor(ctx:Context,u:Uri):ParcelFileDescriptor?=if(u.scheme==ContentResolver.SCHEME_CONTENT) ctx.contentResolver.openFileDescriptor(u,"r") else allowed(ctx,u)?.let{ParcelFileDescriptor.open(it,ParcelFileDescriptor.MODE_READ_ONLY)}
}

/** Only content grants and app-owned, ID-named thumbnail files are readable. No remote or arbitrary file URLs. */
internal object LensBitmaps {
    private val memory=object:LruCache<String,Bitmap>((Runtime.getRuntime().maxMemory()/12).coerceIn(2L shl 20,32L shl 20).toInt()) {
        override fun sizeOf(key:String,value:Bitmap)=value.allocationByteCount
    }
    private val slots=Semaphore(2)
    fun clear(){ memory.evictAll() }
    suspend fun get(ctx:Context,uri:String,revision:String,px:Int):Bitmap? {
        val target=px.coerceIn(64,2048)
        val u=Uri.parse(uri)
        if(u.scheme!=ContentResolver.SCHEME_CONTENT && u.scheme!=ContentResolver.SCHEME_FILE) return null
        val key="$revision|$target|$u"
        memory.get(key)?.let { return it }
        return withContext(Dispatchers.IO) {
            slots.withPermit {
                memory.get(key) ?: try {
                    val source=LensInputs.decodeSource(ctx,u)?:return@withPermit null
                    ImageDecoder.decodeBitmap(source) { d, i, _ ->
                        val w=i.size.width; val h=i.size.height
                        require(w>0 && h>0 && w.toLong()*h<=300_000_000L)
                        val factor=min(1f,target.toFloat()/max(w,h))
                        d.setTargetSize(max(1,(w*factor).roundToInt()),max(1,(h*factor).roundToInt()))
                        d.allocator=ImageDecoder.ALLOCATOR_SOFTWARE
                    }.also { if(it.allocationByteCount< memory.maxSize()/3) memory.put(key,it) }
                } catch(_:Exception){ null } catch(_:OutOfMemoryError){ clear();null }
            }
        }
    }
}

@Composable internal fun ShotImage(photo:LensPhoto, imageKey:String, modifier:Modifier=Modifier,detail:Boolean=false, fit:Boolean=false) {
    val ctx=LocalContext.current.applicationContext
    val blocked=availabilityLabel(photo.members)
    val uri=if(blocked!=null)null else if(detail) photo.detailUri?:photo.previewUri else photo.previewUri
    var measured by remember{mutableIntStateOf(384)}
    val px=if(detail)1536 else measured
    val sized=modifier.onSizeChanged{measured=previewBucket(max(it.width,it.height))}
    val bmp by produceState<Bitmap?>(null,uri,imageKey,px) {
        value=null
        if(uri!=null) value=LensBitmaps.get(ctx,uri,imageKey,px)
    }
    if(bmp!=null && uri!=null) Image(bmp!!.asImageBitmap(),null,sized,contentScale=if(fit)ContentScale.Fit else ContentScale.Crop)
    else if(photo.demoArt!=null) DemoLandscape(photo.demoArt,sized)
    else Box(sized.background(Color(0xff28282f)),contentAlignment=Alignment.Center){
        Column(Modifier.padding(6.dp),horizontalAlignment=Alignment.CenterHorizontally){
            Text(blocked?:if(photo.members.any{it.format==Format.RAW})"RAW · 无预览" else "无预览",color=Color.White.copy(alpha=.72f),fontSize=11.sp,textAlign=TextAlign.Center,maxLines=1,overflow=TextOverflow.Ellipsis)
            Text(photo.name,color=Color.White,fontSize=11.sp,textAlign=TextAlign.Center,maxLines=2,overflow=TextOverflow.Ellipsis)
        }
    }
}

/** Procedural illustrations only used for explicitly identified demo assets; no bitmaps or network. */
@Composable internal fun DemoLandscape(seed:Int, modifier:Modifier=Modifier) {
    val palettes=listOf(
        listOf(0xffdab4a1,0xfff9d89f,0xff8b7777,0xff4e5659,0xff28343d),
        listOf(0xffabc9bd,0xffe3dfb9,0xff91aaa5,0xff526c66,0xff263f40),
        listOf(0xffe4c291,0xffffdfac,0xffcaa27d,0xff906e59,0xff5e473f),
        listOf(0xff989cba,0xffedd3c3,0xffaaa0ac,0xff716d83,0xff464757)
    )
    val c=palettes[Math.floorMod(seed,palettes.size)].map{ Color(it) }
    Canvas(modifier.semantics { contentDescription="演示风景插画" }) {
        val w=size.width; val h=size.height
        drawRect(Brush.verticalGradient(listOf(c[0],c[1])))
        drawCircle(c[1], min(w,h)*.083f,Offset(w*(.64f+.13f*sin(seed.toFloat())),h*.28f))
        for(k in 0..2) {
            val path=Path().apply {
                moveTo(0f,h)
                for(i in 0..90) {
                    val t=i/90f
                    val y=.52f+.12f*k + sin(t*6+seed*.5f+k*1.8f)*.083f + sin(t*(20-k*3)+seed+k)*.034f + sin(t*78+seed*2)*.010f
                    lineTo(t*w,h*y)
                }
                lineTo(w,h);close()
            };drawPath(path,c[2+k])
        }
        drawRect(Brush.verticalGradient(listOf(Color.Transparent,Color.Black.copy(alpha=.16f)),startY=h*.7f,endY=h))
    }
}

@Composable internal fun VideoCover(photo:LensPhoto,rev:Long,modifier:Modifier,fit:Boolean=false){
    if(photo.previewUri?.endsWith(".thumb")==true){
        ShotImage(photo,"$rev:"+photo.id,modifier,fit=fit)
        return
    }
    val address=photo.videoUri?:return
    val context=LocalContext.current.applicationContext
    val frame by produceState<Bitmap?>(null,address,rev){
        value=withContext(Dispatchers.IO){
            val uri=Uri.parse(address)
            if(uri.scheme!="content")null else runCatching{
                context.contentResolver.loadThumbnail(uri,android.util.Size(384,384),null)
            }.getOrNull()
        }
    }
    frame?.let{Image(it.asImageBitmap(),null,modifier,contentScale=if(fit)ContentScale.Fit else ContentScale.Crop)}
}
