package dev.lensflow.app.ui

/** Presentation contracts. IDs are opaque; display names are NEVER used to locate files. */
enum class ConnectMethod { USB, WIFI_DIAGNOSTIC, WIFI_READ_ONLY, DEMO }
enum class TransferPhase(val active:Boolean) { QUEUED(true), READING(true), SAVING(true), VERIFYING(true), DONE(false), CANCELLED(false), FAILED(false), NEEDS_RECONCILE(false) }
enum class CameraFamily(val title:String) { CANON_R50("EOS R50"), INSTA_ACE_PRO("Insta360 Ace Pro") }
enum class Source { CAMERA, LOCAL }
enum class ThemeChoice { SYSTEM, LIGHT, DARK }
enum class GlassChoice { AUTO, PREMIUM, BALANCED, SAVER }
enum class Tab { CAMERA, LOCAL, SETTINGS }
enum class Filter { ALL, PHOTOS, VIDEOS, RAW, JPEG, SAVED, UNSAVED, STARS, IMPORTS, RESULTS, DOWNLOADS, PICKS, BURST }
enum class LocalOrigin { CAMERA_DOWNLOAD, IMPORT, DERIVATIVE, UNKNOWN }
enum class Format { JPEG, RAW, OTHER, VIDEO }
enum class MediaAvailability { AVAILABLE,CHECKING,NEEDS_PERMISSION,CHANGED }
data class LensMember(
    val id:String, val name:String, val format:Format = Format.JPEG,
    val bytes:Long? = null, val saved:Boolean = false, val verifiedBackup:Boolean = false,
    val protected:Boolean? = null, val readable:Boolean = true, val deleteAllowed:Boolean = false, val availability:MediaAvailability=MediaAvailability.AVAILABLE,val possibleSaved:Boolean=false
)
data class LensPhoto(
    val id:String, val name:String, val members:List<LensMember>, val date:String = "日期未知",
    val previewUri:String? = null, val detailUri:String? = null, val previewLabel:String = "无预览",
    val favorite:Boolean = false, val info:List<Pair<String,String>> = emptyList(),
    val demoArt:Int? = null, val pixelWidth:Int? = null, val pixelHeight:Int? = null, val origin:LocalOrigin = LocalOrigin.UNKNOWN, val proxyAvailable:Boolean = false,val pairCandidateId:String?=null,val videoUri:String?=null
)
data class LensConnection(
    val name:String = "EOS R50", val status:String = "未连接", val online:Boolean = false,
    val busy:Boolean = false, val demo:Boolean = false, val detail:String = "",
    val wifiEnabled:Boolean = false, val usbEnabled:Boolean = false, val wifiAlbumEnabled:Boolean = false
)
data class LensTransfer(
    val id:String, val title:String, val status:String, val bytes:Long = 0, val total:Long? = null,
    val rate:String? = null, val eta:String? = null, val canCancel:Boolean = false, val canRetry:Boolean = false, val canReconcile:Boolean=false,
    val phase:TransferPhase=if(canReconcile)TransferPhase.NEEDS_RECONCILE else if(canCancel)TransferPhase.QUEUED else if(canRetry)TransferPhase.FAILED else TransferPhase.DONE
)
data class LensSettings(
    val filterOrder:List<String> = FilmLooks.ids, val hiddenFilters:Set<String> = emptySet(),
    val theme:ThemeChoice = ThemeChoice.SYSTEM, val glass:GlassChoice = GlassChoice.AUTO,
    val columns:Int = 3, val preset:String = "", val presets:List<String> = emptyList(),
    val destination:String = "Pictures/LensFlow", val shareTarget:String? = null, val lastCameraAddress:String? = null, val promptByApp:Map<String,String> = emptyMap()
)
data class ShareApp(val id:String,val title:String)
data class DeleteReview(
    val token:String, val source:Source, val items:List<LensMember>, val label:String,
    val allowed:Boolean, val reason:String = ""
)
data class LensPlayback(val uri:String,val name:String,val proxy:Boolean,val stream:android.media.MediaDataSource?=null)
data class LensSavedBatch(val batchId:String,val memberIds:Set<String>,val successCount:Int,val openOnArrival:Boolean=false,val isDerivative:Boolean=false)
data class LensScreenState(
    val camera:List<LensPhoto> = emptyList(), val local:List<LensPhoto> = emptyList(),
    val connection:LensConnection = LensConnection(), val transfers:List<LensTransfer> = emptyList(),
    val settings:LensSettings = LensSettings(), val deleteReview:DeleteReview? = null,
    val shareApps:List<ShareApp> = emptyList(), val status:String? = null,
    val cameraRevision:Long = 0, val localRevision:Long = 0, val cacheStatus:String? = null, val localLoading:Boolean = false, val demoAvailable:Boolean = false,
    val cameraFamily:CameraFamily = CameraFamily.CANON_R50, val aceHasMore:Boolean = false, val aceFolderLabel:String? = null, val playback:LensPlayback? = null, val aceSdkAvailable:Boolean = false, val aceRemembered:Boolean = false,
    val cameraEpoch:Long=0L,val lastSavedBatch:LensSavedBatch?=null,val shareTargetLoading:Boolean=false,val shareTargetKey:String?=null,val cameraPreviews:Map<String,String> = emptyMap(),val jpegPrivacyReady:Boolean=false,
    val pickCollectionIds:Set<String> = emptySet(),val burstCandidateIds:Set<String> = emptySet(),val burstSource:Source?=null,val burstMessage:String?=null,val burstLoading:Boolean=false,val connectionFailure:Boolean=false,val updatePanel:UpdatePanel?=null
)
sealed interface LensAction {
    data class ChooseCamera(val family:CameraFamily):LensAction
    object PickAceDirectory:LensAction
    object OpenDirectorySource:LensAction
    object ConnectUsbSource:LensAction
    data class ConnectAceWifi(val remember:Boolean):LensAction
    object ReconnectAce:LensAction
    object ForgetAce:LensAction
    data class AcePageVisible(val visible:Boolean):LensAction
    object MoreAce:LensAction
    data class PlayLocalVideo(val source:Source,val photoId:String,val preferProxy:Boolean,val cache:Boolean=false):LensAction
    object ClosePlayback:LensAction
    data class Connect(val method:ConnectMethod,val address:String?=null):LensAction
    object Disconnect:LensAction
    data class LoadInfo(val source:Source,val photoId:String):LensAction
    data class RequestDetail(val photoId:String):LensAction
    data class Thumbnail(val photoId:String):LensAction
    data class VisibleCameraPreviews(val photoIds:List<String>,val focusedPhotoId:String?=null):LensAction
    object Refresh:LensAction
    object ImportLocal:LensAction
    data class ValidateLocalVisibility(val memberIds:List<String>):LensAction
    data class Open(val source:Source,val photoId:String):LensAction
    data class SetTargetPrompt(val packageName:String,val prompt:String?):LensAction
    data class LinkDerivative(val originalMemberId:String,val derivativeMemberId:String):LensAction
    data class ConfirmPair(val firstMemberId:String,val secondMemberId:String):LensAction
    data class SplitPair(val memberId:String):LensAction
    data class Favorite(val source:Source,val photoIds:List<String>,val value:Boolean):LensAction
    data class Download(val memberIds:List<String>):LensAction
    data class QueryShareTargets(val source:Source,val memberIds:List<String>):LensAction
    data class EditCopy(val source:Source,val memberId:String,val edit:PhotoEdit):LensAction
    data class Share(val source:Source,val memberIds:List<String>,val appId:String?,val prompt:String?,val stripExifGps:Boolean=false):LensAction
    data class ReviewDelete(val source:Source,val memberIds:List<String>,val revision:Long):LensAction
    data class ConfirmDelete(val token:String):LensAction
    object DismissDelete:LensAction
    data class TransferCommand(val id:String,val retry:Boolean):LensAction
    data class Theme(val value:ThemeChoice):LensAction
    data class Glass(val value:GlassChoice):LensAction
    data class SetFilters(val order:List<String>,val hidden:Set<String>):LensAction
    data class Columns(val value:Int):LensAction
    data class PresetList(val values:List<String>,val default:String):LensAction
    data class SetDefaultTarget(val id:String?):LensAction
    object ChooseDirectory:LensAction
    object RestoreDefaultDestination:LensAction
    object RepairDirectoryAccess:LensAction
    object ManageHistoricalDirectories:LensAction
    data class SetPickCollection(val memberIds:List<String>,val value:Boolean):LensAction
    data class FindBurstCandidates(val source:Source,val photoId:String):LensAction
    object DiscardInterruptedPrivateStages:LensAction
    object ReconcileTransfers:LensAction
    object ClearCache:LensAction
    object DownloadRelease:LensAction
    object DismissUpdate:LensAction
    object OpenReleases:LensAction
    object LocalPackage:LensAction
    object CheckUpdate:LensAction
    object AcePrivacy:LensAction
    object ClearStatus:LensAction
}

/** Pure helpers used by UI and JVM tests. Dangerous actions only accept live members and a current review. */
fun List<LensPhoto>.filterPhotos(filter:Filter,query:String,reverse:Boolean,collectionIds:Set<String> = emptySet(),burstIds:Set<String> = emptySet()):List<LensPhoto> {
    val q=query.trim()
    val hits=mapNotNull { shot ->
        if ((filter==Filter.STARS && !shot.favorite) ||
            (filter==Filter.IMPORTS && shot.origin!=LocalOrigin.IMPORT) ||
            (filter==Filter.RESULTS && shot.origin!=LocalOrigin.DERIVATIVE) ||
            (filter==Filter.DOWNLOADS && shot.origin!=LocalOrigin.CAMERA_DOWNLOAD)) return@mapNotNull null
        val byQuery=if(q.isEmpty() || shot.date.contains(q,true) || dateTitle(shot.date).contains(q,true))shot.members else {
            val matched=shot.members.filter{it.name.contains(q,true)}
            if(matched.isNotEmpty()) matched else if(shot.name.contains(q,true)) shot.members else emptyList()
        }
        val visible=byQuery.filter{ member -> when(filter){
            Filter.PHOTOS -> member.format!=Format.VIDEO
            Filter.VIDEOS -> member.format==Format.VIDEO
            Filter.RAW -> member.format==Format.RAW
            Filter.JPEG -> member.format==Format.JPEG
            Filter.UNSAVED -> !member.saved
            Filter.SAVED -> member.saved
            Filter.PICKS -> member.id in collectionIds
            Filter.BURST -> member.id in burstIds
            else -> true
        }}
        if(visible.isEmpty()) null else if(visible.size==shot.members.size) shot else shot.copy(members=visible)
    }
    return if(reverse) hits.asReversed() else hits
}
fun selectedMembers(photos:List<LensPhoto>,ids:Set<String>):List<LensMember> =
    photos.filter { it.id in ids }.flatMap { it.members }.distinctBy { it.id }
fun DeleteReview.canSubmit(selected:Set<String>,acknowledged:Boolean):Boolean =
    allowed && token.isNotBlank() && items.isNotEmpty() && items.size==selected.size && items.map { it.id }.toSet()==selected &&
    items.all { it.deleteAllowed } &&
    (source==Source.LOCAL || items.all { it.protected==false }) &&
    (source==Source.LOCAL || items.all { it.verifiedBackup } || acknowledged)


/** Submitting consumes the review; hiding the UI must NOT revoke its in-flight controller generation. */
internal fun deleteSheetCloseSignal(isDelete:Boolean,afterSubmission:Boolean):LensAction?=
    if(isDelete && !afterSubmission)LensAction.DismissDelete else null


/** Freeze the physical file set at the moment of selection; asynchronously arriving peers are not implicitly selected. */
internal fun snapshotMembers(previous:Map<String,Set<String>>,visible:List<LensPhoto>,ids:Set<String>):Map<String,Set<String>> =
    visible.asSequence().filter{it.id in ids}.mapNotNull{p->
        val now=p.members.map{it.id}.toSet()
        val picked=previous[p.id]?.intersect(now)?:now
        if(picked.isEmpty()) null else p.id to picked
    }.toMap()

/** Source EXIF coordinates use edges (0..width/height), preserving all eight rotations/reflections. */
internal fun orientedPoint(w:Float,h:Float,exif:Int,x:Float,y:Float):Pair<Float,Float> = when(exif){
    2 -> (w-x) to y; 3 -> (w-x) to (h-y); 4 -> x to (h-y); 5 -> y to x
    6 -> (h-y) to x; 7 -> (h-y) to (w-x); 8 -> y to (w-x); else -> x to y
}
internal fun regionSample(width:Int,height:Int,scale:Float):Int{
    require(width>0 && height>0 && scale.isFinite() && scale>0)
    var sample=1
    while(sample<32768 && (sample*2*scale<=1f || ((width.toLong()+sample-1)/sample)*((height.toLong()+sample-1)/sample)>2_500_000L))sample*=2
    return sample
}


/** Availability is scoped to the selected source. A SAF tree is not a live Wi-Fi camera. */
internal fun LensScreenState.sourceReadable():Boolean = when(cameraFamily) {
    CameraFamily.CANON_R50 -> connection.online
    CameraFamily.INSTA_ACE_PRO -> aceFolderLabel != null || aceWireless()
}
internal val LensPhoto.isVideo get() = members.any { it.format==Format.VIDEO }
internal fun LensScreenState.switchNeedsConfirmation() = connection.online || connection.busy || (cameraFamily==CameraFamily.INSTA_ACE_PRO && aceFolderLabel!=null) || transfers.any { it.canCancel }
internal fun videoActions(p:LensPhoto) = if (!p.isVideo || p.members.none { it.format==Format.VIDEO && it.readable }) emptyList() else if(p.proxyAvailable)listOf(true,false) else listOf(false)

/** Original videos are never sent to the photo decoder. Only decoded JPEG covers reach the grid. */
internal fun LensScreenState.mayRequestImage(source:Source, photo:LensPhoto):Boolean =
    source==Source.CAMERA && sourceReadable() && !connection.demo && !photo.isVideo

internal fun LensPhoto.videoBadge():String {
    val member=members.firstOrNull{it.format==Format.VIDEO} ?: return ""
    val suffix=member.name.substringAfterLast('.', "").uppercase(java.util.Locale.ROOT)
    val kind=if (suffix in setOf("MP4","MOV")) suffix else "视频"
    return if(proxyAvailable)"$kind · LRV" else kind
}

internal fun LensScreenState.aceWireless():Boolean =
    cameraFamily==CameraFamily.INSTA_ACE_PRO && aceSdkAvailable && connection.online && aceFolderLabel==null && !connection.demo
internal fun LensScreenState.aceSourceStatus():String = when {
    connection.busy -> "读取中"
    aceFolderLabel!=null -> "素材文件夹"
    aceWireless() -> "无线已连接"
    else -> "未连接"
}
internal fun LensScreenState.canPlayVideo(source:Source):Boolean =
    source==Source.LOCAL || aceWireless() || (cameraFamily==CameraFamily.INSTA_ACE_PRO && aceFolderLabel!=null)
internal fun LensScreenState.shareNeedsLocalOriginal(source:Source,members:List<LensMember>):Boolean =
    source==Source.CAMERA && cameraFamily==CameraFamily.INSTA_ACE_PRO && aceFolderLabel==null && members.filterNot{it.saved}.sumOf{(it.bytes?:0L).coerceIn(0L,513L shl 20)}>(512L shl 20)

/** Both manual and remembered requests must reject a stale source or active session. */
internal fun LensScreenState.aceMayConnectWifi():Boolean =
    cameraFamily==CameraFamily.INSTA_ACE_PRO && aceSdkAvailable && !connection.online &&
        !connection.busy && aceFolderLabel==null && !connection.demo

internal fun filterTitle(f:Filter):String = when(f){
    Filter.ALL->"全部"; Filter.PHOTOS->"照片"; Filter.VIDEOS->"视频"; Filter.RAW->"RAW"; Filter.JPEG->"JPEG"
    Filter.SAVED->"已保存"; Filter.UNSAVED->"未保存"; Filter.STARS->"收藏"; Filter.IMPORTS->"导入"
    Filter.RESULTS->"处理结果"; Filter.DOWNLOADS->"相机下载"; Filter.PICKS->"待挑选"; Filter.BURST->"连拍候选"
}
internal fun availableFilters(source:Source,family:CameraFamily):List<Filter> =
    listOf(Filter.ALL)+(if(source==Source.LOCAL||family==CameraFamily.INSTA_ACE_PRO)listOf(Filter.PHOTOS,Filter.VIDEOS)else emptyList())+
    listOf(Filter.RAW,Filter.JPEG,Filter.STARS)+(if(source==Source.CAMERA)listOf(Filter.SAVED,Filter.UNSAVED)else emptyList())+
    (if(source==Source.LOCAL)listOf(Filter.PICKS,Filter.DOWNLOADS,Filter.IMPORTS,Filter.RESULTS)else emptyList())

/** Do not silently re-copy saved files when a wireless source requires local sharing. */
internal fun originalsToSave(selected:List<LensMember>):List<LensMember> = selected.filterNot{it.saved}

internal fun dateTitle(date:String,today:java.time.LocalDate=java.time.LocalDate.now()):String {
    if(date.equals("undated",ignoreCase=true)||date.isBlank()||date=="日期未知")return "日期未知"
    val d=runCatching{java.time.LocalDate.parse(date)}.getOrNull()?:return date
    return when(d){today->"今天";today.minusDays(1)->"昨天";else->(if(d.year!=today.year)"${d.year} 年 "else "")+"${d.monthValue} 月 ${d.dayOfMonth} 日"}
}

/** System shares attach no unsolicited text; only explicit per-target defaults may prefill. */
internal fun initialSharePrompt(target:String?,settings:LensSettings):String =
    target?.let {settings.promptByApp[it]} .orEmpty()

/** Build edition is not the GitHub release channel; historical package suffixes are not release evidence. */
internal data class UpdateAboutCopy(val edition:String,val action:String,val detail:String)
internal fun updateAboutCopy(privateEdition:Boolean):UpdateAboutCopy = if(privateEdition)
    UpdateAboutCopy("完整双相机版","检查正式更新","仅匹配完整双相机版安装包，验证签名和版本；预览版在发布页查看，支持本地 APK。")
else UpdateAboutCopy("公开核心版","检查正式更新","仅匹配公开核心版安装包，验证签名和版本；预览版在发布页查看，支持本地 APK。")

/** User changes only the visible scope; invisible exact members remain frozen, never newly paired. */
internal fun changeVisibleSelection(previous:Map<String,Set<String>>,visible:List<LensPhoto>,desired:Set<String>):Map<String,Set<String>> {
    val out=previous.toMutableMap()
    for(p in visible) {
        val now=p.members.map{it.id}.toSet()
        val old=out[p.id].orEmpty()
        val next=if(p.id in desired) {if(old.any{it in now})old else old+now} else old-now
        if(next.isEmpty())out.remove(p.id) else out[p.id]=next
    }
    return out
}
internal fun visiblePickedIds(visible:List<LensPhoto>,frozen:Map<String,Set<String>>):Set<String> =
    visible.filter{p->p.members.any{it.id in frozen[p.id].orEmpty()}}.map{it.id}.toSet()
internal fun selectedFrozenMembers(visible:List<LensPhoto>,frozen:Map<String,Set<String>>):List<LensMember> =
    visible.flatMap{p->p.members.filter{it.id in frozen[p.id].orEmpty()}}.distinctBy{it.id}
internal fun pruneFrozenMembers(frozen:Map<String,Set<String>>,stable:List<LensPhoto>):Map<String,Set<String>> {
    val current=stable.associate{it.id to it.members.map{m->m.id}.toSet()}
    return frozen.mapNotNull{(key,ids)->val valid=ids.intersect(current[key].orEmpty());if(valid.isEmpty())null else key to valid}.toMap()
}
internal fun shareTargetKey(source:Source,ids:Collection<String>):String =
    source.name+ids.distinct().sorted().joinToString(""){"|"+it.length+":"+it}
internal const val MAX_SHARE_FILES=32
internal const val MAX_SAVE_FILES=200
internal fun sizeSummary(items:List<LensMember>):String {
    val known=items.mapNotNull{it.bytes}.filter{it>=0}
    val actual=known.fold(0L){a,b->if(b>Long.MAX_VALUE-a)Long.MAX_VALUE else a+b}
    val size=when{actual>=1024L*1024*1024->"%.1f GB".format(actual/1e9);actual>=1024*1024->"%.1f MB".format(actual/1e6);actual>=1024->"%.1f KB".format(actual/1e3);else->"$actual B"}
    val missing=items.size-known.size
    return when {items.isEmpty()->"未选文件";missing==items.size->"容量待定";missing>0->"$size + $missing 个大小未知";else->size}
}
/** Respect touch size at narrow widths and large text; remembered preference remains unchanged. */
internal fun effectiveGridColumns(preferred:Int,widthDp:Float,fontScale:Float):Int {
    val cell=(48f*fontScale.coerceAtLeast(1f))+3f
    return preferred.coerceIn(2,6).coerceAtMost(((widthDp-12f)/cell).toInt().coerceIn(2,6))
}
/** Stable normalized focal point, preserving the touched screen coordinate during a scale change. */
internal fun focalCenter(fraction:Float,touch:Float,extent:Float,screen:Float):Float =
    if(extent<=screen||extent<=0f) .5f else (fraction+(screen*.5f-touch)/extent).coerceIn(screen/(2*extent),1f-screen/(2*extent))

internal fun previewBucket(px:Int):Int=listOf(192,256,384,512,768).firstOrNull{it>=px}?:768
internal fun availabilityLabel(members:List<LensMember>):String?=when{
    members.any{it.readable}->null
    members.any{it.availability==MediaAvailability.NEEDS_PERMISSION}->"需要重新授权"
    members.any{it.availability==MediaAvailability.CHANGED}->"文件已变化"
    members.any{it.availability==MediaAvailability.CHECKING}->"正在校验"
    else->"暂不可读"
}
internal enum class ViewerAction{DETAIL,DOWNLOAD,SHARE,DELETE,FAVORITE,COMPARE,PLAY,PROXY}

internal fun canMakePrivacyCopies(ready:Boolean,items:List<LensMember>):Boolean =
    ready&&items.isNotEmpty()&&items.all{it.readable&&it.format==Format.JPEG&&it.bytes!=null&&it.bytes in 1..(64L*1024*1024)}

/** A long-press is one selection gesture, even if the child also receives its final up-click. */
internal class LongPressTapGuard {
    private var id:String?=null
    fun newGesture(){id=null}
    fun begin(member:String?){id=member}
    fun allowTap(member:String):Boolean=member!=id
}
internal fun sharePrivacyCanSubmit(requested:Boolean,eligible:Boolean)=!requested||eligible
internal fun destinationSummary(destination:String):String =
    if(destination.startsWith("本地相册"))"本地相册" else destination

internal fun LensScreenState.canConnect(method:ConnectMethod):Boolean = cameraFamily==CameraFamily.CANON_R50 && !connection.busy && !transfers.any{it.canCancel} && when(method){
    ConnectMethod.USB->connection.usbEnabled
    ConnectMethod.WIFI_DIAGNOSTIC->connection.wifiEnabled
    ConnectMethod.WIFI_READ_ONLY->connection.wifiAlbumEnabled
    ConnectMethod.DEMO->demoAvailable
}

/** Lightweight gallery metrics for header/settings summary without touching I/O or camera state. */
internal data class GallerySummary(val items:Int,val members:Int,val favorites:Int,val sizeText:String)
internal fun List<LensPhoto>.summarize():GallerySummary {
    val allMembers=flatMap{it.members}.distinctBy{it.id}
    return GallerySummary(items=size,members=allMembers.size,favorites=count{it.favorite},sizeText=if(allMembers.isEmpty())"0 项" else sizeSummary(allMembers))
}

/** Invert selection strictly within the currently visible scope while preserving frozen hidden members. */
internal fun invertVisibleSelection(previous:Map<String,Set<String>>,visible:List<LensPhoto>):Map<String,Set<String>> {
    val picked=visiblePickedIds(visible,previous)
    val inverted=visible.asSequence().map{it.id}.filter{it !in picked}.toSet()
    return changeVisibleSelection(previous,visible,inverted)
}

/** Select visible camera items that still have at least one readable unsaved physical member. */
internal fun unsavedPhotoIds(visible:List<LensPhoto>):Set<String> =
    visible.asSequence().filter{p->p.members.any{!it.saved && it.readable}}.map{it.id}.toSet()

/** Compact metadata pills surfaced in the Apple-style photo viewer overlay. */
internal fun LensPhoto.quickMetaPills():List<String> {
    val pills=mutableListOf<String>()
    val formats=members.map{it.format}.toSet()
    val fmt=when{
        formats.containsAll(listOf(Format.RAW,Format.JPEG))->"RAW + JPEG"
        isVideo->videoBadge().ifBlank{"视频"}
        Format.RAW in formats->"RAW"
        Format.JPEG in formats->"JPEG"
        else->members.firstOrNull()?.format?.name.orEmpty()
    }
    if(fmt.isNotBlank())pills+=fmt
    if(pixelWidth!=null && pixelHeight!=null && pixelWidth>0 && pixelHeight>0)pills+="${pixelWidth}×${pixelHeight}"
    val sz=sizeSummary(members)
    if(sz!="未选文件" && sz!="容量待定")pills+=sz
    if(pills.size<3){
        info.asSequence().map{it.second.trim()}.filter{it.isNotBlank() && it.length<=18 && it !in pills}.take(3-pills.size).forEach{pills+=it}
    }
    return pills.take(3)
}
