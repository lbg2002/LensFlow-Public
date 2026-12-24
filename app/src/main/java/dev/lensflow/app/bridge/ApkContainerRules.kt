package dev.lensflow.app.bridge

import java.io.*
import java.util.zip.*

internal object ApkContainerRules {
    fun check(f:File){
        // Verify completeness of all entries, with explicit limits for CPU/memory. CRC is solely a
        // corruption check, not authentication. Never unpack to disk or trust entry paths.
        ZipFile(f).use{zip->
            require(zip.size() in 1..10000 && zip.getEntry("AndroidManifest.xml")!=null){"安装包结构不完整"}
            val stream=zip.entries();val seen=HashSet<String>();var total=0L;val buf=ByteArray(65536)
            while(stream.hasMoreElements()){
                val e=stream.nextElement();require(seen.add(e.name)){"安装包条目重复"}
                if(e.isDirectory)continue
                require(e.size in 0..((256L shl 20)-total)){"安装包展开后超出限制"}
                val crc=CRC32();var n=0L
                zip.getInputStream(e).use{ins->while(true){if(Thread.currentThread().isInterrupted)throw InterruptedIOException()
                    val got=ins.read(buf);if(got<0)break;require(got>0 && got<=e.size-n){"安装包条目长度异常"};crc.update(buf,0,got);n+=got}}
                require(n==e.size && crc.value==e.crc){"安装包有损坏"};total+=n
            }
        }
    }
}
