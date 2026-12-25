# LensFlow 光影流 · 公开核心
本公开核心尚待相机真机验收。此公开核心提供两种构建：默认通用公版不编入相机厂商无线适配器或SDK；显式完整版选用自研适配源码和依法获得的官方SDK。公版支持 Android 系统选择的素材文件夹、原生媒体浏览/保存、系统及第三方应用分享。通用 USB 仅通过 Android 系统 PTP/MTP 读接口，实际设备兼容未验证。不会在相机卡中写入或删除。

开发环境 JDK 17 / Gradle 9.4.1 / AGP 9.2 / Kotlin 2.3.20 / Android Platform 37.0。开发测试使用 :core:coreChecks、:core:test、:camera-android:testDebugUnitTest、:ace-camera:testDebugUnitTest、:app:testDebugUnitTest。构建 :app:assembleCompact 生成未签名候选；正式分发需由项目所有人单独签名，两种 APK 各自保留历史包名及原签名，公版不能覆盖已安装的双机型完整版。此目录不包含原厂文件、认证材料或签名私钥。0.4.0（版本码8）提供同源独立签名公版与完整双相机版；发布渠道与相机真机验收是不同事项。
 
检查更新仅由用户主动发起。公开发布地址为 lbg2002/LensFlow-Public。应用内默认检查正式发布记录；预览不是正式版本，仅在发布页明确查看。公开版可在用户主动确认后下载固定公开项目的正式 APK，并进行大小、SHA256、包名、版本和完整签名集合验证，再由系统安装器确认。完整版与公版使用同一公开发布源但各自选择固定资产且严格匹配包名/签名；如果本版资产缺失，则不下载另一版，也可使用本地同签名安装包升级。应用只在用户本机选择、匹配包名/签名/递增版本后调用系统安装界面。
 
许可：LensFlow 自研代码与文档采用 [MITNC-1.0（MIT + NO CLAUDE）](LICENSE)，SPDX LicenseRef-MITNC-1.0。这是源代码可见（source-available）许可，不是 OSI 认可的开源许可证。所有第三方依赖、厂商材料、Gradle Wrapper 等依各自适用许可，不受 LensFlow 自研许可的附加限制。物理相机与荣耀真机实测仍待验收，不能保证特定相机、MagicOS 或第三方 AI 应用支持。

[统一核心开发与私有模块接入](docs/DEVELOPMENT.md) · [体验优化路线](docs/ROADMAP.md)

[0.4.0 变更记录](docs/CHANGELOG.md) · [29项重构状态](docs/REFACTOR-0.4.0-STATUS.md) · [Android 验收与证据](docs/QA-0.4.0.md) · [合成性能原始数据与复现](qa/performance/README.md) · [发行与验收附件](https://github.com/lbg2002/LensFlow-Public/releases/tag/v0.4.0)

[真实公版依赖/第三方通知](third-party/NOTICE.md)

[安全更新功能与验收说明](docs/UPDATES-0.3.2.md)

[自研适配器与授权范围](adapters/README.md)
