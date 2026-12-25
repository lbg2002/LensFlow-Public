package dev.lensflow.app.ui

import org.junit.Assert.*
import org.junit.Test
import java.io.File
import java.nio.file.Files

class PrivatePreviewFilesTest {
    private val name="a".repeat(64)+".thumb"
    private fun withRoot(block:(File,File,File)->Unit){
        val dir=Files.createTempDirectory("lf-preview-").toFile()
        try{
            val canonical=File(dir,"data/cache").apply{mkdirs()}
            val alias=Files.createSymbolicLink(File(dir,"user").toPath(),File(dir,"data").toPath()).toFile()
            val cache=File(alias,"cache")
            val child=File(canonical,"lens-thumbs").apply{mkdirs()}
            val target=File(child,name).apply{writeBytes(byteArrayOf(1,2,3))}
            block(dir,cache,target)
        }finally{
            Files.walk(dir.toPath()).use{paths->paths.sorted(java.util.Comparator.reverseOrder()).forEach{Files.deleteIfExists(it)}}
        }
    }
    @Test fun admitsTrustedAndroidStyleAncestorAliasAndCanonicalTarget()=withRoot{_,cache,target->
        val lexical=File(File(cache,"lens-thumbs"),name)
        assertNotEquals(lexical,lexical.canonicalFile)
        assertEquals(target.canonicalFile,PrivatePreviewFiles.resolve(cache,lexical))
        assertEquals(target.canonicalFile,PrivatePreviewFiles.resolve(cache,target))
    }
    @Test fun rejectsTraversalOtherRootAndArbitraryAlias()=withRoot{dir,cache,target->
        assertNull(PrivatePreviewFiles.resolve(cache,File(cache,"lens-thumbs/../lens-thumbs/"+name)))
        val foreign=File(dir,name).apply{writeBytes(byteArrayOf(1))}
        assertNull(PrivatePreviewFiles.resolve(cache,foreign))
        val alias=Files.createSymbolicLink(File(dir,"outside").toPath(),target.parentFile.toPath()).toFile()
        assertNull(PrivatePreviewFiles.resolve(cache,File(alias,name)))
    }
    @Test fun rejectsLeafAndChildSymlinkAndUnrecognizedName()=withRoot{dir,cache,target->
        val foreign=File(dir,"secret").apply{writeBytes(byteArrayOf(1))}
        val child=target.parentFile!!
        val leaf=Files.createSymbolicLink(File(child,"b".repeat(64)+".thumb").toPath(),foreign.toPath()).toFile()
        assertNull(PrivatePreviewFiles.resolve(cache,leaf))
        val other=File(child,"wrong.thumb").apply{writeBytes(byteArrayOf(1))}
        assertNull(PrivatePreviewFiles.resolve(cache,other))
        Files.createSymbolicLink(File(cache.canonicalFile,"lens-detail").toPath(),child.toPath())
        assertNull(PrivatePreviewFiles.resolve(cache,File(cache,"lens-detail/"+"a".repeat(64)+".jpg")))
    }
}
