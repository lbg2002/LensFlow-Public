package dev.lensflow.app.ui

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.Fill
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.*
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.*

internal data class Ink(
    val bg:Color,val panel:Color,val glass:Color,val fg:Color,val sub:Color,
    val line:Color,val accent:Color,val onAccent:Color,val danger:Color,val safe:Color,
    val dark:Boolean,val saver:Boolean
)
internal val LocalInk=staticCompositionLocalOf<Ink>{error("LensFlow theme required")}
internal val I:Ink @Composable get()=LocalInk.current
internal val TabularStyle=TextStyle(fontFeatureSettings="tnum")

internal fun palette(dark:Boolean,saver:Boolean)=if(dark)
    Ink(
        bg=Color(0xff0b0b0e),
        panel=Color(0xff1c1c1f),
        glass=Color(0xff25252c),
        fg=Color(0xfff5f5f7),
        sub=Color(0xffaeaeb6),
        line=Color(0xff38383f),
        accent=Color(0xffc4b8ff),
        onAccent=Color(0xff1f1640),
        danger=Color(0xffff8a93),
        safe=Color(0xff6de0a8),
        dark=true,
        saver=saver
    )
else Ink(
    bg=Color(0xfff2f2f7),
    panel=Color.White,
    glass=Color(0xfff7f6fc),
    fg=Color(0xff1c1c1e),
    sub=Color(0xff63636a),
    line=Color(0xffd8d6e2),
    accent=Color(0xff5845ac),
    onAccent=Color.White,
    danger=Color(0xffb32638),
    safe=Color(0xff007a52),
    dark=false,
    saver=saver
)

/**
 * Apple Liquid Glass inspired floating surface.
 * Uses static layered gradients, subtle specular rim and soft elevation shadow;
 * automatically falls back to solid high-contrast panel in saver/low-transparency mode.
 */
@Composable internal fun Glass(modifier:Modifier=Modifier,radius:Int=26,elevated:Boolean=true,content:@Composable ()->Unit){
    val c=I; val shape=RoundedCornerShape(radius.dp)
    val top=lerp(c.glass,Color.White,if(c.dark).10f else .65f)
    val bottom=lerp(c.glass,c.bg,if(c.dark).16f else .06f)
    val shadowMod=if(elevated && !c.saver) Modifier.shadow(
        elevation=if(c.dark)14.dp else 10.dp,
        shape=shape,
        ambientColor=Color.Black.copy(alpha=if(c.dark).48f else .14f),
        spotColor=Color.Black.copy(alpha=if(c.dark).56f else .18f)
    ) else Modifier
    val material=if(c.saver) Modifier.background(c.panel)
    else Modifier.background(Brush.verticalGradient(listOf(top.copy(alpha=if(c.dark).95f else .96f),bottom.copy(alpha=if(c.dark).91f else .92f))))
    val borderBrush=if(c.saver) SolidColor(c.line)
    else Brush.verticalGradient(listOf(Color.White.copy(alpha=if(c.dark).24f else .85f),c.line.copy(alpha=if(c.dark).55f else .65f)))
    Box(modifier.then(shadowMod).clip(shape).then(material).border(0.75.dp,borderBrush,shape)){content()}
}

@Composable internal fun SolidPanel(modifier:Modifier=Modifier,radius:Int=18,content:@Composable ()->Unit){
    val c=I; val shape=RoundedCornerShape(radius.dp)
    Box(modifier.clip(shape).background(c.panel).border(0.5.dp,c.line.copy(alpha=if(c.dark).45f else .55f),shape)){content()}
}

@Composable internal fun Micro(label:String,modifier:Modifier=Modifier){
    Text(label,modifier,color=I.sub,fontSize=13.sp,lineHeight=18.sp,letterSpacing=0.sp,fontWeight=FontWeight.Medium,style=TabularStyle)
}

@Composable internal fun Heading(label:String,modifier:Modifier=Modifier){
    Text(label,modifier,color=I.fg,fontSize=30.sp,lineHeight=36.sp,fontWeight=FontWeight.Bold,letterSpacing=(-0.3).sp)
}

@Composable internal fun StatusDot(color:Color,modifier:Modifier=Modifier){
    Box(modifier.size(8.dp).clip(CircleShape).background(color))
}

/** Apple Settings style colored squircle icon badge. */
@Composable internal fun SettingBadge(kind:String,tint:Color,modifier:Modifier=Modifier){
    Box(modifier.size(30.dp).clip(RoundedCornerShape(8.dp)).background(tint),contentAlignment=Alignment.Center){
        Glyph(kind,Color.White,Modifier.size(17.dp))
    }
}

/** Apple Photos style segmented pill filter track. */
@Composable internal fun <T> SegmentedPillBar(
    items:List<Pair<T,String>>,
    selected:T?,
    onSelect:(T)->Unit,
    modifier:Modifier=Modifier
){
    val c=I
    val track=if(c.dark) c.panel else Color(0xffe6e5ee)
    Row(
        modifier
            .clip(CircleShape)
            .background(track)
            .border(0.5.dp,c.line.copy(alpha=.4f),CircleShape)
            .padding(3.dp),
        verticalAlignment=Alignment.CenterVertically,
        horizontalArrangement=Arrangement.spacedBy(2.dp)
    ){
        items.forEach{(value,label)->
            val active=value==selected
            val bg by animateColorAsState(
                targetValue=if(active)(if(c.dark)c.accent.copy(alpha=.24f) else Color.White) else Color.Transparent,
                animationSpec=tween(if(c.saver)0 else 160),
                label="segBg"
            )
            val fg by animateColorAsState(
                targetValue=if(active)(if(c.dark)c.accent else c.accent) else c.sub,
                animationSpec=tween(if(c.saver)0 else 160),
                label="segFg"
            )
            Box(
                Modifier
                    .weight(1f)
                    .heightIn(min=36.dp)
                    .clip(CircleShape)
                    .then(if(active && !c.dark && !c.saver) Modifier.shadow(2.dp,CircleShape,ambientColor=Color.Black.copy(alpha=.08f),spotColor=Color.Black.copy(alpha=.10f)) else Modifier)
                    .background(bg)
                    .semantics{this.selected=active}
                    .clickable(role=Role.Tab){onSelect(value)}
                    .padding(horizontal=8.dp,vertical=6.dp),
                contentAlignment=Alignment.Center
            ){
                Text(label,color=fg,fontSize=13.sp,fontWeight=if(active)FontWeight.SemiBold else FontWeight.Medium,maxLines=1,overflow=TextOverflow.Ellipsis)
            }
        }
    }
}

@Composable internal fun Chip(label:String,selected:Boolean,click:()->Unit) {
    val c=I
    val bg by animateColorAsState(
        targetValue=if(selected)c.accent.copy(alpha=if(c.dark).22f else .14f) else c.panel.copy(alpha=if(c.dark).65f else .85f),
        animationSpec=tween(if(c.saver)0 else 140),
        label="chipBg"
    )
    Box(Modifier.widthIn(min=48.dp).heightIn(min=44.dp).semantics{this.selected=selected}.clickable(role=Role.Button,onClick=click).padding(vertical=5.dp,horizontal=2.dp),contentAlignment=Alignment.Center) {
        Text(
            label,
            Modifier
                .clip(CircleShape)
                .background(bg)
                .border(0.75.dp,if(selected)c.accent.copy(alpha=.5f) else c.line.copy(alpha=.45f),CircleShape)
                .padding(horizontal=13.dp,vertical=6.dp),
            color=if(selected)c.accent else c.fg,
            fontWeight=if(selected)FontWeight.SemiBold else FontWeight.Medium,
            fontSize=13.sp,
            style=TabularStyle,
            maxLines=1
        )
    }
}

@Composable internal fun Act(label:String,onClick:()->Unit,enabled:Boolean=true,primary:Boolean=false,danger:Boolean=false,modifier:Modifier=Modifier){
    val c=I
    val fill=when {
        !enabled->c.line.copy(alpha=.38f)
        danger->if(c.dark)Color(0xff9e2c3c) else Color(0xffb32638)
        primary->c.accent
        else->if(c.dark)c.glass else Color(0xffeae8f4)
    }
    val fg=when{
        !enabled->c.sub
        danger->Color.White
        primary->c.onAccent
        else->c.fg
    }
    Box(
        modifier
            .clip(CircleShape)
            .background(fill)
            .then(if(!primary && !danger && enabled) Modifier.border(0.5.dp,c.line.copy(alpha=.55f),CircleShape) else Modifier)
            .clickable(enabled=enabled,role=Role.Button,onClick=onClick)
            .heightIn(min=48.dp)
            .padding(horizontal=18.dp,vertical=10.dp),
        contentAlignment=Alignment.Center
    ){
        Text(label,color=fg,fontWeight=FontWeight.SemiBold,fontSize=15.sp,style=TabularStyle,maxLines=1,overflow=TextOverflow.Ellipsis)
    }
}

@Composable internal fun Glyph(kind:String,color:Color,modifier:Modifier=Modifier){
    Canvas(modifier.size(24.dp)) {
        val u=size.minDimension/24f
        fun pt(x:Float,y:Float)=Offset(x*u,y*u)
        fun pti(x:Int,y:Int)=Offset(x*u,y*u)
        fun line(vararg pts:Pair<Int,Int>) {pts.asList().zipWithNext().forEach{(a,b)->drawLine(color,pti(a.first,a.second),pti(b.first,b.second),1.75f*u,StrokeCap.Round)}}
        fun circle(x:Int,y:Int,r:Int)=drawCircle(color,r*u,pti(x,y),style=Stroke(1.65f*u))
        fun dot(x:Int,y:Int,r:Float)=drawCircle(color,r*u,pti(x,y))
        fun box(x:Int,y:Int,w:Int,h:Int,r:Int=2)=drawRoundRect(color,pti(x,y),Size(w*u,h*u),CornerRadius(r*u,r*u),style=Stroke(1.65f*u))
        fun heartPath()=Path().apply{
            moveTo(12*u,20.2f*u)
            cubicTo(12*u,20.2f*u,3.5f*u,14.8f*u,3.5f*u,9.2f*u)
            cubicTo(3.5f*u,6.0f*u,5.9f*u,4.0f*u,8.6f*u,4.0f*u)
            cubicTo(10.3f*u,4.0f*u,11.4f*u,4.9f*u,12*u,6.0f*u)
            cubicTo(12.6f*u,4.9f*u,13.7f*u,4.0f*u,15.4f*u,4.0f*u)
            cubicTo(18.1f*u,4.0f*u,20.5f*u,6.0f*u,20.5f*u,9.2f*u)
            cubicTo(20.5f*u,14.8f*u,12*u,20.2f*u,12*u,20.2f*u)
            close()
        }
        when(kind){
            "play"->{
                val p=Path().apply{moveTo(7.5f*u,4.5f*u);lineTo(19.5f*u,12*u);lineTo(7.5f*u,19.5f*u);close()}
                drawPath(p,color,style=Fill)
            }
            "down"->line(6 to 9,12 to 15,18 to 9)
            "more"->{dot(5,12,1.5f);dot(12,12,1.5f);dot(19,12,1.5f)}
            "camera"->{box(2,6,20,14,3);circle(12,13,4);line(7 to 6,9 to 3,15 to 3,17 to 6)}
            "local"->{box(3,4,18,16,3);line(4 to 17,9 to 12,12 to 15,16 to 10,20 to 15);dot(8,9,1.3f)}
            "settings"->{line(3 to 7,9 to 7);line(15 to 7,21 to 7);circle(12,7,3);line(3 to 17,6 to 17);line(12 to 17,21 to 17);circle(9,17,3)}
            "select"->{circle(12,12,9);line(8 to 12,11 to 15,16 to 9)}
            "check"->line(5 to 12,10 to 17,19 to 7)
            "filter"->{line(3 to 5,21 to 5);line(6 to 12,18 to 12);line(10 to 19,14 to 19)}
            "sort"->{line(8 to 4,8 to 20);line(4 to 8,8 to 4,12 to 8);line(16 to 20,16 to 4);line(12 to 16,16 to 20,20 to 16)}
            "grid"->{box(3,3,7,7,2);box(14,3,7,7,2);box(3,14,7,7,2);box(14,14,7,7,2)}
            "back"->line(15 to 5,8 to 12,15 to 19)
            "next"->line(9 to 5,16 to 12,9 to 19)
            "download"->{line(12 to 3,12 to 15);line(7 to 10,12 to 15,17 to 10);line(4 to 15,4 to 20,20 to 20,20 to 15)}
            "heart"->drawPath(heartPath(),color,style=Stroke(1.75f*u,cap=StrokeCap.Round,join=StrokeJoin.Round))
            "heart_filled"->drawPath(heartPath(),color,style=Fill)
            "share"->{
                // Apple-style share icon: rounded tray + upward arrow
                line(12 to 15,12 to 3)
                line(8 to 7,12 to 3,16 to 7)
                line(6 to 10,4 to 10,4 to 20,20 to 20,20 to 10,18 to 10)
            }
            "delete"->{line(3 to 6,21 to 6);line(8 to 6,8 to 3,16 to 3,16 to 6);line(6 to 7,7 to 20,17 to 20,18 to 7);line(10 to 10,10 to 17);line(14 to 10,14 to 17)}
            "compare"->{box(2,4,8,16,2);box(14,4,8,16,2)}
            "split"->{box(3,4,18,16,2);line(12 to 2,12 to 22);line(8 to 12,5 to 12);line(16 to 12,19 to 12)}
            "info"->{circle(12,12,9);line(12 to 11,12 to 16);dot(12,7,1.2f)}
            "search"->{circle(10,10,6);line(15 to 15,20 to 20)}
            "calendar"->{box(3,5,18,16,3);line(3 to 10,21 to 10);line(8 to 2,8 to 7);line(16 to 2,16 to 7);dot(9,14,1.2f);dot(15,14,1.2f)}
            "close"->{line(6 to 6,18 to 18);line(18 to 6,6 to 18)}
            "plus"->{line(4 to 12,20 to 12);line(12 to 4,12 to 20)}
            "refresh"->{drawArc(color,10f,280f,false,pt(4f,4f),Size(16*u,16*u),style=Stroke(1.7f*u,cap=StrokeCap.Round));line(18 to 3,18 to 8,13 to 8)}
            "folder"->{line(3 to 7,3 to 19,21 to 19,21 to 9,12 to 9,10 to 6,3 to 6)}
            "transfer"->{line(4 to 9,20 to 9);line(16 to 5,20 to 9,16 to 13);line(20 to 15,4 to 15);line(8 to 11,4 to 15,8 to 19)}
            "palette"->{circle(12,12,9);dot(9,9,1.4f);dot(15,9,1.4f);dot(9,15,1.4f)}
            "sparkle"->{line(12 to 3,12 to 21);line(3 to 12,21 to 12);line(6 to 6,18 to 18);line(18 to 6,6 to 18)}
            "shield"->{
                val p=Path().apply{moveTo(12*u,3*u);lineTo(19*u,6*u);lineTo(19*u,12*u);cubicTo(19*u,16.5f*u,15.5f*u,19.5f*u,12*u,21*u);cubicTo(8.5f*u,19.5f*u,5*u,16.5f*u,5*u,12*u);lineTo(5*u,6*u);close()}
                drawPath(p,color,style=Stroke(1.65f*u,cap=StrokeCap.Round,join=StrokeJoin.Round))
            }
            "invert"->{circle(12,12,9);line(12 to 3,12 to 21)}
            else->circle(12,12,7)
        }
    }
}

@Composable internal fun IconAct(kind:String,label:String,click:()->Unit,modifier:Modifier=Modifier,selected:Boolean=false,caption:Boolean=false,enabled:Boolean=true){
    val c=I
    val effectiveKind=if(kind=="heart" && selected)"heart_filled" else kind
    val fg=when{
        !enabled->c.sub.copy(alpha=.45f)
        kind=="heart" && selected->Color(0xffff4d6a)
        selected->c.accent
        else->c.fg
    }
    val pillBg by animateColorAsState(
        targetValue=if(selected && caption) c.accent.copy(alpha=if(c.dark).22f else .14f) else Color.Transparent,
        animationSpec=tween(if(c.saver)0 else 160),
        label="navPill"
    )
    Column(
        modifier
            .clip(RoundedCornerShape(24.dp))
            .background(pillBg)
            .clickable(enabled=enabled,role=Role.Button,onClick=click)
            .semantics(mergeDescendants=true){contentDescription=label;this.selected=selected}
            .widthIn(min=48.dp)
            .heightIn(min=48.dp)
            .padding(horizontal=6.dp,vertical=5.dp),
        verticalArrangement=Arrangement.Center,
        horizontalAlignment=Alignment.CenterHorizontally
    ){
        Glyph(effectiveKind,fg,Modifier.size(22.dp))
        if(caption){
            Spacer(Modifier.height(2.dp))
            Text(label,color=fg,fontSize=11.sp,fontWeight=if(selected)FontWeight.SemiBold else FontWeight.Medium,maxLines=1)
        }
    }
}
