package dev.lensflow.app.bridge

import java.io.File
import java.util.zip.*
import org.junit.*
import org.junit.rules.TemporaryFolder
class ApkContainerRulesTest {
  @get:Rule val dir=TemporaryFolder()
  private fun archive(name:String,payload:ByteArray):File{
     val f=dir.newFile();ZipOutputStream(f.outputStream()).use{z->
        val e=ZipEntry(name); e.method=ZipEntry.STORED;e.crc=CRC32().also{it.update(payload)}.value;e.size=payload.size.toLong();e.compressedSize=e.size
        z.putNextEntry(e);z.write(payload);z.closeEntry()
     };return f
  }
  @Test fun syntheticContainerIsReadableNotSigned(){ApkContainerRules.check(archive("AndroidManifest.xml","SYNTHETIC-ONLY".toByteArray()))}
  @Test fun missingManifestIsRejected(){Assert.assertTrue(runCatching{ApkContainerRules.check(archive("test.txt",ByteArray(4)))}.isFailure)}
  @Test fun readsEveryEntryAndRejectsBrokenBytes(){
     val f=archive("AndroidManifest.xml","UNIQUECRCINPUT".toByteArray());val bytes=f.readBytes()
     val at=String(bytes,Charsets.ISO_8859_1).indexOf("UNIQUECRCINPUT");require(at>=0);bytes[at]=90;f.writeBytes(bytes)
     Assert.assertTrue(runCatching{ApkContainerRules.check(f)}.isFailure)
  }
}
