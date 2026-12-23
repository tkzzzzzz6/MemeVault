package com.example.memevault

import com.example.memevault.data.BoundGitHubRepo
import com.example.memevault.data.DirectShareTarget
import com.example.memevault.data.MemeCollection
import com.example.memevault.data.MemeItem
import com.example.memevault.data.OcrStatus
import com.example.memevault.data.ShareTargetUsage
import com.example.memevault.engine.MemeBackupEngine
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MemeBackupEngineTest {
  @Test
  fun backupZip_roundTripPreservesImagesMetadataCollectionsAndStats() {
    val tmpRoot = File.createTempFile("mv_backup_test", "").apply {
      delete()
      mkdirs()
    }
    try {
      val memesDir = File(tmpRoot, "memes").apply { mkdirs() }
      val imgBytes = byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A, 1, 2, 3, 4)
      val imgFile = File(memesDir, "mv_test_01.png").apply { writeBytes(imgBytes) }
      val imgSha = MemeBackupEngine.sha256OfFile(imgFile)

      val col1 = MemeCollection(id = 10L, name = "常用斗图", emoji = "🔥", createdAt = 1000L, memeCount = 1)
      val col2 = MemeCollection(id = 20L, name = "鲸鱼娘", emoji = "🐳", createdAt = 2000L, memeCount = 1)
      val meme = MemeItem(
        id = 1L,
        fileName = "mv_test_01.png",
        displayName = "已老实",
        mimeType = "image/png",
        isAnimated = false,
        width = 512,
        height = 512,
        fileSize = imgBytes.size.toLong(),
        sha256 = imgSha,
        pHash = 0x12345678L,
        ocrText = "已老实求放过",
        pinyinFull = "yilaoshiqiufangguo",
        pinyinInitials = "ylsqfg",
        tags = "动漫 鲸鱼娘",
        isFavorite = true,
        useCount = 17,
        lastUsedAt = 99999L,
        createdAt = 55555L,
        ocrStatus = OcrStatus.DONE,
        collectionIds = setOf(10L, 20L)
      )

      val manifestJson = MemeBackupEngine.buildManifestJson(
        appVersion = "1.1.0",
        collections = listOf(col1, col2),
        memes = listOf(meme),
        shareUsage = mapOf(DirectShareTarget.WECHAT to ShareTargetUsage(count = 42, lastUsedAt = 88888L)),
        customRepos = listOf(BoundGitHubRepo(id = "custom_1", owner = "foo", repo = "bar", title = "FooPack", isCustom = true)),
        importedRemoteMap = mapOf("foo/bar/a.png" to imgSha),
        exportedAt = 77777L
      )

      val zipBytesOut = ByteArrayOutputStream()
      val (exportedCount, _) = MemeBackupEngine.writeBackupZip(
        outputStream = zipBytesOut,
        manifestJson = manifestJson,
        memesDir = memesDir,
        memes = listOf(meme)
      )
      assertEquals(1, exportedCount)

      val stagingDir = File(tmpRoot, "staging")
      val unpacked = MemeBackupEngine.unpackBackupZip(
        inputStream = ByteArrayInputStream(zipBytesOut.toByteArray()),
        stagingDir = stagingDir
      )
      assertNotNull(unpacked)
      val m = unpacked!!.manifest
      assertEquals(1, m.schemaVersion)
      assertEquals("1.1.0", m.appVersion)
      assertEquals(2, m.collections.size)
      assertEquals(1, m.memes.size)
      val restored = m.memes.first()
      assertEquals("已老实", restored.displayName)
      assertEquals("已老实求放过", restored.ocrText)
      assertEquals("ylsqfg", restored.pinyinInitials)
      assertTrue(restored.isFavorite)
      assertEquals(17, restored.useCount)
      assertEquals(listOf("常用斗图", "鲸鱼娘"), restored.collectionNames)
      assertEquals(42, m.shareUsage[DirectShareTarget.WECHAT]?.count)
      assertEquals("foo/bar", m.customRepos.first().repoSlug)
      assertEquals(imgSha, m.importedRemoteMap["foo/bar/a.png"])

      val extractedFile = unpacked.extractedFilesByName["mv_test_01.png"]
      assertNotNull(extractedFile)
      assertArrayEquals(imgBytes, extractedFile!!.readBytes())
    } finally {
      tmpRoot.deleteRecursively()
    }
  }

  @Test
  fun unpackBackupZip_rejectsZipSlipTraversalPaths() {
    assertNull(MemeBackupEngine.sanitizeSingleFileName("../evil.png"))
    assertNull(MemeBackupEngine.sanitizeSingleFileName("sub/dir.png"))
    assertNull(MemeBackupEngine.sanitizeSingleFileName(".hidden"))
    assertEquals("ok_1.gif", MemeBackupEngine.sanitizeSingleFileName("ok_1.gif"))

    val tmpRoot = File.createTempFile("mv_zipslip_test", "").apply {
      delete()
      mkdirs()
    }
    try {
      val manifest = MemeBackupEngine.buildManifestJson(
        appVersion = "1.1.0",
        collections = emptyList(),
        memes = emptyList(),
        shareUsage = emptyMap(),
        customRepos = emptyList(),
        importedRemoteMap = emptyMap()
      )
      val baos = ByteArrayOutputStream()
      ZipOutputStream(baos).use { zos ->
        zos.putNextEntry(ZipEntry(MemeBackupEngine.MANIFEST_ENTRY))
        zos.write(manifest.toByteArray(Charsets.UTF_8))
        zos.closeEntry()
        zos.putNextEntry(ZipEntry("memes/../../escaped.png"))
        zos.write(byteArrayOf(1, 2, 3))
        zos.closeEntry()
      }
      val staging = File(tmpRoot, "stage")
      val unpacked = MemeBackupEngine.unpackBackupZip(ByteArrayInputStream(baos.toByteArray()), staging)
      assertNotNull(unpacked)
      assertTrue(unpacked!!.extractedFilesByName.isEmpty())
      assertTrue(!File(tmpRoot, "escaped.png").exists())
    } finally {
      tmpRoot.deleteRecursively()
    }
  }
}
