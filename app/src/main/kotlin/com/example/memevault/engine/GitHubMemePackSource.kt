package com.example.memevault.engine

import android.content.Context
import com.example.memevault.data.BoundGitHubRepo
import com.example.memevault.data.RemotePackSticker
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.security.MessageDigest
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject

/**
 * Loads real anime & AI-chibi stickers from:
 * 1) Bundled offline test packs (assets/github_memes/manifest.json)
 * 2) MemeVault's AstrBot-style remote cloud registry (registry/packs.json via jsDelivr -> GitHub Raw)
 * 3) Full-pack browsing & selective import via 3-tier waterfall:
 *    jsDelivr flat tree API (0.5s, 0 rate limit) -> GitHub recursive Git Tree API (1 call) -> Contents API
 *    with tiered 25 MB image cap (<= 20 MB jsDelivr -> Raw; 20-25 MB direct Raw).
 */
object GitHubMemePackSource {
  const val ASSET_DIR = "github_memes"
  private const val MANIFEST_PATH = "$ASSET_DIR/manifest.json"
  private const val MAX_PACK_BROWSE_ITEMS = 600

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

  /** Limits concurrent thumbnail downloads in Pack Detail grid so 120Hz scrolling stays silky. */
  private val previewSemaphore = Semaphore(permits = 4)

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

  private data class BundledAssetEntry(
    val assetPath: String,
    val fileName: String,
    val displayName: String,
    val tags: String,
    val sizeBytes: Long,
    val repoPathHint: String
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

  private fun loadBundledEntriesForRepo(context: Context, repoId: String): List<BundledAssetEntry> {
    val root = readManifestJson(context) ?: return emptyList()
    val itemsArr = root.optJSONArray("items") ?: return emptyList()
    return buildList {
      for (i in 0 until itemsArr.length()) {
        val obj = itemsArr.getJSONObject(i)
        if (obj.optString("repoId") != repoId) continue
        val asset = obj.optString("asset")
        if (asset.isBlank()) continue
        val rawUrl = obj.optString("url")
        // Extract repo-relative path from raw.githubusercontent.com/<owner>/<repo>/<ref>/<repoPath>
        val repoPathHint = extractRepoPathFromRawUrl(rawUrl)
        add(
          BundledAssetEntry(
            assetPath = "$ASSET_DIR/$asset",
            fileName = repoPathHint.substringAfterLast('/').ifBlank { asset },
            displayName = obj.optString("name", asset.substringBeforeLast('.')),
            tags = obj.optString("tags", ""),
            sizeBytes = obj.optLong("size", 0L),
            repoPathHint = repoPathHint
          )
        )
      }
    }
  }

  private fun extractRepoPathFromRawUrl(rawUrl: String): String {
    val prefix = "https://raw.githubusercontent.com/"
    if (!rawUrl.startsWith(prefix)) return ""
    val parts = rawUrl.removePrefix(prefix).split('/')
    if (parts.size < 4) return ""
    return parts.drop(3).joinToString("/") {
      runCatching { java.net.URLDecoder.decode(it, "UTF-8") }.getOrDefault(it)
    }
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
   * Lists ALL stickers inside [repo] for the Pack Detail visual browser & full-pack import using:
   * 1) jsDelivr flat-tree API (1 request, ~0.5s, 0 GitHub rate limit)
   * 2) GitHub recursive Git Tree API (1 request, supports large repos like 290-GIF seio)
   * 3) GitHub Contents API (fallback)
   * 4) Bundled offline assets (if network is unavailable and repo has bundled items)
   */
  @Throws(IOException::class)
  fun listAllPackStickers(context: Context, repo: BoundGitHubRepo): Pair<List<RemotePackSticker>, String> {
    val bundledEntries = loadBundledEntriesForRepo(context, repo.id)
    val bundledByPath = bundledEntries.associateBy { it.repoPathHint.lowercase() }
    val bundledByName = bundledEntries.associateBy { it.fileName.lowercase() }

    fun attachBundledMeta(list: List<RemotePackSticker>): List<RemotePackSticker> =
      list.map { item ->
        val match = bundledByPath[item.repoPath.lowercase()] ?: bundledByName[item.fileName.lowercase()]
        if (match != null) {
          item.copy(
            bundledAssetPath = match.assetPath,
            bundledDisplayName = match.displayName,
            bundledTags = match.tags
          )
        } else {
          item
        }
      }

    var lastErr: IOException? = null

    // Tier 1: jsDelivr flat file-tree API (fast CDN, zero GitHub API quota)
    try {
      val encBranch = URLEncoder.encode(repo.branch.ifBlank { "main" }, "UTF-8").replace("+", "%20")
      val url = "https://data.jsdelivr.com/v1/packages/gh/${repo.owner}/${repo.repo}@$encBranch?structure=flat"
      val raw = downloadBytes(url, maxBytes = 8L * 1024L * 1024L).toString(Charsets.UTF_8)
      val parsed = parseJsDelivrFlatFilesJson(raw, repo)
      if (parsed.isNotEmpty()) {
        return attachBundledMeta(parsed) to "jsDelivr 极速索引"
      }
    } catch (e: IOException) {
      lastErr = e
    }

    // Tier 2: GitHub recursive Git Tree API (1 single call; works for large repos > 50 MB)
    try {
      val parsed = fetchViaGitHubTreeApi(repo)
      if (parsed.isNotEmpty()) {
        return attachBundledMeta(parsed) to "GitHub 全量索引"
      }
    } catch (e: IOException) {
      lastErr = e
    }

    // Tier 3: Contents API fallback
    try {
      val refs = listRemoteStickers(repo, maxCount = 80)
      if (refs.isNotEmpty()) {
        val mapped = refs.map { ref ->
          RemotePackSticker(
            remoteKey = canonicalRemoteKey(repo.owner, repo.repo, ref.repoPath.ifBlank { ref.fileName }),
            fileName = ref.fileName,
            repoPath = ref.repoPath,
            category = ref.categoryHint,
            sizeBytes = ref.sizeBytes,
            isAnimated = ref.fileName.endsWith(".gif", ignoreCase = true),
            candidateUrls = ref.candidateUrls
          )
        }
        return attachBundledMeta(mapped) to "GitHub 目录索引"
      }
    } catch (e: IOException) {
      lastErr = e
    }

    // Tier 4: Offline fallback if repo has pre-bundled stickers
    if (bundledEntries.isNotEmpty()) {
      val offlineList = bundledEntries.map { entry ->
        val path = entry.repoPathHint.ifBlank {
          if (repo.subpath.isBlank()) entry.fileName else "${repo.subpath}/${entry.fileName}"
        }
        RemotePackSticker(
          remoteKey = canonicalRemoteKey(repo.owner, repo.repo, path),
          fileName = entry.fileName,
          repoPath = path,
          category = extractCategory(path, repo.subpath),
          sizeBytes = entry.sizeBytes,
          isAnimated = entry.fileName.endsWith(".gif", ignoreCase = true),
          candidateUrls = buildCandidateDownloadUrls(repo.owner, repo.repo, repo.branch, path, entry.sizeBytes),
          bundledAssetPath = entry.assetPath,
          bundledDisplayName = entry.displayName,
          bundledTags = entry.tags
        )
      }
      return offlineList to "离线预置模式"
    }

    throw lastErr ?: IOException("该仓库目录下暂未找到 PNG / GIF / WebP 表情图片")
  }

  /** Pure unit-testable parser for jsDelivr `?structure=flat` response. */
  fun parseJsDelivrFlatFilesJson(rawJson: String, repo: BoundGitHubRepo): List<RemotePackSticker> {
    val root = runCatching { JSONObject(rawJson) }.getOrNull() ?: return emptyList()
    val files = root.optJSONArray("files") ?: return emptyList()
    return collectStickersFromPathSizeSequence(
      repo = repo,
      items = (0 until files.length()).asSequence().mapNotNull { i ->
        val obj = files.optJSONObject(i) ?: return@mapNotNull null
        val path = obj.optString("name").trimStart('/')
        val size = obj.optLong("size", 0L)
        if (path.isBlank()) null else path to size
      }
    )
  }

  /** Pure unit-testable parser for GitHub `/git/trees/{branch}?recursive=1` response. */
  fun parseGitHubTreeJson(rawJson: String, repo: BoundGitHubRepo): List<RemotePackSticker> {
    val root = runCatching { JSONObject(rawJson) }.getOrNull() ?: return emptyList()
    val tree = root.optJSONArray("tree") ?: return emptyList()
    return collectStickersFromPathSizeSequence(
      repo = repo,
      items = (0 until tree.length()).asSequence().mapNotNull { i ->
        val obj = tree.optJSONObject(i) ?: return@mapNotNull null
        if (obj.optString("type") != "blob") return@mapNotNull null
        val path = obj.optString("path").trimStart('/')
        val size = obj.optLong("size", 0L)
        if (path.isBlank()) null else path to size
      }
    )
  }

  private fun collectStickersFromPathSizeSequence(
    repo: BoundGitHubRepo,
    items: Sequence<Pair<String, Long>>
  ): List<RemotePackSticker> {
    val cleanSub = repo.subpath.trim('/')
    val subPrefix = if (cleanSub.isEmpty()) "" else "$cleanSub/"

    val result = mutableListOf<RemotePackSticker>()
    for ((fullPath, size) in items) {
      if (subPrefix.isNotEmpty() && !fullPath.startsWith(subPrefix)) continue
      val relPath = if (subPrefix.isNotEmpty()) fullPath.removePrefix(subPrefix) else fullPath
      val segments = relPath.split('/').filter { it.isNotBlank() }
      if (segments.isEmpty()) continue
      // Skip hidden files, helper folders (docs/tools/scripts/previews), and overly deep paths
      if (segments.any { it.startsWith(".") }) continue
      if (segments.size > 1 && segments.dropLast(1).any { it.lowercase() in SKIPPED_DIRS }) continue
      if (segments.size > 3) continue

      val fileName = segments.last()
      val lower = fileName.lowercase()
      val ext = lower.substringAfterLast('.', "")
      if (ext !in IMAGE_EXTENSIONS) continue
      if (lower.startsWith("_") || lower in SKIPPED_FILENAMES) continue
      if (size > MAX_ONLINE_IMAGE_BYTES) continue

      val category = if (segments.size >= 2) segments.first() else ""
      result += RemotePackSticker(
        remoteKey = canonicalRemoteKey(repo.owner, repo.repo, fullPath),
        fileName = fileName,
        repoPath = fullPath,
        category = category,
        sizeBytes = size.coerceAtLeast(0L),
        isAnimated = ext == "gif",
        candidateUrls = buildCandidateDownloadUrls(
          owner = repo.owner,
          repo = repo.repo,
          branch = repo.branch,
          repoPath = fullPath,
          sizeBytes = size
        )
      )
      if (result.size >= MAX_PACK_BROWSE_ITEMS) break
    }
    return result
  }

  @Throws(IOException::class)
  private fun fetchViaGitHubTreeApi(repo: BoundGitHubRepo, branchOverride: String? = null): List<RemotePackSticker> {
    val branch = (branchOverride ?: repo.branch).ifBlank { "main" }
    val encBranch = URLEncoder.encode(branch, "UTF-8").replace("+", "%20")
    val apiUrl = "https://api.github.com/repos/${repo.owner}/${repo.repo}/git/trees/$encBranch?recursive=1"
    val conn = (URL(apiUrl).openConnection() as HttpURLConnection).apply {
      requestMethod = "GET"
      connectTimeout = 12_000
      readTimeout = 20_000
      setRequestProperty("Accept", "application/vnd.github+json")
      setRequestProperty("User-Agent", "MemeVault-Android/1.0")
    }
    return try {
      val code = conn.responseCode
      if (code == 404 && branch == "main" && branchOverride == null) {
        return fetchViaGitHubTreeApi(repo, branchOverride = "master")
      }
      if (code !in 200..299) {
        throw IOException("GitHub Tree API 返回 HTTP $code")
      }
      val body = conn.inputStream.bufferedReader().use { it.readText() }
      val targetRepo = if (branch != repo.branch) repo.copy(branch = branch) else repo
      parseGitHubTreeJson(body, targetRepo)
    } finally {
      conn.disconnect()
    }
  }

  fun canonicalRemoteKey(owner: String, repo: String, repoPath: String): String =
    "${owner.trim().lowercase()}/${repo.trim().lowercase()}/${repoPath.trim().trimStart('/')}"

  private fun extractCategory(repoPath: String, subpath: String): String {
    val cleanSub = subpath.trim('/')
    val rel = if (cleanSub.isNotEmpty() && repoPath.startsWith("$cleanSub/")) {
      repoPath.removePrefix("$cleanSub/")
    } else {
      repoPath
    }
    return if ('/' in rel) rel.substringBefore('/') else ""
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

  @Throws(IOException::class)
  fun listRemoteStickers(repo: BoundGitHubRepo, maxCount: Int = 20): List<RemoteStickerRef> {
    val refs = mutableListOf<RemoteStickerRef>()
    val entries = fetchDirectoryEntries(repo.owner, repo.repo, repo.subpath, repo.branch)
    val subdirs = mutableListOf<Pair<String, String>>()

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

  private fun previewCacheFile(context: Context, keySeed: String, ext: String): File {
    val cacheKey = sha256Short(keySeed)
    val cacheDir = File(context.cacheDir, "plaza_previews").apply { mkdirs() }
    return File(cacheDir, "$cacheKey.$ext")
  }

  /**
   * Resolves a remote plaza card preview thumbnail into a disk-cached file using jsDelivr -> Raw fallback.
   */
  suspend fun resolvePreviewFile(context: Context, repo: BoundGitHubRepo, relativePreviewPath: String): File? {
    val cleanRel = relativePreviewPath.trim().trimStart('/')
    if (cleanRel.isEmpty()) return null
    val fullPath = if (repo.subpath.isBlank()) cleanRel else "${repo.subpath.trim('/')}/$cleanRel"
    val ext = cleanRel.substringAfterLast('.', "png").lowercase().takeIf { it in IMAGE_EXTENSIONS } ?: "png"
    val targetFile = previewCacheFile(context, canonicalRemoteKey(repo.owner, repo.repo, fullPath), ext)
    if (targetFile.isFile && targetFile.length() > 0L) return targetFile

    val candidates = buildCandidateDownloadUrls(
      owner = repo.owner,
      repo = repo.repo,
      branch = repo.branch,
      repoPath = fullPath,
      sizeBytes = 0L
    )
    return downloadAndCachePreview(targetFile, candidates)
  }

  /**
   * Throttled disk-cached preview fetcher for Pack Detail grid tiles (4 concurrent permits).
   * Cached files are also directly reused on import to eliminate double-downloading!
   */
  suspend fun resolveStickerPreviewFile(context: Context, sticker: RemotePackSticker): File? {
    val targetFile = previewCacheFile(context, sticker.remoteKey, sticker.cacheExt)
    if (targetFile.isFile && targetFile.length() > 0L) return targetFile
    return downloadAndCachePreview(targetFile, sticker.candidateUrls)
  }

  /**
   * Instant-reuse byte reader for importing a selected sticker:
   * 1) Pre-bundled asset (0ms offline)
   * 2) Already previewed disk cache (0ms zero re-download!)
   * 3) Download via jsDelivr -> Raw fallback (caching for future views)
   */
  fun readCachedOrDownloadSticker(context: Context, sticker: RemotePackSticker): ByteArray? {
    if (!sticker.bundledAssetPath.isNullOrBlank()) {
      val bundled = runCatching {
        context.assets.open(sticker.bundledAssetPath).use { it.readBytes() }
      }.getOrNull()
      if (bundled != null && bundled.isNotEmpty()) return bundled
    }

    val cached = previewCacheFile(context, sticker.remoteKey, sticker.cacheExt)
    if (cached.isFile && cached.length() > 0L) {
      val bytes = runCatching { cached.readBytes() }.getOrNull()
      if (bytes != null && bytes.isNotEmpty()) return bytes
    }

    val downloaded = runCatching {
      downloadFromCandidates(sticker.candidateUrls, maxBytes = MAX_ONLINE_IMAGE_BYTES)
    }.getOrNull() ?: return null
    if (downloaded.isEmpty()) return null

    runCatching { writeAtomic(cached, downloaded) }
    return downloaded
  }

  private suspend fun downloadAndCachePreview(targetFile: File, candidates: List<String>): File? =
    previewSemaphore.withPermit {
      withContext(Dispatchers.IO) {
        if (targetFile.isFile && targetFile.length() > 0L) return@withContext targetFile
        val bytes = runCatching {
          downloadFromCandidates(candidates, maxBytes = MAX_ONLINE_IMAGE_BYTES)
        }.getOrNull() ?: return@withContext null
        if (bytes.isEmpty()) return@withContext null
        runCatching { writeAtomic(targetFile, bytes) }.getOrNull()
      }
    }

  private fun writeAtomic(targetFile: File, bytes: ByteArray): File {
    val tmpFile = File(targetFile.parentFile, "${targetFile.name}.${System.nanoTime()}.tmp")
    tmpFile.writeBytes(bytes)
    if (targetFile.exists()) targetFile.delete()
    if (!tmpFile.renameTo(targetFile)) {
      targetFile.writeBytes(bytes)
      tmpFile.delete()
    }
    return targetFile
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
