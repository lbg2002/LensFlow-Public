package dev.lensflow.app.ui

import androidx.compose.animation.core.*
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.*
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.*
import androidx.compose.ui.window.Dialog

@Composable private fun CameraArt(ace:Boolean,busy:Boolean,failed:Boolean){
    val ink=I
    val wave=if(busy&&!ink.saver) rememberInfiniteTransition(label="signal").animateFloat(
        0f,1f,infiniteRepeatable(tween(1650,easing=LinearEasing)),label="pulse"
    ) else null
    Canvas(Modifier.size(232.dp,188.dp)){
        val u=size.width/232f
        scale(u,u,pivot=Offset.Zero){
            val c=Offset(116f,94f)
            val blue=if(failed)ink.danger else ink.accent
            drawCircle(Brush.radialGradient(listOf(blue.copy(.17f),Color.Transparent),c,103f),103f,c)
            if(busy)repeat(2){
                val t=((wave?.value?:.25f)+it*.5f)%1f
                drawCircle(blue.copy(.42f*(1-t)),63f+46f*t,c,style=Stroke(1.6f))
            }
            fun plate(x:Float,y:Float,w:Float,h:Float,r:Float,a:Long,b:Long){
                drawRoundRect(Brush.verticalGradient(listOf(Color(a),Color(b)),y,y+h),Offset(x,y),Size(w,h),CornerRadius(r))
                drawRoundRect(Color.White.copy(.19f),Offset(x,y),Size(w,h),CornerRadius(r),style=Stroke(.8f))
            }
            drawOval(Brush.radialGradient(listOf(Color.Black.copy(.24f),Color.Transparent),Offset(116f,139f),65f),Offset(51f,134f),Size(130f,10f))
            plate(70f,52f,24f,8f,4f,0xff8c939e,0xff242830)
            if(!ace)plate(94f,43f,46f,24f,9f,0xff515762,0xff16181e)
            plate(51f,56f,130f,78f,15f,0xff575d65,0xff111318)
            plate(53f,59f,126f,72f,13f,0xff373c45,0xff191b20)
            if(ace){
                plate(60f,70f,43f,39f,6f,0xff0a0c10,0xff252c35)
                drawCircle(if(busy)blue else Color(0xfffa5347),2.2f,Offset(66f,118f))
                plate(111f,62f,64f,64f,13f,0xff121316,0xff373b42)
            }else plate(54f,64f,29f,66f,10f,0xff252931,0xff111215)
            val lens=Offset(if(ace)143f else 122f,94f)
            val r=if(ace)29f else 40f
            drawCircle(Brush.linearGradient(listOf(Color(0xff95999d),Color.Black,Color(0xff595d65)),lens-Offset(r,r),lens+Offset(r,r)),r,lens)
            drawCircle(Color(0xff090b10),r-2,lens)
            drawCircle(Color(0xff484d58),r*.82f,lens,style=Stroke(1f))
            drawCircle(Brush.radialGradient(listOf(Color(0xff0c111c),Color(0xff243856),Color(0xff081123),Color(0xff292337)),lens,r*.69f),r*.69f,lens)
            drawCircle(Color(0xff060810),r*.34f,lens)
            drawCircle(Color(0xffb9e7ff).copy(.56f),r*.11f,lens-Offset(r*.24f,r*.25f))
            drawArc(Color.White.copy(.45f),209f,52f,false,lens-Offset(r*.56f,r*.56f),Size(r*1.12f,r*1.12f),style=Stroke(1.4f,cap=StrokeCap.Round))
            if(busy)drawArc(blue,360f*(wave?.value?:0f),108f,false,lens-Offset(r,r),Size(2*r,2*r),style=Stroke(2.5f,cap=StrokeCap.Round))
        }
    }
}

@Composable internal fun CameraLanding(m:LensScreenState,bottom:Dp,more:()->Unit,connect:()->Unit,cancel:()->Unit){
    val ace=m.cameraFamily==CameraFamily.INSTA_ACE_PRO
    val busy=m.connection.busy
    val failed=!busy && m.connectionFailure
    Box(Modifier.fillMaxSize().padding(bottom=bottom),contentAlignment=Alignment.Center){
        Column(Modifier.widthIn(max=360.dp).verticalScroll(rememberScrollState()).padding(horizontal=28.dp,vertical=10.dp),horizontalAlignment=Alignment.CenterHorizontally){
            CameraArt(ace,busy,failed)
            Text(when{
                failed->"连接未完成"
                busy&&m.connection.online->"正在读取相册"
                busy&&ace&&m.connection.status=="等待机身授权"->"请在相机上确认"
                busy->"正在连接"
                ace&&m.aceRemembered->"已记住这台相机"
                ace->"连接 Ace Pro"
                else->"连接 EOS R50"
            },color=I.fg,fontSize=23.sp,fontWeight=FontWeight.Bold,textAlign=TextAlign.Center)
            if(!busy&&ace&&!failed)Text(if(m.aceRemembered)"连上相机 Wi-Fi 后自动重连" else "请先连接相机 Wi-Fi",Modifier.padding(top=7.dp),fontSize=15.sp,color=I.sub)
            Spacer(Modifier.height(24.dp))
            if(busy)TextButton(onClick=cancel){Text("取消",color=I.accent)}
            else{
                Act(if(failed)"重试" else if(ace&&m.aceRemembered)"重新连接" else if(ace)"连接相机" else "选择连接方式",connect,primary=true,modifier=Modifier.widthIn(min=204.dp).heightIn(min=50.dp))
                if(ace)TextButton(onClick=more){Text("其他选项",color=I.accent)}
            }
        }
    }
}

@Composable internal fun WirelessChoice(close:()->Unit,choose:(Boolean)->Unit){
    Dialog(onDismissRequest=close){
        Glass(Modifier.widthIn(max=340.dp),28){
            Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(20.dp),horizontalAlignment=Alignment.CenterHorizontally){
                Text("连接 Ace Pro",fontSize=21.sp,fontWeight=FontWeight.Bold,color=I.fg)
                Text("仅查看和保存素材。记住后会替换上次记录，连接相机热点时自动重连。",Modifier.padding(vertical=14.dp),color=I.sub,fontSize=14.sp,lineHeight=21.sp,textAlign=TextAlign.Center)
                Act("记住并连接",{choose(true)},primary=true,modifier=Modifier.fillMaxWidth())
                Spacer(Modifier.height(8.dp))
                Act("仅本次连接",{choose(false)},modifier=Modifier.fillMaxWidth())
                TextButton(onClick=close){Text("取消",color=I.sub)}
            }
        }
    }
}

@Composable internal fun LinkFeedback(m:LensScreenState,modifier:Modifier){
    var pending by remember(m.cameraFamily){mutableStateOf(false)}
    var visible by remember(m.cameraFamily){mutableStateOf(false)}
    val online=m.connection.online&&!m.connection.busy
    LaunchedEffect(m.connection.busy,online,m.connectionFailure){
        visible=false
        if(m.connection.busy){
            if(!m.connection.online)pending=true
        }else{
            visible=pending&&(online||m.connectionFailure)
            pending=false
            if(visible){kotlinx.coroutines.delay(880);visible=false}
        }
    }
    androidx.compose.animation.AnimatedVisibility(visible,modifier,
        enter=androidx.compose.animation.fadeIn()+androidx.compose.animation.scaleIn(initialScale=.85f),
        exit=androidx.compose.animation.fadeOut()){
        Glass(radius=26){
            Row(Modifier.padding(horizontal=20.dp,vertical=14.dp),verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(10.dp)){
                Box(Modifier.size(26.dp).clip(CircleShape).background(if(online)I.safe else I.danger),contentAlignment=Alignment.Center){
                    Glyph(if(online)"check" else "close",if(I.dark)Color.Black else Color.White,Modifier.size(15.dp))
                }
                Text(if(online)"已连接" else "未连接",color=I.fg,fontWeight=FontWeight.SemiBold)
            }
        }
    }
}
