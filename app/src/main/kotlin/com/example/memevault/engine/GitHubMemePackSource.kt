package com.example.memevault.engine

import android.content.Context
import com.example.memevault.data.BoundGitHubRepo
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.security.MessageDigest
import org.json.JSONArray
import org.json.JSONObject

/**
 * Loads real anime & AI-chibi stickers from:
 * 1) Bundled offline test packs (assets/github_memes/manifest.json)
 * 2) MemeVault's AstrBot-style remote cloud registry (registry/packs.json via jsDelivr -> GitHub Raw)
 * 3) Direct online downloads from bound or user-added GitHub repositories with tiered 25 MB limit
 *    (<= 20 MB prefers jsDelivr CDN with Raw fallback; 20-25 MB bypasses jsDelivr directly to Raw).
 */
object GitHubMemePackSource {
  const val ASSET_DIR = "github_memes"
  private const val MANIFEST_PATH = "$ASSET_DIR/manifest.json"

  /** Tiered remote sticker size limits matching registry/packs.json & CI validator. */
  const val SOFT_RECOMMENDED_IMAGE_BYTES = 5L * 1024L * 1024L   // 5 MB optimal
  const val JSDELIVR_MAX_IMAGE_BYTES = 20L * 1024L * 1024L      // 20 MB jsDelivr single-file cap
  const val MAX_ONLINE_IMAGE_BYTES = 25L * 1024L * 1024L        // 25 MB hard ceiling

  const val REGISTRY_JSDELIVR_URL =
    "https://cdn.jsdelivr.net/gh/tkzzzzzz6/MemeVault@main/registry/packs.json"
  const val REGISTRY_RAW_URL =
    "https://raw.githubusercontent.com/tkzzzzzz6/MemeVault/main/registry/packs.json"
  const val SUBMIT_PACK_ISSUE_URL =
    "https://github.com/tkzzzzzz6/MemeVault/issues/new?template=submit_meme_pack.yml"
  const val TAKEDOWN_ISSUE_URL =
    "https://github.com/tkzzzzzz6/MemeVault/issues/new?template=takedown_request.yml"

  private val IMAGE_EXTENSIONS = setOf("png", "gif", "webp", "jpg", "jpeg")
  private val SKIPPED_FILENAMES = setOf("preview.png", "preview.jpg", "hero.jpg", "cover.png", "teasing-preview.jpg")
  private val SKIPPED_DIRS = setOf("tools", "scripts", "docs", "previews")

  data class GitHubStickerPayload(
    val suggestedName: String,
    val displayName: String,
    val tags: String,
    val collectionName: String,
    val collectionEmoji: String,
    val bytes: ByteArray
  )

  data class RemoteStickerRef(
    val fileName: String,
    val downloadUrl: String,
    val categoryHint: String,
    val repoPath: String = "",
    val sizeBytes: Long = 0L,
    val candidateUrls: List<String> = listOf(downloadUrl)
  )

  data class RegistryFetchResult(
    val rawJson: String,
    val sourceLabel: String
  )

  data class BundledMetaMaps(
    val countsByRepoId: Map<String, Int>,
    val previewAssetsByRepoId: Map<String, List<String>>
  )

  fun loadBundledMetaMaps(context: Context): BundledMetaMaps {
    val root = readManifestJson(context) ?: return BundledMetaMaps(emptyMap(), emptyMap())
    val itemsArr = root.optJSONArray("items") ?: JSONArray()
    val counts = mutableMapOf<String, Int>()
    val previews = mutableMapOf<String, MutableList<String>>()
    for (i in 0 until itemsArr.length()) {
      val obj = itemsArr.getJSONObject(i)
      val repoId = obj.optString("repoId")
      val asset = obj.optString("asset")
      if (repoId.isNotBlank()) {
        counts[repoId] = (counts[repoId] ?: 0) + 1
        if (asset.isNotBlank()) {
          val list = previews.getOrPut(repoId) { mutableListOf() }
          if (list.size < 4) list += "$ASSET_DIR/$asset"
        }
      }
    }
    return BundledMetaMaps(counts, previews)
  }

  fun loadBundledRepos(context: Context): List<BoundGitHubRepo> {
    val root = readManifestJson(context) ?: return emptyList()
    val meta = loadBundledMetaMaps(context)

    val reposArr = root.optJSONArray("repos") ?: return emptyList()
    return buildList {
      for (i in 0 until reposArr.length()) {
        val obj = reposArr.getJSONObject(i)
        val id = obj.getString("id")
        val styleTag = obj.optString("styleTag", "GitHub 动漫表情包")
        val tags = inferTagsFromStyle(styleTag)
        add(
          BoundGitHubRepo(
            id = id,
            owner = obj.getString("owner"),
            repo = obj.getString("repo"),
            branch = obj.optString("branch", "main"),
            subpath = obj.optString("subpath", ""),
            title = obj.optString("title", "${obj.getString("owner")}/${obj.getString("repo")}"),
            emoji = obj.optString("emoji", "📦"),
            styleTag = styleTag,
            license = obj.optString("license", "以原仓库协议为准"),
            bundledCount = meta.countsByRepoId[id] ?: 0,
            isCustom = false,
            description = styleTag,
            tags = tags,
            bundledPreviewAssets = meta.previewAssetsByRepoId[id].orEmpty(),
            isFeatured = true,
            isFromRegistry = false
          )
        )
      }
    }
  }

  /**
   * Parses MemeVault's AstrBot-style cloud registry JSON (registry/packs.json).
   * Enforces safeForWork == true as client-side defense-in-depth and merges local bundled counts/previews.
   */
  fun parseRegistryJson(
    rawJson: String,
    bundledCounts: Map<String, Int> = emptyMap(),
    bundledPreviewAssets: Map<String, List<String>> = emptyMap()
  ): List<BoundGitHubRepo> {
    val root = runCatching { JSONObject(rawJson) }.getOrNull() ?: return emptyList()
    val packsArr = root.optJSONArray("packs") ?: return emptyList()
    val seenIds = mutableSetOf<String>()

    return buildList {
      for (i in 0 until packsArr.length()) {
        val obj = packsArr.optJSONObject(i) ?: continue
        if (!obj.optBoolean("safeForWork", false)) continue

        val id = obj.optString("id").trim()
        val owner = obj.optString("owner").trim()
        val repo = obj.optString("repo").trim()
        if (id.isEmpty() || owner.isEmpty() || repo.isEmpty() || !seenIds.add(id)) continue

        val tags = buildList {
          val arr = obj.optJSONArray("tags")
          if (arr != null) {
            for (j in 0 until arr.length()) {
              val t = arr.optString(j).trim()
              if (t.isNotEmpty()) add(t)
            }
          }
        }
        val previews = buildList {
          val arr = obj.optJSONArray("previews")
          if (arr != null) {
            for (j in 0 until arr.length()) {
              val p = arr.optString(j).trim().trimStart('/')
              if (p.isNotEmpty()) add(p)
            }
          }
        }.take(4)

        val description = obj.optString("description").trim()
        val styleTag = tags.joinToString(" · ").ifBlank { description.ifBlank { "社区精选表情包" } }
        add(
          BoundGitHubRepo(
            id = id,
            owner = owner,
            repo = repo,
            branch = obj.optString("branch", "main").trim().ifBlank { "main" },
            subpath = obj.optString("subpath", "").trim().trim('/'),
            title = obj.optString("title").trim().ifBlank { "$owner/$repo" },
            emoji = obj.optString("emoji", "📦").trim().ifBlank { "📦" },
            styleTag = styleTag,
            license = obj.optString("license", "以原仓库协议为准").trim().ifBlank { "以原仓库协议为准" },
            bundledCount = bundledCounts[id] ?: 0,
            isCustom = false,
            description = description,
            author = obj.optString("author", "").trim(),
            tags = tags,
            previewPaths = previews,
            bundledPreviewAssets = bundledPreviewAssets[id].orEmpty(),
            approxCount = obj.optInt("approxCount", 0).coerceAtLeast(0),
            isFeatured = obj.optBoolean("featured", false),
            isFromRegistry = true
          )
        )
      }
    }
  }

  /**
   * Fetches registry/packs.json from jsDelivr CDN first, automatically falling back to raw.githubusercontent.com.
   */
  @Throws(IOException::class)
  fun fetchRemoteRegistry(): RegistryFetchResult {
    val sources = listOf(
      REGISTRY_JSDELIVR_URL to "云端广场 · jsDelivr",
      REGISTRY_RAW_URL to "云端广场 · GitHub"
    )
    var lastError: IOException? = null
    for ((url, label) in sources) {
      try {
        val bytes = downloadBytes(url, maxBytes = 2L * 1024L * 1024L)
        val text = bytes.toString(Charsets.UTF_8)
        if (parseRegistryJson(text).isNotEmpty()) {
          return RegistryFetchResult(rawJson = text, sourceLabel = label)
        }
        lastError = IOException("索引数据为空或格式不兼容")
      } catch (e: IOException) {
        lastError = e
      }
    }
    throw lastError ?: IOException("无法连接云端广场索引")
  }

  /**
   * Builds prioritized download URLs honoring jsDelivr's 20 MB single-file ceiling:
   * - sizeBytes <= 20 MB (or unknown preview): jsDelivr CDN first, then raw.githubusercontent.com
   * - 20 MB < sizeBytes <= 25 MB: bypasses jsDelivr and goes directly to raw.githubusercontent.com
   */
  fun buildCandidateDownloadUrls(
    owner: String,
    repo: String,
    branch: String,
    repoPath: String,
    sizeBytes: Long,
    fallbackRawUrl: String = ""
  ): List<String> {
    val safeBranch = branch.ifBlank { "main" }
    val encodedBranch = URLEncoder.encode(safeBranch, "UTF-8").replace("+", "%20")
    val encodedPath = encodeRepoPath(repoPath)
    val rawUrl = fallbackRawUrl.takeIf { it.isNotBlank() }
      ?: "https://raw.githubusercontent.com/$owner/$repo/$encodedBranch/$encodedPath"

    if (encodedPath.isEmpty()) return listOf(rawUrl)

    val jsDelivrUrl = "https://cdn.jsdelivr.net/gh/$owner/$repo@$encodedBranch/$encodedPath"
    return if (sizeBytes > JSDELIVR_MAX_IMAGE_BYTES) {
      listOf(rawUrl)
    } else {
      listOf(jsDelivrUrl, rawUrl).distinct()
    }
  }

  /**
   * Loads pre-downloaded real stickers from assets/github_memes/ (no synthetic/generated images).
   * Pass [repoId] to import a single bound repository, or null to import all bundled packs.
   */
  fun loadBundledPack(context: Context, repoId: String? = null): List<GitHubStickerPayload> {
    val root = readManifestJson(context) ?: return emptyList()
    val reposById = loadBundledRepos(context).associateBy { it.id }
    val itemsArr = root.optJSONArray("items") ?: return emptyList()

    val result = mutableListOf<GitHubStickerPayload>()
    for (i in 0 until itemsArr.length()) {
      val obj = itemsArr.getJSONObject(i)
      val itemRepoId = obj.optString("repoId")
      if (repoId != null && itemRepoId != repoId) continue

      val assetFile = obj.optString("asset")
      if (assetFile.isBlank()) continue
      val bytes = runCatching {
        context.assets.open("$ASSET_DIR/$assetFile").use { it.readBytes() }
      }.getOrNull() ?: continue
      if (bytes.isEmpty()) continue

      val repoMeta = reposById[itemRepoId]
      val collectionName = repoMeta?.title?.substringBefore("·")?.trim().orEmpty().ifBlank { "GitHub 表情" }
      val collectionEmoji = repoMeta?.emoji ?: "✨"
      val displayName = obj.optString("name", assetFile.substringBeforeLast('.'))
      val tags = obj.optString("tags", "")

      result += GitHubStickerPayload(
        suggestedName = assetFile,
        displayName = displayName,
        tags = tags,
        collectionName = collectionName,
        collectionEmoji = collectionEmoji,
        bytes = bytes
      )
    }
    return result
  }

  /**
   * Parses user input like:
   * - "owner/repo"
   * - "owner/repo/path/to/stickers"
   * - "https://github.com/owner/repo"
   * - "https://github.com/owner/repo/tree/main/stickers"
   */
  fun parseGitHubRepoSpec(
    rawInput: String,
    customTitle: String = "",
    customSubpath: String = ""
  ): BoundGitHubRepo? {
    val trimmed = rawInput.trim().removeSuffix("/")
    if (trimmed.isEmpty()) return null

    val normalized = trimmed
      .removePrefix("https://github.com/")
      .removePrefix("http://github.com/")
      .removePrefix("github.com/")
      .removeSuffix(".git")
      .trim('/')

    val segments = normalized.split('/').filter { it.isNotBlank() }
    if (segments.size < 2) return null

    val owner = segments[0]
    val repo = segments[1]
    var branch = "main"
    var extractedSubpath = ""

    if (segments.size >= 4 && (segments[2] == "tree" || segments[2] == "blob")) {
      branch = segments[3]
      extractedSubpath = segments.drop(4).joinToString("/")
    } else if (segments.size > 2) {
      extractedSubpath = segments.drop(2).joinToString("/")
    }

    val finalSubpath = customSubpath.trim().trim('/').ifEmpty { extractedSubpath }
    val cleanTitle = customTitle.trim().ifEmpty { "$repo · $owner" }
    val slugKey = "${owner.lowercase()}_${repo.lowercase()}_${finalSubpath.lowercase().replace('/', '_')}"
      .trimEnd('_')

    return BoundGitHubRepo(
      id = "custom_$slugKey",
      owner = owner,
      repo = repo,
      branch = branch,
      subpath = finalSubpath,
      title = cleanTitle,
      emoji = "🐙",
      styleTag = if (finalSubpath.isNotBlank()) "路径: /$finalSubpath" else "自定义 GitHub 仓库",
      license = "以原仓库协议为准",
      bundledCount = 0,
      isCustom = true,
      tags = listOf("自定义")
    )
  }

  /**
   * Queries GitHub REST Contents API to list real image assets inside [repo] (recursing 1 level into
   * subfolders such as `memes/happy` or `media/chibi` when the root path holds category folders).
   */
  @Throws(IOException::class)
  fun listRemoteStickers(repo: BoundGitHubRepo, maxCount: Int = 20): List<RemoteStickerRef> {
    val refs = mutableListOf<RemoteStickerRef>()
    val entries = fetchDirectoryEntries(repo.owner, repo.repo, repo.subpath, repo.branch)
    val subdirs = mutableListOf<Pair<String, String>>() // path to folderName

    for (entry in entries) {
      val type = entry.optString("type")
      val name = entry.optString("name")
      val lower = name.lowercase()
      if (type == "file") {
        val ref = buildRemoteRef(repo, entry, repo.subpath.substringAfterLast('/').ifBlank { "" })
        if (ref != null) refs += ref
      } else if (type == "dir" && !name.startsWith(".") && lower !in SKIPPED_DIRS) {
        subdirs += entry.optString("path") to name
      }
      if (refs.size >= maxCount) return refs
    }

    // If root had category folders (e.g. memes/happy, memes/angry), sample across subfolders
    if (refs.size < maxCount && subdirs.isNotEmpty()) {
      val perDir = ((maxCount - refs.size) / subdirs.size.coerceAtLeast(1)).coerceAtLeast(2)
      for ((dirPath, dirName) in subdirs.take(12)) {
        if (refs.size >= maxCount) break
        val nested = runCatching {
          fetchDirectoryEntries(repo.owner, repo.repo, dirPath, repo.branch)
        }.getOrDefault(emptyList())

        var pickedFromDir = 0
        for (entry in nested) {
          if (entry.optString("type") != "file") continue
          val ref = buildRemoteRef(repo, entry, dirName) ?: continue
          refs += ref
          pickedFromDir++
          if (pickedFromDir >= perDir || refs.size >= maxCount) break
        }
      }
    }

    return refs.take(maxCount)
  }

  private fun buildRemoteRef(repo: BoundGitHubRepo, entry: JSONObject, categoryHint: String): RemoteStickerRef? {
    val name = entry.optString("name")
    val lower = name.lowercase()
    val ext = lower.substringAfterLast('.', "")
    val size = entry.optLong("size", 0L)
    val rawUrl = entry.optString("download_url")
    val repoPath = entry.optString("path")
    if (ext !in IMAGE_EXTENSIONS ||
      rawUrl.isBlank() ||
      size !in 1..MAX_ONLINE_IMAGE_BYTES ||
      lower.startsWith("_") ||
      lower in SKIPPED_FILENAMES
    ) {
      return null
    }
    val candidates = buildCandidateDownloadUrls(
      owner = repo.owner,
      repo = repo.repo,
      branch = repo.branch,
      repoPath = repoPath,
      sizeBytes = size,
      fallbackRawUrl = rawUrl
    )
    return RemoteStickerRef(
      fileName = name,
      downloadUrl = candidates.first(),
      categoryHint = categoryHint,
      repoPath = repoPath,
      sizeBytes = size,
      candidateUrls = candidates
    )
  }

  /**
   * Resolves a remote plaza preview thumbnail into a disk-cached file using jsDelivr -> Raw fallback.
   * Zero extra Coil network dependencies required; returns instantly on subsequent opens.
   */
  fun resolvePreviewFile(context: Context, repo: BoundGitHubRepo, relativePreviewPath: String): File? {
    val cleanRel = relativePreviewPath.trim().trimStart('/')
    if (cleanRel.isEmpty()) return null
    val fullPath = if (repo.subpath.isBlank()) cleanRel else "${repo.subpath.trim('/')}/$cleanRel"
    val ext = cleanRel.substringAfterLast('.', "png").lowercase().takeIf { it in IMAGE_EXTENSIONS } ?: "png"
    val cacheKey = sha256Short("${repo.owner}/${repo.repo}@${repo.branch}/$fullPath")
    val cacheDir = File(context.cacheDir, "plaza_previews").apply { mkdirs() }
    val targetFile = File(cacheDir, "$cacheKey.$ext")
    if (targetFile.isFile && targetFile.length() > 0L) return targetFile

    val candidates = buildCandidateDownloadUrls(
      owner = repo.owner,
      repo = repo.repo,
      branch = repo.branch,
      repoPath = fullPath,
      sizeBytes = 0L
    )
    val bytes = runCatching { downloadFromCandidates(candidates, maxBytes = MAX_ONLINE_IMAGE_BYTES) }.getOrNull()
      ?: return null
    if (bytes.isEmpty()) return null

    val tmpFile = File(cacheDir, "$cacheKey.$ext.tmp")
    return runCatching {
      tmpFile.writeBytes(bytes)
      if (targetFile.exists()) targetFile.delete()
      if (tmpFile.renameTo(targetFile)) targetFile else {
        targetFile.writeBytes(bytes)
        tmpFile.delete()
        targetFile
      }
    }.getOrNull()
  }

  @Throws(IOException::class)
  fun downloadFromCandidates(urls: List<String>, maxBytes: Long = MAX_ONLINE_IMAGE_BYTES): ByteArray {
    var lastError: IOException? = null
    for (url in urls.distinct()) {
      try {
        return downloadBytes(url, maxBytes = maxBytes)
      } catch (e: IOException) {
        lastError = e
      }
    }
    throw lastError ?: IOException("下载地址为空")
  }

  @Throws(IOException::class)
  fun downloadBytes(urlString: String, maxBytes: Long = MAX_ONLINE_IMAGE_BYTES): ByteArray {
    val conn = (URL(urlString).openConnection() as HttpURLConnection).apply {
      requestMethod = "GET"
      connectTimeout = 10_000
      readTimeout = 25_000
      setRequestProperty("User-Agent", "MemeVault-Android/1.0")
      instanceFollowRedirects = true
    }
    return try {
      val code = conn.responseCode
      if (code !in 200..299) {
        throw IOException("HTTP $code")
      }
      val declaredLen = conn.contentLengthLong
      if (declaredLen > maxBytes) {
        throw IOException("文件超过 ${maxBytes / (1024 * 1024)} MB 上限")
      }
      conn.inputStream.use { input ->
        val out = ByteArrayOutputStream()
        val buf = ByteArray(16 * 1024)
        var total = 0L
        while (true) {
          val read = input.read(buf)
          if (read <= 0) break
          total += read
          if (total > maxBytes) {
            throw IOException("文件超过 ${maxBytes / (1024 * 1024)} MB 上限")
          }
          out.write(buf, 0, read)
        }
        out.toByteArray()
      }
    } finally {
      conn.disconnect()
    }
  }

  @Throws(IOException::class)
  private fun fetchDirectoryEntries(
    owner: String,
    repo: String,
    subpath: String,
    branch: String
  ): List<JSONObject> {
    val encodedPath = encodeRepoPath(subpath)
    val basePath = if (encodedPath.isEmpty()) "" else "/$encodedPath"
    val refQuery = if (branch.isNotBlank()) "?ref=${URLEncoder.encode(branch, "UTF-8")}" else ""
    val apiUrl = "https://api.github.com/repos/$owner/$repo/contents$basePath$refQuery"

    val conn = (URL(apiUrl).openConnection() as HttpURLConnection).apply {
      requestMethod = "GET"
      connectTimeout = 12_000
      readTimeout = 15_000
      setRequestProperty("Accept", "application/vnd.github+json")
      setRequestProperty("User-Agent", "MemeVault-Android/1.0")
    }
    return try {
      val code = conn.responseCode
      if (code !in 200..299) {
        if (code == 404 && branch == "main") {
          return fetchDirectoryEntries(owner, repo, subpath, branch = "")
        }
        throw IOException("GitHub API 返回 HTTP $code")
      }
      val body = conn.inputStream.bufferedReader().use { it.readText() }
      val arr = JSONArray(body)
      buildList(arr.length()) {
        for (i in 0 until arr.length()) add(arr.getJSONObject(i))
      }
    } finally {
      conn.disconnect()
    }
  }

  private fun encodeRepoPath(path: String): String =
    path.trim('/')
      .split('/')
      .filter { it.isNotBlank() }
      .joinToString("/") { URLEncoder.encode(it, "UTF-8").replace("+", "%20") }

  private fun inferTagsFromStyle(styleTag: String): List<String> = buildList {
    if ("AI" in styleTag) add("AI小人")
    if ("动漫" in styleTag || "角色" in styleTag || "Q版" in styleTag) add("动漫角色")
    if ("GIF" in styleTag || "动图" in styleTag) add("动图")
    if ("中文" in styleTag || "配文" in styleTag) add("中文配文")
    if (isEmpty()) add("精选")
  }

  private fun sha256Short(text: String): String {
    val digest = MessageDigest.getInstance("SHA-256").digest(text.toByteArray(Charsets.UTF_8))
    return digest.take(10).joinToString("") { "%02x".format(it) }
  }

  private fun readManifestJson(context: Context): JSONObject? = runCatching {
    val text = context.assets.open(MANIFEST_PATH).bufferedReader().use { it.readText() }
    JSONObject(text)
  }.getOrNull()
}
