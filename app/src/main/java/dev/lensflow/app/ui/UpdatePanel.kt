package dev.lensflow.app.ui

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.*
import androidx.compose.ui.window.Dialog
import dev.lensflow.app.BuildConfig

data class UpdatePanel(val title:String,val description:String,val size:String?=null,val checking:Boolean=false)
internal fun releaseCopy(body:String)=body.take(6000).lineSequence().map{
    it.trim().replace(Regex("^#{1,6} +"),"").replace("**","")
        .replace(Regex("^[-*] +"),"• ").replace(Regex("""\[([^\]]+)]\(https?://[^)]+\)"""),"$1")
}.joinToString("\n").trim().ifEmpty{"此版本未提供更新说明。"}

@Composable internal fun UpdateWindow(panel:UpdatePanel,send:(LensAction)->Unit){
    val close={send(LensAction.DismissUpdate)}
    Dialog(onDismissRequest=close){
        Glass(Modifier.widthIn(max=400.dp),28){
            Column(Modifier.fillMaxWidth().padding(horizontal=20.dp,vertical=16.dp)){
                Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically){
                    TextButton(onClick={send(LensAction.OpenReleases)}){Text("发布页",color=I.accent,fontSize=13.sp)}
                    TextButton(onClick={send(LensAction.LocalPackage)}){Text("本地 APK",color=I.accent,fontSize=13.sp)}
                    Spacer(Modifier.weight(1f))
                    IconAct("close","关闭",close)
                }
                Column(Modifier.weight(1f,fill=false).verticalScroll(rememberScrollState())){
                    Text(panel.title,color=I.fg,fontWeight=FontWeight.Bold,fontSize=24.sp,lineHeight=30.sp)
                    Micro("当前版本 "+BuildConfig.VERSION_NAME+(panel.size?.let{"  ·  $it"}?:""),Modifier.padding(top=6.dp,bottom=16.dp))
                    if(panel.checking)LinearProgressIndicator(Modifier.fillMaxWidth(),color=I.accent)
                    else {
                        if(panel.size!=null)Text("更新内容",fontSize=16.sp,fontWeight=FontWeight.SemiBold,color=I.fg)
                        Text(panel.description,Modifier.padding(top=8.dp),color=I.sub,fontSize=15.sp,lineHeight=23.sp)
                    }
                    Spacer(Modifier.height(16.dp))
                }
                if(panel.size!=null)Act("下载更新",{send(LensAction.DownloadRelease)},primary=true,modifier=Modifier.fillMaxWidth().heightIn(min=54.dp))
            }
        }
    }
}
