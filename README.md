# LensFlow 光影流 · 公开候选
仅供开发预览。此公开版本与完整双相机本地测试版不同：不含佳能 CCAPI、影石 Camera SDK 或任一厂商无线适配器；支持 Android 系统选择的素材文件夹、原生媒体浏览/保存、系统及第三方应用分享。通用 USB 仅通过 Android 系统 PTP/MTP 读接口，实际设备兼容未验证。不会在相机卡中写入或删除。

开发环境 JDK 17 / Gradle 9.4.1 / AGP 9.2 / Kotlin 2.3.20 / Android Platform 37.0。开发测试使用 :core:coreChecks、:camera-android:testDebugUnitTest、:ace-camera:testDebugUnitTest、:app:testDebugUnitTest。构建 :app:assembleCompact 生成未签名候选；正式分发需由项目所有人单独签名，不能覆盖已安装的双机型私版。此目录不包含原厂文件、认证材料或签名私钥。公开版 0.3.0 是预览候选，不是正式真机验收。
 
自动检查更新仅由用户发起。公开发布地址为 lbg2002/LensFlow-Public。检查接口仅查询 GitHub /releases/latest 正式发布记录，不包含 GitHub prerelease；遇到预览候选请主动打开 Releases 页面手动下载，安装包同样需独立验证。应用只在用户本机选择、匹配包名/签名/递增版本后调用系统安装界面。
 
注意：可公开阅读不等于已经声明开源许可证。本候选尚未选择适用于原创代码的许可；第三方依赖依其许可。任何设备实测仍待验收，不能保证特定相机、MagicOS 或第三方 AI 应用支持。

[统一核心开发与私有模块接入](docs/DEVELOPMENT.md) · [体验优化路线](docs/ROADMAP.md)

[真实公版依赖/第三方通知](third-party/NOTICE.md)
