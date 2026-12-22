package com.example.memevault.engine

import android.content.Context
import com.example.memevault.data.BoundGitHubRepo
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import org.json.JSONArray
import org.json.JSONObject

/**
 * Loads real anime & AI-chibi stickers downloaded from bound GitHub repositories
 * (pre-bundled in assets/github_memes for instant offline testing) and also supports
 * live downloading additional stickers directly from bound or user-added GitHub repos.
 */
object GitHubMemePackSource {
  private const val ASSET_DIR = "github_memes"
  private const val MANIFEST_PATH = "$ASSET_DIR/manifest.json"
  private const val MAX_ONLINE_IMAGE_BYTES = 4 * 1024 * 1024L // 4 MB per remote sticker
  private val IMAGE_EXTENSIONS = setOf("png", "gif", "webp", "jpg", "jpeg")
  private val SKIPPED_FILENAMES = setOf("preview.png", "preview.jpg", "hero.jpg", "cover.png", "teasing-preview.jpg")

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
    val categoryHint: String
  )

  fun loadBundledRepos(context: Context): List<BoundGitHubRepo> {
    val root = readManifestJson(context) ?: return emptyList()
    val itemsArr = root.optJSONArray("items") ?: JSONArray()
    val countByRepo = mutableMapOf<String, Int>()
    for (i in 0 until itemsArr.length()) {
      val repoId = itemsArr.getJSONObject(i).optString("repoId")
      if (repoId.isNotBlank()) {
        countByRepo[repoId] = (countByRepo[repoId] ?: 0) + 1
      }
    }

    val reposArr = root.optJSONArray("repos") ?: return emptyList()
    return buildList {
      for (i in 0 until reposArr.length()) {
        val obj = reposArr.getJSONObject(i)
        val id = obj.getString("id")
        add(
          BoundGitHubRepo(
            id = id,
            owner = obj.getString("owner"),
            repo = obj.getString("repo"),
            branch = obj.optString("branch", "main"),
            subpath = obj.optString("subpath", ""),
            title = obj.optString("title", "${obj.getString("owner")}/${obj.getString("repo")}"),
            emoji = obj.optString("emoji", "📦"),
            styleTag = obj.optString("styleTag", "GitHub 动漫表情包"),
            license = obj.optString("license", "以原仓库协议为准"),
            bundledCount = countByRepo[id] ?: 0,
            isCustom = false
          )
        )
      }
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

    var normalized = trimmed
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
      isCustom = true
    )
  }

  /**
   * Queries GitHub REST Contents API to list real image assets inside [repo] (recursing 1 level into
   * subfolders such as `memes/happy` or `media/chibi` when the root path holds category folders).
   */
  @Throws(IOException::class)
  fun listRemoteStickers(repo: BoundGitHubRepo, maxCount: Int = 16): List<RemoteStickerRef> {
    val refs = mutableListOf<RemoteStickerRef>()
    val entries = fetchDirectoryEntries(repo.owner, repo.repo, repo.subpath, repo.branch)
    val subdirs = mutableListOf<Pair<String, String>>() // path to folderName

    for (entry in entries) {
      val type = entry.optString("type")
      val name = entry.optString("name")
      val lower = name.lowercase()
      if (type == "file") {
        val ext = lower.substringAfterLast('.', "")
        val size = entry.optLong("size", 0L)
        val url = entry.optString("download_url")
        if (ext in IMAGE_EXTENSIONS &&
          url.isNotBlank() &&
          size in 1..MAX_ONLINE_IMAGE_BYTES &&
          !lower.startsWith("_") &&
          lower !in SKIPPED_FILENAMES
        ) {
          refs += RemoteStickerRef(
            fileName = name,
            downloadUrl = url,
            categoryHint = repo.subpath.substringAfterLast('/').ifBlank { "" }
          )
        }
      } else if (type == "dir" && !name.startsWith(".") && name !in setOf("tools", "scripts", "docs", "previews")) {
        subdirs += entry.optString("path") to name
      }
      if (refs.size >= maxCount) return refs
    }

    // If root had category folders (e.g. memes/happy, memes/angry), sample across subfolders
    if (refs.size < maxCount && subdirs.isNotEmpty()) {
      val perDir = ((maxCount - refs.size) / subdirs.size.coerceAtLeast(1)).coerceAtLeast(2)
      for ((dirPath, dirName) in subdirs.take(6)) {
        if (refs.size >= maxCount) break
        val nested = runCatching {
          fetchDirectoryEntries(repo.owner, repo.repo, dirPath, repo.branch)
        }.getOrDefault(emptyList())

        var pickedFromDir = 0
        for (entry in nested) {
          if (entry.optString("type") != "file") continue
          val name = entry.optString("name")
          val lower = name.lowercase()
          val ext = lower.substringAfterLast('.', "")
          val size = entry.optLong("size", 0L)
          val url = entry.optString("download_url")
          if (ext in IMAGE_EXTENSIONS &&
            url.isNotBlank() &&
            size in 1..MAX_ONLINE_IMAGE_BYTES &&
            !lower.startsWith("_") &&
            lower !in SKIPPED_FILENAMES
          ) {
            refs += RemoteStickerRef(
              fileName = name,
              downloadUrl = url,
              categoryHint = dirName
            )
            pickedFromDir++
            if (pickedFromDir >= perDir || refs.size >= maxCount) break
          }
        }
      }
    }

    return refs.take(maxCount)
  }

  @Throws(IOException::class)
  fun downloadBytes(urlString: String): ByteArray {
    val conn = (URL(urlString).openConnection() as HttpURLConnection).apply {
      requestMethod = "GET"
      connectTimeout = 12_000
      readTimeout = 20_000
      setRequestProperty("User-Agent", "MemeVault-Android/1.0")
      instanceFollowRedirects = true
    }
    return try {
      val code = conn.responseCode
      if (code !in 200..299) {
        throw IOException("HTTP $code")
      }
      conn.inputStream.use { it.readBytes() }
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
    val encodedPath = subpath
      .trim('/')
      .split('/')
      .filter { it.isNotBlank() }
      .joinToString("/") { URLEncoder.encode(it, "UTF-8").replace("+", "%20") }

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
        // Fallback: retry without explicit ref in case the repo uses master instead of main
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

  private fun readManifestJson(context: Context): JSONObject? = runCatching {
    val text = context.assets.open(MANIFEST_PATH).bufferedReader().use { it.readText() }
    JSONObject(text)
  }.getOrNull()
}
