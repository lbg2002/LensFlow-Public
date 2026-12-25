# 光影流 0.3.2｜公开库审查与优化建议

2026-12-25 · [审查基线 eab5c31](https://github.com/lbg2002/LensFlow-Public/tree/eab5c31be674424a408b691707b5009b5ae3b584) · [正式发布 v0.3.2](https://github.com/lbg2002/LensFlow-Public/releases/tag/v0.3.2) · [交互规格与四幅界面建议稿](DESIGN.md)

**建议先解决用户对照片去向的疑虑。** 外拍回家后，用户应能确定刚才选了哪些原件、哪些已安全保存、断开再连接后还能否找回。当前最值得优先处理的是任务记录满额、分享文字随接收方改变、保存位置变更后旧内容不可见，以及大图库刷新对正在选片的干扰。

![选片和保存原件的建议稿，示意三项共五个文件](select-save.svg)

*上图为建议稿，组内配对以有可靠证据为前提。示意素材和数字均为合成。*

## 范围与证据

核对时 main 与 v0.3.2 指向同一提交。按 Git 树与 blob 校对了 70 个 Kotlin 文件（含 15 个测试源文件），重点追踪 Compose、控制器、两类相机、文件夹、传输、发布账本、分享和更新链路。公开库包括厂商适配调用代码，默认构建与显式 Full 构建的能力不同。仅审查公开库内容。

- **已确认** 表示分支条件、调用关系、常量或构建配置可以直接核对。**待实测** 表示实际延迟、内存、画面或设备行为还需验证。各项“验收”均为建议测试，尚未执行。
- 缺少 Kotlin 编译器和 Android 构建环境，核心自测在编译前退出。未运行 APK、读取真实相机或测量功耗。界面判断依据 Compose 源码与仓库的 [0.3.1 记录](../UI-0.3.1.md)，本轮未获取可复核的运行截图。
- P1 建议下一次发布前处理，P2 排入紧随其后的体验与性能迭代，P3 放在能力验证后。编号用于拆任务。未确认真实照片被删除或已发生错误发送。

### 现有能力与限制

| 来源 | 可用操作与证据 | 暂时不能承诺 |
|---|---|---|
| 通用版 | 素材文件夹、系统选图、本地浏览分享、只读 USB。默认选中 Ace Pro，目录入口在该机型下。[LensController L167–187](https://github.com/lbg2002/LensFlow-Public/blob/eab5c31be674424a408b691707b5009b5ae3b584/app/src/main/java/dev/lensflow/app/LensController.kt#L167-L187)、[LensController L232–237](https://github.com/lbg2002/LensFlow-Public/blob/eab5c31be674424a408b691707b5009b5ae3b584/app/src/main/java/dev/lensflow/app/LensController.kt#L232-L237) | 厂商无线直连、USB 真机兼容、真实写卡 |
| 完整版 R50 | 增加 HTTPS 只读相册与独立诊断，读取 JPG/JPEG、CR3。[LensController L415–452](https://github.com/lbg2002/LensFlow-Public/blob/eab5c31be674424a408b691707b5009b5ae3b584/app/src/main/java/dev/lensflow/app/LensController.kt#L415-L452)、[CanonR50ReadProvider L89–104](https://github.com/lbg2002/LensFlow-Public/blob/eab5c31be674424a408b691707b5009b5ae3b584/adapters/canon/src/main/kotlin/dev/lensflow/camera/CanonR50ReadProvider.kt#L89-L104) | 只有 HTTP 的机身也能打开相册、自动精确配对、请求成功就代表整卡完整 |
| 完整版 Ace Pro | 经同意后建立无线会话，保存后从本地播放或分享。目录可按条件播放 LRV。[LensModels L154–183](https://github.com/lbg2002/LensFlow-Public/blob/eab5c31be674424a408b691707b5009b5ae3b584/app/src/main/java/dev/lensflow/app/ui/LensModels.kt#L154-L183)、[AceDirectorySession L170–183](https://github.com/lbg2002/LensFlow-Public/blob/eab5c31be674424a408b691707b5009b5ae3b584/ace-camera/src/main/kotlin/dev/lensflow/ace/AceDirectorySession.kt#L170-L183) | 无线流直接交给第三方、所有视频都有关联代理 |
| 本地 | 展示软件发布账本中可读取的条目，支持第三方返回结果、两图联动对比、局部解码。[LensController L264–292](https://github.com/lbg2002/LensFlow-Public/blob/eab5c31be674424a408b691707b5009b5ae3b584/app/src/main/java/dev/lensflow/app/LensController.kt#L264-L292)、[LensViewer L200–217](https://github.com/lbg2002/LensFlow-Public/blob/eab5c31be674424a408b691707b5009b5ae3b584/app/src/main/java/dev/lensflow/app/ui/LensViewer.kt#L200-L217) | 扫描整部手机相册、自动识别修图结果属于哪张原图 |

**应保留的设计** 包括按实际成员冻结选择、真实相机只读、源对象复核与目标回读、临时只读分享、区分代理和原件、手动检查更新及公版/完整版资产隔离。参见 [LensModels L112–132](https://github.com/lbg2002/LensFlow-Public/blob/eab5c31be674424a408b691707b5009b5ae3b584/app/src/main/java/dev/lensflow/app/ui/LensModels.kt#L112-L132)、[Transfer L43–90](https://github.com/lbg2002/LensFlow-Public/blob/eab5c31be674424a408b691707b5009b5ae3b584/core/src/main/kotlin/dev/lensflow/core/Transfer.kt#L43-L90)、[ReleaseAssetRules L16–34](https://github.com/lbg2002/LensFlow-Public/blob/eab5c31be674424a408b691707b5009b5ae3b584/app/src/main/java/dev/lensflow/app/bridge/ReleaseAssetRules.kt#L16-L34) 和 [LocalApkUpdates L58–96](https://github.com/lbg2002/LensFlow-Public/blob/eab5c31be674424a408b691707b5009b5ae3b584/app/src/main/java/dev/lensflow/app/bridge/LocalApkUpdates.kt#L58-L96)。

## 一、先处理会中断工作或改变用户选择的问题

### A01 · P1 · 任务记录满额后不能继续保存〔已确认〕

[QueueBook L14–28](https://github.com/lbg2002/LensFlow-Public/blob/eab5c31be674424a408b691707b5009b5ae3b584/core/src/main/kotlin/dev/lensflow/core/QueueBook.kt#L14-L28)、[QueueBook L51–90](https://github.com/lbg2002/LensFlow-Public/blob/eab5c31be674424a408b691707b5009b5ae3b584/core/src/main/kotlin/dev/lensflow/core/QueueBook.kt#L51-L90)、[LensController L518–544](https://github.com/lbg2002/LensFlow-Public/blob/eab5c31be674424a408b691707b5009b5ae3b584/app/src/main/java/dev/lensflow/app/LensController.kt#L518-L544)。每个实际文件先 enqueue，终态仍计入默认 10,000 条容量。生产代码没有调用 forgetCompleted，界面只展示近 100 个批次并不能回收磁盘记录。累计 50 批 × 200 个新任务即可达到上限。取消、失败也占位。剩余空间不足一批时，可能在复制首个文件前就失败。

**改法** 在同一队列所有者内，入队前按所需新增数检查容量。只按持久化完成时间分批回收已对账的终态描述符。现有 JobRecord 没有时间字段，先做兼容迁移，不能依赖文件遍历顺序。保留活动项、待核对项及全部发布凭据。必要时用同库事务维护任务表，勿删除用户媒体或清空整个目录。

**验收** 用容量 3 的临时队列连续保存 5 次，保留一个待核对项。重启后仍能新增，待核对项不被回收。另测剩余 1 位时提交 2 个文件，确保整批明确受理或提示，不能留下无主排队项。

### A02 · P1 · 指定应用失效后，专用文字可能进入通用分享〔已确认路径〕

[LensController L290–291](https://github.com/lbg2002/LensFlow-Public/blob/eab5c31be674424a408b691707b5009b5ae3b584/app/src/main/java/dev/lensflow/app/LensController.kt#L290-L291) 只用单张 JPEG 探测应用。[LensSheets L217–229](https://github.com/lbg2002/LensFlow-Public/blob/eab5c31be674424a408b691707b5009b5ae3b584/app/src/main/java/dev/lensflow/app/ui/LensSheets.kt#L217-L229) 按已保存的包名预填文字。[AndroidShare L87–116](https://github.com/lbg2002/LensFlow-Public/blob/eab5c31be674424a408b691707b5009b5ae3b584/app/src/main/java/dev/lensflow/app/bridge/AndroidShare.kt#L87-L116) 在指定应用无法启动时，用同一份含 EXTRA_TEXT 的 Intent 打开系统选择器。比如默认修图应用仅支持单张图片，用户改选两张后，专用提示词可能随下一次选择交给另一应用。系统仍需用户选择接收方。

**改法** 按单选/多选、实际 MIME 集合构造查询，区分“用户本次输入”和“应用默认”。目标失效时留在面板，显示“此应用无法接收这组文件”，让用户选择“改用系统分享”。重建 Intent，默认去掉专用文字并允许显式恢复。保留文件清单、只读授权及失焦取消。

**验收** 用仅支持单 JPEG 的接收器、支持多图的接收器和已卸载的默认应用组合测试。捕获实际 EXTRA_TEXT、ClipData 与文件数。未再次勾选时，系统分享不得带出专用文字。

### A03 · P1 · 切换保存位置后，旧目录可能像被清空〔待设备复现〕

[LensController L455–460](https://github.com/lbg2002/LensFlow-Public/blob/eab5c31be674424a408b691707b5009b5ae3b584/app/src/main/java/dev/lensflow/app/LensController.kt#L455-L460) 取得新目录权限后释放旧目录持久权限。[LensController L271–287](https://github.com/lbg2002/LensFlow-Public/blob/eab5c31be674424a408b691707b5009b5ae3b584/app/src/main/java/dev/lensflow/app/LensController.kt#L271-L287) 把查询失败和大小不符的条目一起略过。旧树授权失效且无其他授权时，账本仍在，文件可能从“本地”消失。设置行只能重新选树，缺少恢复默认相册操作。另见 [LensSheets L23–28](https://github.com/lbg2002/LensFlow-Public/blob/eab5c31be674424a408b691707b5009b5ae3b584/app/src/main/java/dev/lensflow/app/ui/LensSheets.kt#L23-L28) 和 [Android 文件访问说明](https://developer.android.com/training/data-storage/shared/documents-files#persist-permissions)。

**改法** 分开管理“新文件写到哪里”与“历史目录是否可访问”。切换前显示受影响数量，明确提供保留旧读取授权或解除访问的选择。授权丢失显示“有 24 项需重新授权”，按目录恢复并核对原 URI、大小与必要时的摘要。提供“恢复默认相册”，说明图片与视频的不同位置。传输中冻结本批目标，不释放在用授权。处理结果回传的保存位置也应明确，见 [IncomingShareActivity L63–77](https://github.com/lbg2002/LensFlow-Public/blob/eab5c31be674424a408b691707b5009b5ae3b584/app/src/main/java/dev/lensflow/app/bridge/IncomingShareActivity.kt#L63-L77)。

**验收** 从 A 保存后切到 B，重启、移除存储卡、重新授权 A，再恢复默认路径。已保留、待授权、已变化分别计数。旧文件不移动、不复制、不被清理。

### A04 · P1 · 未完成的保存缺少可执行的核对入口〔已确认〕

[LensController L251–263](https://github.com/lbg2002/LensFlow-Public/blob/eab5c31be674424a408b691707b5009b5ae3b584/app/src/main/java/dev/lensflow/app/LensController.kt#L251-L263) 启动时只对已经 PUBLISHED 的凭据做回读结算，其余主要显示提示。[PhotoPublisher L35–67](https://github.com/lbg2002/LensFlow-Public/blob/eab5c31be674424a408b691707b5009b5ae3b584/app/src/main/java/dev/lensflow/app/bridge/PhotoPublisher.kt#L35-L67) 有 reconcileMedia 与私有暂存清理，但生产 UI 未调用。[LensSheets L139–147](https://github.com/lbg2002/LensFlow-Public/blob/eab5c31be674424a408b691707b5009b5ae3b584/app/src/main/java/dev/lensflow/app/ui/LensSheets.kt#L139-L147) 只有取消、重试。队列按文件，传输 UI 按批次，重启后“上次传输”很难定位。

**改法** 持久化批次和文件任务映射。任务详情按“已保存 / 未开始 / 需核对”分组。用户点“核对保存结果”后，对符合条件的 MediaStore 条目复用现有归属、可见性、长度和摘要校验，成功再 settle。SAF 重命名结果不确定时保留记录并引导打开目录。仅对确定属于本应用、无活跃写入的私有暂存提供清理。不要自动重发或删除可能已发布的文件。

**验收** 分别在暂存中、目标写完、系统提交后但收据尚未写入时结束进程。重启应能逐项定位，连续核对两次都不增加公开文件，未知状态不显示成功。

### A05 · P1 · 刷新本地图库会暂时移除后页，可能打断选片〔已确认路径〕

[MainActivity L24–36](https://github.com/lbg2002/LensFlow-Public/blob/eab5c31be674424a408b691707b5009b5ae3b584/app/src/main/java/dev/lensflow/app/MainActivity.kt#L24-L36) 每次恢复前台都 reloadLocal。[LensController L264–289](https://github.com/lbg2002/LensFlow-Public/blob/eab5c31be674424a408b691707b5009b5ae3b584/app/src/main/java/dev/lensflow/app/LensController.kt#L264-L289) 用首批最多 80 项替换原列表，等全部读完再发布整表。[LensFlowApp L119–152](https://github.com/lbg2002/LensFlow-Public/blob/eab5c31be674424a408b691707b5009b5ae3b584/app/src/main/java/dev/lensflow/app/ui/LensFlowApp.kt#L119-L152) 按当前列表收缩勾选并关闭不存在的查看项。已有 200 项时，查看或勾选第 120 项，切回应用后若首批状态被处理，该项会暂时消失，后续完整结果也不会恢复原勾选。

**改法** 首次加载可渐进追加。刷新已有列表时保留上一个稳定快照，按 ID 合并本次已知差异，完整扫描结束才移除确认缺失的行。失权立即禁止文件操作，保留可解释的占位。把选择快照与可见范围独立维护。

**验收** 在慢提供方上选第 1、81、120 项，外跳分享后取消返回。选中内容、查看位置与缩放不变。另删掉第 81 项，返回只提示这一项失效，不能补入其他项。

## 二、功能与操作一致性

| 编号 | 会遇到什么 | 代码依据 | 改动与验收 |
|---|---|---|---|
| B01 · P1 | R50 实拍同名 JPEG 与 CR3 不能靠现有两个入口自动成组 | [Model L42–58](https://github.com/lbg2002/LensFlow-Public/blob/eab5c31be674424a408b691707b5009b5ae3b584/core/src/main/kotlin/dev/lensflow/core/Model.kt#L42-L58) 要求同拍摄 ID 或可信亚秒时间。[UsbMetadata L15–20](https://github.com/lbg2002/LensFlow-Public/blob/eab5c31be674424a408b691707b5009b5ae3b584/camera-android/src/main/kotlin/dev/lensflow/camera/UsbMetadata.kt#L15-L20) 未提供这两项，[CanonR50ReadProvider L66–72](https://github.com/lbg2002/LensFlow-Public/blob/eab5c31be674424a408b691707b5009b5ae3b584/adapters/canon/src/main/kotlin/dev/lensflow/camera/CanonR50ReadProvider.kt#L66-L72) 只把修改时间写入版本。[LensController L275–279](https://github.com/lbg2002/LensFlow-Public/blob/eab5c31be674424a408b691707b5009b5ae3b584/app/src/main/java/dev/lensflow/app/LensController.kt#L275-L279) 本地也逐文件建项 | 为适配器加配对证据类型。可靠同拍 ID 才自动合并，弱匹配提供“可能为一组，确认配对”。本地保存成员关系，允许拆分。测同秒连拍、跨卡同名和只保存 JPEG，绝不扩大文件范围 |
| B02 · P1 | 刷新后收藏星或已保存标记可能消失，Ace 重复保存可能产生副本 | [LensController L243–246](https://github.com/lbg2002/LensFlow-Public/blob/eab5c31be674424a408b691707b5009b5ae3b584/app/src/main/java/dev/lensflow/app/LensController.kt#L243-L246)、[LensController L294–309](https://github.com/lbg2002/LensFlow-Public/blob/eab5c31be674424a408b691707b5009b5ae3b584/app/src/main/java/dev/lensflow/app/LensController.kt#L294-L309)、[LensController L525–538](https://github.com/lbg2002/LensFlow-Public/blob/eab5c31be674424a408b691707b5009b5ae3b584/app/src/main/java/dev/lensflow/app/LensController.kt#L525-L538)、[LensController L679](https://github.com/lbg2002/LensFlow-Public/blob/eab5c31be674424a408b691707b5009b5ae3b584/app/src/main/java/dev/lensflow/app/LensController.kt#L679)。收藏使用会话 ID，saved 在 reset 清空。[UsbPhotoSession L41–43](https://github.com/lbg2002/LensFlow-Public/blob/eab5c31be674424a408b691707b5009b5ae3b584/camera-android/src/main/kotlin/dev/lensflow/camera/UsbPhotoSession.kt#L41-L43)、[UsbPhotoSession L69–72](https://github.com/lbg2002/LensFlow-Public/blob/eab5c31be674424a408b691707b5009b5ae3b584/camera-android/src/main/kotlin/dev/lensflow/camera/UsbPhotoSession.kt#L69-L72) 的定位符含扫描代次，[CanonR50ReadProvider L94–98](https://github.com/lbg2002/LensFlow-Public/blob/eab5c31be674424a408b691707b5009b5ae3b584/adapters/canon/src/main/kotlin/dev/lensflow/camera/CanonR50ReadProvider.kt#L94-L98) 每次生成新 UUID。Ace 两路不走已有副本分支 | 区分临时读取凭据、持久收藏关系与已校验本地副本。无强身份只提示“可能已保存”，不能仅凭文件名跳过、认定备份或授予操作权限。测刷新、重连、同名换卡、目标被修改 |
| B03 · P1 | 从照片隐藏工具栏后滑到视频，可能没有明显的下一张或返回入口 | [LensViewer L155–169](https://github.com/lbg2002/LensFlow-Public/blob/eab5c31be674424a408b691707b5009b5ae3b584/app/src/main/java/dev/lensflow/app/ui/LensViewer.kt#L155-L169) 的 shown 未跟随媒体类型复位，滑动与单击仅由照片 Stage 接管。视频走独立 Column | 照片过渡到视频时恢复控件，播放前统一翻页手势，播放中交给播放器。测照片→视频→照片、紧凑屏、TalkBack、系统返回 |
| B04 · P2 | “定位拍摄日期”可能定位到入库日期，多个相机源只显示日期未知 | [LensFlowApp L247–256](https://github.com/lbg2002/LensFlow-Public/blob/eab5c31be674424a408b691707b5009b5ae3b584/app/src/main/java/dev/lensflow/app/ui/LensFlowApp.kt#L247-L256)、[LensController L247](https://github.com/lbg2002/LensFlow-Public/blob/eab5c31be674424a408b691707b5009b5ae3b584/app/src/main/java/dev/lensflow/app/LensController.kt#L247)、[LensController L277–279](https://github.com/lbg2002/LensFlow-Public/blob/eab5c31be674424a408b691707b5009b5ae3b584/app/src/main/java/dev/lensflow/app/LensController.kt#L277-L279)、[PhotoPublisher L109–114](https://github.com/lbg2002/LensFlow-Public/blob/eab5c31be674424a408b691707b5009b5ae3b584/app/src/main/java/dev/lensflow/app/bridge/PhotoPublisher.kt#L109-L114)。[AceDirectorySession L94–98](https://github.com/lbg2002/LensFlow-Public/blob/eab5c31be674424a408b691707b5009b5ae3b584/ace-camera/src/main/kotlin/dev/lensflow/ace/AceDirectorySession.kt#L94-L98)、[AceWirelessReadPort L56–63](https://github.com/lbg2002/LensFlow-Public/blob/eab5c31be674424a408b691707b5009b5ae3b584/ace-camera/src/main/kotlin/dev/lensflow/ace/AceWirelessReadPort.kt#L56-L63) 没有填 capturedAtMs | 分开拍摄、文件修改、入库时间及来源。默认本地标“入库日期”，只有取得拍摄证据才标“拍摄日期”。测跨时区、无 EXIF、同一天导入多日照片 |
| B05 · P2 | PNG/WebP 明明在图库，“照片”筛选却找不到。本地“未保存”恒空 | [CopyRules L20–33](https://github.com/lbg2002/LensFlow-Public/blob/eab5c31be674424a408b691707b5009b5ae3b584/app/src/main/java/dev/lensflow/app/bridge/CopyRules.kt#L20-L33) 支持导入，[LensController L274–279](https://github.com/lbg2002/LensFlow-Public/blob/eab5c31be674424a408b691707b5009b5ae3b584/app/src/main/java/dev/lensflow/app/LensController.kt#L274-L279) 映射为 OTHER 且全部 saved=true，[LensModels L99–109](https://github.com/lbg2002/LensFlow-Public/blob/eab5c31be674424a408b691707b5009b5ae3b584/app/src/main/java/dev/lensflow/app/ui/LensModels.kt#L99-L109)、[LensModels L190–193](https://github.com/lbg2002/LensFlow-Public/blob/eab5c31be674424a408b691707b5009b5ae3b584/app/src/main/java/dev/lensflow/app/ui/LensModels.kt#L190-L193) | 分离媒体类型与编码，按 image 类型筛选，隐藏本地无意义选项。用 PNG、WebP、JPEG、RAW、视频和处理结果做交叉筛选 |
| B06 · P2 | 普通导入的图片也出现“关联这张处理结果的原图”，最后提交才被拒绝 | [LensSheets L149–155](https://github.com/lbg2002/LensFlow-Public/blob/eab5c31be674424a408b691707b5009b5ae3b584/app/src/main/java/dev/lensflow/app/ui/LensSheets.kt#L149-L155)、[LensSheets L302–319](https://github.com/lbg2002/LensFlow-Public/blob/eab5c31be674424a408b691707b5009b5ae3b584/app/src/main/java/dev/lensflow/app/ui/LensSheets.kt#L302-L319) 的入口仅排除下载，候选也未排除视频。[LensController L671–673](https://github.com/lbg2002/LensFlow-Public/blob/eab5c31be674424a408b691707b5009b5ae3b584/app/src/main/java/dev/lensflow/app/LensController.kt#L671-L673) 要求结果为 derivative | 共用一个资格判断。只在处理结果上显示入口，候选仅为可用原图，已关联时显示“对比原图 / 更换 / 解除”。普通导入不显示无效操作 |
| B07 · P2 | Ace 无线下“刷新当前来源”实际会断开。传输中确认切换机型还可能先丢掉页面状态再被拒绝 | [LensSheets L93–100](https://github.com/lbg2002/LensFlow-Public/blob/eab5c31be674424a408b691707b5009b5ae3b584/app/src/main/java/dev/lensflow/app/ui/LensSheets.kt#L93-L100)、[LensController L675–676](https://github.com/lbg2002/LensFlow-Public/blob/eab5c31be674424a408b691707b5009b5ae3b584/app/src/main/java/dev/lensflow/app/LensController.kt#L675-L676)、[LensFlowApp L134–136](https://github.com/lbg2002/LensFlow-Public/blob/eab5c31be674424a408b691707b5009b5ae3b584/app/src/main/java/dev/lensflow/app/ui/LensFlowApp.kt#L134-L136)、[LensController L167–172](https://github.com/lbg2002/LensFlow-Public/blob/eab5c31be674424a408b691707b5009b5ae3b584/app/src/main/java/dev/lensflow/app/LensController.kt#L167-L172) | 改为“断开并重新授权”，操作前明确后果。切换请求被接纳后才清空旧状态，传输中给“查看任务”。取消或拒绝后仍停在原位置 |
| B08 · P2 | Ace 无线相册没有普通缩略图请求通路，保存后还要重新找图分享 | [LensController L397–407](https://github.com/lbg2002/LensFlow-Public/blob/eab5c31be674424a408b691707b5009b5ae3b584/app/src/main/java/dev/lensflow/app/LensController.kt#L397-L407) 只处理 USB、佳能 Wi-Fi、素材目录。[LensSheets L250–258](https://github.com/lbg2002/LensFlow-Public/blob/eab5c31be674424a408b691707b5009b5ae3b584/app/src/main/java/dev/lensflow/app/ui/LensSheets.kt#L250-L258) 转到整个本地相册。[LensFlowApp L335–343](https://github.com/lbg2002/LensFlow-Public/blob/eab5c31be674424a408b691707b5009b5ae3b584/app/src/main/java/dev/lensflow/app/ui/LensFlowApp.kt#L335-L343) 视频固定为图标 | 若授权接口明确提供缩略图，按可见区请求。否则用文件名、大小和“读取预览”显式区分成本。保存成功后用本批回执定位并恢复选中，二次点按再分享。代理永不作为原件 |
| B09 · P2 | 选 33 个分享、201 个下载时，面板能提交，关闭后才提示数量不符。外部目录的大视频也可能准备失败 | [LensSheets L248–277](https://github.com/lbg2002/LensFlow-Public/blob/eab5c31be674424a408b691707b5009b5ae3b584/app/src/main/java/dev/lensflow/app/ui/LensSheets.kt#L248-L277)、[LensController L494–500](https://github.com/lbg2002/LensFlow-Public/blob/eab5c31be674424a408b691707b5009b5ae3b584/app/src/main/java/dev/lensflow/app/LensController.kt#L494-L500)、[LensController L572–579](https://github.com/lbg2002/LensFlow-Public/blob/eab5c31be674424a408b691707b5009b5ae3b584/app/src/main/java/dev/lensflow/app/LensController.kt#L572-L579)、[AndroidShare L24–30](https://github.com/lbg2002/LensFlow-Public/blob/eab5c31be674424a408b691707b5009b5ae3b584/app/src/main/java/dev/lensflow/app/bridge/AndroidShare.kt#L24-L30)、[AndroidShare L49–57](https://github.com/lbg2002/LensFlow-Public/blob/eab5c31be674424a408b691707b5009b5ae3b584/app/src/main/java/dev/lensflow/app/bridge/AndroidShare.kt#L49-L57) | 面板使用与执行层同一规则。提示拆批范围，显示外部目录复制上限与可用空间。MediaStore 直授与需暂存分开。测 32/33、200/201、512 MiB 两侧与混合选择 |
| B10 · P2 | 满足“已收藏”筛选时取消当前收藏，查看器可能突然退回，或留下一个隐藏的 viewer ID | [LensFlowApp L119–156](https://github.com/lbg2002/LensFlow-Public/blob/eab5c31be674424a408b691707b5009b5ae3b584/app/src/main/java/dev/lensflow/app/ui/LensFlowApp.kt#L119-L156) 的 focus 从过滤列表获取，取消收藏不改变目录 revision | 按钮操作前固定相邻 ID。取消后平移至下一张，最后一张回带“撤销”的空态。筛选恢复不会突然再次打开旧图 |
| B11 · P2 | 无线任务切后台会结束，任务状态栏又可能因选择模式隐藏 | [LensController L47–48](https://github.com/lbg2002/LensFlow-Public/blob/eab5c31be674424a408b691707b5009b5ae3b584/app/src/main/java/dev/lensflow/app/LensController.kt#L47-L48)、[LensController L550–554](https://github.com/lbg2002/LensFlow-Public/blob/eab5c31be674424a408b691707b5009b5ae3b584/app/src/main/java/dev/lensflow/app/LensController.kt#L550-L554)。只有满足条件的 USB 路径尝试前台服务。[LensFlowApp L218–226](https://github.com/lbg2002/LensFlow-Public/blob/eab5c31be674424a408b691707b5009b5ae3b584/app/src/main/java/dev/lensflow/app/ui/LensFlowApp.kt#L218-L226) 选择时不展示任务条 | 提交前说明实际运行条件。选择模式保留进度入口，断开回显“已保存 7 个，剩余 3 个待重新选择”。重连重新验证来源。测锁屏、来电、旋转、USB 拔线，不承诺后台续传 |

## 三、性能与功耗

下列为源码可推导的工作量，**不代表手机跑分**。先在相同设备、构建、数据和电量条件下录基线，再决定是否引入更重的依赖。

| 编号 | 开销来源 | 推荐实施及回归检查 |
|---|---|---|
| C01 · P1 | [LensController L37–38](https://github.com/lbg2002/LensFlow-Public/blob/eab5c31be674424a408b691707b5009b5ae3b584/app/src/main/java/dev/lensflow/app/LensController.kt#L37-L38)、[LensController L264–292](https://github.com/lbg2002/LensFlow-Public/blob/eab5c31be674424a408b691707b5009b5ae3b584/app/src/main/java/dev/lensflow/app/LensController.kt#L264-L292)。账本虽已按游标分页，恢复前台仍可对 N 个条目各做一次 Provider 查询。单 I/O 队列还承载连接、EXIF、分享、更新和部分传输 | 复用 [PublishLedger L34–44](https://github.com/lbg2002/LensFlow-Public/blob/eab5c31be674424a408b691707b5009b5ae3b584/app/src/main/java/dev/lensflow/app/bridge/PublishLedger.kt#L34-L44) 的游标，视口前后预取一页。按提供方能力批查 MediaStore，SAF 懒校验。前台监听变更并合并。测 1 万条无变化返回时首屏查询数，不让后台扫描挡住第一次点击 |
| C02 · P1 | [LensController L251–261](https://github.com/lbg2002/LensFlow-Public/blob/eab5c31be674424a408b691707b5009b5ae3b584/app/src/main/java/dev/lensflow/app/LensController.kt#L251-L261) 首次恢复在 UI 回调里逐项 isFile，[SessionCache L24–27](https://github.com/lbg2002/LensFlow-Public/blob/eab5c31be674424a408b691707b5009b5ae3b584/app/src/main/java/dev/lensflow/app/SessionCache.kt#L24-L27) 最多返回 10,000 项。[LensController L397–407](https://github.com/lbg2002/LensFlow-Public/blob/eab5c31be674424a408b691707b5009b5ae3b584/app/src/main/java/dev/lensflow/app/LensController.kt#L397-L407) 非目录缩略图每次写完扫描缓存目录，每次回填遍历相机列表 | 文件存在性挪到 I/O，优先首屏。缓存维护字节计数，越过水位再分批清理。按 ID 更新可观察的预览状态，避免每张图改变筛选与分组输入。开启 StrictMode 和重组计数验证 |
| C03 · P1 | [LensController L149–159](https://github.com/lbg2002/LensFlow-Public/blob/eab5c31be674424a408b691707b5009b5ae3b584/app/src/main/java/dev/lensflow/app/LensController.kt#L149-L159)、[LensController L190–201](https://github.com/lbg2002/LensFlow-Public/blob/eab5c31be674424a408b691707b5009b5ae3b584/app/src/main/java/dev/lensflow/app/LensController.kt#L190-L201) 每次 36 项，复制历史 Map，再全量配对排序。100 个满页累计输入 36 × (1+…+100) = 181,800 项。[LensFlowApp L335–337](https://github.com/lbg2002/LensFlow-Public/blob/eab5c31be674424a408b691707b5009b5ae3b584/app/src/main/java/dev/lensflow/app/ui/LensFlowApp.kt#L335-L337) 与 [LensImages L63–79](https://github.com/lbg2002/LensFlow-Public/blob/eab5c31be674424a408b691707b5009b5ae3b584/app/src/main/java/dev/lensflow/app/ui/LensImages.kt#L63-L79) 又把整表版本写入缓存键 | 仅重算受影响目录与配对桶。位图键改为来源作用域、成员版本、表示类型和尺寸档。会话失效仍清除关联。对比第 1/50/100 页 CPU 与回滑重复解码数 |
| C04 · P2 | [LensController L397–407](https://github.com/lbg2002/LensFlow-Public/blob/eab5c31be674424a408b691707b5009b5ae3b584/app/src/main/java/dev/lensflow/app/LensController.kt#L397-L407) 队列容量 24，拒绝后移除请求但无重新调度。[LensFlowApp L308–312](https://github.com/lbg2002/LensFlow-Public/blob/eab5c31be674424a408b691707b5009b5ae3b584/app/src/main/java/dev/lensflow/app/ui/LensFlowApp.kt#L308-L312) 仅在 id/rev 变化或重新进入组合时触发。清缓存后同屏可能保持占位 | 以可见 ID 差集调整优先级，滚停补发被挤出的可见项，区分不支持和临时失败。设置重试上限。6 列速滑再停与清缓存后，屏内不需要移走再回来 |
| C05 · P2 | [LensImages L86–94](https://github.com/lbg2002/LensFlow-Public/blob/eab5c31be674424a408b691707b5009b5ae3b584/app/src/main/java/dev/lensflow/app/ui/LensImages.kt#L86-L94) 网格固定 384 px，[LensViewer L91–106](https://github.com/lbg2002/LensFlow-Public/blob/eab5c31be674424a408b691707b5009b5ae3b584/app/src/main/java/dev/lensflow/app/ui/LensViewer.kt#L91-L106) 基础大图固定 1536 px。1440 px 宽两列时每格接近 700 px，六列仅约 225 px。实际解码还取决于源尺寸 | 据测量宽度选 192/256/384/512/768 档，不放大低清源。详情保留分区解码与 65 ms 稳定等待。对比两列清晰度、六列峰值内存、旋转和长图。供图只有 320 px 时必须指明瓶颈 |
| C06 · P1 | [LensController L479–492](https://github.com/lbg2002/LensFlow-Public/blob/eab5c31be674424a408b691707b5009b5ae3b584/app/src/main/java/dev/lensflow/app/LensController.kt#L479-L492)、[LensController L531–534](https://github.com/lbg2002/LensFlow-Public/blob/eab5c31be674424a408b691707b5009b5ae3b584/app/src/main/java/dev/lensflow/app/LensController.kt#L531-L534)、[PhotoPublisher L117–150](https://github.com/lbg2002/LensFlow-Public/blob/eab5c31be674424a408b691707b5009b5ae3b584/app/src/main/java/dev/lensflow/app/bridge/PhotoPublisher.kt#L117-L150)。R50 新文件路径先写与回读相机暂存，再写私有发布暂存，再写目标并回读。三处可同时占用空间 | 先让发布器接收已验证且有明确所有权的暂存文件，保留最终回读。后续验证 CR3 校验与回滚路径后再评估共用 [DirectCameraStage L68–104](https://github.com/lbg2002/LensFlow-Public/blob/eab5c31be674424a408b691707b5009b5ae3b584/app/src/main/java/dev/lensflow/app/bridge/DirectCameraStage.kt#L68-L104)。对 200 文件记录读写字节、峰值占用和故障恢复，不能省掉最终校验 |
| C07 · P2 | [AceSdkBinding L120–125](https://github.com/lbg2002/LensFlow-Public/blob/eab5c31be674424a408b691707b5009b5ae3b584/adapters/ace-vendor-local/src/main/kotlin/dev/lensflow/ace/binding/AceSdkBinding.kt#L120-L125)、[AceSdkBinding L142–163](https://github.com/lbg2002/LensFlow-Public/blob/eab5c31be674424a408b691707b5009b5ae3b584/adapters/ace-vendor-local/src/main/kotlin/dev/lensflow/ace/binding/AceSdkBinding.kt#L142-L163) 只返回路径，大小留在内部 checked。[Transfer L48–69](https://github.com/lbg2002/LensFlow-Public/blob/eab5c31be674424a408b691707b5009b5ae3b584/core/src/main/kotlin/dev/lensflow/core/Transfer.kt#L48-L69) 与 [AceWirelessReadPort L71–87](https://github.com/lbg2002/LensFlow-Public/blob/eab5c31be674424a408b691707b5009b5ae3b584/ace-camera/src/main/kotlin/dev/lensflow/ace/AceWirelessReadPort.kt#L71-L87) 内外各做一次前后 stat，正常路径可发生 4 次 lookup，另有原件 GET | 在用户选择后补充有时效的元数据快照，统一前后校验责任。保留读取中变更、断连、换卡拒绝。统计 HEAD/Range、GET、SDK 调用次数。未知总量用字节，回读阶段不回退至 0 |
| C08 · P2 | [CanonR50ReadProvider L74–105](https://github.com/lbg2002/LensFlow-Public/blob/eab5c31be674424a408b691707b5009b5ae3b584/adapters/canon/src/main/kotlin/dev/lensflow/camera/CanonR50ReadProvider.kt#L74-L105) 逐文件请求信息，单次最多 1,000 项。首批只提供元数据，[LensController L429–438](https://github.com/lbg2002/LensFlow-Public/blob/eab5c31be674424a408b691707b5009b5ae3b584/app/src/main/java/dev/lensflow/app/LensController.kt#L429-L438) 在 catalog 返回后才安装可读会话。USB 也有相似的首批限制 | 把首批文件名、首张可见缩略图、首个可操作原件分开计时。实现受限分页与显式“继续读取”，串行保护相机设备，优先用户点中的项目。协议不支持游标时显示覆盖范围，禁止误称整卡已扫完 |

### 建议的测量方法

1. 固定通用版与完整版各自的基线，使用同一台手机、同亮度、同刷新率和温度区间。准备 80 / 1,000 / 10,000 项本地库、3,600 项目录、同名跨目录、混合视频与缺缩略图样本。无线独立记录相机固件、信号、文件大小分布。
2. 冷启动、暖返回、快速滑动 30 秒、两图联动缩放、保存后回看分别至少重复 20 次。记录中位数、P95、峰值 PSS、解码次数、主线程磁盘访问、帧超期占比、每 GiB 写入量。可用 [Macrobenchmark](https://developer.android.com/topic/performance/benchmarking/macrobenchmark-overview) 和 Perfetto。相机耗时不要用本地盘结果替代。
3. 建议首轮目标为无变化暖返回的首屏 Provider 请求量不随总量线性增长，未变可见项新增一页后无需重新解码，主线程目录文件检查为 0。滑动超期帧初始目标低于 5%，等基线确认后按设备分档。60/120 Hz 的单帧间隔约 16.7/8.3 ms。
4. 同场景做 10 分钟静置与连续浏览对照，记录功耗、热状态和唤醒次数。无任务退到后台后，除明确活跃的传输外，不新增常驻服务、网络轮询或动画时钟。不要用单次电池百分比变化宣称省电。

## 四、底层架构与代码质量

**D01 · P1 · 先划清状态归属，再拆文件。** [LensController L34–52](https://github.com/lbg2002/LensFlow-Public/blob/eab5c31be674424a408b691707b5009b5ae3b584/app/src/main/java/dev/lensflow/app/LensController.kt#L34-L52) 直接持有 Activity、线程池、会话、队列和缓存，[LensController L664–694](https://github.com/lbg2002/LensFlow-Public/blob/eab5c31be674424a408b691707b5009b5ae3b584/app/src/main/java/dev/lensflow/app/LensController.kt#L664-L694) 同时处理设置、文件与设备操作。[MainActivity L27–36](https://github.com/lbg2002/LensFlow-Public/blob/eab5c31be674424a408b691707b5009b5ae3b584/app/src/main/java/dev/lensflow/app/MainActivity.kt#L27-L36) 销毁时 close，[LensController L785–787](https://github.com/lbg2002/LensFlow-Public/blob/eab5c31be674424a408b691707b5009b5ae3b584/app/src/main/java/dev/lensflow/app/LensController.kt#L785-L787) 将任务标记取消。建议分三次小规模改动，每次保留当前公共接口和行为测试。

| 边界 | 持有的状态与职责 | 不能越界 |
|---|---|---|
| CameraSessionCoordinator | 来源、连接进度、当前代次、只读端口和失效事件。每个会话串行访问 | 不保存 Activity、密码、永久可用的设备引用 |
| LibraryRepository | 复用 PublishLedger 和 SessionCache，输出增量页、权限状态、收藏与原图关联 | 离线项不恢复实时操作权限，不用同名推断文件相同 |
| TransferCoordinator | 批次 ID、成员 ID、目标快照、取消、发布与对账。明确界面可见任务与受支持的服务任务 | 任务有且仅有一个所有者。旋转不复制任务，进程终止后不自动写入 |
| GalleryViewModel / Compose | 选中成员、搜索、视口锚点、弹层与短时提示。按来源分离状态 | 页面重建只恢复显示意图。旧确认、失焦分享及设备授权不得重放 |
| Activity 与独立桥接层 | 系统授权、安装器、分享、回收站、视频和一次性界面事件 | ViewModel 不持有窗口。相机逻辑不依赖 UI 文案和颜色 |

**D02 · P2 · 让能力与操作共用类型。** [LensModels L51–84](https://github.com/lbg2002/LensFlow-Public/blob/eab5c31be674424a408b691707b5009b5ae3b584/app/src/main/java/dev/lensflow/app/ui/LensModels.kt#L51-L84) 已有 sealed action，但连接方法和查看器动作仍依赖字符串，[LensFlowApp L141–148](https://github.com/lbg2002/LensFlow-Public/blob/eab5c31be674424a408b691707b5009b5ae3b584/app/src/main/java/dev/lensflow/app/ui/LensFlowApp.kt#L141-L148) 未知动作直接忽略。把 ConnectMethod、ViewerAction、MediaKind 与 SourceCapabilities 编成可穷举类型。由同一策略返回可用、原因和替代操作，面板展示、点击复核与测试共用。先迁移 B03–B09，保持旧偏好值兼容。

**D03 · P2 · 隔离高频状态。** 把当前相机页、单元格预览、传输进度、查看位置分开订阅。任务按阶段与字节建模，替换只能解析文案的状态。统一有界调度和取消，保留现有单设备串行。缩略图、索引、用户触发动作设置独立预算，避免每个页面新建执行器。把压成一行的复杂分支拆成具名函数，先增加失败路径测试，再单独做格式化提交。

**D04 · P1 · 让构建与交付说明一致。** [build.gradle.kts L36–53](https://github.com/lbg2002/LensFlow-Public/blob/eab5c31be674424a408b691707b5009b5ae3b584/app/build.gradle.kts#L36-L53) 的 compact 引入 debug 演示源码，Full compact 还选择 debug signingConfig。[开发说明](../DEVELOPMENT.md) 描述无签名交付及外部签名流程。此处只能确认源码配置，不能由此判断线上 APK 的实际签名。建议拆出 demo 开关与明确的未签名分发构建，发行前核对两个包的签名连续性、applicationId、versionCode、标签、资产名及演示入口。不要把密钥或厂商依赖放进仓库。

**D05 · P2 · 增补自动回归。** 基线没有 .github/workflows 或 androidTest 测试源集。普通 PR 先跑 [开发说明](../DEVELOPMENT.md) 的通用版四项检查、lint 和 compact 构建。增加 Compose 测试、可注入的慢 Provider、只接单图的假接收器、可注入断点的发布器。Full 在受控构建环境单独验证，公开 PR 不依赖私有凭据。已有 [LensUiLogicTest L10–28](https://github.com/lbg2002/LensFlow-Public/blob/eab5c31be674424a408b691707b5009b5ae3b584/app/src/test/java/dev/lensflow/app/ui/LensUiLogicTest.kt#L10-L28) 适合继续覆盖成员范围，但不能替代真实 UI 状态变化与系统分享接收测试。

## 五、功能扩展顺序与完成条件

| 阶段 | 内容 | 判断是否值得交付 |
|---|---|---|
| 1 · 使用可靠 | A01–A05、B01–B03、D04。先做处理边界与复现用例 | 旧目录可定位、已选文件不扩大、目标专用文字不跨应用、任务满额可恢复。无配对证据时仍能手动成组 |
| 2 · 选片提速 | B04–B11、C01–C05、C08，按 D01–D03 分步实施 | 大库暖返回不丢位置。选择后直接看见文件数、容量、目标和限制。完成后一次点击看到本批 |
| 3 · 传输与轻量化 | C06–C07、D05，接入设备测试 | 以基线比较实际 I/O、耗时和功耗。不可牺牲回读、身份复核、断电恢复或授权范围 |
| 4 · P3 增值 | 本地“待挑选”临时集合、连拍候选、原图与修图结果一键联动对比、分享时可选去定位副本 | 不移动原图，不自动删除弱匹配项。去定位仅用于已验证格式的新副本，失败不静默改发原图。RAW 不伪造预览或承诺可脱敏 |

**暂缓开放真实 SD 卡删除。** [LensController L638–653](https://github.com/lbg2002/LensFlow-Public/blob/eab5c31be674424a408b691707b5009b5ae3b584/app/src/main/java/dev/lensflow/app/LensController.kt#L638-L653) 真实来源没有演示沙箱票据。保留该边界，先统一只读文案。未来若另立写卡项目，应单独明确设备能力、备份证据、保护状态和测试卡验收。当前本地回读成功并不等于拿到了相机端独立摘要。

继续阅读 [界面、交互和无障碍验收规格](DESIGN.md) · [既有路线](../ROADMAP.md) · [更新验收说明](../UPDATES-0.3.2.md)
