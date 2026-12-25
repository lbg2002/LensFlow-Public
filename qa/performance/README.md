# LensFlow 0.4.0 C01–C05 性能实验（R7000）
所有资产、文件名、相机标识和数据为确定性合成夹具，无个人照片、真实相机、SD 卡或网络连接。**不是手机/Android 实测，也非整机启动、滚动帧率、RSS、耗电、Wi-Fi 速度或真实媒体解码指标。**

## 实验环境及复现
- 同一 R7000（Ryzen 7 4800H、16 逻辑处理器、约30 GiB RAM，Linux 7.0.0-43-generic），2026-12-25。基线代码提交见 baseline-commit.txt。
- JDK17.0.21.1，Gradle 9.4.1 自带 Kotlin 2.3.0 编译类，独立 JVM（-Xmx256m、ActiveProcessorCount=2），nice 15，不跑 GPU/Android 模拟器。SQLite host Python 3.10.20 / SQLite 3.51.2。
- 目录实验先运行一次 1,000 项每方案 JIT 预热，校验每页与旧方案配对/顺序完全一致，另做修订文件校验；再对每个规模交替运行旧/新 9 次。不是冷启动：JIT/OS 缓存及系统其它活动会影响数值。p50 取排序中位，p95 使用 nearest-rank（这里样本较少，等于最大值）。CPU 指标为当前工作线程 CPU 时间，不代表 Android 系统总 CPU。
- 磁盘实验各规模独立临时 app cache-like 目录，种子为 1 字节的安全命名 .thumb 文件，36次同名替换为2字节；不实际解码、没有高水位压力和真实摄像机。每规模先两方案各一次预热，交替7次。旧非 Ace 分支每写全目录 listFiles+sumOf(length)，新实际 PreviewFileCache 每实例1次初始化，逐文件注册及读取。files_examined 含初始化候选名+每轮注册/读取的文件检查，为操作级计数，不是 OS syscall 数量；初始化中的 canonical/metainfo 成本实际进入时间。水位、固定缓存上限、拒绝超界及异名文件保护由 JUnit 回归覆盖。
- SQLite 使用与 app 相同字段/position 唯一索引及 JSON 结构，内存数据库；旧全表遍历/解析与新首屏80组 keyset（读取第81项仅判断更多）各预热一次，交错11次。它孤立了 SQL/JSON 成本；不是 SDK SQLite 实测，不含 SQLite 冷文件、JNI、ContentResolver 授权查询或实际 provider 延迟。首屏模型查询80只指本方案上限设计，实际 provider 数需生产集成独立实测。
- 运行：`JAVA_HOME=/usr/lib/jvm/java-17-openjdk-amd64 GRADLE_HOME=/path/gradle-9.4.1 bash qa/performance/run.sh 9 > paired.csv 2> catalog-raw.csv`
- 运行：`JAVA_HOME=/usr/lib/jvm/java-17-openjdk-amd64 GRADLE_HOME=/path/gradle-9.4.1 bash qa/performance/run-cache.sh > cache.csv 2> cache-raw.csv`
- 运行：`nice -n15 python3 qa/performance/sqlite_page_bench.py > sqlite.csv 2> sqlite-raw.csv`
- 原始逐次 CSV 与汇总 CSV 保存在此目录；baseline-r7000.csv 为修改前旧目录算法单独7次参考（完整配对对照以后者的同进程9轮为准）。

## 安全语义与覆盖
- GalleryIndex 复用原 pairAssets，按受影响的同 epoch/storage/folder 强 capture-ID 与 stem 连通桶重算；不创造弱匹配配对，歧义仍 fail-closed。删除/修改必须返回旧及新成员；以 first ref 作为展示键，真实操作必须以原 revision/Ref 进行授权和快照校验。
- 保留每次 orderedRefs 的快照复制成本，基准未将其跳过；最坏同桶所有记录冲突会重算大桶，故不能声称无条件 O(N)。
- PreviewFileCache 只接触 app 自有严格哈希命名文件；一次初始化、精确注册字节、水位96/80MiB、可见 pin、拒收无法安全纳入的新文件。原图、分享/传输校验不受影响。
- VisiblePreviewScheduler 仅当前可见集合（≤128）和一个活跃任务、有限重试/短退避；无常驻线程、定时轮询；退出前台时取消 generation，过期结果不可写回。持续滚动、取消与复用由回归约束；具体 Compose 帧率、HarmonyOS/MagicOS 行为仍待真机。
- SessionCache 保持原 SQLite schema，不迁移授权、保存数据只用于离线只读目录；readPage 默认80且最多256，save后失效上一游标。兼容 read() 整量入口只为明确需要全部数据的调用，首屏与暖返必须使用分批入口才能实现 C01/C02。
- 实际 R7000 K2+JUnit 4.13.2 新测试 10/10 (GalleryIndexTest 4、VisiblePreviewSchedulerTest 3、PreviewFileCacheTest 3)。被测基础库输入不包含真实厂商 SDK。
- 真实 APK、Android 合成图库首屏/滑动与断线分页迟到由整合后 QA 另验；本报告不替代生产调用链的验收。

## 最终可追溯汇总（p50 / p95 ms）
|合成规模|全量目录处理旧→新 p50/p95|每36次缓存写入旧→新 p50/p95|内存 SQLite 首屏旧→新 p50/p95|
|---:|---|---|---|
|1,000|16.274/26.066 → 5.669/9.384|80.722/82.729 → 21.090/21.825|2.367/2.706 → 0.217/0.232|
|3,600|164.081/235.216 → 18.960/26.794|304.041/305.646 → 59.624/64.922|8.936/11.806 → 0.260/0.310|
|10,000|922.241/1063.839 → 32.500/41.153|857.553/873.938 → 162.173/169.545|26.677/31.400 → 0.296/0.352|

10k 合成目录算法 p50 降低96.5%（28.4×），p95 降低96.1%；重复配对输入1,396,108→10,000，最终逻辑组6,053一致。磁盘扫描36→1，合成写入测试 p50 降低81.1%，包括一次初始化；SQLite首屏只解码80条，p50降低98.9%。以上是各自局部工作负载，不可累乘为整机速度、网络吞吐或功耗改善。
