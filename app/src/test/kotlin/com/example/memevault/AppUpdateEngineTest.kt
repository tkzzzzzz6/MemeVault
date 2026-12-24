package com.example.memevault

import com.example.memevault.data.ReleaseNoteCategory
import com.example.memevault.data.UpdateDownloadChannel
import com.example.memevault.engine.AppUpdateEngine
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AppUpdateEngineTest {
  @Test
  fun semVer_comparesNumericComponentsAndPreReleasesAccurately() {
    // Classic string-compare trap: 1.10.0 MUST be newer than 1.2.0
    assertTrue(AppUpdateEngine.isRemoteNewer("1.2.0", 10200L, "v1.10.0"))
    assertFalse(AppUpdateEngine.isRemoteNewer("1.10.0", 11000L, "v1.2.0"))

    // Stable > pre-release; numeric pre-release ordering
    assertTrue(AppUpdateEngine.isRemoteNewer("1.1.0-beta.1", 10100L, "v1.1.0"))
    assertFalse(AppUpdateEngine.isRemoteNewer("1.1.0", 10100L, "v1.1.0-rc.1"))
    assertTrue(AppUpdateEngine.isRemoteNewer("1.1.0-beta.2", 10100L, "v1.1.0-beta.10"))

    // Same versionName falls back to versionCode
    assertFalse(AppUpdateEngine.isRemoteNewer("1.0.0", 10000L, "v1.0.0", 10000L))
    assertTrue(AppUpdateEngine.isRemoteNewer("1.0.0", 10000L, "v1.0.0", 10001L))

    // Non-semver tag (like plaza-thumbs) is safely ignored
    assertNull(AppUpdateEngine.parseSemVer("plaza-thumbs"))
    assertFalse(AppUpdateEngine.isRemoteNewer("1.0.0", 10000L, "plaza-thumbs"))
  }

  @Test
  fun parseGitHubReleaseJson_extractsApkShaAndStripsBoilerplate() {
    val sample = """
      {
        "tag_name": "v1.1.0",
        "name": "MemeVault v1.1.0",
        "draft": false,
        "prerelease": false,
        "html_url": "https://github.com/tkzzzzzz6/MemeVault/releases/tag/v1.1.0",
        "published_at": "2026-12-23T14:00:00Z",
        "body": "## MemeVault v1.1.0\n\n### 本次更新内容\n\n#### ✨ 新功能 Features\n- **update**: add in-app updater\n\n**Full Changelog**: https://github.com/tkzzzzzz6/MemeVault/compare/v1.0.0...v1.1.0\n\n### 核心特性一览\n- 离线 OCR\n\n### 下载与校验\n- APK",
        "assets": [
          {
            "name": "MemeVault-v1.1.0-release.apk",
            "size": 19482112,
            "browser_download_url": "https://github.com/tkzzzzzz6/MemeVault/releases/download/v1.1.0/MemeVault-v1.1.0-release.apk"
          },
          {
            "name": "MemeVault-v1.1.0-release.apk.sha256",
            "size": 96,
            "browser_download_url": "https://github.com/tkzzzzzz6/MemeVault/releases/download/v1.1.0/MemeVault-v1.1.0-release.apk.sha256"
          }
        ]
      }
    """.trimIndent()

    val info = AppUpdateEngine.parseGitHubReleaseJson(sample)
    assertNotNull(info)
    assertEquals("v1.1.0", info!!.tagName)
    assertEquals("1.1.0", info.versionName)
    assertEquals(10100L, info.versionCode)
    assertEquals("MemeVault-v1.1.0-release.apk", info.apkName)
    assertEquals(19482112L, info.apkSizeBytes)
    assertNotNull(info.sha256Url)
    assertTrue(info.changelog.contains("add in-app updater"))
    assertFalse(info.changelog.contains("Full Changelog"))
    assertFalse(info.changelog.contains("下载与校验"))
  }

  @Test
  fun parseGitHubReleaseJson_ignoresPrereleaseAndDraft() {
    val preJson = """
      {
        "tag_name": "plaza-thumbs",
        "draft": false,
        "prerelease": true,
        "assets": [
          { "name": "test.apk", "browser_download_url": "https://example.com/test.apk" }
        ]
      }
    """.trimIndent()
    assertNull(AppUpdateEngine.parseGitHubReleaseJson(preJson))
  }

  @Test
  fun parseCdnReleaseJson_parsesLatestReleaseMetadataAndSha256() {
    val sha = "a".repeat(64)
    val cdnJson = """
      {
        "tag": "v1.2.0",
        "versionName": "1.2.0",
        "versionCode": 10200,
        "title": "MemeVault v1.2.0",
        "changelog": "#### ✨ 新功能 Features\n- auto update",
        "apkName": "MemeVault-v1.2.0-release.apk",
        "apkSizeBytes": 18874368,
        "sha256": "$sha",
        "apkDownloadUrl": "https://github.com/tkzzzzzz6/MemeVault/releases/download/v1.2.0/MemeVault-v1.2.0-release.apk",
        "sha256Url": "https://github.com/tkzzzzzz6/MemeVault/releases/download/v1.2.0/MemeVault-v1.2.0-release.apk.sha256",
        "htmlUrl": "https://github.com/tkzzzzzz6/MemeVault/releases/tag/v1.2.0",
        "publishedAt": "2026-12-23T15:00:00Z"
      }
    """.trimIndent()

    val info = AppUpdateEngine.parseCdnReleaseJson(cdnJson)
    assertNotNull(info)
    assertEquals("v1.2.0", info!!.tagName)
    assertEquals(10200L, info.versionCode)
    assertEquals(sha, info.expectedSha256)
    assertEquals("CDN 镜像", info.sourceLabel)
  }

  @Test
  fun sha256ParserAndFileDigest_validateOfficialChecksums() {
    val validHex = "BA7816BF8F01CFEA414140DE5DAE2223B00361A396177A9CB410FF61F20015AD"
    assertEquals(
      validHex.lowercase(),
      AppUpdateEngine.parseSha256Text("$validHex  MemeVault-v1.1.0-release.apk\n")
    )
    assertNull(AppUpdateEngine.parseSha256Text("not-a-valid-sha"))

    val tmp = File.createTempFile("memevault_sha_test", ".bin")
    try {
      tmp.writeBytes("abc".toByteArray(Charsets.UTF_8))
      assertEquals(validHex.lowercase(), AppUpdateEngine.computeFileSha256(tmp))
    } finally {
      tmp.delete()
    }
  }

  @Test
  fun downloadChannels_buildExpectedCandidateOrder() {
    val url = "https://github.com/tkzzzzzz6/MemeVault/releases/download/v1.1.0/MemeVault-v1.1.0-release.apk"
    val direct = AppUpdateEngine.buildCandidateDownloadUrls(url, UpdateDownloadChannel.DIRECT)
    assertEquals(listOf(url), direct)

    val mirror = AppUpdateEngine.buildCandidateDownloadUrls(url, UpdateDownloadChannel.MIRROR_GHPROXY)
    assertTrue(mirror.size >= 2)
    assertTrue(mirror.first().endsWith(url))
    assertEquals(url, mirror.last())
  }

  @Test
  fun webRedirectUrlParser_extractsValidSemVerTagAndIgnoresNonSemVer() {
    assertEquals(
      "v1.0.0",
      AppUpdateEngine.parseReleaseTagFromRedirectUrl("https://github.com/tkzzzzzz6/MemeVault/releases/tag/v1.0.0")
    )
    assertEquals(
      "v1.2.3-beta.1",
      AppUpdateEngine.parseReleaseTagFromRedirectUrl("https://github.com/tkzzzzzz6/MemeVault/releases/tag/v1.2.3-beta.1?ref=app")
    )
    assertNull(
      AppUpdateEngine.parseReleaseTagFromRedirectUrl("https://github.com/tkzzzzzz6/MemeVault/releases/tag/plaza-thumbs")
    )
    assertNull(
      AppUpdateEngine.parseReleaseTagFromRedirectUrl("https://github.com/tkzzzzzz6/MemeVault/releases")
    )
  }

  @Test
  fun abiAwareSelection_prefersArm64OnPhoneAndUniversalOnX86Emulator() {
    val ghJson = """
      {
        "tag_name": "v1.1.0",
        "name": "MemeVault v1.1.0",
        "draft": false,
        "prerelease": false,
        "body": "### 本次更新内容\n- ABI split",
        "assets": [
          {
            "name": "MemeVault-v1.1.0-arm64-v8a-release.apk",
            "size": 24000000,
            "browser_download_url": "https://github.com/tkzzzzzz6/MemeVault/releases/download/v1.1.0/MemeVault-v1.1.0-arm64-v8a-release.apk"
          },
          {
            "name": "MemeVault-v1.1.0-arm64-v8a-release.apk.sha256",
            "size": 96,
            "browser_download_url": "https://github.com/tkzzzzzz6/MemeVault/releases/download/v1.1.0/MemeVault-v1.1.0-arm64-v8a-release.apk.sha256"
          },
          {
            "name": "MemeVault-v1.1.0-universal-release.apk",
            "size": 49000000,
            "browser_download_url": "https://github.com/tkzzzzzz6/MemeVault/releases/download/v1.1.0/MemeVault-v1.1.0-universal-release.apk"
          },
          {
            "name": "MemeVault-v1.1.0-universal-release.apk.sha256",
            "size": 96,
            "browser_download_url": "https://github.com/tkzzzzzz6/MemeVault/releases/download/v1.1.0/MemeVault-v1.1.0-universal-release.apk.sha256"
          }
        ]
      }
    """.trimIndent()

    val arm64Pick = AppUpdateEngine.parseGitHubReleaseJson(ghJson, supportedAbis = listOf("arm64-v8a", "armeabi-v7a"))
    assertNotNull(arm64Pick)
    assertEquals("MemeVault-v1.1.0-arm64-v8a-release.apk", arm64Pick!!.apkName)
    assertTrue(arm64Pick.sha256Url!!.endsWith("arm64-v8a-release.apk.sha256"))

    val x86Pick = AppUpdateEngine.parseGitHubReleaseJson(ghJson, supportedAbis = listOf("x86_64", "x86"))
    assertNotNull(x86Pick)
    assertEquals("MemeVault-v1.1.0-universal-release.apk", x86Pick!!.apkName)
    assertTrue(x86Pick.sha256Url!!.endsWith("universal-release.apk.sha256"))

    val shaArm = "1".repeat(64)
    val shaUniv = "2".repeat(64)
    val cdnJson = """
      {
        "tag": "v1.1.0",
        "versionName": "1.1.0",
        "versionCode": 10100,
        "apkName": "MemeVault-v1.1.0-universal-release.apk",
        "apkSizeBytes": 49000000,
        "sha256": "$shaUniv",
        "apkDownloadUrl": "https://example.com/univ.apk",
        "apks": [
          { "abi": "arm64-v8a", "apkName": "MemeVault-v1.1.0-arm64-v8a-release.apk", "apkSizeBytes": 24000000, "sha256": "$shaArm", "apkDownloadUrl": "https://example.com/arm64.apk" },
          { "abi": "universal", "apkName": "MemeVault-v1.1.0-universal-release.apk", "apkSizeBytes": 49000000, "sha256": "$shaUniv", "apkDownloadUrl": "https://example.com/univ.apk" }
        ]
      }
    """.trimIndent()
    val cdnArm = AppUpdateEngine.parseCdnReleaseJson(cdnJson, supportedAbis = listOf("arm64-v8a"))
    assertEquals(shaArm, cdnArm!!.expectedSha256)
    assertEquals("MemeVault-v1.1.0-arm64-v8a-release.apk", cdnArm.apkName)

    val cdnUniv = AppUpdateEngine.parseCdnReleaseJson(cdnJson, supportedAbis = listOf("x86_64"))
    assertEquals(shaUniv, cdnUniv!!.expectedSha256)
    assertEquals("MemeVault-v1.1.0-universal-release.apk", cdnUniv.apkName)
  }

  @Test
  fun parseReleaseNotes_stripsEmojisBoilerplateAndLocalizesScopesCleanly() {
    val raw = """
      ## MemeVault v1.2.0

      ### 本次更新内容

      #### ✨ 新功能 Features
      - **search**: add on-demand offline Chinese-CLIP semantic search (#6) (`d8f7c4a`)
      - **plaza**: add new pack notifications and collection zip share (`9cdce5d`)

      #### 🐛 问题修复 Bug Fixes
      - **ocr**: preserve ML Kit bundled OCR under R8 (#8) (`ce078f6`)
      - **ui**: fix double IME offset and cursor position (#12) (`6b58865`)

      **Full Changelog**: https://github.com/tkzzzzzz6/MemeVault/compare/v1.1.0...v1.2.0

      ### 核心特性一览
      - **离线中文 OCR**：这段静态介绍不应出现在更新公告里
    """.trimIndent()

    val sections = AppUpdateEngine.parseReleaseNotes(raw)
    assertEquals(2, sections.size)

    val added = sections[0]
    assertEquals(ReleaseNoteCategory.ADDED, added.category)
    assertEquals(2, added.items.size)
    assertEquals("搜索", added.items[0].scopeLabel)
    assertEquals("add on-demand offline Chinese-CLIP semantic search", added.items[0].description)
    assertEquals("广场", added.items[1].scopeLabel)
    assertFalse(added.items[1].description.contains("9cdce5d"))

    val fixed = sections[1]
    assertEquals(ReleaseNoteCategory.FIXED, fixed.category)
    assertEquals(2, fixed.items.size)
    assertEquals("OCR", fixed.items[0].scopeLabel)
    assertEquals("界面", fixed.items[1].scopeLabel)
    assertFalse(fixed.items[1].description.contains("#12"))

    assertEquals("新增 2 项功能 · 修复 2 项问题", AppUpdateEngine.formatReleaseSummary(sections))
    assertEquals("2026-12-24", AppUpdateEngine.formatPublishedDate("2026-12-24T07:41:01Z"))
  }
}
