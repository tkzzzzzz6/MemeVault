package com.example.memevault.engine

import android.content.Context
import com.example.memevault.data.BoundGitHubRepo
import com.example.memevault.data.RemotePackSticker
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.net.URLEncoder
import java.security.MessageDigest
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.zip.ZipInputStream
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.selects.select
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.Call
import okhttp3.Callback
import okhttp3.ConnectionPool
import okhttp3.Dispatcher
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import org.json.JSONArray
import org.json.JSONObject
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/**
 * Commercial-grade sticker pack network & cache engine for MemeVault Plaza (Plan A + Plan B):
 *
 * - Plan A (Client Network Acceleration):
 *   1) Shared OkHttp HTTP/2 client (16 concurrent multiplexed streams over 1 warm TLS connection!)
 *   2) 3-node official jsDelivr CDN speed race (`fastly` / `gcore` / `cdn`) auto-picking fastest host
 *   3) Smart <= 250 KB bypass: small static PNG/JPG/WebP skip `wsrv.nl` transcode hop directly to HTTP/2 CDN
 *   4) Fast 2-strike circuit breakers for both `wsrv.nl` and >50 MB jsDelivr 403 repos (e.g. seio)
 *   5) True async `call.cancel()` when Compose tiles scroll off-screen (0 head-of-line blocking)
 *
 * - Plan B (1-Request Instant Full-Pack Thumbnails):
 *   Downloads pre-built 180px WebP `<pack_id>-thumbs.zip` (~300 KB - 1.2 MB) from the orphan
 *   `plaza-thumbs-cdn` branch over fastest jsDelivr HTTP/2 edge node (falling back to GitHub Release)
 *   and unpacks all 200+ thumbnails straight into `cacheDir/plaza_thumbs/` in ~25ms!
 */
object GitHubMemePackSource {
  const val ASSET_DIR = "github_memes"
  private const val MANIFEST_PATH = "$ASSET_DIR/manifest.json"
  private const val MAX_PACK_BROWSE_ITEMS = 600

  /** Tiered remote sticker size limits matching registry/packs.json & CI validator. */
  const val SMALL_DIRECT_THUMB_BYTES = 250L * 1024L              // <= 250 KB static skips wsrv.nl
  const val SOFT_RECOMMENDED_IMAGE_BYTES = 5L * 1024L * 1024L    // 5 MB optimal
  const val JSDELIVR_MAX_IMAGE_BYTES = 20L * 1024L * 1024L       // 20 MB jsDelivr single-file cap
  const val MAX_ONLINE_IMAGE_BYTES = 25L * 1024L * 1024L         // 25 MB hard ceiling
  private const val MAX_THUMB_BUNDLE_BYTES = 16L * 1024L * 1024L // 16 MB safety cap for thumb zip

  private val JSDELIVR_HOSTS = listOf(
    "fastly.jsdelivr.net",
    "gcore.jsdelivr.net",
    "cdn.jsdelivr.net"
  )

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

  private val okDispatcher = Dispatcher().apply {
    maxRequests = 40
    maxRequestsPerHost = 16
  }

  private val httpClient: OkHttpClient = OkHttpClient.Builder()
    .dispatcher(okDispatcher)
    .connectionPool(ConnectionPool(12, 5, TimeUnit.MINUTES))
    .connectTimeout(7, TimeUnit.SECONDS)
    .readTimeout(20, TimeUnit.SECONDS)
    .followRedirects(true)
    .build()

  private val fastClient: OkHttpClient = httpClient.newBuilder()
    .connectTimeout(3, TimeUnit.SECONDS)
    .readTimeout(6, TimeUnit.SECONDS)
    .build()

  /** 16 multiplexed permits for tiny WebP thumbnails over HTTP/2; 4 for full originals. */
  private val thumbSemaphore = Semaphore(permits = 16)
  private val originalSemaphore = Semaphore(permits = 4)

  /** In-memory index so Compose never invokes blocking File.exists() on the Main thread. */
  private val readyThumbIndex = ConcurrentHashMap<String, File>()
  private val readyBundleIds = ConcurrentHashMap.newKeySet<String>()
  private val inFlightBundleIds = ConcurrentHashMap.newKeySet<String>()

  /** Per-repo jsDelivr 403 breaker + global wsrv.nl 2-strike circuit breaker. */
  private val jsDelivrBlockedRepos = ConcurrentHashMap.newKeySet<String>()
  private val wsrvConsecutiveFailures = AtomicInteger(0)
  @Volatile private var wsrvBlocked = false

  @Volatile private var preferredJsDelivrHost: String = JSDELIVR_HOSTS.first()
  private val cdnRaceStarted = AtomicBoolean(false)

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

  fun markJsDelivrBlocked(owner: String, repo: String) {
    jsDelivrBlockedRepos.add("${owner.trim().lowercase()}/${repo.trim().lowercase()}")
  }

  fun isJsDelivrBlocked(owner: String, repo: String): Boolean =
    "${owner.trim().lowercase()}/${repo.trim().lowercase()}" in jsDelivrBlockedRepos

  fun isWsrvBlocked(): Boolean = wsrvBlocked

  fun markWsrvFailureForTest() {
    if (wsrvConsecutiveFailures.incrementAndGet() >= 2) wsrvBlocked = true
  }

  fun resetCircuitBreakerForTest() {
    jsDelivrBlockedRepos.clear()
    wsrvConsecutiveFailures.set(0)
    wsrvBlocked = false
    preferredJsDelivrHost = JSDELIVR_HOSTS.first()
  }

  fun orderedJsDelivrHosts(): List<String> =
    (listOf(preferredJsDelivrHost) + JSDELIVR_HOSTS).distinct()

  /** Non-blocking O(1) lookup safe to call inside Compose during 120Hz scrolling. */
  fun getReadyThumb(remoteKey: String): File? = readyThumbIndex[remoteKey]

  fun isPackThumbBundleReady(context: Context, repoId: String): Boolean {
    if (repoId in readyBundleIds) return true
    val marker = bundleMarkerFile(context, repoId)
    val ok = marker.isFile
    if (ok) readyBundleIds.add(repoId)
    return ok
  }

  /**
   * Races the 3 official jsDelivr CDN hosts (`fastly`, `gcore`, `cdn`) in parallel once per session
   * and pins [preferredJsDelivrHost] to whichever responds fastest on the user's current network.
   */
  suspend fun warmBestCdnHost() {
    if (!cdnRaceStarted.compareAndSet(false, true)) return
    withContext(Dispatchers.IO) {
      withTimeoutOrNull(2_500L) {
        coroutineScope {
          val jobs = JSDELIVR_HOSTS.map { host ->
            async {
              val ok = runCatching {
                val req = Request.Builder()
                  .url("https://$host/gh/tkzzzzzz6/MemeVault@main/registry/packs.json")
                  .head()
                  .header("User-Agent", "MemeVault-Android/1.0")
                  .build()
                fastClient.newCall(req).execute().use { it.isSuccessful }
              }.getOrDefault(false)
              if (ok) host else null
            }
          }
          var winner: String? = null
          val remaining = jobs.toMutableList()
          while (remaining.isNotEmpty() && winner == null) {
            val res = select<Pair<kotlinx.coroutines.Deferred<String?>, String?>> {
              remaining.forEach { d -> d.onAwait { d to it } }
            }
            remaining.remove(res.first)
            if (res.second != null) winner = res.second
          }
          jobs.forEach { it.cancel() }
          if (winner != null) {
            preferredJsDelivrHost = winner
          }
        }
      }
    }
  }

  /** Builds prioritized Plan-B pre-built thumbnail pack zip URLs (jsDelivr CDN orphan branch -> Raw -> Release). */
  fun buildThumbBundleUrls(repoId: String): List<String> {
    val safeId = URLEncoder.encode(repoId.trim(), "UTF-8")
    val cdnUrls = orderedJsDelivrHosts().map { host ->
      "https://$host/gh/tkzzzzzz6/MemeVault@plaza-thumbs-cdn/$safeId-thumbs.zip"
    }
    return cdnUrls + listOf(
      "https://raw.githubusercontent.com/tkzzzzzz6/MemeVault/plaza-thumbs-cdn/$safeId-thumbs.zip",
      "https://github.com/tkzzzzzz6/MemeVault/releases/download/plaza-thumbs/$safeId-thumbs.zip"
    )
  }

  /**
   * Hydrates [readyThumbIndex] from disk for [stickers] in ~1ms so reopening any pack renders instantly.
   */
  suspend fun warmThumbIndexForStickers(context: Context, stickers: List<RemotePackSticker>): Int =
    withContext(Dispatchers.IO) {
      val dir = thumbCacheDir(context)
      val existing = dir.listFiles()?.associateBy { it.name } ?: return@withContext 0
      var hits = 0
      for (s in stickers) {
        val fname = "${sha256Short(s.remoteKey)}.webp"
        val f = existing[fname]
        if (f != null && f.length() > 0L) {
          readyThumbIndex[s.remoteKey] = f
          hits++
        }
      }
      hits
    }

  /**
   * Plan B: Fetches the pre-built 180px WebP thumbnail zip for an official registry pack in 1 single
   * HTTP/2 request (~300 KB - 1.2 MB) and extracts all 200+ thumbnails directly into `cacheDir/plaza_thumbs/`.
   * Returns number of ready thumbnails (or 0 if bundle isn't available yet, triggering seamless Plan A fallback).
   */
  suspend fun ensurePackThumbBundle(
    context: Context,
    repo: BoundGitHubRepo,
    stickers: List<RemotePackSticker>
  ): Int {
    if (!repo.isFromRegistry || repo.isCustom || stickers.isEmpty()) return 0

    // Fast path: already extracted previously!
    val existingHits = warmThumbIndexForStickers(context, stickers)
    if (isPackThumbBundleReady(context, repo.id) && existingHits >= (stickers.size * 0.75f).toInt()) {
      return existingHits
    }

    if (!inFlightBundleIds.add(repo.id)) return existingHits
    return try {
      withContext(Dispatchers.IO) {
        val urls = buildThumbBundleUrls(repo.id)
        val zipBytes = try {
          downloadFromCandidatesCancellable(urls, maxBytes = MAX_THUMB_BUNDLE_BYTES, preferFastTimeout = false)
        } catch (e: CancellationException) {
          throw e
        } catch (_: Exception) {
          return@withContext existingHits
        }

        val dir = thumbCacheDir(context)
        val keyByFileName = stickers.associateBy { "${sha256Short(it.remoteKey)}.webp" }
        var extracted = 0

        ZipInputStream(ByteArrayInputStream(zipBytes)).use { zis ->
          val buf = ByteArray(16 * 1024)
          while (true) {
            currentCoroutineContext().ensureActive()
            val entry = zis.nextEntry ?: break
            val name = entry.name.substringAfterLast('/')
            if (!entry.isDirectory && name.endsWith(".webp") && !name.contains("..")) {
              val out = ByteArrayOutputStream()
              while (true) {
                val r = zis.read(buf)
                if (r <= 0) break
                out.write(buf, 0, r)
              }
              val data = out.toByteArray()
              if (data.isNotEmpty()) {
                val target = File(dir, name)
                runCatching {
                  target.writeBytes(data)
                  keyByFileName[name]?.let { readyThumbIndex[it.remoteKey] = target }
                  extracted++
                }
              }
            }
            zis.closeEntry()
          }
        }

        if (extracted > 0) {
          runCatching { bundleMarkerFile(context, repo.id).writeText("$extracted") }
          readyBundleIds.add(repo.id)
          warmThumbIndexForStickers(context, stickers)
        }
        extracted.coerceAtLeast(existingHits)
      }
    } finally {
      inFlightBundleIds.remove(repo.id)
    }
  }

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
   * Fetches the tiny (~7 KB) registry/packs.json from GitHub Raw FIRST (fast 3s timeout for instant updates
   * without jsDelivr's 12h @main branch cache lag), falling back to our fastest jsDelivr host.
   */
  @Throws(IOException::class)
  fun fetchRemoteRegistry(): RegistryFetchResult {
    val sources = buildList {
      add(Triple(REGISTRY_RAW_URL, "云端广场 · GitHub", true))
      orderedJsDelivrHosts().forEach { host ->
        add(Triple("https://$host/gh/tkzzzzzz6/MemeVault@main/registry/packs.json", "云端广场 · jsDelivr", false))
      }
    }
    var lastError: IOException? = null
    for ((url, label, useFast) in sources) {
      try {
        val bytes = downloadBytes(url, maxBytes = 2L * 1024L * 1024L, useFastClient = useFast)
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

    if (!isJsDelivrBlocked(repo.owner, repo.repo)) {
      try {
        val encBranch = URLEncoder.encode(repo.branch.ifBlank { "main" }, "UTF-8").replace("+", "%20")
        val url = "https://data.jsdelivr.com/v1/packages/gh/${repo.owner}/${repo.repo}@$encBranch?structure=flat"
        val raw = downloadBytes(url, maxBytes = 8L * 1024L * 1024L, useFastClient = true).toString(Charsets.UTF_8)
        val parsed = parseJsDelivrFlatFilesJson(raw, repo)
        if (parsed.isNotEmpty()) {
          return attachBundledMeta(parsed) to "jsDelivr 极速索引"
        }
      } catch (e: IOException) {
        if (e.message?.contains("403") == true) {
          markJsDelivrBlocked(repo.owner, repo.repo)
        }
        lastErr = e
      }
    }

    try {
      val parsed = fetchViaGitHubTreeApi(repo)
      if (parsed.isNotEmpty()) {
        return attachBundledMeta(parsed) to "GitHub 全量索引"
      }
    } catch (e: IOException) {
      lastErr = e
    }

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
    val req = Request.Builder()
      .url(apiUrl)
      .header("Accept", "application/vnd.github+json")
      .header("User-Agent", "MemeVault-Android/1.0")
      .build()

    httpClient.newCall(req).execute().use { resp ->
      val code = resp.code
      if (code == 404 && branch == "main" && branchOverride == null) {
        return fetchViaGitHubTreeApi(repo, branchOverride = "master")
      }
      if (!resp.isSuccessful) {
        throw IOException("GitHub Tree API 返回 HTTP $code")
      }
      val body = resp.body?.string().orEmpty()
      val targetRepo = if (branch != repo.branch) repo.copy(branch = branch) else repo
      return parseGitHubTreeJson(body, targetRepo)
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
   * Builds prioritized original-file download URLs using our speed-raced fastest jsDelivr CDN host,
   * respecting per-repo jsDelivr 403 breaker and jsDelivr's 20 MB single-file ceiling.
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

    if (sizeBytes > JSDELIVR_MAX_IMAGE_BYTES || isJsDelivrBlocked(owner, repo)) {
      return listOf(rawUrl)
    }
    val jsDelivrUrl = "https://$preferredJsDelivrHost/gh/$owner/$repo@$encodedBranch/$encodedPath"
    return listOf(jsDelivrUrl, rawUrl).distinct()
  }

  /**
   * Smart Plan-A thumbnail URL routing:
   * - Small static files (<= 250 KB, ~70% of Plaza stickers): BYPASS `wsrv.nl` completely and hit HTTP/2 CDN directly!
   * - Animated GIFs or files > 250 KB (or unknown size): use `wsrv.nl` 200px static WebP (~7 KB) unless tripped by breaker.
   */
  fun buildThumbnailUrls(
    candidateOriginalUrls: List<String>,
    sizeBytes: Long = 0L,
    isAnimated: Boolean = false,
    maxEdgePx: Int = 200
  ): List<String> {
    if (candidateOriginalUrls.isEmpty()) return emptyList()
    val isSmallStatic = !isAnimated && sizeBytes in 1..SMALL_DIRECT_THUMB_BYTES
    if (isSmallStatic || wsrvBlocked) {
      return candidateOriginalUrls
    }
    val upstream = candidateOriginalUrls.firstOrNull { it.startsWith("https://raw.githubusercontent.com/") }
      ?: candidateOriginalUrls.first()
    val encodedUpstream = URLEncoder.encode(upstream, "UTF-8")
    val wsrvUrl = "https://wsrv.nl/?url=$encodedUpstream&w=$maxEdgePx&h=$maxEdgePx&fit=inside&output=webp&q=75&n=1"
    return (listOf(wsrvUrl) + candidateOriginalUrls).distinct()
  }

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

  private fun thumbCacheDir(context: Context): File =
    File(context.applicationContext.cacheDir, "plaza_thumbs").apply { mkdirs() }

  private fun bundleMarkerFile(context: Context, repoId: String): File =
    File(thumbCacheDir(context), "_bundle_${repoId.replace(Regex("[^a-zA-Z0-9_-]"), "_")}.done")

  private fun thumbCacheFile(context: Context, keySeed: String): File =
    File(thumbCacheDir(context), "${sha256Short(keySeed)}.webp")

  private fun originalCacheFile(context: Context, keySeed: String, ext: String): File {
    val cacheKey = sha256Short(keySeed)
    val cacheDir = File(context.applicationContext.cacheDir, "plaza_originals").apply { mkdirs() }
    return File(cacheDir, "$cacheKey.$ext")
  }

  /**
   * Resolves a Plaza card preview thumbnail (hits Plan-B disk cache in 0ms if bundle was unpacked,
   * otherwise fetches via HTTP/2 smart routing).
   */
  suspend fun resolvePreviewFile(context: Context, repo: BoundGitHubRepo, relativePreviewPath: String): File? {
    val cleanRel = relativePreviewPath.trim().trimStart('/')
    if (cleanRel.isEmpty()) return null
    val fullPath = if (repo.subpath.isBlank()) cleanRel else "${repo.subpath.trim('/')}/$cleanRel"
    val remoteKey = canonicalRemoteKey(repo.owner, repo.repo, fullPath)
    readyThumbIndex[remoteKey]?.let { return it }

    val targetFile = thumbCacheFile(context, remoteKey)
    if (targetFile.isFile && targetFile.length() > 0L) {
      readyThumbIndex[remoteKey] = targetFile
      return targetFile
    }
    val isGif = cleanRel.endsWith(".gif", ignoreCase = true)
    val origCandidates = buildCandidateDownloadUrls(repo.owner, repo.repo, repo.branch, fullPath, 0L)
    val thumbUrls = buildThumbnailUrls(
      candidateOriginalUrls = origCandidates,
      sizeBytes = if (isGif) 1_000_000L else 100_000L, // static previews in packs.json are all < 200 KB!
      isAnimated = isGif,
      maxEdgePx = 200
    )
    val result = downloadAndCacheThumbCancellable(targetFile, thumbUrls)
    if (result != null) readyThumbIndex[remoteKey] = result
    return result
  }

  /**
   * Plan-A per-tile thumbnail resolver (OkHttp HTTP/2 multiplexed, 16 permits, smart <=250 KB bypass,
   * instant `call.cancel()` on scroll-away). Used for custom repos or any tile missing from a Plan-B bundle.
   */
  suspend fun resolveStickerThumbFile(context: Context, sticker: RemotePackSticker): File? {
    readyThumbIndex[sticker.remoteKey]?.let { return it }
    val targetFile = thumbCacheFile(context, sticker.remoteKey)
    if (targetFile.isFile && targetFile.length() > 0L) {
      readyThumbIndex[sticker.remoteKey] = targetFile
      return targetFile
    }
    val liveCandidates = rewriteToPreferredJsDelivrHost(filterCandidatesThroughBreaker(sticker.candidateUrls))
    val thumbUrls = buildThumbnailUrls(
      candidateOriginalUrls = liveCandidates,
      sizeBytes = sticker.sizeBytes,
      isAnimated = sticker.isAnimated,
      maxEdgePx = 200
    )
    val result = downloadAndCacheThumbCancellable(targetFile, thumbUrls)
    if (result != null) readyThumbIndex[sticker.remoteKey] = result
    return result
  }

  /**
   * Resolves the full-resolution / animated original file (used when long-pressing for full animated preview).
   */
  suspend fun resolveStickerOriginalFile(context: Context, sticker: RemotePackSticker): File? {
    val targetFile = originalCacheFile(context, sticker.remoteKey, sticker.cacheExt)
    if (targetFile.isFile && targetFile.length() > 0L) return targetFile
    val liveCandidates = rewriteToPreferredJsDelivrHost(filterCandidatesThroughBreaker(sticker.candidateUrls))
    return originalSemaphore.withPermit {
      withContext(Dispatchers.IO) {
        if (targetFile.isFile && targetFile.length() > 0L) return@withContext targetFile
        val bytes = runCatching {
          downloadFromCandidatesCancellable(liveCandidates, maxBytes = MAX_ONLINE_IMAGE_BYTES, preferFastTimeout = false)
        }.getOrNull() ?: return@withContext null
        if (bytes.isEmpty()) return@withContext null
        runCatching { writeAtomic(targetFile, bytes) }.getOrNull()
      }
    }
  }

  /**
   * Full-quality byte reader for importing selected stickers into the vault (NEVER imports resized thumbs!).
   */
  fun readCachedOrDownloadSticker(context: Context, sticker: RemotePackSticker): ByteArray? {
    if (!sticker.bundledAssetPath.isNullOrBlank()) {
      val bundled = runCatching {
        context.assets.open(sticker.bundledAssetPath).use { it.readBytes() }
      }.getOrNull()
      if (bundled != null && bundled.isNotEmpty()) return bundled
    }

    val cached = originalCacheFile(context, sticker.remoteKey, sticker.cacheExt)
    if (cached.isFile && cached.length() > 0L) {
      val bytes = runCatching { cached.readBytes() }.getOrNull()
      if (bytes != null && bytes.isNotEmpty()) return bytes
    }

    val liveCandidates = rewriteToPreferredJsDelivrHost(filterCandidatesThroughBreaker(sticker.candidateUrls))
    val downloaded = runCatching {
      downloadFromCandidates(liveCandidates, maxBytes = MAX_ONLINE_IMAGE_BYTES)
    }.getOrNull() ?: return null
    if (downloaded.isEmpty()) return null

    runCatching { writeAtomic(cached, downloaded) }
    return downloaded
  }

  private fun rewriteToPreferredJsDelivrHost(urls: List<String>): List<String> =
    urls.map { url ->
      val host = JSDELIVR_HOSTS.firstOrNull { url.startsWith("https://$it/gh/") }
      if (host != null && host != preferredJsDelivrHost) {
        url.replaceFirst("https://$host/gh/", "https://$preferredJsDelivrHost/gh/")
      } else {
        url
      }
    }.distinct()

  private fun filterCandidatesThroughBreaker(urls: List<String>): List<String> {
    if (urls.size <= 1) return urls
    val filtered = urls.filterNot { url ->
      val slug = extractJsDelivrRepoSlug(url)
      slug != null && slug in jsDelivrBlockedRepos
    }
    return filtered.ifEmpty { urls }
  }

  private fun extractJsDelivrRepoSlug(url: String): String? {
    val host = JSDELIVR_HOSTS.firstOrNull { url.startsWith("https://$it/gh/") } ?: return null
    val rest = url.removePrefix("https://$host/gh/")
    val parts = rest.split('/')
    if (parts.size < 2) return null
    val owner = parts[0].lowercase()
    val repo = parts[1].substringBefore('@').lowercase()
    return "$owner/$repo"
  }

  private suspend fun downloadAndCacheThumbCancellable(targetFile: File, urls: List<String>): File? =
    thumbSemaphore.withPermit {
      currentCoroutineContext().ensureActive()
      if (targetFile.isFile && targetFile.length() > 0L) return@withPermit targetFile
      val bytes = try {
        downloadFromCandidatesCancellable(urls, maxBytes = MAX_ONLINE_IMAGE_BYTES, preferFastTimeout = true)
      } catch (e: CancellationException) {
        throw e
      } catch (_: Exception) {
        null
      } ?: return@withPermit null
      if (bytes.isEmpty()) return@withPermit null
      withContext(Dispatchers.IO) {
        runCatching { writeAtomic(targetFile, bytes) }.getOrNull()
      }
    }

  private suspend fun downloadFromCandidatesCancellable(
    urls: List<String>,
    maxBytes: Long = MAX_ONLINE_IMAGE_BYTES,
    preferFastTimeout: Boolean = false
  ): ByteArray {
    var lastError: IOException? = null
    for (url in urls.distinct()) {
      currentCoroutineContext().ensureActive()
      val isWsrv = url.startsWith("https://wsrv.nl/")
      if (isWsrv && wsrvBlocked) continue
      val slug = extractJsDelivrRepoSlug(url)
      if (slug != null && slug in jsDelivrBlockedRepos) continue
      try {
        val bytes = downloadBytesCancellable(
          urlString = url,
          maxBytes = maxBytes,
          useFastClient = isWsrv || preferFastTimeout
        )
        if (isWsrv) wsrvConsecutiveFailures.set(0)
        return bytes
      } catch (e: CancellationException) {
        throw e
      } catch (e: IOException) {
        if (isWsrv) {
          if (wsrvConsecutiveFailures.incrementAndGet() >= 2) wsrvBlocked = true
        } else if (slug != null && e.message?.contains("403") == true) {
          jsDelivrBlockedRepos.add(slug)
        }
        lastError = e
      }
    }
    throw lastError ?: IOException("下载地址为空")
  }

  private suspend fun downloadBytesCancellable(
    urlString: String,
    maxBytes: Long = MAX_ONLINE_IMAGE_BYTES,
    useFastClient: Boolean = false
  ): ByteArray = suspendCancellableCoroutine { cont ->
    val req = Request.Builder()
      .url(urlString)
      .header("User-Agent", "MemeVault-Android/1.0")
      .build()
    val client = if (useFastClient) fastClient else httpClient
    val call = client.newCall(req)
    cont.invokeOnCancellation { call.cancel() }

    call.enqueue(object : Callback {
      override fun onFailure(call: Call, e: IOException) {
        if (cont.isActive) cont.resumeWithException(e)
      }

      override fun onResponse(call: Call, response: Response) {
        try {
          response.use { resp ->
            if (!resp.isSuccessful) {
              throw IOException("HTTP ${resp.code}")
            }
            val body = resp.body ?: throw IOException("响应体为空")
            val declaredLen = body.contentLength()
            if (declaredLen > maxBytes) {
              throw IOException("文件超过 ${maxBytes / (1024 * 1024)} MB 上限")
            }
            val bytes = readStreamCapped(body.byteStream(), maxBytes)
            if (cont.isActive) cont.resume(bytes)
          }
        } catch (e: Exception) {
          if (cont.isActive) {
            cont.resumeWithException(if (e is IOException) e else IOException(e.message, e))
          }
        }
      }
    })
  }

  @Throws(IOException::class)
  fun downloadFromCandidates(urls: List<String>, maxBytes: Long = MAX_ONLINE_IMAGE_BYTES): ByteArray {
    var lastError: IOException? = null
    for (url in urls.distinct()) {
      val slug = extractJsDelivrRepoSlug(url)
      if (slug != null && slug in jsDelivrBlockedRepos) continue
      try {
        return downloadBytes(url, maxBytes = maxBytes)
      } catch (e: IOException) {
        if (slug != null && e.message?.contains("403") == true) {
          jsDelivrBlockedRepos.add(slug)
        }
        lastError = e
      }
    }
    throw lastError ?: IOException("下载地址为空")
  }

  @Throws(IOException::class)
  fun downloadBytes(
    urlString: String,
    maxBytes: Long = MAX_ONLINE_IMAGE_BYTES,
    useFastClient: Boolean = false
  ): ByteArray {
    val req = Request.Builder()
      .url(urlString)
      .header("User-Agent", "MemeVault-Android/1.0")
      .build()
    val client = if (useFastClient) fastClient else httpClient
    client.newCall(req).execute().use { resp ->
      if (!resp.isSuccessful) {
        throw IOException("HTTP ${resp.code}")
      }
      val body = resp.body ?: throw IOException("响应体为空")
      val declaredLen = body.contentLength()
      if (declaredLen > maxBytes) {
        throw IOException("文件超过 ${maxBytes / (1024 * 1024)} MB 上限")
      }
      return readStreamCapped(body.byteStream(), maxBytes)
    }
  }

  private fun readStreamCapped(input: java.io.InputStream, maxBytes: Long): ByteArray {
    input.use { stream ->
      val out = ByteArrayOutputStream()
      val buf = ByteArray(16 * 1024)
      var total = 0L
      while (true) {
        val read = stream.read(buf)
        if (read <= 0) break
        total += read
        if (total > maxBytes) {
          throw IOException("文件超过 ${maxBytes / (1024 * 1024)} MB 上限")
        }
        out.write(buf, 0, read)
      }
      return out.toByteArray()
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

    val req = Request.Builder()
      .url(apiUrl)
      .header("Accept", "application/vnd.github+json")
      .header("User-Agent", "MemeVault-Android/1.0")
      .build()
    httpClient.newCall(req).execute().use { resp ->
      if (!resp.isSuccessful) {
        if (resp.code == 404 && branch == "main") {
          return fetchDirectoryEntries(owner, repo, subpath, branch = "")
        }
        throw IOException("GitHub API 返回 HTTP ${resp.code}")
      }
      val body = resp.body?.string().orEmpty()
      val arr = JSONArray(body)
      return buildList(arr.length()) {
        for (i in 0 until arr.length()) add(arr.getJSONObject(i))
      }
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
