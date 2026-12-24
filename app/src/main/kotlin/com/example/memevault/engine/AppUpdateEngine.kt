package com.example.memevault.engine

import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.net.ConnectivityManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.core.content.FileProvider
import com.example.memevault.data.AppReleaseInfo
import com.example.memevault.data.AppVersionInfo
import com.example.memevault.data.ReleaseNoteCategory
import com.example.memevault.data.ReleaseNoteItem
import com.example.memevault.data.ReleaseNoteSection
import com.example.memevault.data.UpdateDownloadChannel
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException
import java.security.MessageDigest
import java.util.Locale
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import okhttp3.Call
import okhttp3.Callback
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import org.json.JSONObject
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/**
 * Self-contained in-app update engine backed by GitHub Releases + jsDelivr CDN fallback:
 *
 * 1. Dual-source metadata check:
 *    - Primary: GitHub Releases `/releases/latest` with `If-None-Match` (`ETag`) so 304 responses
 *      consume ZERO unauthenticated API quota and ignore `plaza-thumbs` pre-releases automatically.
 *    - Fallback: `latest-release.json` hosted on `plaza-thumbs-cdn` via 3 jsDelivr edge nodes
 *      when `api.github.com` is rate-limited (403/429) or slow/unreachable.
 * 2. Safe OkHttp streaming APK download with real-time byte progress, instant coroutine cancellation,
 *    optional mainland China mirror acceleration, and mandatory SHA-256 verification.
 * 3. Pre-install signing certificate fingerprint check & Android 9–16 `FileProvider` install intent.
 */
object AppUpdateEngine {
  const val REPO_OWNER = "tkzzzzzz6"
  const val REPO_NAME = "MemeVault"
  const val RELEASES_HTML_URL = "https://github.com/$REPO_OWNER/$REPO_NAME/releases"
  const val GITHUB_LATEST_API_URL = "https://api.github.com/repos/$REPO_OWNER/$REPO_NAME/releases/latest"
  const val GITHUB_LATEST_REDIRECT_URL = "https://github.com/$REPO_OWNER/$REPO_NAME/releases/latest"
  const val RAW_LATEST_META_URL =
    "https://raw.githubusercontent.com/$REPO_OWNER/$REPO_NAME/plaza-thumbs-cdn/latest-release.json"

  val CDN_LATEST_META_URLS = listOf(
    "https://fastly.jsdelivr.net/gh/$REPO_OWNER/$REPO_NAME@plaza-thumbs-cdn/latest-release.json",
    "https://gcore.jsdelivr.net/gh/$REPO_OWNER/$REPO_NAME@plaza-thumbs-cdn/latest-release.json",
    "https://cdn.jsdelivr.net/gh/$REPO_OWNER/$REPO_NAME@plaza-thumbs-cdn/latest-release.json"
  )

  const val AUTO_CHECK_COOLDOWN_MS = 5L * 60L * 1000L
  const val UPDATE_SNOOZE_MS = 24L * 60L * 60L * 1000L
  const val METERED_WARN_THRESHOLD_BYTES = 5L * 1024L * 1024L
  private const val MAX_APK_BYTES = 150L * 1024L * 1024L
  private const val UPDATES_CACHE_DIR = "updates"

  data class ApkAssetCandidate(
    val abi: String, // e.g. "arm64-v8a", "universal", or ""
    val apkName: String,
    val apkDownloadUrl: String,
    val apkSizeBytes: Long = 0L,
    val sha256Url: String? = null,
    val expectedSha256: String? = null
  )

  fun deviceSupportedAbis(): List<String> =
    runCatching { Build.SUPPORTED_ABIS?.toList().orEmpty() }.getOrDefault(emptyList())

  fun isMeteredNetwork(context: Context): Boolean = runCatching {
    val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
    cm?.isActiveNetworkMetered == true
  }.getOrDefault(false)

  fun detectAbiFromApkName(apkName: String): String {
    val lower = apkName.lowercase(Locale.ROOT)
    return when {
      lower.contains("arm64-v8a") -> "arm64-v8a"
      lower.contains("armeabi-v7a") -> "armeabi-v7a"
      lower.contains("x86_64") -> "x86_64"
      lower.contains("x86") -> "x86"
      lower.contains("universal") -> "universal"
      else -> ""
    }
  }

  /**
   * Selects the optimal APK for the current device ABI:
   * 1) Exact match in `supportedAbis` priority order (e.g. `arm64-v8a` ~23 MB vs ~49 MB universal)
   * 2) Explicit `universal` APK
   * 3) Legacy untagged single release APK (e.g. `MemeVault-v1.0.0-release.apk`)
   * 4) First available APK
   */
  fun selectBestApkAsset(
    candidates: List<ApkAssetCandidate>,
    supportedAbis: List<String> = deviceSupportedAbis()
  ): ApkAssetCandidate? {
    if (candidates.isEmpty()) return null
    for (abi in supportedAbis) {
      candidates.firstOrNull { it.abi.equals(abi, ignoreCase = true) }?.let { return it }
    }
    candidates.firstOrNull { it.abi.equals("universal", ignoreCase = true) }?.let { return it }
    candidates.firstOrNull { it.abi.isEmpty() }?.let { return it }
    return candidates.first()
  }

  private val MIRROR_PREFIXES = listOf(
    "https://gh-proxy.com/",
    "https://ghfast.top/"
  )

  private val metaClient: OkHttpClient = OkHttpClient.Builder()
    .connectTimeout(8, TimeUnit.SECONDS)
    .readTimeout(10, TimeUnit.SECONDS)
    .callTimeout(14, TimeUnit.SECONDS)
    .followRedirects(true)
    .build()

  private val downloadClient: OkHttpClient = OkHttpClient.Builder()
    .connectTimeout(12, TimeUnit.SECONDS)
    .readTimeout(30, TimeUnit.SECONDS)
    .followRedirects(true)
    .build()

  data class SemVer(
    val major: Int,
    val minor: Int,
    val patch: Int,
    val preRelease: List<String> = emptyList()
  ) : Comparable<SemVer> {
    override fun compareTo(other: SemVer): Int {
      if (major != other.major) return major.compareTo(other.major)
      if (minor != other.minor) return minor.compareTo(other.minor)
      if (patch != other.patch) return patch.compareTo(other.patch)
      if (preRelease.isEmpty() && other.preRelease.isEmpty()) return 0
      if (preRelease.isEmpty()) return 1 // 1.1.0 > 1.1.0-beta.1
      if (other.preRelease.isEmpty()) return -1
      val len = minOf(preRelease.size, other.preRelease.size)
      for (i in 0 until len) {
        val a = preRelease[i]
        val b = other.preRelease[i]
        if (a == b) continue
        val ai = a.toIntOrNull()
        val bi = b.toIntOrNull()
        return when {
          ai != null && bi != null -> ai.compareTo(bi)
          ai != null -> -1 // numeric identifiers have lower precedence than non-numeric per SemVer 2.0
          bi != null -> 1
          else -> a.compareTo(b)
        }
      }
      return preRelease.size.compareTo(other.preRelease.size)
    }

    fun toVersionCode(): Long = major.toLong() * 10000L + minor.toLong() * 100L + patch.toLong()
  }

  data class CheckUpdateResult(
    val release: AppReleaseInfo,
    val rawJsonToCache: String? = null,
    val newEtag: String? = null,
    val fromNotModifiedCache: Boolean = false
  )

  sealed interface SigningCheckResult {
    data object Match : SigningCheckResult
    data class Mismatch(
      val installedDigestShort: String,
      val apkDigestShort: String,
      val isInstalledDebug: Boolean
    ) : SigningCheckResult
    data class InvalidPackage(val reason: String) : SigningCheckResult
  }

  fun parseSemVer(raw: String): SemVer? {
    val cleaned = raw.trim().removePrefix("v").removePrefix("V").substringBefore('+').trim()
    if (cleaned.isEmpty()) return null
    val corePart = cleaned.substringBefore('-')
    val prePart = cleaned.substringAfter('-', "").trim()
    val nums = corePart.split('.')
    if (nums.isEmpty() || nums.size > 3) return null
    val major = nums[0].toIntOrNull() ?: return null
    val minor = nums.getOrNull(1)?.toIntOrNull() ?: if (nums.size >= 2) return null else 0
    val patch = nums.getOrNull(2)?.toIntOrNull() ?: if (nums.size >= 3) return null else 0
    if (major < 0 || minor < 0 || patch < 0) return null
    val preList = if (prePart.isEmpty()) emptyList() else prePart.split('.').filter { it.isNotBlank() }
    return SemVer(major, minor, patch, preList)
  }

  fun compareVersions(a: String, b: String): Int {
    val va = parseSemVer(a)
    val vb = parseSemVer(b)
    if (va != null && vb != null) return va.compareTo(vb)
    return a.trim().removePrefix("v").compareTo(b.trim().removePrefix("v"))
  }

  fun isRemoteNewer(
    currentVersionName: String,
    currentVersionCode: Long,
    remoteTagOrVersion: String,
    remoteVersionCode: Long = 0L
  ): Boolean {
    val cur = parseSemVer(currentVersionName)
    val rem = parseSemVer(remoteTagOrVersion)
    if (cur != null && rem != null) {
      val cmp = rem.compareTo(cur)
      if (cmp != 0) return cmp > 0
      if (remoteVersionCode > 0L && currentVersionCode > 0L) {
        return remoteVersionCode > currentVersionCode
      }
      return false
    }
    if (remoteVersionCode > 0L && currentVersionCode > 0L) {
      return remoteVersionCode > currentVersionCode
    }
    return false
  }

  fun parseSha256Text(raw: String): String? {
    val match = Regex("\\b([0-9a-fA-F]{64})\\b").find(raw) ?: return null
    return match.groupValues[1].lowercase(Locale.ROOT)
  }

  fun buildCandidateDownloadUrls(
    apkUrl: String,
    channel: UpdateDownloadChannel
  ): List<String> {
    val trimmed = apkUrl.trim()
    if (trimmed.isEmpty()) return emptyList()
    return when (channel) {
      UpdateDownloadChannel.DIRECT -> listOf(trimmed)
      UpdateDownloadChannel.MIRROR_GHPROXY -> buildList {
        if (trimmed.startsWith("https://github.com/")) {
          MIRROR_PREFIXES.forEach { prefix -> add(prefix + trimmed) }
        }
        add(trimmed)
      }
    }
  }

  fun parseGitHubReleaseJson(
    rawJson: String,
    sourceLabel: String = "GitHub Releases",
    supportedAbis: List<String> = deviceSupportedAbis()
  ): AppReleaseInfo? {
    return runCatching {
      val root = JSONObject(rawJson)
      if (root.optBoolean("draft", false) || root.optBoolean("prerelease", false)) return null
      val tagName = root.optString("tag_name").trim()
      if (tagName.isEmpty()) return null
      val semVer = parseSemVer(tagName) ?: return null
      val versionName = tagName.removePrefix("v").removePrefix("V")
      val title = root.optString("name").trim().ifEmpty { "MemeVault $tagName" }
      val body = root.optString("body").trim()
      val htmlUrl = root.optString("html_url").trim().ifEmpty { "$RELEASES_HTML_URL/tag/$tagName" }
      val publishedAt = root.optString("published_at").trim()

      val assets = root.optJSONArray("assets") ?: return null
      val shaByName = LinkedHashMap<String, String>()
      val rawApks = mutableListOf<Triple<String, String, Long>>()

      for (i in 0 until assets.length()) {
        val asset = assets.optJSONObject(i) ?: continue
        val name = asset.optString("name").trim()
        val url = asset.optString("browser_download_url").trim()
        if (name.isEmpty() || url.isEmpty()) continue
        when {
          name.endsWith(".apk", ignoreCase = true) -> {
            rawApks += Triple(name, url, asset.optLong("size", 0L))
          }
          name.endsWith(".sha256", ignoreCase = true) -> {
            shaByName[name.lowercase(Locale.ROOT)] = url
          }
        }
      }
      val apkCandidates = rawApks.map { (name, url, size) ->
        val exactShaUrl = shaByName["${name.lowercase(Locale.ROOT)}.sha256"]
          ?: shaByName.entries.firstOrNull { it.key.contains(name.substringBeforeLast('.').lowercase(Locale.ROOT)) }?.value
          ?: if (rawApks.size == 1) shaByName.values.firstOrNull() else null
        ApkAssetCandidate(
          abi = detectAbiFromApkName(name),
          apkName = name,
          apkDownloadUrl = url,
          apkSizeBytes = size,
          sha256Url = exactShaUrl
        )
      }
      val chosen = selectBestApkAsset(apkCandidates, supportedAbis) ?: return null

      AppReleaseInfo(
        tagName = tagName,
        versionName = versionName,
        versionCode = semVer.toVersionCode(),
        title = title,
        changelog = extractConciseChangelog(body),
        apkName = chosen.apkName,
        apkDownloadUrl = chosen.apkDownloadUrl,
        apkSizeBytes = chosen.apkSizeBytes,
        sha256Url = chosen.sha256Url,
        expectedSha256 = chosen.expectedSha256,
        htmlUrl = htmlUrl,
        publishedAt = publishedAt,
        sourceLabel = sourceLabel
      )
    }.getOrNull()
  }

  fun parseCdnReleaseJson(
    rawJson: String,
    sourceLabel: String = "CDN 镜像",
    supportedAbis: List<String> = deviceSupportedAbis()
  ): AppReleaseInfo? {
    return runCatching {
      val root = JSONObject(rawJson)
      val tagName = root.optString("tag").ifBlank { root.optString("tagName") }.trim()
      if (tagName.isEmpty()) return null
      val semVer = parseSemVer(tagName) ?: return null
      val versionName = root.optString("versionName").trim().ifEmpty { tagName.removePrefix("v").removePrefix("V") }
      val versionCode = root.optLong("versionCode", 0L).takeIf { it > 0L } ?: semVer.toVersionCode()

      val candidates = mutableListOf<ApkAssetCandidate>()
      val apksArr = root.optJSONArray("apks")
      if (apksArr != null) {
        for (i in 0 until apksArr.length()) {
          val item = apksArr.optJSONObject(i) ?: continue
          val url = item.optString("apkDownloadUrl").trim()
          if (url.isEmpty()) continue
          val name = item.optString("apkName").trim().ifEmpty { url.substringAfterLast('/') }
          val abi = item.optString("abi").trim().ifEmpty { detectAbiFromApkName(name) }
          candidates += ApkAssetCandidate(
            abi = abi,
            apkName = name,
            apkDownloadUrl = url,
            apkSizeBytes = item.optLong("apkSizeBytes", 0L),
            sha256Url = item.optString("sha256Url").trim().ifEmpty { null },
            expectedSha256 = parseSha256Text(item.optString("sha256"))
          )
        }
      }
      if (candidates.isEmpty()) {
        val topUrl = root.optString("apkDownloadUrl").trim()
        if (topUrl.isNotEmpty()) {
          val topName = root.optString("apkName").trim().ifEmpty { topUrl.substringAfterLast('/') }
          candidates += ApkAssetCandidate(
            abi = detectAbiFromApkName(topName),
            apkName = topName,
            apkDownloadUrl = topUrl,
            apkSizeBytes = root.optLong("apkSizeBytes", 0L),
            sha256Url = root.optString("sha256Url").trim().ifEmpty { null },
            expectedSha256 = parseSha256Text(root.optString("sha256"))
          )
        }
      }
      val chosen = selectBestApkAsset(candidates, supportedAbis) ?: return null

      AppReleaseInfo(
        tagName = tagName,
        versionName = versionName,
        versionCode = versionCode,
        title = root.optString("title").trim().ifEmpty { "MemeVault $tagName" },
        changelog = extractConciseChangelog(root.optString("changelog").trim()),
        apkName = chosen.apkName,
        apkDownloadUrl = chosen.apkDownloadUrl,
        apkSizeBytes = chosen.apkSizeBytes,
        sha256Url = chosen.sha256Url,
        expectedSha256 = chosen.expectedSha256,
        htmlUrl = root.optString("htmlUrl").trim().ifEmpty { "$RELEASES_HTML_URL/tag/$tagName" },
        publishedAt = root.optString("publishedAt").trim(),
        sourceLabel = sourceLabel
      )
    }.getOrNull()
  }

  /** Strips redundant download footer boilerplate when displaying changelog inside the in-app update dialog. */
  fun extractConciseChangelog(rawMarkdown: String): String {
    if (rawMarkdown.isBlank()) return "常规功能更新与稳定性优化。"
    val withoutFooter = rawMarkdown.substringBefore("### 下载与校验").trim()
    val focused = if (withoutFooter.contains("### 本次更新内容")) {
      withoutFooter
        .substringAfter("### 本次更新内容")
        .substringBefore("### 核心特性一览")
        .trim()
    } else {
      withoutFooter
    }
    return focused
      .lines()
      .map { it.trimEnd() }
      .filterNot { it.startsWith("**Full Changelog**") }
      .joinToString("\n")
      .trim()
      .ifEmpty { "常规功能更新与稳定性优化。" }
  }

  fun readInstalledVersion(context: Context): AppVersionInfo {
    return runCatching {
      val pm = context.packageManager
      val pkgInfo = getInstalledPackageInfo(pm, context.packageName)
      val vName = pkgInfo.versionName?.trim().orEmpty().ifEmpty { "1.0.0" }
      val vCode = pkgInfo.longVersionCode
      val sigSha = extractPrimaryCertSha256(pkgInfo).orEmpty()
      val isDebug = (context.applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE) != 0
      AppVersionInfo(
        versionName = vName,
        versionCode = vCode,
        signingSha256 = sigSha,
        isDebugBuild = isDebug
      )
    }.getOrDefault(AppVersionInfo())
  }

  suspend fun checkForUpdate(
    currentVersionName: String,
    cachedEtag: String?,
    cachedRawJson: String?,
    forceFresh: Boolean
  ): Result<CheckUpdateResult> = withContext(Dispatchers.IO) {
    val ua = "MemeVault-Android/${currentVersionName.removePrefix("v")}"
    var apiError: String? = null

    // 1. Primary source: GitHub Releases API with ETag conditional request (304 uses 0 rate-limit quota!)
    runCatching {
      val reqBuilder = Request.Builder()
        .url(GITHUB_LATEST_API_URL)
        .header("Accept", "application/vnd.github+json")
        .header("User-Agent", ua)
      if (!forceFresh && !cachedEtag.isNullOrBlank() && !cachedRawJson.isNullOrBlank()) {
        reqBuilder.header("If-None-Match", cachedEtag)
      }
      metaClient.newCall(reqBuilder.build()).awaitResponse().use { resp ->
        when (resp.code) {
          304 -> {
            val cached = cachedRawJson?.let { parseGitHubReleaseJson(it, "GitHub Releases") }
            if (cached != null) {
              return@withContext Result.success(
                CheckUpdateResult(
                  release = cached,
                  rawJsonToCache = null,
                  newEtag = cachedEtag,
                  fromNotModifiedCache = true
                )
              )
            }
          }
          200 -> {
            val body = resp.body?.string().orEmpty()
            val parsed = parseGitHubReleaseJson(body, "GitHub Releases")
            if (parsed != null) {
              return@withContext Result.success(
                CheckUpdateResult(
                  release = parsed,
                  rawJsonToCache = body,
                  newEtag = resp.header("ETag"),
                  fromNotModifiedCache = false
                )
              )
            }
            apiError = "GitHub Release 中未找到可安装的 APK 资产"
          }
          403, 429 -> apiError = "GitHub API 暂时限流 (${resp.code})"
          else -> apiError = "GitHub API 返回状态码 ${resp.code}"
        }
      }
    }.onFailure { e ->
      if (e is CancellationException) throw e
      apiError = e.message ?: "无法连接 GitHub"
    }

    // 2. Fallback source A: Raw GitHub `latest-release.json` (zero API rate-limit, near real-time)
    runCatching {
      currentCoroutineContext().ensureActive()
      val req = Request.Builder()
        .url(RAW_LATEST_META_URL)
        .header("User-Agent", ua)
        .build()
      metaClient.newCall(req).awaitResponse().use { resp ->
        if (!resp.isSuccessful) return@use null
        parseCdnReleaseJson(resp.body?.string().orEmpty(), "GitHub Raw")
      }
    }.getOrNull()?.let { parsed ->
      return@withContext Result.success(CheckUpdateResult(release = parsed))
    }

    // 3. Fallback source B: jsDelivr CDN mirror of `latest-release.json` (zero rate-limit, fast in mainland China)
    for (cdnUrl in CDN_LATEST_META_URLS) {
      currentCoroutineContext().ensureActive()
      val parsed = runCatching {
        val req = Request.Builder()
          .url(cdnUrl)
          .header("User-Agent", ua)
          .build()
        metaClient.newCall(req).awaitResponse().use { resp ->
          if (!resp.isSuccessful) return@use null
          val body = resp.body?.string().orEmpty()
          parseCdnReleaseJson(body, "CDN 镜像")
        }
      }.getOrNull()
      if (parsed != null) {
        return@withContext Result.success(CheckUpdateResult(release = parsed))
      }
    }

    // 4. Fallback source C: `github.com/.../releases/latest` 302 redirect (zero API quota, works even without latest-release.json!)
    fetchLatestViaWebRedirect(ua)?.let { parsed ->
      return@withContext Result.success(CheckUpdateResult(release = parsed))
    }

    Result.failure(IOException(apiError ?: "检查更新失败，请检查网络后重试"))
  }

  fun parseReleaseTagFromRedirectUrl(finalUrl: String): String? {
    val idx = finalUrl.indexOf("/releases/tag/")
    if (idx < 0) return null
    val tag = finalUrl.substring(idx + "/releases/tag/".length)
      .substringBefore('?')
      .substringBefore('#')
      .trim('/')
    return tag.takeIf { parseSemVer(it) != null }
  }

  private suspend fun fetchLatestViaWebRedirect(userAgent: String): AppReleaseInfo? {
    return runCatching {
      val req = Request.Builder()
        .url(GITHUB_LATEST_REDIRECT_URL)
        .head()
        .header("User-Agent", userAgent)
        .build()
      metaClient.newCall(req).awaitResponse().use { resp ->
        val finalUrl = resp.request.url.toString()
        val tag = parseReleaseTagFromRedirectUrl(finalUrl) ?: return@use null
        val semVer = parseSemVer(tag) ?: return@use null
        val abis = deviceSupportedAbis()
        val candidateNames = buildList {
          if (abis.any { it.equals("arm64-v8a", ignoreCase = true) }) {
            add("MemeVault-$tag-arm64-v8a-release.apk")
          }
          add("MemeVault-$tag-universal-release.apk")
          add("MemeVault-$tag-release.apk")
        }
        var chosenName = candidateNames.last()
        var chosenUrl = "https://github.com/$REPO_OWNER/$REPO_NAME/releases/download/$tag/$chosenName"
        var chosenSize = 0L
        for (name in candidateNames) {
          val url = "https://github.com/$REPO_OWNER/$REPO_NAME/releases/download/$tag/$name"
          val probed = runCatching {
            val headApk = Request.Builder().url(url).head().header("User-Agent", userAgent).build()
            metaClient.newCall(headApk).awaitResponse().use { r ->
              if (r.isSuccessful) (r.header("Content-Length")?.toLongOrNull() ?: 0L) else -1L
            }
          }.getOrDefault(-1L)
          if (probed >= 0L) {
            chosenName = name
            chosenUrl = url
            chosenSize = probed
            break
          }
        }
        val shaUrl = "$chosenUrl.sha256"
        AppReleaseInfo(
          tagName = tag,
          versionName = tag.removePrefix("v").removePrefix("V"),
          versionCode = semVer.toVersionCode(),
          title = "MemeVault $tag",
          changelog = "检测到 GitHub 最新正式版 $tag（当前通过网页通道获取，点击「浏览器」可查看完整图文说明）。",
          apkName = chosenName,
          apkDownloadUrl = chosenUrl,
          apkSizeBytes = chosenSize,
          sha256Url = shaUrl,
          expectedSha256 = null,
          htmlUrl = "$RELEASES_HTML_URL/tag/$tag",
          publishedAt = "",
          sourceLabel = "GitHub Releases"
        )
      }
    }.getOrNull()
  }

  /**
   * Downloads APK into `cacheDir/updates/`, verifying SHA-256 against the official `.sha256` digest
   * whenever available (rejecting & deleting mismatched payloads immediately).
   */
  suspend fun downloadAndVerifyApk(
    context: Context,
    release: AppReleaseInfo,
    channel: UpdateDownloadChannel,
    onProgress: (downloadedBytes: Long, totalBytes: Long) -> Unit,
    onVerifying: () -> Unit
  ): Result<File> = withContext(Dispatchers.IO) {
    try {
      val updatesDir = File(context.cacheDir, UPDATES_CACHE_DIR).apply { mkdirs() }
      val safeFileName = release.apkName
        .replace(Regex("[^A-Za-z0-9._-]"), "_")
        .let { if (it.endsWith(".apk", ignoreCase = true)) it else "MemeVault-${release.tagName}.apk" }
      val targetFile = File(updatesDir, safeFileName)
      val partFile = File(updatesDir, "$safeFileName.part")

      // Resolve expected SHA-256 (inline from CDN JSON or fetched from official .sha256 release asset)
      val expectedSha = release.expectedSha256?.lowercase(Locale.ROOT)
        ?: fetchExpectedSha256(release.sha256Url, channel)

      // Reuse already-downloaded APK on disk if its SHA-256 matches!
      if (targetFile.isFile && targetFile.length() > 0L && expectedSha != null) {
        onVerifying()
        val existingSha = computeFileSha256(targetFile)
        if (existingSha.equals(expectedSha, ignoreCase = true)) {
          val size = targetFile.length()
          onProgress(size, size)
          return@withContext Result.success(targetFile)
        } else {
          targetFile.delete()
        }
      }

      val candidates = buildCandidateDownloadUrls(release.apkDownloadUrl, channel)
      if (candidates.isEmpty()) {
        return@withContext Result.failure(IOException("下载地址无效"))
      }

      var lastError: Throwable? = null
      for (url in candidates) {
        currentCoroutineContext().ensureActive()
        partFile.delete()
        try {
          val actualSha = streamDownloadWithSha256(
            url = url,
            outFile = partFile,
            fallbackTotalBytes = release.apkSizeBytes,
            onProgress = onProgress
          )
          onVerifying()
          if (expectedSha != null && !actualSha.equals(expectedSha, ignoreCase = true)) {
            partFile.delete()
            throw IOException("安装包 SHA-256 校验失败（文件可能损坏或被篡改），已自动删除")
          }
          if (targetFile.exists()) targetFile.delete()
          if (!partFile.renameTo(targetFile)) {
            partFile.copyTo(targetFile, overwrite = true)
            partFile.delete()
          }
          return@withContext Result.success(targetFile)
        } catch (e: CancellationException) {
          partFile.delete()
          throw e
        } catch (t: Throwable) {
          partFile.delete()
          lastError = t
        }
      }

      Result.failure(lastError ?: IOException("下载安装包失败，请切换通道或稍后重试"))
    } catch (e: CancellationException) {
      throw e
    } catch (t: Throwable) {
      Result.failure(t)
    }
  }

  private suspend fun fetchExpectedSha256(
    sha256Url: String?,
    channel: UpdateDownloadChannel
  ): String? {
    if (sha256Url.isNullOrBlank()) return null
    val urls = buildCandidateDownloadUrls(sha256Url, channel) + listOfNotNull(
      sha256Url.takeIf { channel != UpdateDownloadChannel.DIRECT }
    )
    for (url in urls.distinct()) {
      val parsed = runCatching {
        val req = Request.Builder()
          .url(url)
          .header("User-Agent", "MemeVault-Android")
          .build()
        metaClient.newCall(req).awaitResponse().use { resp ->
          if (!resp.isSuccessful) return@use null
          parseSha256Text(resp.body?.string().orEmpty())
        }
      }.getOrNull()
      if (parsed != null) return parsed
    }
    return null
  }

  private suspend fun streamDownloadWithSha256(
    url: String,
    outFile: File,
    fallbackTotalBytes: Long,
    onProgress: (downloadedBytes: Long, totalBytes: Long) -> Unit
  ): String {
    val req = Request.Builder()
      .url(url)
      .header("User-Agent", "MemeVault-Android")
      .build()
    downloadClient.newCall(req).awaitResponse().use { resp ->
      if (!resp.isSuccessful) {
        throw IOException("下载请求失败 (HTTP ${resp.code})")
      }
      val body = resp.body ?: throw IOException("响应体为空")
      val contentLength = body.contentLength().takeIf { it > 0L } ?: fallbackTotalBytes
      if (contentLength > MAX_APK_BYTES) {
        throw IOException("安装包大小异常 (${formatBytes(contentLength)})")
      }

      val digest = MessageDigest.getInstance("SHA-256")
      val buffer = ByteArray(16 * 1024)
      var downloaded = 0L
      var lastEmitAt = 0L

      body.byteStream().use { input ->
        FileOutputStream(outFile).use { output ->
          while (true) {
            currentCoroutineContext().ensureActive()
            val read = input.read(buffer)
            if (read == -1) break
            downloaded += read
            if (downloaded > MAX_APK_BYTES) {
              throw IOException("安装包超出安全大小限制")
            }
            output.write(buffer, 0, read)
            digest.update(buffer, 0, read)

            val now = System.currentTimeMillis()
            if (now - lastEmitAt >= 100L) {
              lastEmitAt = now
              onProgress(downloaded, maxOf(contentLength, downloaded))
            }
          }
          output.flush()
        }
      }
      if (downloaded <= 0L) throw IOException("下载的安装包为空")
      onProgress(downloaded, maxOf(contentLength, downloaded))
      return digest.digest().joinToString("") { "%02x".format(it) }
    }
  }

  fun computeFileSha256(file: File): String {
    val digest = MessageDigest.getInstance("SHA-256")
    val buf = ByteArray(16 * 1024)
    FileInputStream(file).use { input ->
      while (true) {
        val read = input.read(buf)
        if (read == -1) break
        digest.update(buf, 0, read)
      }
    }
    return digest.digest().joinToString("") { "%02x".format(it) }
  }

  /**
   * Verifies downloaded APK packageName & signing certificate fingerprint against the currently
   * installed MemeVault app before launching Android's PackageInstaller.
   */
  fun verifyApkSigningMatchesInstalled(
    context: Context,
    apkFile: File,
    installedInfo: AppVersionInfo
  ): SigningCheckResult {
    if (!apkFile.isFile || apkFile.length() <= 0L) {
      return SigningCheckResult.InvalidPackage("安装包文件不存在或已损坏")
    }
    val pm = context.packageManager
    val archiveInfo = getArchivePackageInfo(pm, apkFile.absolutePath)
      ?: return SigningCheckResult.InvalidPackage("无法解析安装包信息，文件可能不完整")

    if (archiveInfo.packageName != context.packageName) {
      return SigningCheckResult.InvalidPackage("安装包名不匹配（${archiveInfo.packageName}）")
    }

    val apkDigest = extractPrimaryCertSha256(archiveInfo)
    val installedDigest = installedInfo.signingSha256
    if (apkDigest.isNullOrBlank() || installedDigest.isBlank()) {
      // Cannot inspect certificate on this ROM -> let system installer handle verification
      return SigningCheckResult.Match
    }
    return if (apkDigest.equals(installedDigest, ignoreCase = true)) {
      SigningCheckResult.Match
    } else {
      SigningCheckResult.Mismatch(
        installedDigestShort = installedDigest.take(12).uppercase(Locale.ROOT),
        apkDigestShort = apkDigest.take(12).uppercase(Locale.ROOT),
        isInstalledDebug = installedInfo.isDebugBuild
      )
    }
  }

  fun canInstallPackages(context: Context): Boolean =
    runCatching { context.packageManager.canRequestPackageInstalls() }.getOrDefault(false)

  fun createUnknownSourcesSettingsIntent(context: Context): Intent =
    Intent(
      Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
      Uri.parse("package:${context.packageName}")
    ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)

  fun createInstallApkIntent(context: Context, apkFile: File): Intent {
    val contentUri = FileProvider.getUriForFile(
      context,
      "${context.packageName}.fileprovider",
      apkFile
    )
    return Intent(Intent.ACTION_VIEW).apply {
      setDataAndType(contentUri, "application/vnd.android.package-archive")
      addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
      addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    }
  }

  /** Cleans up `.part` files and stale APKs whose versionCode <= currently installed versionCode. */
  fun cleanupStaleApks(context: Context) {
    runCatching {
      val updatesDir = File(context.cacheDir, UPDATES_CACHE_DIR)
      if (!updatesDir.isDirectory) return
      val installed = readInstalledVersion(context)
      val pm = context.packageManager
      val maxAgeMs = 7L * 24L * 60L * 60L * 1000L
      val now = System.currentTimeMillis()
      updatesDir.listFiles()?.forEach { file ->
        when {
          file.name.endsWith(".part") -> file.delete()
          file.name.endsWith(".apk", ignoreCase = true) -> {
            val archive = getArchivePackageInfo(pm, file.absolutePath)
            val staleByVersion = archive != null && archive.longVersionCode <= installed.versionCode
            val staleByAge = (now - file.lastModified()) > maxAgeMs
            if (staleByVersion || staleByAge || archive == null) {
              file.delete()
            }
          }
        }
      }
    }
  }

  fun formatBytes(bytes: Long): String {
    if (bytes <= 0L) return "未知大小"
    val mb = bytes / (1024.0 * 1024.0)
    return if (mb >= 1.0) "%.1f MB".format(Locale.US, mb) else "${bytes / 1024L} KB"
  }

  fun formatPublishedDate(isoString: String): String {
    val trimmed = isoString.trim()
    val match = Regex("^(\\d{4}-\\d{2}-\\d{2})").find(trimmed)
    return match?.groupValues?.get(1).orEmpty()
  }

  fun tryParseCachedRelease(rawJson: String?): AppReleaseInfo? {
    if (rawJson.isNullOrBlank()) return null
    return parseGitHubReleaseJson(rawJson) ?: parseCdnReleaseJson(rawJson)
  }

  /**
   * Parses raw GitHub Release / CDN Markdown changelog into clean, emoji-free structured sections
   * (新增 / 修复 / 优化 / 其他) with localized Chinese scope chips and zero static boilerplate.
   */
  fun parseReleaseNotes(rawChangelog: String): List<ReleaseNoteSection> {
    if (rawChangelog.isBlank()) return emptyList()

    val buckets = linkedMapOf<ReleaseNoteCategory, MutableList<ReleaseNoteItem>>(
      ReleaseNoteCategory.ADDED to mutableListOf(),
      ReleaseNoteCategory.FIXED to mutableListOf(),
      ReleaseNoteCategory.IMPROVED to mutableListOf(),
      ReleaseNoteCategory.OTHER to mutableListOf()
    )

    var currentCategory: ReleaseNoteCategory = ReleaseNoteCategory.ADDED
    var sawAnyHeading = false

    val stopHeadings = listOf("核心特性一览", "下载与校验", "安装包说明", "sha-256", "full changelog")

    for (rawLine in rawChangelog.lineSequence()) {
      val line = rawLine.trim()
      if (line.isEmpty()) continue
      if (line.startsWith("**Full Changelog**", ignoreCase = true) ||
        line.startsWith("Full Changelog:", ignoreCase = true)
      ) {
        break
      }

      if (line.startsWith("#")) {
        val cleanHeading = stripLeadingEmojisAndPunct(line.trimStart('#').trim())
        val lower = cleanHeading.lowercase(Locale.ROOT)
        if (stopHeadings.any { lower.contains(it) }) {
          break
        }
        if (lower.startsWith("memevault") || lower == "本次更新内容") {
          continue
        }
        sawAnyHeading = true
        currentCategory = classifyHeading(lower)
        continue
      }

      val bulletText = extractBulletBody(line)
      if (bulletText != null) {
        val parsed = parseReleaseItem(bulletText)
        if (parsed != null) {
          val targetCat = if (sawAnyHeading) currentCategory else inferCategoryFromText(parsed.description)
          buckets.getValue(targetCat) += parsed
        }
      }
    }

    // Fallback when changelog was plain prose without markdown bullets
    val nonEmpty = buckets.entries
      .filter { it.value.isNotEmpty() }
      .map { ReleaseNoteSection(category = it.key, items = it.value.toList()) }

    if (nonEmpty.isNotEmpty()) return nonEmpty

    val fallbackLines = rawChangelog.lineSequence()
      .map { cleanMarkdownInline(stripLeadingEmojisAndPunct(it.trim())) }
      .filter { it.isNotEmpty() && !it.startsWith("#") }
      .take(6)
      .map { ReleaseNoteItem(scopeLabel = null, description = it) }
      .toList()

    return if (fallbackLines.isNotEmpty()) {
      listOf(ReleaseNoteSection(ReleaseNoteCategory.OTHER, fallbackLines))
    } else {
      emptyList()
    }
  }

  fun formatReleaseSummary(sections: List<ReleaseNoteSection>): String {
    if (sections.isEmpty()) return "点击查看新版本更新说明"
    val parts = buildList {
      sections.firstOrNull { it.category == ReleaseNoteCategory.ADDED }?.let {
        add("新增 ${it.items.size} 项功能")
      }
      sections.firstOrNull { it.category == ReleaseNoteCategory.FIXED }?.let {
        add("修复 ${it.items.size} 项问题")
      }
      sections.firstOrNull { it.category == ReleaseNoteCategory.IMPROVED }?.let {
        add("优化 ${it.items.size} 项体验")
      }
      if (isEmpty()) {
        val total = sections.sumOf { it.items.size }
        add("包含 $total 项更新内容")
      }
    }
    return parts.joinToString(" · ")
  }

  private fun classifyHeading(lowerHeading: String): ReleaseNoteCategory = when {
    lowerHeading.contains("修复") || lowerHeading.contains("fix") || lowerHeading.contains("bug") ->
      ReleaseNoteCategory.FIXED
    lowerHeading.contains("性能") || lowerHeading.contains("优化") || lowerHeading.contains("perf") ||
      lowerHeading.contains("重构") || lowerHeading.contains("refactor") ->
      ReleaseNoteCategory.IMPROVED
    lowerHeading.contains("新功能") || lowerHeading.contains("新增") || lowerHeading.contains("feat") ||
      lowerHeading.contains("added") || lowerHeading.contains("收录") || lowerHeading.contains("registry") ||
      lowerHeading.contains("破坏") || lowerHeading.contains("breaking") ->
      ReleaseNoteCategory.ADDED
    else -> ReleaseNoteCategory.OTHER
  }

  private fun inferCategoryFromText(desc: String): ReleaseNoteCategory {
    val low = desc.lowercase(Locale.ROOT)
    return when {
      low.startsWith("修复") || low.startsWith("fix") -> ReleaseNoteCategory.FIXED
      low.startsWith("优化") || low.startsWith("perf") -> ReleaseNoteCategory.IMPROVED
      else -> ReleaseNoteCategory.ADDED
    }
  }

  private fun extractBulletBody(trimmedLine: String): String? {
    if (trimmedLine.startsWith("- ") || trimmedLine.startsWith("* ") || trimmedLine.startsWith("• ")) {
      return trimmedLine.substring(2).trim()
    }
    val ordered = Regex("^\\d+[.)、]\\s+(.+)$").matchEntire(trimmedLine)
    return ordered?.groupValues?.get(1)?.trim()
  }

  private fun parseReleaseItem(raw: String): ReleaseNoteItem? {
    var body = stripLeadingEmojisAndPunct(raw)
    // Strip trailing commit hash & PR number decorations like (`a1b2c3d`), (#12)
    body = body
      .replace(Regex("\\s*\\(`?[0-9a-f]{7,40}`?\\)\\s*$"), "")
      .replace(Regex("\\s*\\(#\\d+\\)\\s*$"), "")
      .replace(Regex("\\s*\\(`?[0-9a-f]{7,40}`?\\)\\s*$"), "")
      .trim()

    if (body.isEmpty()) return null

    // Extract optional **scope**: description or scope: description
    val boldScope = Regex("^\\*\\*([^*]{1,24})\\*\\*\\s*[:：]\\s*(.+)$").matchEntire(body)
    val plainScope = if (boldScope == null) {
      Regex("^([a-zA-Z0-9._/-]{2,18})\\s*[:：]\\s*(.+)$").matchEntire(body)
    } else {
      null
    }

    val rawScope = boldScope?.groupValues?.get(1) ?: plainScope?.groupValues?.get(1)
    val rawDesc = boldScope?.groupValues?.get(2) ?: plainScope?.groupValues?.get(2) ?: body

    val cleanDesc = cleanMarkdownInline(stripLeadingEmojisAndPunct(rawDesc))
    if (cleanDesc.isEmpty()) return null

    val localizedScope = rawScope?.trim()?.takeIf { it.isNotEmpty() }?.let(::localizeCommitScope)
    return ReleaseNoteItem(scopeLabel = localizedScope, description = cleanDesc)
  }

  private fun localizeCommitScope(scope: String): String = when (scope.lowercase(Locale.ROOT)) {
    "ui", "ux", "layout" -> "界面"
    "search", "semantic" -> "搜索"
    "ocr" -> "OCR"
    "plaza", "registry" -> "广场"
    "share", "sender", "drag" -> "分享"
    "import", "shizuku" -> "导入"
    "backup" -> "备份"
    "update", "updater" -> "更新"
    "perf" -> "性能"
    "data", "db" -> "存储"
    "docs", "repo", "config", "ci", "build", "chore" -> "工程"
    else -> scope.take(10)
  }

  private fun cleanMarkdownInline(text: String): String = text
    .replace(Regex("\\[([^\\]]+)]\\([^)]+\\)"), "$1")
    .replace("**", "")
    .replace("__", "")
    .replace("`", "")
    .replace(Regex("\\s+"), " ")
    .trim()

  /** Strips leading Unicode emojis, variation selectors, ZWJ, and stray decorative symbols. */
  private fun stripLeadingEmojisAndPunct(text: String): String {
    var i = 0
    val len = text.length
    while (i < len) {
      val cp = text.codePointAt(i)
      val charCount = Character.charCount(cp)
      val type = Character.getType(cp)
      val isDecorative = cp == 0xFE0F || cp == 0xFE0E || cp == 0x200D ||
        Character.isWhitespace(cp) ||
        type == Character.OTHER_SYMBOL.toInt() ||
        type == Character.MODIFIER_SYMBOL.toInt() ||
        (cp in 0x1F300..0x1FAFF) ||
        (cp in 0x2600..0x27BF)
      if (!isDecorative) break
      i += charCount
    }
    return text.substring(i).trim()
  }

  @Suppress("DEPRECATION")
  private fun getInstalledPackageInfo(pm: PackageManager, packageName: String): PackageInfo {
    return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
      pm.getPackageInfo(
        packageName,
        PackageManager.PackageInfoFlags.of(PackageManager.GET_SIGNING_CERTIFICATES.toLong())
      )
    } else {
      pm.getPackageInfo(packageName, PackageManager.GET_SIGNING_CERTIFICATES)
    }
  }

  @Suppress("DEPRECATION")
  private fun getArchivePackageInfo(pm: PackageManager, apkPath: String): PackageInfo? {
    return runCatching {
      if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
        pm.getPackageArchiveInfo(
          apkPath,
          PackageManager.PackageInfoFlags.of(PackageManager.GET_SIGNING_CERTIFICATES.toLong())
        )
      } else {
        pm.getPackageArchiveInfo(apkPath, PackageManager.GET_SIGNING_CERTIFICATES)
      }
    }.getOrNull()
  }

  private fun extractPrimaryCertSha256(pkgInfo: PackageInfo): String? {
    val signingInfo = pkgInfo.signingInfo ?: return null
    val rawCert = signingInfo.apkContentsSigners?.firstOrNull()?.toByteArray()
      ?: signingInfo.signingCertificateHistory?.lastOrNull()?.toByteArray()
      ?: return null
    val digest = MessageDigest.getInstance("SHA-256").digest(rawCert)
    return digest.joinToString("") { "%02x".format(it) }
  }

  private suspend fun Call.awaitResponse(): Response = suspendCancellableCoroutine { cont ->
    cont.invokeOnCancellation { cancel() }
    enqueue(object : Callback {
      override fun onFailure(call: Call, e: IOException) {
        if (cont.isActive) cont.resumeWithException(e)
      }

      override fun onResponse(call: Call, response: Response) {
        if (cont.isActive) {
          cont.resume(response)
        } else {
          response.close()
        }
      }
    })
  }
}
