# LensFlow 光影流

**现在仅维护和发行完整双相机版（Full ARM64）。** 项目采用统一公开源码，完整应用支持佳能 EOS R50、Insta360 Ace Pro 的适配，以及 Android 系统素材文件夹、原生媒体浏览、保存、分享和通用 USB PTP/MTP 只读接口。相机真机和荣耀 MagicOS 仍待验收，不承诺所有硬件兼容；不会在相机卡中写入或删除。

## 下载与使用

**[下载 LensFlow 0.4.0 完整版 APK（ARM64）](https://github.com/lbg2002/LensFlow-Public/releases/download/v0.4.0/LensFlow-Full-0.4.0-ARM64.apk)** · [查看最新正式发布与校验文件](https://github.com/lbg2002/LensFlow-Public/releases/latest)

完整版的应用包名为 `dev.lensflow.app.preview.compact.ace.sdk`，延续原有签名；同签名、版本号递增的安装包可通过 Android 系统确认原位升级。往后只新增完整版本发行资产 `LensFlow-Full-<version>-ARM64.apk`，并附第三方许可及 SHA256 校验文件。历史版本与历史通用公版 APK 保留，不再作为面向用户的维护或发行渠道。

应用内更新仅由用户主动发起，固定读取本项目正式 GitHub Releases。完整版只接受其本版资产，并检查大小、SHA256、包名、递增版本和完整签名集合，最终由系统安装器确认。已有历史公版是不同包名和签名的应用，不能原位升级成完整版；其更新器不会改装完整版或跨版下载。若希望使用完整版，请先按需备份历史公版资料，再单独下载安装。

## 开发

公开源码仍是唯一维护来源；无需厂商 SDK 的构建保留为开发、CI 与自动化回归检查入口，不代表第二个发行产品。完整版需要合法授权的官方 Maven 依赖；仓库不含 SDK 原件、私密参考、认证材料或签名私钥。开发环境为 JDK 17 / Gradle 9.4.1 / AGP 9.2 / Kotlin 2.3.20 / Android Platform 37.0；具体构建、签名与发行门禁见 [统一源码开发与完整版发行](docs/DEVELOPMENT.md)。

许可：LensFlow 自研代码与文档采用 [MITNC-1.0（MIT + NO CLAUDE）](LICENSE)，SPDX LicenseRef-MITNC-1.0。这是源代码可见（source-available）许可，不是 OSI 认可的开源许可证。所有第三方依赖、厂商材料、Gradle Wrapper 等依各自适用许可，不受 LensFlow 自研许可的附加限制。

[v0.5.0 苹果风美化与功能增强任务书](docs/OPTIMIZATION-TASK-0.5.0.md) · [体验优化路线](docs/ROADMAP.md) · [0.4.0 变更记录](docs/CHANGELOG.md) · [29项重构状态](docs/REFACTOR-0.4.0-STATUS.md) · [Android 验收与证据](docs/QA-0.4.0.md) · [合成性能数据与复现](qa/performance/README.md)

[第三方通知（SDK-free 基线）](third-party/NOTICE.md) · [既有安全更新实现](docs/UPDATES-0.3.2.md) · [自研适配器与授权范围](adapters/README.md)
