# 0.4.0 · 只读协议 / 数据边界专项

基线：dfb50661834fd1acf80bd7cfad684830e9a69610，按 docs/review-0.3.2/README.md、DESIGN.md 及两份SVG审查稿协调实施。以下为协议与桥接层；控制器、界面、构建由其它工作单并行负责。

| 项 | 协议实现 | 安全限制 |
| --- | --- | --- |
| A02/B09 | 以实际文件数/真实 MIME 构造分享候选；指定目标失效返回 TARGET_UNAVAILABLE，不自动转系统分享；精确只读URI、ClipData 保留 | 不向未选择应用交付专用提示词；系统分享须重新明确操作；目标应用接收后自身行为不由 LensFlow 保证 |
| B01 | pairAssets 现有严格可靠配对不变。weakPairCandidates 只识别同会话/卡/目录同stem唯一 JPEG+RAW，且无强capture id、拍摄时间不矛盾；confirmedPair 再次比较完整精确候选 | 弱匹配不是自动合组，不能扩大现选成员，不能作为删除证据。用户确认和本地关系由控制器/界面持久化实现 |
| B02/B04 | Asset 分开 modifiedAtMs 与 capturedAtMs；元数据弱提示哈希，不存原始路径；源摘要独立 | 不能从同名、时间、卡号线索、路径或弱提示宣称同一原件；不据此跳过复制、授权或把修改时间标拍摄日期 |
| B08/C07 | 影石文件列表未报告尺寸时保留unknown；选中后 inspectOriginal 探查授权连接的真实HTTP大小/修改字段；VerifiedOriginalSource 仅在明确前后双检合约下避免 TransferEngine 额外重复stat | 先后对象、size、路径、session、授权及完整原件GET均复核，仍需回读；没有源独立摘要则不声称源SHA证明。已核对公开Camera SDK文档，未找到可靠无线缩略图接口，暂不用原件下载冒充缩略；用户显式保存/高清读取。取消主动关闭HEAD/Range/GET |
| C06 | R50/USB已验证的app私有暂存复用，避免再写一份发布暂存；校验JPEG/CR3结构、实际目标复制SHA及最终目标回读 | 只接受app cache/camera-stage 所属文件、非符号链接、确切字节和SHA；调用者仍负责清理；对未知SAF可见中间文件保留待核对记录，不盲删 |
| C08 | PagedCameraCatalog 按现有Canon文档一基页及USB MTP目录句柄建立有界迭代；每次1..128项，包含无支持文件的扫描步数受限；已发ref不重发 | USB系统API只能返回整目录句柄数组，不能声称底层原生增量句柄；页面可能为空但hasMore=true；达到安全扫描上限或目录异常不得声称整卡完整 |
| 漏项：本地同长度替换 | MediaStore直达分享前流式SHA重新核验，无大文件复制；SAF副本复制时核对回执SHA | 同长度不同内容拒绝；授权后的外部写入无法靠临时URI锁定，不能承诺接收方最终字节不受用户后续修改影响 |

## 主机验证与局限

- Kotlin 2.3.20 纯核心可执行合成测试实际 **37/37**，包括新增三项弱配对候选、冲突/过期与弱身份不属于独立证明检查。
- Kotlin/JUnit 独立编译运行 AceWirelessReadPortTest、CanonR50ReadProviderTest、ShareSelectionShapeTest 实际 **17/17**；包含两次lookup、实际unknown列表长度读取、后验变化拒绝发布、缺实际长度拒绝GET、Canon分段读取保留已发ref。
- USB新增分页使用实际官方Android SDK platform jar 类型检查通过；不是USB硬件兼容测试。
- 未经真机验证，不声称 Canon/影石无线设备特定路径、锁屏、功耗、真实相机数据兼容；不修改真实相机、SD 卡。无影石可靠缩略图证据，保留明确占位。P3 JPEG元数据副本由独立工作单处理，不以删除部分标签声称全部地理信息已消除。
- 主机 tests 没有真实 Android 选择器/接收方与MediaStore，最终 build/Android QA 另有记录。整批启动与恢复由控制层负责；只有确证字节相关才能复用既有本地副本。
