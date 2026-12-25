package dev.lensflow.app.ui

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.*
import dev.lensflow.app.BuildConfig
import dev.lensflow.app.R

private data class SettingItem(val label:String,val value:String,val icon:String,val tint:Color,val onClick:()->Unit)

@Composable internal fun SettingsPage(m:LensScreenState,open:(Sheet)->Unit,send:(LensAction)->Unit,bottom:Dp=98.dp){
    val updateCopy=updateAboutCopy(BuildConfig.PRIVATE_CAMERA_EDITION)
    val localSummary=remember(m.local){m.local.summarize()}
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(start=16.dp,end=16.dp,top=16.dp,bottom=bottom+16.dp)){
        Heading("设置",Modifier.padding(horizontal=2.dp))
        Spacer(Modifier.height(14.dp))
        // Apple-style glanceable overview metrics card
        SolidPanel(Modifier.fillMaxWidth(),20){
            Row(Modifier.fillMaxWidth().padding(vertical=14.dp,horizontal=12.dp),horizontalArrangement=Arrangement.SpaceEvenly,verticalAlignment=Alignment.CenterVertically){
                StatMetric("本地素材","${localSummary.items}",Modifier.weight(1f))
                Box(Modifier.width(0.75.dp).height(28.dp).background(I.line.copy(alpha=.6f)))
                StatMetric("已收藏","${localSummary.favorites}",Modifier.weight(1f))
                Box(Modifier.width(0.75.dp).height(28.dp).background(I.line.copy(alpha=.6f)))
                StatMetric("传输任务","${m.transfers.size}",Modifier.weight(1f))
            }
        }
        Spacer(Modifier.height(18.dp))
        Group("导入与传输",listOf(
            SettingItem("保存位置",destinationSummary(m.settings.destination),"folder",Color(0xff0a84ff)){open(Sheet.DESTINATION)},
            SettingItem("传输记录",if(m.transfers.any{it.canCancel})"进行中" else if(m.transfers.any{it.canReconcile})"需核对" else "${m.transfers.size} 项","transfer",Color(0xff30b0c7)){open(Sheet.TASKS)},
            SettingItem("素材来源",if(m.cameraFamily==CameraFamily.INSTA_ACE_PRO)m.aceFolderLabel?:m.aceSourceStatus() else m.connection.status,"camera",Color(0xff5e5ce6)){open(Sheet.CONNECTION)}
        ))
        Group("显示与浏览",listOf(
            SettingItem("外观",themeLabel(m.settings.theme),"palette",Color(0xffaf52de)){open(Sheet.THEME)},
            SettingItem("网格密度","每行 "+m.settings.columns+" 项","grid",Color(0xffff9500)){open(Sheet.DENSITY)},
            SettingItem("悬浮控件",glassLabel(m.settings.glass),"sparkle",Color(0xff64d2ff)){open(Sheet.GLASS)}
        ))
        Group("分享与修图",listOf(
            SettingItem("接收应用",m.shareApps.firstOrNull{it.id==m.settings.shareTarget}?.title?:if(m.settings.shareTarget==null)"系统分享" else "已设置","share",Color(0xff34c759)){open(Sheet.DEFAULT_APP)},
            SettingItem("提示词预设",m.settings.presets.size.toString()+" 条","info",Color(0xffff2d55)){open(Sheet.PRESETS)}
        ))
        Group("隐私与存储",listOf(
            SettingItem("图像缓存",m.cacheStatus?:"查看","sparkle",Color(0xff8e8e93)){open(Sheet.CACHE)}
        )+(if(BuildConfig.PRIVATE_CAMERA_EDITION)listOf(
            SettingItem("影石 SDK 隐私","查看或撤回","shield",Color(0xff32ade6)){send(LensAction.AcePrivacy)}
        )else emptyList()))
        Micro("关于",Modifier.padding(start=6.dp,bottom=6.dp))
        SolidPanel(Modifier.fillMaxWidth(),20){
            Column {
                Row(Modifier.fillMaxWidth().padding(14.dp),verticalAlignment=Alignment.CenterVertically){
                    Box(Modifier.size(56.dp).clip(RoundedCornerShape(14.dp)).background(Color(0xff171624)),contentAlignment=Alignment.Center){
                        Image(painterResource(R.drawable.lensflow_icon_foreground),contentDescription=null,modifier=Modifier.fillMaxSize())
                    }
                    Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f)){
                        Text(stringResource(R.string.brand_name),color=I.fg,fontWeight=FontWeight.SemiBold,fontSize=16.sp)
                        Text("v"+BuildConfig.VERSION_NAME+" · "+BuildConfig.VERSION_CODE,color=I.sub,fontSize=12.sp,style=TabularStyle)
                        Text(updateCopy.edition,color=I.accent,fontSize=12.sp,fontWeight=FontWeight.Medium)
                    }
                }
                HorizontalDivider(Modifier.padding(start=14.dp),color=I.line.copy(alpha=.5f))
                Row(Modifier.fillMaxWidth().clickable(role=Role.Button){send(LensAction.CheckUpdate)}.heightIn(min=52.dp).padding(horizontal=14.dp,vertical=10.dp),verticalAlignment=Alignment.CenterVertically){
                    Column(Modifier.weight(1f)){
                        Text(updateCopy.action,color=I.fg,fontWeight=FontWeight.Medium,fontSize=15.sp)
                        Text(updateCopy.detail,color=I.sub,fontSize=12.sp,lineHeight=17.sp,modifier=Modifier.padding(top=3.dp))
                    }
                    Spacer(Modifier.width(8.dp));Glyph("next",I.accent,Modifier.size(16.dp))
                }
            }
        }
        Text("相机素材只读；本地删除交给系统确认。",Modifier.padding(horizontal=6.dp,vertical=12.dp),color=I.sub,fontSize=12.sp)
    }
}

@Composable private fun StatMetric(label:String,value:String,modifier:Modifier=Modifier){
    Column(modifier,horizontalAlignment=Alignment.CenterHorizontally){
        Text(value,color=I.fg,fontSize=19.sp,fontWeight=FontWeight.Bold,style=TabularStyle)
        Spacer(Modifier.height(2.dp))
        Text(label,color=I.sub,fontSize=12.sp)
    }
}

@Composable private fun Group(title:String,rows:List<SettingItem>){
    Micro(title,Modifier.padding(start=6.dp,bottom=6.dp))
    SolidPanel(Modifier.fillMaxWidth(),20){
        Column{rows.forEachIndexed{i,item->
            BoxWithConstraints(Modifier.fillMaxWidth().clickable(role=Role.Button,onClick=item.onClick).heightIn(min=54.dp).padding(horizontal=14.dp,vertical=10.dp),contentAlignment=Alignment.CenterStart){
                val stacked=androidx.compose.ui.platform.LocalDensity.current.fontScale>=1.5f&&maxWidth<420.dp
                if(stacked){
                    Column(Modifier.fillMaxWidth()){
                        Row(verticalAlignment=Alignment.CenterVertically){
                            SettingBadge(item.icon,item.tint);Spacer(Modifier.width(12.dp))
                            Text(item.label,Modifier.weight(1f),color=I.fg,fontSize=16.sp,fontWeight=FontWeight.Medium)
                            Glyph("next",I.sub,Modifier.size(14.dp))
                        }
                        Text(item.value,Modifier.fillMaxWidth().padding(start=42.dp,top=4.dp),color=I.sub,fontSize=13.sp,overflow=TextOverflow.Ellipsis,maxLines=3,style=TabularStyle)
                    }
                }else Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically){
                    SettingBadge(item.icon,item.tint);Spacer(Modifier.width(12.dp))
                    Text(item.label,Modifier.weight(1f),color=I.fg,fontSize=16.sp,fontWeight=FontWeight.Normal)
                    Text(item.value,Modifier.widthIn(max=150.dp),color=I.sub,fontSize=13.sp,maxLines=2,overflow=TextOverflow.Ellipsis,style=TabularStyle)
                    Spacer(Modifier.width(6.dp));Glyph("next",I.sub.copy(alpha=.7f),Modifier.size(14.dp))
                }
            }
            if(i<rows.lastIndex)HorizontalDivider(Modifier.padding(start=56.dp),color=I.line.copy(alpha=.48f))
        }}
    }
    Spacer(Modifier.height(16.dp))
}
private fun themeLabel(t:ThemeChoice)=when(t){ThemeChoice.SYSTEM->"跟随系统";ThemeChoice.DARK->"深色";ThemeChoice.LIGHT->"浅色"}
private fun glassLabel(t:GlassChoice)=if(t==GlassChoice.SAVER)"降低透明度" else "自动"

@OptIn(ExperimentalMaterial3Api::class)
@Composable internal fun LensSheet(
    sheet:Sheet,m:LensScreenState,src:Source,revision:Long,members:List<LensMember>,photo:LensPhoto?,
    query:String,reverse:Boolean,filter:Filter,applyFilter:(String,Boolean,Filter)->Unit,dismiss:()->Unit,submittedClose:()->Unit,send:(LensAction)->Unit,openLocal:()->Unit,onBurst:()->Unit={},onPick:(Boolean)->Unit={}
){
    val title=when(sheet){
        Sheet.CONNECTION->if(m.cameraFamily==CameraFamily.INSTA_ACE_PRO)"素材来源" else "相机连接"; Sheet.FILTER->"查找素材";Sheet.TASKS->"传输任务";Sheet.SHARE->"交给其他应用"
        Sheet.DELETE->if(src==Source.CAMERA)"删除演示素材" else "移到系统回收站";Sheet.MEMBERS->"保存原件"
        Sheet.INFO->"文件信息";Sheet.PRESETS->"提示词预设";Sheet.THEME->"外观";Sheet.GLASS->"悬浮控件"
        Sheet.DEFAULT_APP->"默认接收应用";Sheet.CACHE->"缓存管理";Sheet.DENSITY->"网格密度";Sheet.DESTINATION->"保存位置"
    }
    var confirmAceWifi by remember(sheet,m.cameraFamily) { mutableStateOf(false) }
    val st=rememberModalBottomSheetState(skipPartiallyExpanded=true)
    ModalBottomSheet(onDismissRequest=dismiss,sheetState=st,containerColor=I.panel,contentColor=I.fg,shape=RoundedCornerShape(topStart=28.dp,topEnd=28.dp)){
        FollowThemeSystemBars(I.dark||photo!=null)
        Column(Modifier.fillMaxWidth().imePadding().verticalScroll(rememberScrollState()).padding(start=20.dp,end=20.dp,bottom=28.dp),verticalArrangement=Arrangement.spacedBy(12.dp)){
            Row(verticalAlignment=Alignment.CenterVertically){
                Column(Modifier.weight(1f)){Text(title,color=I.fg,fontSize=24.sp,fontWeight=FontWeight.Bold)}
                Box(Modifier.size(34.dp).clip(CircleShape).background(I.line.copy(alpha=.35f)).clickable(role=Role.Button,onClick=dismiss),contentAlignment=Alignment.Center){
                    Glyph("close",I.fg,Modifier.size(16.dp))
                }
            }
            when(sheet){
                Sheet.CONNECTION->{
                    if(m.cameraFamily==CameraFamily.INSTA_ACE_PRO){
                        Text(m.cameraFamily.title,color=I.fg,fontWeight=FontWeight.Bold)
                        m.aceFolderLabel?.let{Body("当前文件夹 · "+it)}
                        if(m.connection.detail.isNotBlank())Body(m.connection.detail)
                        if(m.sourceReadable()||m.connection.busy) {
                            if(m.aceWireless())Body("已建立只读无线连接。")
                            if(m.connection.busy)Act("停止读取或连接",{send(LensAction.Disconnect);dismiss()},modifier=Modifier.fillMaxWidth())
                            else {
                                Act(if(m.aceWireless())"重新连接" else "刷新当前来源",{send(LensAction.Refresh);dismiss()},primary=true,modifier=Modifier.fillMaxWidth())
                                Act("关闭当前来源",{send(LensAction.Disconnect);dismiss()},modifier=Modifier.fillMaxWidth())
                            }
                            Body(if(m.aceWireless())"重新连接时会核对机身身份和授权。" else "切换来源前请关闭当前来源。")
                        }else{
                            if(m.aceSdkAvailable){
                                Body("先连接相机 Wi-Fi，并在机身确认授权。首次使用需同意影石 SDK 隐私说明；不同意仍可读取素材文件夹。")
                                Act("发起无线连接",{confirmAceWifi=true},enabled=m.aceMayConnectWifi(),primary=true,modifier=Modifier.fillMaxWidth())
                            }else Body("Wi-Fi 直连不可用：此构建未接入获授权的影石 SDK。")
                            Act("选择素材文件夹",{send(LensAction.PickAceDirectory);dismiss()},primary=!m.aceSdkAvailable,modifier=Modifier.fillMaxWidth())
                            Body("可选手机或读卡器中的拍摄目录。")
                        }
                        if(m.aceRemembered)TextButton(onClick={send(LensAction.ForgetAce)},enabled=!m.connection.busy){
                            Text("忘记相机并关闭自动连接")
                        }
                    }else{
                    Row(verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(8.dp)){
                        StatusDot(if(m.connection.online)I.safe else if(m.connection.busy)Color(0xffff9f0a) else I.sub)
                        Text(m.connection.name+" · "+m.connection.status,color=I.fg,fontWeight=FontWeight.SemiBold,fontSize=16.sp)
                    }
                    if(m.connection.detail.isNotBlank())Body(m.connection.detail)
                    var address by remember{mutableStateOf("")}
                    if(m.connection.online||m.connection.busy){Act(if(m.connection.busy)"停止连接" else "断开连接",{send(LensAction.Disconnect);dismiss()},modifier=Modifier.fillMaxWidth())}
                    else {
                        if(m.connection.wifiEnabled||m.connection.wifiAlbumEnabled){
                            var help by remember{mutableStateOf(false)}
                            OutlinedTextField(address,{address=it},label={Text("相机屏幕显示的地址")},singleLine=true,modifier=Modifier.fillMaxWidth(),shape=RoundedCornerShape(14.dp))
                            m.settings.lastCameraAddress?.takeIf{it.isNotBlank()}?.let{last->TextButton(onClick={address=last}){Text("使用最近地址 · "+last)}}
                            if(m.connection.wifiAlbumEnabled)Act("打开无线只读相册",{send(LensAction.Connect(ConnectMethod.WIFI_READ_ONLY,address.trim()));dismiss()},address.isNotBlank(),primary=true,modifier=Modifier.fillMaxWidth())
                            TextButton(onClick={help=!help}){Text(if(help)"收起连接帮助" else "连接帮助")}
                            if(help){Body("诊断只读取机身提供的信息，不会自动配对或下载照片。");Act("诊断机身地址",{send(LensAction.Connect(ConnectMethod.WIFI_DIAGNOSTIC,address.trim()));dismiss()},m.connection.wifiEnabled&&address.isNotBlank(),modifier=Modifier.fillMaxWidth())}
                        }
                        Act("选择素材文件夹",{send(LensAction.OpenDirectorySource);dismiss()},primary=!m.connection.wifiAlbumEnabled,modifier=Modifier.fillMaxWidth())
                        Act("连接 USB 相机",{send(LensAction.ConnectUsbSource);dismiss()},m.connection.usbEnabled,modifier=Modifier.fillMaxWidth())
                        if(!m.connection.usbEnabled)Body("USB 连接当前不可用。")
                        if(m.demoAvailable){Act("打开演示图库",{send(LensAction.Connect(ConnectMethod.DEMO));dismiss()},modifier=Modifier.fillMaxWidth());Body("演示数据不会访问相机或 SD 卡。")}
                    }
                    if(m.connection.online)Act("刷新相机目录",{send(LensAction.Refresh);dismiss()},primary=true,modifier=Modifier.fillMaxWidth())
                    }
                }
                Sheet.FILTER->{
                    var q by remember{mutableStateOf(query)};var r by remember{mutableStateOf(reverse)};var f by remember{mutableStateOf(filter)}
                    OutlinedTextField(q,{q=it},label={Text("文件名或日期")},singleLine=true,modifier=Modifier.fillMaxWidth(),shape=RoundedCornerShape(14.dp))
                    SegmentedPillBar(listOf(false to "最新在前",true to "最早在前"),r,{r=it},Modifier.fillMaxWidth())
                    Micro("素材类别")
                    availableFilters(src,m.cameraFamily).chunked(3).forEach{row->Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(6.dp)){row.forEach{choice->Box(Modifier.weight(1f)){Chip(filterTitle(choice),choice==f){f=choice}}}}}
                    Act("应用筛选",{applyFilter(q,r,f);dismiss()},primary=true,modifier=Modifier.fillMaxWidth())
                }
                Sheet.TASKS->{
                    if(m.transfers.isEmpty())Body("没有传输任务。")
                    var page by remember{mutableIntStateOf(0)}
                    m.transfers.drop(page*20).take(20).forEach{j->
                        SolidPanel(Modifier.fillMaxWidth(),14){
                            Column(Modifier.padding(12.dp),verticalArrangement=Arrangement.spacedBy(4.dp)){
                                Text(j.title,color=I.fg,fontWeight=FontWeight.SemiBold,fontSize=14.sp)
                                Body(listOfNotNull(j.status,transferProgress(j),SizeText(j.bytes),j.rate,j.eta).joinToString(" · "))
                                Row(horizontalArrangement=Arrangement.spacedBy(6.dp)){
                                    if(j.canCancel)Chip("取消",false){send(LensAction.TransferCommand(j.id,false))}
                                    if(j.canRetry)Chip("重试",false){send(LensAction.TransferCommand(j.id,true))}
                                    if(j.canReconcile)Chip("核对保存结果",true){send(LensAction.ReconcileTransfers)}
                                }
                            }
                        }
                    }
                    Pages(page,m.transfers.size,20){page=it}
                    if(m.transfers.any{it.canReconcile}&&!m.transfers.any{it.canCancel}&&!m.connection.busy){
                        HorizontalDivider(color=I.line)
                        Act("清理已确认未发布的私有暂存",{send(LensAction.DiscardInterruptedPrivateStages)},modifier=Modifier.fillMaxWidth())
                        Body("不会删除相机、本地原件或可能已发布的文件。需再次确认。")
                    }
                }
                Sheet.INFO->{
                    if(photo!=null){
                        LaunchedEffect(src,photo.id){send(LensAction.LoadInfo(src,photo.id))}
                        SolidPanel(Modifier.fillMaxWidth(),16){
                            Column(Modifier.padding(14.dp),verticalArrangement=Arrangement.spacedBy(4.dp)){
                                Text(photo.name,color=I.fg,fontWeight=FontWeight.SemiBold,fontSize=16.sp)
                                Row(horizontalArrangement=Arrangement.spacedBy(6.dp),verticalAlignment=Alignment.CenterVertically){
                                    Text(photo.previewLabel,Modifier.clip(CircleShape).background(I.accent.copy(alpha=.15f)).padding(horizontal=10.dp,vertical=3.dp),color=I.accent,fontSize=12.sp,fontWeight=FontWeight.Medium)
                                    Text(sizeSummary(photo.members),color=I.sub,fontSize=12.sp,style=TabularStyle)
                                }
                            }
                        }
                        if(photo.info.isNotEmpty()){
                            photo.info.chunked(2).forEach{pair->
                                Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(8.dp)){
                                    pair.forEach{(k,v)->
                                        Box(Modifier.weight(1f).clip(RoundedCornerShape(14.dp)).background(I.bg).padding(horizontal=12.dp,vertical=10.dp)){
                                            Column{
                                                Text(k,color=I.sub,fontSize=11.sp,maxLines=1,overflow=TextOverflow.Ellipsis)
                                                Spacer(Modifier.height(2.dp))
                                                Text(v,color=I.fg,fontSize=13.sp,fontWeight=FontWeight.Medium,style=TabularStyle,maxLines=2,overflow=TextOverflow.Ellipsis)
                                            }
                                        }
                                    }
                                    if(pair.size==1)Spacer(Modifier.weight(1f))
                                }
                            }
                        }
                        if(src==Source.LOCAL && !photo.isVideo && photo.origin==LocalOrigin.DERIVATIVE) LinkOriginal(m,photo,send,dismiss)
                        val candidate=(if(src==Source.LOCAL)m.local else m.camera).flatMap{it.members}.firstOrNull{it.id==photo.pairCandidateId}
                        val first=photo.members.singleOrNull()
                        var confirmPair by remember(photo.id){mutableStateOf(false)}
                        if(first!=null&&candidate!=null&&first.readable&&candidate.readable){
                            Body("可能为一组："+candidate.name+"。请确认同一次拍摄，不会自动配对。")
                            Act("确认配对",{confirmPair=true},modifier=Modifier.fillMaxWidth())
                            if(confirmPair)AlertDialog(onDismissRequest={confirmPair=false},title={Text("确认同次拍摄？")},text={Text(first.name+" 与 "+candidate.name+"。仅建立成员关系，不移动或覆盖原件。")},dismissButton={TextButton(onClick={confirmPair=false}){Text("取消")}},confirmButton={TextButton(onClick={send(LensAction.ConfirmPair(first.id,candidate.id));confirmPair=false;dismiss()}){Text("确认配对")}})
                        }
                        if(photo.members.size>1)Act("拆分配对",{send(LensAction.SplitPair(photo.members.first().id));dismiss()},modifier=Modifier.fillMaxWidth())
                        if(src==Source.LOCAL){
                            val n=photo.members.count{it.id in m.pickCollectionIds}
                            Body("待挑选 · $n / ${photo.members.size} 个原件")
                            if(n<photo.members.size)Act("加入待挑选",{onPick(true)},modifier=Modifier.fillMaxWidth())
                            if(n>0)Act("移出待挑选",{onPick(false);dismiss()},modifier=Modifier.fillMaxWidth())
                        }
                        var burstRequested by remember(src,photo.id){mutableStateOf(false)}
                        if(photo.members.any{it.format==Format.JPEG&&it.readable}){
                            Act(if(burstRequested&&m.burstLoading&&m.burstSource==src)"查找中…" else "查找连拍候选",{burstRequested=true;send(LensAction.FindBurstCandidates(src,photo.id))},enabled=!(burstRequested&&m.burstLoading&&m.burstSource==src),modifier=Modifier.fillMaxWidth())
                        }
                        if(burstRequested&&m.burstSource==src){
                            if(m.burstLoading)Body("仅检查可信拍摄时间与来源，不自动选择。")
                            else{
                                m.burstMessage?.let{Body(it)}
                                val candidateIds=if(photo.members.any{it.id in m.burstCandidateIds})m.burstCandidateIds else emptySet()
                                if(candidateIds.size>1)Act("查看候选图库 · ${candidateIds.size} 个原件",onBurst,primary=true,modifier=Modifier.fillMaxWidth())
                            }
                        }
                        Micro("物理原件与备份状态")
                        SolidPanel(Modifier.fillMaxWidth(),16){
                            Column{
                                photo.members.forEachIndexed{idx,member->
                                    val statusText=if(member.verifiedBackup)"备份已核验" else if(member.saved)"已保存，未独立核验" else if(member.possibleSaved)"可能已保存，需核验" else "未核验备份"
                                    val statusColor=if(member.verifiedBackup)I.safe else if(member.saved)I.accent else I.sub
                                    Row(Modifier.fillMaxWidth().padding(horizontal=14.dp,vertical=10.dp),verticalAlignment=Alignment.CenterVertically){
                                        Column(Modifier.weight(1f)){
                                            Text(member.name,color=I.fg,fontSize=14.sp,fontWeight=FontWeight.Medium,maxLines=1,overflow=TextOverflow.Ellipsis)
                                            Text(SizeText(member.bytes),color=I.sub,fontSize=12.sp,style=TabularStyle)
                                        }
                                        Text(statusText,color=statusColor,fontSize=12.sp,fontWeight=FontWeight.Medium)
                                    }
                                    if(idx<photo.members.lastIndex)HorizontalDivider(Modifier.padding(start=14.dp),color=I.line.copy(alpha=.45f))
                                }
                            }
                        }
                    }
                }
                Sheet.THEME-> ThemeChoice.values().forEach{Act(themeLabel(it),{send(LensAction.Theme(it));dismiss()},primary=m.settings.theme==it,modifier=Modifier.fillMaxWidth())}
                Sheet.GLASS->{
                    Body("自动在省电、高温或内存压力时降低装饰，不改变照片画质。")
                    listOf(GlassChoice.AUTO,GlassChoice.SAVER).forEach{Act(glassLabel(it),{send(LensAction.Glass(it));dismiss()},primary=glassLabel(m.settings.glass)==glassLabel(it),modifier=Modifier.fillMaxWidth())}
                }
                Sheet.DENSITY->{
                    var columns by remember{mutableIntStateOf(m.settings.columns)}
                    Body("选择照片网格密度；窄屏和大字号会自动减少列数。")
                    SolidPanel(Modifier.fillMaxWidth(),16){
                        Column(Modifier.padding(10.dp)){repeat(2){Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(3.dp)){repeat(columns){Box(Modifier.weight(1f).aspectRatio(1f).clip(RoundedCornerShape(4.dp)).background(I.accent.copy(alpha=.22f)))}};Spacer(Modifier.height(3.dp))}}
                    }
                    SegmentedPillBar((2..6).map{it to "${it}列"},columns,{columns=it},Modifier.fillMaxWidth())
                    Act("应用 ${columns} 列",{send(LensAction.Columns(columns));dismiss()},primary=true,modifier=Modifier.fillMaxWidth())
                }
                Sheet.DESTINATION->{
                    Body("当前保存到 · "+m.settings.destination)
                    Act("选择文件夹",{send(LensAction.ChooseDirectory);dismiss()},primary=true,modifier=Modifier.fillMaxWidth())
                    Act("恢复默认相册",{send(LensAction.RestoreDefaultDestination);dismiss()},modifier=Modifier.fillMaxWidth())
                    Body("仅改变新文件的保存位置，不移动旧文件。图片和视频分别保存到系统允许的对应位置。")
                    HorizontalDivider();Body("历史素材目录")
                    Act("恢复历史目录读取授权",{send(LensAction.RepairDirectoryAccess);dismiss()},modifier=Modifier.fillMaxWidth())
                    Act("管理旧目录授权",{send(LensAction.ManageHistoricalDirectories);dismiss()},modifier=Modifier.fillMaxWidth())
                    Body("恢复读取不会更改新文件的保存目标。释放授权不会删除文件。")
                }
                Sheet.DEFAULT_APP->{
                    Act("系统分享",{send(LensAction.SetDefaultTarget(null));dismiss()},primary=m.settings.shareTarget==null,modifier=Modifier.fillMaxWidth())
                    m.shareApps.forEach{a->Act(a.title,{send(LensAction.SetDefaultTarget(a.id));dismiss()},primary=m.settings.shareTarget==a.id,modifier=Modifier.fillMaxWidth())}
                    Body("仅列出系统可查询的接收应用。能启动不等于已接收附件。")
                }
                Sheet.PRESETS->{
                    var list by remember{mutableStateOf(m.settings.presets.distinct())}
                    var default by remember{mutableStateOf(m.settings.preset)}
                    var draft by remember{mutableStateOf("")}
                    var editing by remember{mutableIntStateOf(-1)}
                    if(list.isEmpty())Body("暂无预设。可输入你希望附带的修图说明。")
                    list.forEachIndexed{idx,p->
                        SolidPanel(Modifier.fillMaxWidth(),14){
                            Column(Modifier.padding(12.dp)){
                                Text(p,color=I.fg,fontSize=14.sp)
                                Row(Modifier.horizontalScroll(rememberScrollState())){
                                    Chip(if(default==p)"默认" else "设为默认",default==p){default=if(default==p)"" else p}
                                    Chip("编辑",editing==idx){draft=p;editing=idx}
                                    if(idx>0)Chip("上移",false){list=list.toMutableList().apply{removeAt(idx);add(idx-1,p)};editing=-1;draft=""}
                                    Chip("移除",false){list=list.filterIndexed{i,_->i!=idx};if(default==p)default="";editing=-1;draft=""}
                                }
                            }
                        }
                    }
                    OutlinedTextField(draft,{draft=it.take(1200)},label={Text("修图说明")},modifier=Modifier.fillMaxWidth(),shape=RoundedCornerShape(14.dp))
                    Act(if(editing>=0)"应用修改" else "新增预设",{
                        val p=draft.trim()
                        if(editing in list.indices){val old=list[editing];list=list.toMutableList().apply{set(editing,p)}.distinct();if(default==old)default=p}
                        else list=(list+p).distinct()
                        editing=-1;draft=""
                    },draft.isNotBlank() && (editing>=0 || list.size<20),modifier=Modifier.fillMaxWidth())
                    Act("保存预设",{send(LensAction.PresetList(list,default));dismiss()},primary=true,modifier=Modifier.fillMaxWidth())
                }
                Sheet.CACHE->{
                    Body(m.cacheStatus?:"图像预览有独立缓存，不包括正式下载的原图。")
                    Act("清除可清理的预览缓存",{LensBitmaps.clear();send(LensAction.ClearCache);dismiss()},modifier=Modifier.fillMaxWidth())
                }
                Sheet.DELETE,Sheet.MEMBERS,Sheet.SHARE-> MemberOps(sheet,m,src,revision,members,dismiss,submittedClose,send,openLocal)
            }
        }
    }
    if(confirmAceWifi) {
        AlertDialog(
            onDismissRequest={confirmAceWifi=false},
            title={Text("允许无线只读连接？")},
            text={Text("请仅使用相机热点，其他设备可能看到传输内容。记住后将用机身指纹替换上次记录，手机连上相机热点时，回到相机页会自动核对机身和授权。不保存 Wi-Fi 密码。")},
            dismissButton={
                TextButton(onClick={confirmAceWifi=false}){Text("取消")}
                TextButton(onClick={
                    confirmAceWifi=false
                    if(m.aceMayConnectWifi()){send(LensAction.ConnectAceWifi(false));dismiss()}
                },enabled=m.aceMayConnectWifi()){Text("仅本次允许")}
            },
            confirmButton={TextButton(onClick={
                confirmAceWifi=false
                if(m.aceMayConnectWifi()){send(LensAction.ConnectAceWifi(true));dismiss()}
            },enabled=m.aceMayConnectWifi()){Text("记住并连接")}}
        )
    }

}
@Composable private fun Body(t:String)=Text(t,color=I.sub,fontSize=14.sp,lineHeight=20.sp,style=TabularStyle)
@Composable private fun Pages(page:Int,count:Int,per:Int,go:(Int)->Unit){if(count>per)Row(verticalAlignment=Alignment.CenterVertically){
    Act("上一页",{go(page-1)},page>0);Text("  "+(page+1)+"/"+((count+per-1)/per)+"  ",color=I.sub,style=TabularStyle);Act("下一页",{go(page+1)},(page+1)*per<count)
}}
@Composable private fun MemberOps(sheet:Sheet,m:LensScreenState,src:Source,revision:Long,members:List<LensMember>,dismiss:()->Unit,submittedClose:()->Unit,send:(LensAction)->Unit,openLocal:()->Unit){
    val ids=remember(members){members.map{it.id}.toSet()}
    var selected by remember(sheet,src){mutableStateOf(if(sheet==Sheet.SHARE && members.any{it.format==Format.JPEG})members.filter{it.format==Format.JPEG || it.format==Format.VIDEO}.map{it.id}.toSet() else ids)}
    var page by remember{mutableIntStateOf(0)}
    var showFiles by remember(sheet,src){mutableStateOf(sheet==Sheet.DELETE)}
    var showPrompt by remember{mutableStateOf(false)}
    var ack by remember{mutableStateOf(false)}
    var submitted by remember{mutableStateOf(false)}
    var requested by remember{mutableStateOf(false)}
    var target by remember{mutableStateOf(m.settings.shareTarget)}
    val clipboard=androidx.compose.ui.platform.LocalClipboardManager.current
    var prompt by remember(target){mutableStateOf(initialSharePrompt(target,m.settings))}
    val review=m.deleteReview?.takeIf{sheet==Sheet.DELETE && it.source==src && requested}
    val chosen=members.filter{it.id in selected}
    LaunchedEffect(ids){selected=selected.intersect(ids);page=0}
    val chosenIds=chosen.map{it.id}
    val targetKey=shareTargetKey(src,chosenIds)
    var privacyCopy by remember(targetKey){mutableStateOf(false)}
    val privacyEligible=canMakePrivacyCopies(m.jpegPrivacyReady,chosen)
    val matchingTargets=m.shareTargetKey==targetKey&&!m.shareTargetLoading
    val canPrepareShare=chosen.size in 1..MAX_SHARE_FILES&&chosen.all{it.readable}
    LaunchedEffect(sheet,targetKey,canPrepareShare){if(sheet==Sheet.SHARE&&canPrepareShare&&!m.shareNeedsLocalOriginal(src,chosen))send(LensAction.QueryShareTargets(src,chosenIds))}
    val allowedTarget=target==null || (matchingTargets&&m.shareApps.any{it.id==target})
    if(submitted && m.deleteReview==null)LaunchedEffect(Unit){submittedClose()}
    Text("${chosen.size} 个文件 · "+sizeSummary(chosen),fontSize=15.sp,color=I.sub,fontWeight=FontWeight.Medium,style=TabularStyle)
    if(sheet==Sheet.MEMBERS){
        val scopes=(listOf("全部原件" to members)+listOf(Format.JPEG to "仅 JPEG",Format.RAW to "仅 RAW",Format.VIDEO to "仅视频").mapNotNull{(fmt,label)->members.filter{it.format==fmt}.takeIf{it.isNotEmpty()}?.let{label to it}}).distinctBy{it.second.map{m->m.id}.toSet()}
        if(scopes.size>1)Column(verticalArrangement=Arrangement.spacedBy(8.dp)){
            scopes.forEach{(label,files)->
                val exact=files.map{it.id}.toSet();val active=selected==exact
                Row(
                    Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(16.dp))
                        .background(if(active)I.accent.copy(alpha=if(I.dark).22f else .14f) else I.bg)
                        .border(if(active)1.dp else 0.5.dp,if(active)I.accent.copy(alpha=.55f) else I.line.copy(alpha=.45f),RoundedCornerShape(16.dp))
                        .semantics{this.selected=active}
                        .clickable(role=Role.RadioButton){selected=exact}
                        .padding(horizontal=16.dp)
                        .heightIn(min=54.dp),
                    verticalAlignment=Alignment.CenterVertically
                ){
                    Text(label,Modifier.weight(1f),color=I.fg,fontSize=16.sp,fontWeight=if(active)FontWeight.SemiBold else FontWeight.Normal)
                    Text(sizeSummary(files),color=if(active)I.fg else I.sub,fontSize=14.sp,style=TabularStyle)
                    Spacer(Modifier.width(10.dp))
                    Box(Modifier.size(22.dp),contentAlignment=Alignment.Center){
                        if(active) Glyph("check",I.accent,Modifier.size(18.dp))
                    }
                }
            }
        }
    }
    if(sheet==Sheet.DELETE)Body(if(src==Source.CAMERA)"仅模拟数据允许删除；真实相机只读。" else "仅处理勾选的实际文件，最终由系统复核。")
    else if(members.any{it.format==Format.VIDEO})Body("保存原件，不转码；代理文件不会替代原件。")
    if(sheet==Sheet.SHARE&&members.any{it.format==Format.RAW&&it.id !in selected})Body("另有 "+members.count{it.format==Format.RAW&&it.id !in selected}+" 个 RAW 未包含。")
    if(review==null){
        if(sheet!=Sheet.DELETE){Row(Modifier.fillMaxWidth().heightIn(min=48.dp).clickable{showFiles=!showFiles},verticalAlignment=Alignment.CenterVertically){Text("已选 "+chosen.size+" / "+members.size+" 个原件",Modifier.weight(1f),color=I.fg,fontWeight=FontWeight.Medium,style=TabularStyle);Text(if(showFiles)"收起" else "查看文件",color=I.accent,fontSize=14.sp);Spacer(Modifier.width(4.dp));Glyph("down",I.sub,Modifier.size(16.dp))}}
        if(showFiles){
        if(sheet!=Sheet.MEMBERS)Row(Modifier.horizontalScroll(rememberScrollState())){
            Chip("全部 "+members.size,selected==ids){selected=ids}
            listOf(Format.JPEG to "仅 JPEG",Format.RAW to "仅 RAW",Format.VIDEO to "仅视频").forEach{(fmt,label)->if(members.any{it.format==fmt})Chip(label,chosen.isNotEmpty()&&chosen.all{it.format==fmt}){selected=members.filter{it.format==fmt}.map{it.id}.toSet()}}
        }
        members.drop(page*5).take(5).forEach{p->
            Row(Modifier.fillMaxWidth().clickable(role=Role.Checkbox){selected=if(p.id in selected)selected-p.id else selected+p.id}.heightIn(min=48.dp),verticalAlignment=Alignment.CenterVertically){
                Checkbox(checked=p.id in selected,onCheckedChange=null);Spacer(Modifier.width(8.dp));Column{Text(p.name,color=I.fg,fontSize=14.sp);Body(SizeText(p.bytes)+(if(p.verifiedBackup)" · 已核验备份" else if(!p.readable)" · "+(availabilityLabel(listOf(p))?:"不可读") else ""))}
            }
        };Pages(page,members.size,5){page=it}
        }
    }
    when(sheet){
        Sheet.MEMBERS->{
            HorizontalDivider(color=I.line.copy(alpha=.55f))
            Row(Modifier.fillMaxWidth().padding(vertical=2.dp),verticalAlignment=Alignment.CenterVertically){
                Body("保存到");Spacer(Modifier.weight(1f))
                Text(destinationSummary(m.settings.destination),color=I.fg,fontWeight=FontWeight.SemiBold,fontSize=15.sp)
            }
            Body("保存期间，请保持光影流在前台。")
            if(chosen.size>MAX_SAVE_FILES)Body("一次最多保存 $MAX_SAVE_FILES 个文件，请减少选择或分批。")
            if(chosen.any{!it.readable})Body("部分原件暂不可读，请核对授权或文件状态。")
            Act("保存 ${chosen.size} 个文件 · "+sizeSummary(chosen),{send(LensAction.Download(chosenIds));dismiss()},chosen.size in 1..MAX_SAVE_FILES&&chosen.all{it.readable}&&m.sourceReadable(),primary=true,modifier=Modifier.fillMaxWidth())
        }
        Sheet.SHARE->{
            if(m.shareNeedsLocalOriginal(src,chosen)){
                val missing=originalsToSave(chosen)
                if(missing.isEmpty()){
                    Body("原件已保存，不需要再次下载。请到本地相册分享。")
                    Act("前往本地相册",{dismiss();openLocal()},primary=true,modifier=Modifier.fillMaxWidth())
                }else{
                    Body(if(missing.size==chosen.size)"请先保存相机原件，再从本地相册分享。" else "已有 "+(chosen.size-missing.size)+" 个原件保存。仅下载其余 "+missing.size+" 个。")
                    Act("下载 "+missing.size+" 个未保存原件",{send(LensAction.Download(missing.map{it.id}));dismiss()},m.sourceReadable()&&missing.size in 1..MAX_SAVE_FILES&&missing.all{it.readable},primary=true,modifier=Modifier.fillMaxWidth())
                    if(missing.size<chosen.size)Act("前往本地相册",{dismiss();openLocal()},modifier=Modifier.fillMaxWidth())
                }
            }else{
            Body(when{src==Source.LOCAL->"原片不修改、不转码。Android 可能隐去定位，接收字节或有差异；仅临时只读授权。";m.cameraFamily==CameraFamily.INSTA_ACE_PRO&&m.aceFolderLabel!=null->"只向你选择的应用临时授权读取所选文件。";else->"先确认文件已保存到手机，再交给接收应用仅读。相机 Wi-Fi 可能没有互联网；不会自动切网，是否发送由你决定。"})
            if(chosen.size>MAX_SHARE_FILES)Body("一次最多分享 $MAX_SHARE_FILES 个文件，请减少选择或分批。")
            Row(Modifier.horizontalScroll(rememberScrollState())){Chip("系统分享",target==null){target=null};if(matchingTargets)m.shareApps.forEach{a->Chip(a.title,target==a.id){target=a.id}}}
            if(m.shareTargetLoading)Body("正在查找支持这组文件的应用…")
            if(target!=null&&!allowedTarget&&!m.shareTargetLoading)Body("已选接收应用无法接收或尚未确认这组文件。请选择系统分享或其他可用应用。")
            Row(Modifier.fillMaxWidth().heightIn(min=48.dp).clickable{showPrompt=!showPrompt},verticalAlignment=Alignment.CenterVertically){
                Column(Modifier.weight(1f)){Text("附加提示词",color=I.fg,fontSize=15.sp);Text(if(prompt.isBlank())"不附加" else prompt.take(60)+(if(prompt.length>60)"…" else ""),color=I.sub,fontSize=12.sp)}
                if(prompt.isNotBlank())TextButton(onClick={prompt=""}){Text("清除")}
                Text(if(showPrompt)"收起" else "编辑",color=I.accent)
            }
            if(showPrompt){
            Row(Modifier.horizontalScroll(rememberScrollState())){Chip("不附文字",prompt.isBlank()){prompt=""};if(m.settings.preset.isNotBlank())Chip("使用默认预设",prompt==m.settings.preset){prompt=m.settings.preset};m.settings.presets.filter{it!=m.settings.preset}.forEach{p->Chip(p.take(13),prompt==p){prompt=p}}}
            OutlinedTextField(prompt,{prompt=it.take(1200)},label={Text("附加提示词（接收方可能忽略）")},modifier=Modifier.fillMaxWidth(),shape=RoundedCornerShape(14.dp))
            target?.let { packageName -> Row(Modifier.horizontalScroll(rememberScrollState()),horizontalArrangement=Arrangement.spacedBy(8.dp)) {
                if(prompt.isNotBlank()) Act("设为该应用默认",{send(LensAction.SetTargetPrompt(packageName,prompt.trim()))})
                if(packageName in m.settings.promptByApp) Act("清除该应用默认",{send(LensAction.SetTargetPrompt(packageName,null));prompt=""})
            }}
            if(prompt.isNotBlank()) Act("复制提示词",{clipboard.setText(androidx.compose.ui.text.AnnotatedString(prompt))},modifier=Modifier.fillMaxWidth())
            }
            if(privacyCopy||(m.jpegPrivacyReady && chosen.isNotEmpty() && chosen.all{it.format==Format.JPEG})){
                Row(Modifier.fillMaxWidth().heightIn(min=48.dp).clickable(enabled=privacyEligible||privacyCopy,role=Role.Checkbox){privacyCopy=!privacyCopy},verticalAlignment=Alignment.CenterVertically){
                    Checkbox(checked=privacyCopy,onCheckedChange=null,enabled=privacyEligible||privacyCopy)
                    Spacer(Modifier.width(8.dp));Column(Modifier.weight(1f)){Text("清理 JPEG 元数据副本",color=I.fg,fontSize=15.sp);Body(if(privacyEligible)"移除 EXIF 定位、XMP/IPTC，不改原片。画面及保留色彩配置仍可能含线索；失败不发送。" else if(privacyCopy)"资格已变化，请重新选择或取消清理。不会改发原图。" else "每个 JPEG 必须可读取、大小已知且不超过 64 MB。")}
                }
            }
            Act("准备并分享 "+chosen.size+" 个文件",{send(LensAction.Share(src,chosen.map{it.id},target,prompt.trim().takeIf{it.isNotEmpty()},stripExifGps=privacyCopy));dismiss()},canPrepareShare&&allowedTarget&&sharePrivacyCanSubmit(privacyCopy,privacyEligible)&& !m.shareNeedsLocalOriginal(src,chosen),primary=true,modifier=Modifier.fillMaxWidth())
            }
        }
        Sheet.DELETE->if(review==null){
            val allow=chosen.isNotEmpty()&&chosen.all{it.readable && it.deleteAllowed && (src==Source.LOCAL || it.protected==false)} && (src==Source.LOCAL || m.connection.online)
            if(!allow)Body("当前选项未具备安全删除条件。身份、保护状态或设备能力未知时保持只读。")
            Act("复核 "+chosen.size+" 个文件",{requested=true;send(LensAction.ReviewDelete(src,chosen.map{it.id},revision))},allow,modifier=Modifier.fillMaxWidth())
        }else{
            Text(review.label,color=I.fg,fontWeight=FontWeight.Bold)
            Body(review.items.take(10).joinToString("、"){it.name}+(if(review.items.size>10)" 等 "+review.items.size+" 个文件" else ""))
            Body("已独立核验备份 "+review.items.count{it.verifiedBackup}+" / "+review.items.size)
            if(review.reason.isNotEmpty())Body(review.reason)
            if(src==Source.CAMERA && review.items.any{!it.verifiedBackup}){
                Row(Modifier.fillMaxWidth().clickable(role=Role.Checkbox){ack=!ack}.heightIn(min=48.dp),verticalAlignment=Alignment.CenterVertically){Checkbox(ack,null);Spacer(Modifier.width(8.dp));Text("我了解部分文件没有已核验的原图备份。",color=I.danger)}
            }
            Act("取消",dismiss,modifier=Modifier.fillMaxWidth())
            Act((if(src==Source.CAMERA)"删除演示文件 " else "移到系统回收站 ")+review.items.size+" 个文件",{
                if(!submitted && review.canSubmit(selected,ack)){submitted=true;send(LensAction.ConfirmDelete(review.token))}
            },!submitted && review.canSubmit(selected,ack),danger=true,modifier=Modifier.fillMaxWidth())
        }
        else->Unit
    }
}

/** Relation-only operation: both sides are explicit library member IDs; no file overwrite. */
@Composable private fun LinkOriginal(m:LensScreenState,result:LensPhoto,send:(LensAction)->Unit,dismiss:()->Unit){
    var active by remember(result.id){mutableStateOf(false)}
    if(!active){Act("关联这张处理结果的原图",{active=true},modifier=Modifier.fillMaxWidth());return}
    var out by remember(result.id){mutableStateOf(result.members.singleOrNull()?.id)}
    var original by remember(m.localRevision){mutableStateOf<String?>(null)}
    var q by remember{mutableStateOf("")};var page by remember(q){mutableIntStateOf(0)}
    val candidates=remember(m.local,result.id){m.local.asSequence().filter{it.id!=result.id && it.origin!=LocalOrigin.DERIVATIVE&&!it.isVideo}.flatMap{it.members.asSequence().filter{m->m.readable}}.distinctBy{it.id}.toList()}
    val resultMember=result.members.firstOrNull{it.id==out}
    val originalMember=candidates.firstOrNull{it.id==original}
    Body("只记录两张照片的对应关系，不移动、不覆盖任何文件。")
    if(result.members.size>1){Body("选择处理结果成员");result.members.forEach{v->Chip(v.name,out==v.id){out=v.id}}}
    OutlinedTextField(q,{q=it},label={Text("查找本地原图")},singleLine=true,modifier=Modifier.fillMaxWidth(),shape=RoundedCornerShape(14.dp))
    val hits=remember(candidates,q){candidates.filter{it.name.contains(q.trim(),true)}}
    if(hits.isEmpty())Body("没有可选原图。可先从本地相册导入原图。")
    hits.drop(page*10).take(10).forEach{v->Chip(v.name,original==v.id){original=v.id}}
    Pages(page,hits.size,10){page=it}
    if(originalMember!=null && resultMember!=null)Body("原图："+originalMember.name+" → 处理结果："+resultMember.name)
    Act("确认关联",{if(originalMember!=null && resultMember!=null && originalMember.id!=resultMember.id){send(LensAction.LinkDerivative(originalMember.id,resultMember.id));dismiss()}},originalMember!=null && resultMember!=null && originalMember.id!=resultMember.id,primary=true,modifier=Modifier.fillMaxWidth())
}
