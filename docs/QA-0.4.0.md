# 0.4.0 验收记录与可复现证据

基线发布代码 eab5c31b（0.3.2/code7），审查基线 dfb50661834fd1acf80bd7cfad684830e9a69610。分别保存真实 APK 签名校验、主机单测、独立 Android 36 模拟器及合成算法实验。没有使用真实用户相册、手机、相机、SD 卡、真实 AI 账号或联网无线相机。不同轮次 APK 不混用为同一次验收。最终构建 commit、文件尺寸/摘要及测试结果见下方最终冻结记录；发布校验以 SHA-256 文件和签名者指纹为准。

## 三轮 UI 及真实用户入口

- 905933a：真实浅/深界面、相机与素材授权、本地保存、原图高清、单 JPEG 系统分享（接收方真实只读授权、无默认文本、和合成源 SHA 一致）、视频落点工具栏恢复；发现长按首次选择可能被抬手反选。
- e911208：实际长按恰选1、独立下一次点击恰取消0、长按拖选和横扫2项、隐藏选择保留、全 JPEG 格式行去重、保存两张 JPEG 后出现精确批次并看到红蓝像素，浅色状态栏图标正确。320dp/1.5字号见实际图片，系统首次沉浸提示导致本轮后续分享自动化未执行。
- 4f62671：保存合成 JPEG 后本地真实可视网格，待挑选集合、320dp/1.5字号查看及分享面板、2倍字号深色设置/滚动末端、横屏、紫色圆角离线更新实际通过。相机素材网格出现灰占位，即使合成 provider 声明缩略能力；该轮正向 EXIF 机身序列候选未通过，原系统平台 ExifInterface 缺失所需字段。两者均以真实验收发现为目的修复，而非报告为通过。
- ordinary share 含人工 GPS 的 JPEG：原始 31,545B SHA256 149d548...，接收方依旧同长度、临时准确只读 grant、无文本，但 SHA256 为 ef38d8d613982aa22dae249957b0a3570c879b7773412507ef0d4681aacfdaa0。离线精确复现：仅将四个 TIFF GPS 经纬方向/值的52字节归零，其他字节（含 XMP）完全未改，就达到接收方 SHA。Android MediaStore 自动位置脱敏；LensFlow 不修改本地原图/不转码、仍严格核验发布回执；接收端不能宣称字节恒等，不请求额外定位权限，不绕过系统的保护。普通分享UI已明示；主动隐私副本为另一个严格 JPEG 处理路径。
- 生命周期独立 P1 审查发现未启动的应用级批次占位可能因关闭 Activity/FGS 启动失败永远无法释放。a52001a 等提交实现原子 queued/running 票据、关闭只释放本批未启动占位、真正已运行任务仍在 finally 释放、过期 callback 不泄漏/不抢新任务。真实设备旋转/系统限制仍需测，不声称完全迁移 ViewModel。
- 10f7295：本地连拍证据改为严格有界 JPEG 第一 SOS 前 APP1/TIFF 只读解析器（2 MiB/128段，冲突 EXIF/重复所需字段/不可信偏移/编码/缺时区拒绝）；正向与恶意合成 JUnit 通过。机身标识仅内存哈希、人工近邻建议不代表同拍认证，不自动操作文件。
- d9178b8：真实 Android 36 provider native loadThumbnail 两次返回160×120；诊断缓存目录 lexical /data/user/0/... 与规范 /data/data/... 不同。原缓存路径检查会拒绝合法缓存。仅准许系统分配的固定 app 缓存根原/正规范路径，拒任意其他别名、目录/文件 symlink、路径穿越、非精确哈希名称或大小；主机回归覆盖。没有开放未知 provider 读权限。
- UI 截图及合成接收器/性能夹具原始文件可从 [Release 验收证据附件](https://github.com/lbg2002/LensFlow-Public/releases/tag/v0.4.0) 核对。所有图像是合成媒体，不是图像生成的界面原型；旧版及中间候选与最终生产树的差异详列以上。

## 主机局部性能

完整原始 CSV、代码和复现入口见 [qa/performance](../qa/performance/README.md)。同 R7000 同样本 9 次交错 JVM 调用，增量图库配对与旧配对结果逐页完全一致：

|样本|旧 p50 ms|新 p50 ms|
|---:|---:|---:|
|1000|16.274|5.669|
|3600|164.081|18.960|
|10000|922.241|32.500|

10000 项 p95 1063.839→41.153 ms，处理配对行 1,396,108→10000。合成36次小缓存写入/10000目录项 857.553→162.173 ms（36次目录扫描→1次）；SQLite 主机 first80 JSON 26.677→0.296 ms。只衡量对应局部工作，不是手机全链路延迟、真实照片解码速度、功耗或 Wi-Fi 性能。

## 独立 Android 实测（原始性能证据用 e911208）

同 R7000 2 vCPU/1536 MiB Android 36 独立 guest，520×1040/200dpi SwiftShader，单次顺序测试，不使用用户设备。三个不同 SAF root 为确定性合成 1k/3.6k/10k JPEG，同一小合成画面。**只有首36项实际入相册、15项可见**；数据来自 UI dump 观察上界、短滚动与 dumpsys，不代表全部一万张浏览。冷态顺序偏差、主机活动和软件 GPU 会影响，10k 暖返回略慢：

|合成根规模|首次可见上界 ms 旧→新|同进程暖返 ms 旧→新|短滚动 p95 ms 旧→新|暖 PSS KiB 旧→新|
|---:|---:|---:|---:|---:|
|1000|7548.5→3281.5|5782.6→2937.7|150→85|46392→44886|
|3600|3656.0→3283.3|2757.2→2683.5|109→93|56532→45261|
|10000|3658.7→3348.3|2723.8→2792.3|105→93|56600→45962|

原始证据压缩包 SHA256 ccb1e89017d627d8f9bffe39f80ea2972f90479ec8f8af3ae00cbcbf7b380cea，992310 B，包含各场景截图/UI XML/gfxinfo/PSS、脚本、夹具及 README。解压到**新的隔离目录**，按附件 README 用 JDK17 + Android 官方 SDK36 编译其独立测试 fixture，严禁指定个人设备或已有 AVD。基线 APK SHA256 970f545fb34571eefaa1d1537f894e694ca6bd15d0e01f5c6cf9f62e34a4c08a；e911208 APK SHA256 7c9233da73e49e8b7764b2ac0c9bf5cb4d4a45d169e7dbb6b2a12809cf0c1b3d。示例：

```bash
bash run-perf.sh /path/Android/Sdk /path/LensFlow-Public-0.3.2.apk \
  970f545fb34571eefaa1d1537f894e694ca6bd15d0e01f5c6cf9f62e34a4c08a \
  dev.lensflow.app.community.preview /new-qa-dir/perf_ui.py /new-output-dir \
  /path/e911-public.apk 7c9233da73e49e8b7764b2ac0c9bf5cb4d4a45d169e7dbb6b2a12809cf0c1b3d
```

实际平台同签名 `adb install -r` 从 code7→code8 通过，不卸载；旧版原件/设置定位脚本未成功建立持久样本，不能据此宣称数据迁移通过。早期分页 UI 脚本把叶子 Element 布尔值当 false 未执行实际点击；真实是否追加三页另列结果。没有实测线上正式 APK 下载/系统安装、真实荣耀 MagicOS、高刷/整机功耗/真实相机吞吐。旧机真实签名连续性是静态实际核验，不是全部系统升级验收。

## 最终冻结验收记录

本次生产冻结：d9178b8fbc1ee0a6a491ef5aa1caac64d0fb4aa9（公开整理后的等价提交 ed9db48d1693b6dafc0d581d3e2e8987d9d32120），Git tree f0b99978189c95e7412f192236e9ae0916ca52f0。随后只增加此发行文档与 README/许可说明/开发说明，不改变生产/测试代码。175 个冻结文件与公开白名单逐项一致。

|版本|包名|大小 B|SHA-256|
|---|---|---:|---|
|Public 0.4.0/code8|dev.lensflow.app.community.preview|2538151|7e551cad7339f9e35ae3a87db01042bf2cbd41c4573d15bf9a8052af99e2f1b2|
|Full 0.4.0/code8|dev.lensflow.app.preview.compact.ace.sdk|8412375|4d3b4b7ca6e19f603f1129c78461a6844c5b5a0ef3870b813f0b4995a37c178b|

分别以实际原有签名完成校验，公版 SHA-256 证书指纹 197799b466de94bad5609dab846e64c88532412efdc9861875dfd8620c4298a9，完整版 3feaccf8f9f31f7944a287603c1deb05db96085501cc70fd10fd54e4c01c284b。均通过 APK Zip CRC/签名、ABI/16KiB zipalign 检查；公/完整分别4/8个原生库，每个哈希与 0.3.2 完全一致。实际解析 runtime 非厂商依赖55/107、厂商0/11，与历史无增减；真实合并 manifest 权限、导出组件、网络安全配置无变化。公版增长151664 B、完整版增长155211 B。正式发布附两版分别的第三方许可与SHA文件；不公开独立SDK、原厂受限参考文档、账号或签名钥匙，libusb 仍无独立对应源码版本审计结论（见 LEGAL）。

- 公版 Gradle 198 tasks（27 executed/171 up-to-date）；JUnit 118/118（app90/core7/Ace18/通用camera3），独立39核心检查全过，lint 0 error/40 warnings。
- 完整版 Gradle 250 tasks（84 executed/166 up-to-date）；JUnit 127/127（app90/core7/Ace18/camera12），独立39核心检查全过，lint 0 error/44 warnings。
- 环境均为官方 Android API37/Build Tools36、Gradle9.4.1、JDK17；真实 Android 36 隔离模拟器仅用于公版及合成媒体入口，不冒称完整无线 SDK 在真实设备中已通过。
- 三轮联系表：round1 543645 B SHA256 07207082a97593c16ecacc856acab59a3030162b8bc5b7b03909a276360408b3；round2 240365 B SHA256 e98da235d91a9cd69d14f4996476184bf7e9d433c0ecba9aae0f38d905ddf73c；round3 567801 B SHA256 a9d7aad1765a92efa109df619c935e8f684640c64c21383d386093680d86c313。红色/未通过标记表示对应中间候选的真实问题，而非把该轮当最终截图。

### 最终 d9178b8 原生短验边界

最后真实 Android 36 冷启动已安装精确 SHA 对应公版和合成 fixture：首次因 QA harness 错读自身 __pycache__ 文件夹，在进入应用前终止；修复 harness 后唯一一次重试确遇 Android 系统级 “System UI isn't responding” 对话框遮挡相机素材入口。此前 61a405c 性能短页两次同样系统 ANR，未完成页点击。无进一步反复冷启动。不把系统 UI 自动化失败冒充 LensFlow 软件错误，也不冒称最终候选已正向通过这些入口。最终缩略图 cache alias 兼容、严格 EXIF parser 正向近邻、隐私副本接收及三页连续加载尚未在最终 APK 真实操作复验；相应纯主机回归、实际诊断和独立源码审查已过，先前真实截图/保存/分享仍为其准确版本的证据。真实 R50、Ace Pro、荣耀设备测试继续为下一轮优先项。
