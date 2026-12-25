package dev.lensflow.app.ui

import java.io.File
import java.nio.file.Files
import java.nio.file.LinkOption

/** Fixed app-owned preview cache only. Android may expose its own cache directory through
 * an ancestor alias (/data/user/0 vs /data/data); do not accept aliases supplied by a URI. */
internal object PrivatePreviewFiles {
    private val thumb=Regex("[0-9a-f]{64}\\.thumb")
    private val detail=Regex("[0-9a-f]{64}\\.jpg")
    fun resolve(cache:File,file:File):File?=runCatching{
        val (directory,limit)=when{
            thumb.matches(file.name)->"lens-thumbs" to (8L shl 20)
            detail.matches(file.name)->"lens-detail" to (128L shl 20)
            else->return null
        }
        val base=cache.canonicalFile
        val lexical=File(cache,directory)
        val canonical=File(base,directory)
        // Only permit the system-assigned cache root alias, never an arbitrary URI alias.
        require(file.parentFile==lexical||file.parentFile==canonical)
        require(lexical.canonicalFile==canonical)
        require(!Files.isSymbolicLink(canonical.toPath())&&Files.isDirectory(canonical.toPath(),LinkOption.NOFOLLOW_LINKS))
        val target=File(canonical,file.name)
        require(file.canonicalFile==target)
        require(Files.isRegularFile(target.toPath(),LinkOption.NOFOLLOW_LINKS))
        target.takeIf{it.length() in 1L..limit}
    }.getOrNull()
}
