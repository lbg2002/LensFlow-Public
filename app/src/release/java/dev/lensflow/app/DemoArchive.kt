package dev.lensflow.app
import dev.lensflow.core.*
internal object DemoArchive { val enabled=false; fun create():Pair<List<Asset>,SourcePort> = error("正式构建不提供模拟设备") }
