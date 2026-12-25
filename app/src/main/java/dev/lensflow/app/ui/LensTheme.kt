package dev.lensflow.app.ui

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.*
import androidx.compose.ui.unit.*

internal data class Ink(val bg:Color,val panel:Color,val glass:Color,val fg:Color,val sub:Color,val line:Color,val accent:Color,val onAccent:Color,val danger:Color,val safe:Color,val dark:Boolean,val saver:Boolean)
internal val LocalInk=staticCompositionLocalOf<Ink>{error("LensFlow theme required")}
internal val I:Ink @Composable get()=LocalInk.current
internal fun palette(dark:Boolean,saver:Boolean)=if(dark)
    Ink(Color(0xff101012),Color(0xff1c1c1f),Color(0xff28282f),Color(0xfff5f5f7),Color(0xffbdbdc6),Color(0xff48484e),Color(0xffc4b8ff),Color(0xff241b47),Color(0xffffabb1),Color(0xff91e4bd),true,saver)
else Ink(Color(0xfff5f5f7),Color.White,Color(0xffefedf7),Color(0xff1c1c1e),Color(0xff56565e),Color(0xffd2d0dc),Color(0xff5845ac),Color.White,Color(0xffb32638),Color(0xff006c48),false,saver)

/** Glass only for floating controls. Static gradients avoid blur, framebuffer sampling and continuous animation. */
@Composable internal fun Glass(modifier:Modifier=Modifier,radius:Int=26,content:@Composable ()->Unit){
    val c=I; val shape=RoundedCornerShape(radius.dp)
    val top=lerp(c.glass,c.fg,if(c.dark).075f else .03f)
    val material=if(c.saver)Modifier.background(c.panel) else Modifier.background(Brush.verticalGradient(listOf(top.copy(alpha=.98f),c.glass.copy(alpha=.94f))))
    Box(modifier.clip(shape).then(material).border(1.dp,Brush.verticalGradient(listOf(c.fg.copy(alpha=if(c.dark).26f else .32f),c.line.copy(alpha=.7f))),shape)){content()}
}
@Composable internal fun SolidPanel(modifier:Modifier=Modifier,radius:Int=18,content:@Composable ()->Unit){
    Box(modifier.clip(RoundedCornerShape(radius.dp)).background(I.panel)){content()}
}
@Composable internal fun Micro(label:String,modifier:Modifier=Modifier){Text(label,modifier,color=I.sub,fontSize=14.sp,letterSpacing=0.sp,fontWeight=FontWeight.SemiBold)}
@Composable internal fun Heading(label:String,modifier:Modifier=Modifier){Text(label,modifier,color=I.fg,fontSize=30.sp,lineHeight=38.sp,fontWeight=FontWeight.SemiBold)}
@Composable internal fun Chip(label:String,selected:Boolean,click:()->Unit) {
    val c=I
    Box(Modifier.widthIn(min=48.dp).heightIn(min=48.dp).semantics{this.selected=selected}.clickable(role=Role.Button,onClick=click).padding(vertical=7.dp,horizontal=2.dp),contentAlignment=Alignment.Center) {
        Text(label,Modifier.clip(RoundedCornerShape(30.dp)).background(if(selected)c.accent.copy(alpha=.16f) else Color.Transparent).padding(horizontal=12.dp,vertical=5.dp),color=if(selected)c.fg else c.sub,fontWeight=if(selected)FontWeight.Bold else FontWeight.Normal,fontSize=13.sp)
    }
}
@Composable internal fun Act(label:String,onClick:()->Unit,enabled:Boolean=true,primary:Boolean=false,danger:Boolean=false,modifier:Modifier=Modifier){
    val c=I
    val fill=when { !enabled->c.line.copy(alpha=.4f); danger->if(c.dark)Color(0xff842c38) else Color(0xffa12639);primary->c.accent;else->c.glass }
    val fg=when{!enabled->c.sub;danger->Color.White;primary->c.onAccent;else->c.fg}
    Box(modifier.clip(RoundedCornerShape(14.dp)).background(fill).clickable(enabled=enabled,role=Role.Button,onClick=onClick).heightIn(min=48.dp).padding(horizontal=12.dp,vertical=9.dp), contentAlignment=Alignment.Center){Text(label,color=fg,fontWeight=FontWeight.SemiBold,fontSize=16.sp)}
}
@Composable internal fun Glyph(kind:String,color:Color,modifier:Modifier=Modifier){
    Canvas(modifier.size(24.dp)) {
        val u=size.minDimension/24f
        fun pt(x:Int,y:Int)=Offset(x*u,y*u)
        fun line(vararg pts:Pair<Int,Int>) {pts.asList().zipWithNext().forEach{(a,b)->drawLine(color,pt(a.first,a.second),pt(b.first,b.second),1.7f*u,StrokeCap.Round)}}
        fun circle(x:Int,y:Int,r:Int)=drawCircle(color,r*u,pt(x,y),style=Stroke(1.6f*u))
        fun box(x:Int,y:Int,w:Int,h:Int)=drawRoundRect(color,pt(x,y),Size(w*u,h*u),androidx.compose.ui.geometry.CornerRadius(2*u,2*u),style=Stroke(1.6f*u))
        when(kind){
            "play"->line(7 to 3,20 to 12,7 to 21,7 to 3)
            "down"->line(5 to 9,12 to 16,19 to 9)
            "more"->{circle(4,12,1);circle(12,12,1);circle(20,12,1)}
            "camera"->{box(2,6,20,14);circle(12,13,4);line(7 to 6,9 to 3,15 to 3,17 to 6)}
            "local"->{box(3,4,18,16);line(4 to 17,9 to 12,12 to 15,16 to 10,21 to 15);circle(8,9,1)}
            "settings"->{line(3 to 7,10 to 7);line(15 to 7,21 to 7);circle(12,7,3);line(3 to 17,7 to 17);line(12 to 17,21 to 17);circle(9,17,3)}
            "select"->{circle(12,12,9);line(7 to 12,10 to 15,16 to 9)}
            "filter"->{line(3 to 4,21 to 4,14 to 12,14 to 18,10 to 20,10 to 12,3 to 4)}
            "back"->line(15 to 4,7 to 12,15 to 20)
            "next"->line(9 to 4,17 to 12,9 to 20)
            "download"->{line(12 to 3,12 to 15);line(7 to 10,12 to 15,17 to 10);line(4 to 15,4 to 20,20 to 20,20 to 15)}
            "heart"->{line(12 to 20,4 to 12,3 to 8,5 to 5,9 to 5,12 to 8,15 to 5,19 to 5,21 to 8,20 to 12,12 to 20)}
            "share"->{circle(17,5,3);circle(6,12,3);circle(17,19,3);line(9 to 11,14 to 7);line(9 to 13,14 to 17)}
            "delete"->{line(3 to 6,21 to 6);line(8 to 6,8 to 3,15 to 3,15 to 6);line(6 to 7,7 to 20,17 to 20,18 to 7);line(10 to 9,10 to 16);line(14 to 9,14 to 16)}
            "compare"->{box(2,4,9,16);box(13,4,9,16)}
            "info"->{circle(12,12,9);line(12 to 11,12 to 16);circle(12,7,1)}
            "search"->{circle(10,10,6);line(15 to 15,21 to 21)}
            "calendar"->{box(3,5,18,16);line(3 to 10,21 to 10);line(8 to 2,8 to 7);line(16 to 2,16 to 7);circle(9,14,1);circle(15,14,1)}
            "close"->{line(5 to 5,19 to 19);line(19 to 5,5 to 19)}
            "plus"->{line(3 to 12,21 to 12);line(12 to 3,12 to 21)}
            "refresh"->{drawArc(color,10f,280f,false,pt(4,4),Size(16*u,16*u), style=Stroke(1.6f*u));line(18 to 3,18 to 8,13 to 8)}
            else->circle(12,12,7)
        }
    }
}
@Composable internal fun IconAct(kind:String,label:String,click:()->Unit,modifier:Modifier=Modifier,selected:Boolean=false,caption:Boolean=false,enabled:Boolean=true){
    val c=I; val fg=when{!enabled->c.sub.copy(alpha=.6f);selected->c.accent;else->c.fg}
    Column(modifier.clip(RoundedCornerShape(16.dp)).background(if(selected&&caption)c.accent.copy(alpha=.15f) else Color.Transparent).clickable(enabled=enabled,role=Role.Button,onClick=click)
        .semantics(mergeDescendants=true){contentDescription=label;this.selected=selected}.widthIn(min=48.dp).heightIn(min=48.dp).padding(4.dp),verticalArrangement=Arrangement.Center,horizontalAlignment=Alignment.CenterHorizontally){
        Glyph(kind,fg);if(caption)Text(label,color=fg,fontSize=12.sp,maxLines=1)
    }
}

