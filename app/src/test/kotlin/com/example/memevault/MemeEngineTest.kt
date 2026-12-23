package com.example.memevault

import com.example.memevault.data.ChatImportSource
import com.example.memevault.data.DirectShareTarget
import com.example.memevault.data.MemeItem
import com.example.memevault.data.OcrStatus
import com.example.memevault.data.ShareTargetUsage
import com.example.memevault.engine.ChatAppMediaImporter
import com.example.memevault.engine.GitHubMemePackSource
import com.example.memevault.engine.MemeSender
import com.example.memevault.engine.PerceptualHash
import com.example.memevault.engine.PinyinIndexer
import com.example.memevault.engine.ShizukuCacheImporter
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MemeEngineTest {
  @Test
  fun pinyinIndexer_buildsFullAndInitialsForChineseAndEnglish() {
    val idx = PinyinIndexer.buildIndex("已老实，求放过 OK")
    assertEquals("yilaoshiqiufangguook", idx.full)
    assertEquals("ylsqfgok", idx.initials)
  }

  @Test
  fun memeItem_matchesChinesePinyinInitialsAndMultiTermQuery() {
    val py = PinyinIndexer.buildIndex("已老实 求放过", "猫猫 委屈")
    val meme = dummyMeme(
      id = 1L,
      ocrText = "已老实 求放过",
      tags = "猫猫 委屈",
      pinyinFull = py.full,
      pinyinInitials = py.initials
    )

    assertTrue(meme.matchesQuery("老实"))
    assertTrue(meme.matchesQuery("laoshi"))
    assertTrue(meme.matchesQuery("yls"))
    assertTrue(meme.matchesQuery("mm yls"))
    assertFalse(meme.matchesQuery("下班"))
  }

  @Test
  fun perceptualHash_clustersSimilarHashesByHammingDistance() {
    val baseHash = 0x55AA33CC11223344L
    val nearHash = baseHash xor 0b101L // Hamming distance 2
    val farHash = baseHash.inv()        // Hamming distance 64

    assertEquals(2, PerceptualHash.hammingDistance(baseHash, nearHash))
    assertEquals(64, PerceptualHash.hammingDistance(baseHash, farHash))

    val m1 = dummyMeme(id = 1L, pHash = baseHash, width = 800, height = 800)
    val m2 = dummyMeme(id = 2L, pHash = nearHash, width = 400, height = 400)
    val m3 = dummyMeme(id = 3L, pHash = farHash, width = 600, height = 600)

    val groups = PerceptualHash.findSimilarGroups(listOf(m1, m2, m3), maxDistance = 6)
    assertEquals(1, groups.size)
    assertEquals(listOf(1L, 2L), groups.first().memes.map { it.id })
    assertEquals(2, groups.first().maxDistance)
  }

  @Test
  fun githubRepoParser_handlesSlugAndTreeUrls() {
    val slug = GitHubMemePackSource.parseGitHubRepoSpec("aliccc1315/dafeiyu-stickers", customSubpath = "stickers")
    assertNotNull(slug)
    assertEquals("aliccc1315", slug!!.owner)
    assertEquals("dafeiyu-stickers", slug.repo)
    assertEquals("stickers", slug.subpath)

    val treeUrl = GitHubMemePackSource.parseGitHubRepoSpec("https://github.com/walinejs/emojis/tree/main/hoyoverse-hi3")
    assertNotNull(treeUrl)
    assertEquals("walinejs", treeUrl!!.owner)
    assertEquals("emojis", treeUrl.repo)
    assertEquals("main", treeUrl.branch)
    assertEquals("hoyoverse-hi3", treeUrl.subpath)

    assertNull(GitHubMemePackSource.parseGitHubRepoSpec("invalid-single-token"))
  }

  @Test
  fun registryParser_parsesPacksFiltersNsfwAndMergesBundledMeta() {
    val sampleJson = """
      {
        "schemaVersion": 1,
        "packs": [
          {
            "id": "dafeiyu",
            "title": "大肥鱼 · 鲸鱼娘",
            "emoji": "🐳",
            "description": "中文配文动图",
            "author": "aliccc1315",
            "owner": "aliccc1315",
            "repo": "dafeiyu-stickers",
            "branch": "main",
            "subpath": "stickers",
            "tags": ["AI小人", "动图"],
            "license": "MIT",
            "approxCount": 48,
            "previews": ["thinking_1.png", "head_pat.gif"],
            "safeForWork": true,
            "featured": true
          },
          {
            "id": "unsafe-pack",
            "title": "Blocked",
            "owner": "foo",
            "repo": "bar",
            "license": "MIT",
            "safeForWork": false
          }
        ]
      }
    """.trimIndent()

    val packs = GitHubMemePackSource.parseRegistryJson(
      rawJson = sampleJson,
      bundledCounts = mapOf("dafeiyu" to 10),
      bundledPreviewAssets = mapOf("dafeiyu" to listOf("github_memes/dafeiyu_thinking_1.png"))
    )
    assertEquals(1, packs.size)
    val p = packs.first()
    assertEquals("dafeiyu", p.id)
    assertEquals(10, p.bundledCount)
    assertEquals(48, p.approxCount)
    assertEquals(listOf("AI小人", "动图"), p.tags)
    assertEquals(listOf("thinking_1.png", "head_pat.gif"), p.previewPaths)
    assertEquals(listOf("github_memes/dafeiyu_thinking_1.png"), p.bundledPreviewAssets)
    assertTrue(p.isFeatured)
    assertTrue(p.isFromRegistry)
  }

  @Test
  fun cdnDownloadUrls_prefersJsDelivrUpTo20MbAndBypassesFor20To25Mb() {
    assertEquals(25L * 1024L * 1024L, GitHubMemePackSource.MAX_ONLINE_IMAGE_BYTES)
    assertEquals(20L * 1024L * 1024L, GitHubMemePackSource.JSDELIVR_MAX_IMAGE_BYTES)

    // 8 MB GIF (<= 20 MB): prefers jsDelivr CDN first, falls back to Raw
    val under20 = GitHubMemePackSource.buildCandidateDownloadUrls(
      owner = "AstrBotDevs",
      repo = "astrbot-seio-stickers",
      branch = "main",
      repoPath = "stickers/042_坐牢2.gif",
      sizeBytes = 8L * 1024L * 1024L
    )
    assertEquals(2, under20.size)
    assertTrue(under20[0].contains("jsdelivr.net/gh/AstrBotDevs/astrbot-seio-stickers@main/"))
    assertTrue(under20[1].startsWith("https://raw.githubusercontent.com/AstrBotDevs/astrbot-seio-stickers/main/"))

    // 22 MB GIF (20-25 MB): bypasses jsDelivr 20 MB cap directly to Raw
    val over20 = GitHubMemePackSource.buildCandidateDownloadUrls(
      owner = "example",
      repo = "big-gifs",
      branch = "main",
      repoPath = "stickers/long_anim.gif",
      sizeBytes = 22L * 1024L * 1024L
    )
    assertEquals(1, over20.size)
    assertTrue(over20[0].startsWith("https://raw.githubusercontent.com/example/big-gifs/main/"))
  }

  @Test
  fun fullPackParsers_extractSubfolderCategoriesAndEnforce25MbCap() {
    val repo = GitHubMemePackSource.parseGitHubRepoSpec("NooAcc/astrbot-meme-IzumiHiyori", customSubpath = "memes")!!
    val jsDelivrJson = """
      {
        "files": [
          { "name": "/README.md", "size": 1200 },
          { "name": "/memes/happy/a1.png", "size": 32000 },
          { "name": "/memes/surprised/b2.gif", "size": 8400000 },
          { "name": "/memes/angry/huge.gif", "size": 27000000 },
          { "name": "/memes/preview.png", "size": 50000 }
        ]
      }
    """.trimIndent()
    val fromJsDelivr = GitHubMemePackSource.parseJsDelivrFlatFilesJson(jsDelivrJson, repo)
    assertEquals(2, fromJsDelivr.size)
    assertEquals("happy", fromJsDelivr[0].category)
    assertFalse(fromJsDelivr[0].isAnimated)
    assertEquals("surprised", fromJsDelivr[1].category)
    assertTrue(fromJsDelivr[1].isAnimated)

    val ghTreeJson = """
      {
        "tree": [
          { "path": "memes/happy", "type": "tree" },
          { "path": "memes/happy/c3.webp", "type": "blob", "size": 22500000 },
          { "path": "memes/tools/ignored.png", "type": "blob", "size": 10000 }
        ]
      }
    """.trimIndent()
    val fromTree = GitHubMemePackSource.parseGitHubTreeJson(ghTreeJson, repo)
    assertEquals(1, fromTree.size)
    assertEquals("c3.webp", fromTree[0].fileName)
    assertEquals("happy", fromTree[0].category)
    // 22.5 MB file must bypass jsDelivr directly to Raw
    assertEquals(1, fromTree[0].candidateUrls.size)
    assertTrue(fromTree[0].candidateUrls[0].startsWith("https://raw.githubusercontent.com/"))
  }

  @Test
  fun edgeThumbnailProxyAndJsDelivrCircuitBreaker_workAsExpected() {
    GitHubMemePackSource.resetCircuitBreakerForTest()
    val origUrls = GitHubMemePackSource.buildCandidateDownloadUrls(
      owner = "AstrBotDevs",
      repo = "astrbot-seio-stickers",
      branch = "main",
      repoPath = "stickers/042_坐牢2.gif",
      sizeBytes = 400_000L
    )
    assertEquals(2, origUrls.size)

    // Large / animated GIF: uses wsrv.nl static 200px WebP first with original fallbacks
    val gifThumbUrls = GitHubMemePackSource.buildThumbnailUrls(
      candidateOriginalUrls = origUrls,
      sizeBytes = 400_000L,
      isAnimated = true,
      maxEdgePx = 200
    )
    assertTrue(gifThumbUrls[0].startsWith("https://wsrv.nl/?url="))
    assertTrue(gifThumbUrls[0].contains("output=webp"))
    assertTrue(gifThumbUrls[0].contains("n=1"))
    assertTrue(gifThumbUrls.contains(origUrls.last()))

    // Small static PNG (<= 250 KB): bypasses wsrv.nl directly to HTTP/2 CDN!
    val smallStaticThumbUrls = GitHubMemePackSource.buildThumbnailUrls(
      candidateOriginalUrls = origUrls,
      sizeBytes = 48_000L,
      isAnimated = false,
      maxEdgePx = 200
    )
    assertEquals(origUrls, smallStaticThumbUrls)

    // After 2 consecutive wsrv.nl failures, global wsrv circuit breaker trips
    GitHubMemePackSource.markWsrvFailureForTest()
    GitHubMemePackSource.markWsrvFailureForTest()
    assertTrue(GitHubMemePackSource.isWsrvBlocked())
    assertEquals(origUrls, GitHubMemePackSource.buildThumbnailUrls(origUrls, sizeBytes = 400_000L, isAnimated = true))

    // Plan B thumb bundle URLs prioritize jsDelivr CDN orphan branch before Raw & Release
    val bundleUrls = GitHubMemePackSource.buildThumbBundleUrls("seio")
    assertTrue(bundleUrls.first().contains("jsdelivr.net/gh/tkzzzzzz6/MemeVault@plaza-thumbs-cdn/seio-thumbs.zip"))
    assertTrue(bundleUrls.any { it.contains("releases/download/plaza-thumbs/seio-thumbs.zip") })

    // Once a >50 MB repo trips jsDelivr 403 breaker, subsequent URLs bypass jsDelivr immediately
    GitHubMemePackSource.markJsDelivrBlocked("AstrBotDevs", "astrbot-seio-stickers")
    val afterBreaker = GitHubMemePackSource.buildCandidateDownloadUrls(
      owner = "AstrBotDevs",
      repo = "astrbot-seio-stickers",
      branch = "main",
      repoPath = "stickers/203_补水.gif",
      sizeBytes = 400_000L
    )
    assertEquals(1, afterBreaker.size)
    assertTrue(afterBreaker[0].startsWith("https://raw.githubusercontent.com/"))
    GitHubMemePackSource.resetCircuitBreakerForTest()
  }

  @Test
  fun shareTargets_sortByUsageCountThenRecencyThenCuratedPriority() {
    val installed = listOf(
      DirectShareTarget.WECHAT,
      DirectShareTarget.QQ,
      DirectShareTarget.TELEGRAM,
      DirectShareTarget.DISCORD
    )
    val usage = mapOf(
      DirectShareTarget.DISCORD to ShareTargetUsage(count = 5, lastUsedAt = 100L),
      DirectShareTarget.QQ to ShareTargetUsage(count = 2, lastUsedAt = 300L),
      DirectShareTarget.TELEGRAM to ShareTargetUsage(count = 2, lastUsedAt = 500L)
    )
    val sorted = MemeSender.sortTargetsByUsage(installed, usage)
    assertEquals(
      listOf(
        DirectShareTarget.DISCORD,   // highest count (5)
        DirectShareTarget.TELEGRAM,  // tied count (2), more recent (500 > 300)
        DirectShareTarget.QQ,        // tied count (2), older (300)
        DirectShareTarget.WECHAT     // unused (0)
      ),
      sorted
    )
  }

  @Test
  fun chatMediaClassifier_recognizesWeChatQqTelegramAndSocialApps() {
    assertEquals(ChatImportSource.WECHAT, ChatAppMediaImporter.classifyMediaPath("Pictures/WeiXin/", "WeiXin"))
    assertEquals(ChatImportSource.QQ, ChatAppMediaImporter.classifyMediaPath("Pictures/QQImage/", "QQImage"))
    assertEquals(ChatImportSource.QQ, ChatAppMediaImporter.classifyMediaPath("Tencent/QQ_Images/", "QQ_Images"))
    assertEquals(ChatImportSource.TELEGRAM, ChatAppMediaImporter.classifyMediaPath("Pictures/Telegram/", "Telegram"))
    assertEquals(
      ChatImportSource.TELEGRAM,
      ChatAppMediaImporter.classifyMediaPath("Android/media/org.telegram.messenger.web/Telegram/Telegram Images/", "Telegram Images")
    )
    assertEquals(
      ChatImportSource.WHATSAPP,
      ChatAppMediaImporter.classifyMediaPath("Android/media/com.whatsapp/WhatsApp/Media/WhatsApp Stickers/", "WhatsApp Stickers")
    )
    assertEquals(
      ChatImportSource.KOOK,
      ChatAppMediaImporter.classifyMediaPath("Android/media/cn.kaiheila/images/", "images")
    )
    assertEquals(ChatImportSource.DISCORD, ChatAppMediaImporter.classifyMediaPath("Pictures/Discord/", "Discord"))
    assertEquals(ChatImportSource.FEISHU, ChatAppMediaImporter.classifyMediaPath("Pictures/Lark/", "Lark"))
    assertEquals(ChatImportSource.BILIBILI, ChatAppMediaImporter.classifyMediaPath("Pictures/Bilibili/", "Bilibili"))
    assertEquals(
      ChatImportSource.XIAOHONGSHU,
      ChatAppMediaImporter.classifyMediaPath("DCIM/Camera/", "Camera", "Camera_XHS_1795755633130.jpg")
    )
    assertEquals(
      ChatImportSource.STICKERS,
      ChatAppMediaImporter.classifyMediaPath("Download/", "Download", "1755412504548.webp")
    )
    // Must ignore personal camera photos and MemeVault's own export albums
    assertNull(ChatAppMediaImporter.classifyMediaPath("DCIM/Camera/", "Camera", "IMG_20260614_192538.jpg"))
    assertNull(ChatAppMediaImporter.classifyMediaPath("Pictures/MemeVault/", "MemeVault", "meme.png"))
    assertNull(ChatAppMediaImporter.classifyMediaPath("Pictures/MemeVaultQuick/", "MemeVaultQuick", "meme.png"))
  }

  @Test
  fun weChatDatXorDecoder_recoversPngGifWebpAndRejectsRandomBytes() {
    val rawPng = byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A, 0x00, 0x00, 0x00, 0x0D, 0x49, 0x48)
    val rawGif = "GIF89a\u0001\u0000\u0001\u0000\u0000\u0000".toByteArray(Charsets.ISO_8859_1)
    val rawWebp = "RIFF\u0010\u0000\u0000\u0000WEBPVP8 ".toByteArray(Charsets.ISO_8859_1)

    fun xorWith(src: ByteArray, key: Int): ByteArray = ByteArray(src.size) { ((src[it].toInt() and 0xFF) xor key).toByte() }

    // Unencrypted standard headers pass straight through
    assertTrue(rawPng.contentEquals(ChatAppMediaImporter.decodeRawOrWeChatXorImage(rawPng)))
    assertTrue(rawGif.contentEquals(ChatAppMediaImporter.decodeRawOrWeChatXorImage(rawGif)))
    assertTrue(rawWebp.contentEquals(ChatAppMediaImporter.decodeRawOrWeChatXorImage(rawWebp)))

    // XOR-encoded WeChat .dat bytes recover exact original magic bytes
    assertTrue(rawPng.contentEquals(ChatAppMediaImporter.decodeRawOrWeChatXorImage(xorWith(rawPng, 0x5A))))
    assertTrue(rawGif.contentEquals(ChatAppMediaImporter.decodeRawOrWeChatXorImage(xorWith(rawGif, 0xC3))))
    assertTrue(rawWebp.contentEquals(ChatAppMediaImporter.decodeRawOrWeChatXorImage(xorWith(rawWebp, 0x2F))))

    // Random non-image bytes must be rejected
    val garbage = "SQLite format 3\u0000".toByteArray(Charsets.ISO_8859_1)
    assertNull(ChatAppMediaImporter.decodeRawOrWeChatXorImage(garbage))
  }

  @Test
  fun chatMediaHeuristic_filtersScreenshotsAndCameraShotsWhileKeepingMemes() {
    assertTrue(ChatAppMediaImporter.isLikelyMeme(512, 512, "image/png", 48_000L, "sticker.png"))
    assertTrue(ChatAppMediaImporter.isLikelyMeme(1080, 2400, "image/gif", 620_000L, "anim.gif"))
    assertTrue(ChatAppMediaImporter.isLikelyMeme(320, 320, "image/webp", 22_000L, "chibi.webp"))
    assertFalse(ChatAppMediaImporter.isLikelyMeme(1264, 2780, "image/png", 420_000L, "Screenshot_2026.png"))
    assertFalse(ChatAppMediaImporter.isLikelyMeme(4000, 3000, "image/jpeg", 4_200_000L, "IMG_001.jpg"))
  }

  @Test
  fun shareReferrer_mapsMajorChatAppPackages() {
    assertEquals(ChatImportSource.WECHAT, ChatAppMediaImporter.sourceFromReferrerPackage("com.tencent.mm"))
    assertEquals(ChatImportSource.QQ, ChatAppMediaImporter.sourceFromReferrerPackage("com.tencent.mobileqq"))
    assertEquals(ChatImportSource.TELEGRAM, ChatAppMediaImporter.sourceFromReferrerPackage("org.telegram.messenger.web"))
    assertEquals(ChatImportSource.DISCORD, ChatAppMediaImporter.sourceFromReferrerPackage("com.discord"))
    assertEquals(ChatImportSource.FEISHU, ChatAppMediaImporter.sourceFromReferrerPackage("com.ss.android.lark"))
    assertEquals(ChatImportSource.WHATSAPP, ChatAppMediaImporter.sourceFromReferrerPackage("com.whatsapp"))
    assertNull(ChatAppMediaImporter.sourceFromReferrerPackage("com.unknown.randomapp"))
  }

  @Test
  fun shizukuCacheImporter_parsesStatOutputAndPreservesExtensionlessEmojiFiles() {
    val root = "/storage/emulated/0/Android/data/com.tencent.mobileqq/Tencent/QQ_Favorite"
    val sampleOut = buildString {
      appendLine("1734567890\t48120\t$root/a1b2c3d4e5f6")
      appendLine("1734567800\t120400\t$root/sub/cat_meme.gif")
      appendLine("1734567700\t98000\t$root/video_ignore.mp4")
      appendLine("1734567600\t2048\t$root/.nomedia")
      appendLine("1734567500\t512\t$root/too_tiny")
    }
    val parsed = ShizukuCacheImporter.parseStatOutput(sampleOut, root, ChatImportSource.QQ, "QQ 收藏表情")
    assertEquals(2, parsed.size)
    assertEquals("a1b2c3d4e5f6", parsed[0].fileName)
    assertEquals("QQ 收藏表情", parsed[0].folderLabel)
    assertEquals("cat_meme.gif", parsed[1].fileName)
    assertEquals("QQ 收藏表情 · sub", parsed[1].folderLabel)
    assertFalse(ShizukuCacheImporter.isSkippedFile("$root/9c8f7e6d5a"))
    assertFalse(ShizukuCacheImporter.isSkippedFile("$root/wechat_img.dat"))
    assertTrue(ShizukuCacheImporter.isSkippedFile("$root/EnMicroMsg.db"))
    assertTrue(ShizukuCacheImporter.isSkippedFile("$root/sticker.tgs"))
  }

  private fun dummyMeme(
    id: Long,
    ocrText: String = "",
    tags: String = "",
    pinyinFull: String = "",
    pinyinInitials: String = "",
    pHash: Long = 1L,
    width: Int = 500,
    height: Int = 500
  ) = MemeItem(
    id = id,
    fileName = "meme_$id.png",
    displayName = "",
    mimeType = "image/png",
    isAnimated = false,
    width = width,
    height = height,
    fileSize = 10_240L,
    sha256 = "sha_$id",
    pHash = pHash,
    ocrText = ocrText,
    pinyinFull = pinyinFull,
    pinyinInitials = pinyinInitials,
    tags = tags,
    isFavorite = false,
    useCount = 0,
    lastUsedAt = 0L,
    createdAt = 1000L,
    ocrStatus = OcrStatus.DONE
  )
}
