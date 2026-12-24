package com.example.memevault.data

import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.BatteryManager
import android.provider.OpenableColumns
import android.util.Log
import androidx.core.content.FileProvider
import com.example.memevault.engine.BackgroundIndexWorker
import com.example.memevault.engine.ChatAppMediaImporter
import com.example.memevault.engine.GitHubMemePackSource
import com.example.memevault.engine.IndexingPolicy
import com.example.memevault.engine.LocalThumbCache
import com.example.memevault.engine.MemeBackupEngine
import com.example.memevault.engine.MemeSender
import com.example.memevault.engine.OfflineOcrEngine
import com.example.memevault.engine.PerceptualHash
import com.example.memevault.engine.PinyinIndexer
import com.example.memevault.engine.SemanticMatch
import com.example.memevault.engine.SemanticSearchEngine
import com.example.memevault.engine.SemanticSearchMath
import com.example.memevault.engine.ShizukuBridge
import com.example.memevault.engine.ShizukuCacheImporter
import java.io.File
import java.security.MessageDigest
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.coroutines.coroutineContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

class MemeRepository(val appContext: Context) {
  private val db = MemeDatabaseHelper(appContext)
  val preferences = MemePreferences(appContext)
  private val ocrEngine = OfflineOcrEngine()
  private val semanticEngine = SemanticSearchEngine(appContext)
  private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
  private val indexingMutex = Mutex()
  private var foregroundIndexJob: Job? = null
  private val ocrDirty = AtomicBoolean(false)
  private val ocrIncludeFailed = AtomicBoolean(false)
  private val ocrIncludeEmpty = AtomicBoolean(false)
  private val manualOcrOverride = AtomicBoolean(false)
  private val semanticDirty = AtomicBoolean(false)
  private val manualSemanticOverride = AtomicBoolean(false)
  @Volatile private var pendingOcrCallback: ((OcrBatchSummary) -> Unit)? = null
  private val uiScrolling = MutableStateFlow(false)
  private var semanticDownloadJob: Job? = null
  private val queryVectorCache = object : LinkedHashMap<String, FloatArray>(32, 0.75f, true) {
    override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, FloatArray>?): Boolean = size > 32
  }

  private val memesDir: File = File(appContext.filesDir, "memes").apply { mkdirs() }

  private val _memes = MutableStateFlow<List<MemeItem>>(emptyList())
  val memes: StateFlow<List<MemeItem>> = _memes.asStateFlow()

  private val _collections = MutableStateFlow<List<MemeCollection>>(emptyList())
  val collections: StateFlow<List<MemeCollection>> = _collections.asStateFlow()

  private val _ocrProgress = MutableStateFlow(OcrProgress())
  val ocrProgress: StateFlow<OcrProgress> = _ocrProgress.asStateFlow()

  private val _indexingPauseReason = MutableStateFlow(
    if (preferences.settings.value.autoBackgroundIndexing) IndexingPauseReason.NONE else IndexingPauseReason.USER_DISABLED
  )
  val indexingPauseReason: StateFlow<IndexingPauseReason> = _indexingPauseReason.asStateFlow()

  private val _repoSyncProgress = MutableStateFlow(RepoSyncProgress())
  val repoSyncProgress: StateFlow<RepoSyncProgress> = _repoSyncProgress.asStateFlow()

  private val _semanticEmbeddings = MutableStateFlow<Map<Long, FloatArray>>(emptyMap())
  private val _semanticState = MutableStateFlow(
    SemanticSearchState(
      phase = if (semanticEngine.isModelInstalled()) SemanticModelPhase.READY else SemanticModelPhase.NOT_INSTALLED,
      channel = preferences.getSemanticModelChannel(),
      modelSizeBytes = semanticEngine.installedModelBytes()
    )
  )
  val semanticState: StateFlow<SemanticSearchState> = _semanticState.asStateFlow()

  private val bundledMeta = GitHubMemePackSource.loadBundledMetaMaps(appContext)
  private val preboundRepos: List<BoundGitHubRepo> = GitHubMemePackSource.loadBundledRepos(appContext)

  private val initialRegistryPair: Pair<List<BoundGitHubRepo>, RegistrySyncState> = run {
    val cachedJson = preferences.getCachedRegistryJson()
    val cachedTime = preferences.getCachedRegistryUpdatedAt()
    val parsed = cachedJson?.let {
      GitHubMemePackSource.parseRegistryJson(it, bundledMeta.countsByRepoId, bundledMeta.previewAssetsByRepoId)
    }.orEmpty()
    if (parsed.isNotEmpty()) {
      parsed to RegistrySyncState(isLoading = false, sourceLabel = "本地缓存", lastUpdatedAt = cachedTime)
    } else {
      preboundRepos to RegistrySyncState(isLoading = false, sourceLabel = "离线预置", lastUpdatedAt = 0L)
    }
  }

  private val _registryRepos = MutableStateFlow(initialRegistryPair.first)
  private val _registryState = MutableStateFlow(initialRegistryPair.second)
  val registryState: StateFlow<RegistrySyncState> = _registryState.asStateFlow()

  init {
    preferences.seedSeenPlazaPacksIfNeeded(initialRegistryPair.first.filterNot { it.isCustom }.map { it.id })
  }

  private val packStickerCache = ConcurrentHashMap<String, Pair<List<RemotePackSticker>, String>>()

  /**
   * Live set of canonical remote sticker keys currently present in the local vault.
   * Automatically clears when the user deletes the corresponding meme from the vault!
   */
  val importedRemoteKeys: StateFlow<Set<String>> = combine(
    _memes,
    preferences.importedRemoteMap
  ) { memes, remoteMap ->
    if (remoteMap.isEmpty() || memes.isEmpty()) return@combine emptySet()
    val liveShas = memes.mapTo(HashSet(memes.size)) { it.sha256 }
    remoteMap.entries.mapNotNullTo(HashSet()) { (key, sha) ->
      if (sha in liveShas) key else null
    }
  }.stateIn(scope, SharingStarted.Eagerly, emptySet())

  val boundRepos: StateFlow<List<BoundGitHubRepo>> = combine(
    _registryRepos,
    preferences.customRepos
  ) { registry, custom ->
    val registrySlugs = registry.map {
      "${it.owner.lowercase()}/${it.repo.lowercase()}/${it.subpath.lowercase()}"
    }.toSet()
    val uniqueCustom = custom.filterNot {
      "${it.owner.lowercase()}/${it.repo.lowercase()}/${it.subpath.lowercase()}" in registrySlugs
    }
    registry + uniqueCustom
  }.stateIn(scope, SharingStarted.Eagerly, initialRegistryPair.first)

  init {
    scope.launch {
      reloadAll()
      val currentMemes = _memes.value
      LocalThumbCache.warmIndexFromDisk(appContext, currentMemes.map { it.sha256 })
      // Pre-warm installed chat app icons off the Main thread so Viewer opens in 0ms
      val targets = MemeSender.detectInstalledTargets(appContext)
      MemeSender.prewarmAppIcons(appContext, targets)
      // Gently generate missing 256px WebP static thumbnails in background so 500+ memes scroll at 120Hz
      launch {
        for (m in currentMemes) {
          if (LocalThumbCache.getReadyThumb(m.sha256) == null) {
            LocalThumbCache.ensureThumb(appContext, m.sha256, fileFor(m))
          }
        }
      }
      // Auto-retry any previously failed OCR items once per launch (e.g. after upgrading from an older build)
      schedulePendingOcr(includeFailed = true)
      if (semanticEngine.isModelInstalled()) {
        val loaded = db.getAllEmbeddings(SemanticSearchEngine.MODEL_ID)
        _semanticEmbeddings.value = loaded
        _semanticState.value = _semanticState.value.copy(
          phase = SemanticModelPhase.READY,
          modelSizeBytes = semanticEngine.installedModelBytes(),
          indexedCount = loaded.size,
          totalMemes = _memes.value.size
        )
        schedulePendingSemanticIndexing()
      }
    }
  }

  fun fileFor(meme: MemeItem): File = File(memesDir, meme.fileName)

  suspend fun reloadAll() = withContext(Dispatchers.IO) {
    val latestMemes = db.getAllMemes()
    _memes.value = latestMemes
    _collections.value = db.getAllCollections()
    if (_semanticState.value.isReady) {
      val liveIds = latestMemes.mapTo(HashSet(latestMemes.size)) { it.id }
      val currentVecs = _semanticEmbeddings.value
      val pruned = if (currentVecs.keys.any { it !in liveIds }) {
        currentVecs.filterKeys { it in liveIds }.also { _semanticEmbeddings.value = it }
      } else {
        currentVecs
      }
      _semanticState.value = _semanticState.value.copy(
        indexedCount = pruned.size,
        totalMemes = latestMemes.size
      )
    } else {
      _semanticState.value = _semanticState.value.copy(totalMemes = latestMemes.size)
    }
  }

  suspend fun importUris(
    uris: List<Uri>,
    sourceTag: String = "",
    collectionName: String? = null,
    collectionEmoji: String = "💬"
  ): ImportResult = withContext(Dispatchers.IO) {
    var imported = 0
    var duplicates = 0
    var failed = 0
    var targetCollectionId = -1L

    for (uri in uris) {
      val rawBytes = runCatching {
        appContext.contentResolver.openInputStream(uri)?.use { it.readBytes() }
      }.getOrNull()
      val bytes = rawBytes?.let { ChatAppMediaImporter.decodeRawOrWeChatXorImage(it) }
      if (bytes == null || bytes.isEmpty()) {
        failed++
        continue
      }
      val origName = queryDisplayName(uri)
      val outcome = importRawBytes(
        bytes = bytes,
        rawName = origName,
        explicitTags = sourceTag
      )
      when (outcome.status) {
        SingleImportStatus.IMPORTED -> {
          imported++
          if (outcome.memeId > 0 && !collectionName.isNullOrBlank()) {
            if (targetCollectionId <= 0L) {
              targetCollectionId = ensureCollection(collectionName, collectionEmoji)
            }
            if (targetCollectionId > 0L) {
              db.addMemesToCollection(listOf(outcome.memeId), targetCollectionId)
            }
          }
        }
        SingleImportStatus.DUPLICATE -> duplicates++
        SingleImportStatus.FAILED -> failed++
      }
    }

    reloadAll()
    if (imported > 0) schedulePendingOcr()
    ImportResult(imported = imported, duplicates = duplicates, failed = failed)
  }

  suspend fun scanChatMedia(): List<ChatMediaCandidate> =
    ChatAppMediaImporter.scanChatMedia(appContext)

  suspend fun scanShizukuChatCaches(): List<ShizukuCacheEntry> =
    ShizukuCacheImporter.scanAll()

  suspend fun importShizukuCacheEntries(
    entries: List<ShizukuCacheEntry>,
    groupBySource: Boolean
  ): ImportResult = withContext(Dispatchers.IO) {
    var imported = 0
    var duplicates = 0
    var failed = 0
    val collectionCache = mutableMapOf<ChatImportSource, Long>()

    for (entry in entries) {
      val raw = ShizukuBridge.readFile(entry.path)
      val bytes = raw?.let { ChatAppMediaImporter.decodeRawOrWeChatXorImage(it) }
      if (bytes == null || bytes.isEmpty()) {
        failed++
        continue
      }
      val outcome = importRawBytes(
        bytes = bytes,
        rawName = entry.fileName,
        explicitTags = "${entry.source.label} ${entry.categoryLabel}"
      )
      when (outcome.status) {
        SingleImportStatus.IMPORTED -> {
          imported++
          if (groupBySource && outcome.memeId > 0) {
            val colId = collectionCache.getOrPut(entry.source) {
              ensureCollection(entry.source.collectionName, entry.source.emoji)
            }
            if (colId > 0) db.addMemesToCollection(listOf(outcome.memeId), colId)
          }
        }
        SingleImportStatus.DUPLICATE -> duplicates++
        SingleImportStatus.FAILED -> failed++
      }
    }

    reloadAll()
    if (imported > 0) schedulePendingOcr()
    ImportResult(imported = imported, duplicates = duplicates, failed = failed)
  }

  suspend fun importChatMediaCandidates(
    candidates: List<ChatMediaCandidate>,
    groupBySource: Boolean
  ): ImportResult = withContext(Dispatchers.IO) {
    var imported = 0
    var duplicates = 0
    var failed = 0
    val collectionCache = mutableMapOf<ChatImportSource, Long>()

    for (candidate in candidates) {
      val uri = runCatching { Uri.parse(candidate.uriString) }.getOrNull()
      if (uri == null) {
        failed++
        continue
      }
      val bytes = runCatching {
        appContext.contentResolver.openInputStream(uri)?.use { it.readBytes() }
      }.getOrNull()
      if (bytes == null || bytes.isEmpty()) {
        failed++
        continue
      }
      val outcome = importRawBytes(
        bytes = bytes,
        rawName = candidate.displayName,
        explicitTags = candidate.source.label
      )
      when (outcome.status) {
        SingleImportStatus.IMPORTED -> {
          imported++
          if (groupBySource && outcome.memeId > 0) {
            val colId = collectionCache.getOrPut(candidate.source) {
              ensureCollection(candidate.source.collectionName, candidate.source.emoji)
            }
            if (colId > 0) db.addMemesToCollection(listOf(outcome.memeId), colId)
          }
        }
        SingleImportStatus.DUPLICATE -> duplicates++
        SingleImportStatus.FAILED -> failed++
      }
    }

    reloadAll()
    if (imported > 0) schedulePendingOcr()
    ImportResult(imported = imported, duplicates = duplicates, failed = failed)
  }

  suspend fun importSafFolder(treeUri: Uri): ImportResult = withContext(Dispatchers.IO) {
    val (fullPathHint, uris) = ChatAppMediaImporter.collectImageUrisFromTree(appContext, treeUri)
    if (uris.isEmpty()) {
      return@withContext ImportResult(
        0,
        0,
        0,
        "该目录下未找到有效表情图（已支持无后缀缓存与微信 .dat）"
      )
    }
    val folderName = fullPathHint.substringAfterLast('/').trim()
    val classified = ChatAppMediaImporter.classifyMediaPath(fullPathHint, folderName)
    val tag = classified?.label ?: folderName.take(16)
    val colName = classified?.collectionName ?: folderName.takeIf { it.isNotBlank() }?.let { "目录 · $it" }
    val emoji = classified?.emoji ?: "📁"
    importUris(
      uris = uris,
      sourceTag = tag,
      collectionName = colName,
      collectionEmoji = emoji
    )
  }

  suspend fun importZipPack(zipUri: Uri): ImportResult = withContext(Dispatchers.IO) {
    val entries = ChatAppMediaImporter.extractImagesFromZip(appContext, zipUri)
    if (entries.isEmpty()) {
      return@withContext ImportResult(
        0,
        0,
        0,
        "压缩包内未找到 PNG / GIF / WebP / JPG 或微信 .dat 表情图"
      )
    }
    val zipName = queryDisplayName(zipUri)?.substringBeforeLast('.')?.trim().orEmpty()
    val classified = ChatAppMediaImporter.classifyMediaPath(zipName, zipName, zipName)
    val tag = classified?.label ?: zipName.take(16).ifBlank { "压缩包" }
    val colName = classified?.collectionName ?: zipName.takeIf { it.isNotBlank() }?.let { "表情包 · $it" }
    val emoji = classified?.emoji ?: "🗜️"

    var imported = 0
    var duplicates = 0
    var failed = 0
    var colId = -1L

    for (entry in entries) {
      val outcome = importRawBytes(
        bytes = entry.bytes,
        rawName = entry.displayName,
        explicitTags = tag
      )
      when (outcome.status) {
        SingleImportStatus.IMPORTED -> {
          imported++
          if (outcome.memeId > 0 && !colName.isNullOrBlank()) {
            if (colId <= 0L) colId = ensureCollection(colName, emoji)
            if (colId > 0L) db.addMemesToCollection(listOf(outcome.memeId), colId)
          }
        }
        SingleImportStatus.DUPLICATE -> duplicates++
        SingleImportStatus.FAILED -> failed++
      }
    }

    reloadAll()
    if (imported > 0) schedulePendingOcr()
    ImportResult(imported = imported, duplicates = duplicates, failed = failed)
  }

  /**
   * Imports real anime & AI-chibi stickers previously downloaded from bound GitHub repositories
   * and bundled under assets/github_memes/ (zero generated/synthetic images).
   */
  suspend fun importBundledGitHubPack(repoId: String? = null): ImportResult = withContext(Dispatchers.IO) {
    val stickers = GitHubMemePackSource.loadBundledPack(appContext, repoId)
    if (stickers.isEmpty()) {
      return@withContext ImportResult(0, 0, 0, "未找到对应的内置 GitHub 测试表情包")
    }

    var imported = 0
    var duplicates = 0
    var failed = 0
    val collectionCache = mutableMapOf<String, Long>()

    for (sticker in stickers) {
      val res = importRawBytes(
        bytes = sticker.bytes,
        rawName = sticker.suggestedName,
        explicitDisplayName = sticker.displayName,
        explicitTags = sticker.tags
      )
      when (res.status) {
        SingleImportStatus.IMPORTED -> {
          imported++
          if (res.memeId > 0 && sticker.collectionName.isNotBlank()) {
            val colId = collectionCache.getOrPut(sticker.collectionName) {
              ensureCollection(sticker.collectionName, sticker.collectionEmoji)
            }
            if (colId > 0) db.addMemesToCollection(listOf(res.memeId), colId)
          }
        }
        SingleImportStatus.DUPLICATE -> duplicates++
        SingleImportStatus.FAILED -> failed++
      }
    }

    reloadAll()
    if (imported > 0) schedulePendingOcr()
    ImportResult(imported = imported, duplicates = duplicates, failed = failed)
  }

  /**
   * Refreshes the AstrBot-style remote cloud meme registry (registry/packs.json via jsDelivr -> GitHub Raw).
   */
  suspend fun refreshMemeRegistry(force: Boolean = false): Result<Int> = withContext(Dispatchers.IO) {
    val curState = _registryState.value
    val now = System.currentTimeMillis()
    if (!force && curState.lastUpdatedAt > 0L && (now - curState.lastUpdatedAt) < 120_000L && curState.sourceLabel.startsWith("云端")) {
      return@withContext Result.success(_registryRepos.value.size)
    }
    _registryState.value = curState.copy(isLoading = true, errorMessage = null)
    try {
      val fetched = GitHubMemePackSource.fetchRemoteRegistry()
      val parsed = GitHubMemePackSource.parseRegistryJson(
        rawJson = fetched.rawJson,
        bundledCounts = bundledMeta.countsByRepoId,
        bundledPreviewAssets = bundledMeta.previewAssetsByRepoId
      )
      if (parsed.isEmpty()) {
        throw IllegalStateException("云端索引为空")
      }
      val syncedAt = System.currentTimeMillis()
      preferences.saveCachedRegistry(fetched.rawJson, syncedAt)
      _registryRepos.value = parsed
      _registryState.value = RegistrySyncState(
        isLoading = false,
        sourceLabel = fetched.sourceLabel,
        lastUpdatedAt = syncedAt,
        errorMessage = null
      )
      Result.success(parsed.size)
    } catch (e: Exception) {
      _registryState.value = _registryState.value.copy(
        isLoading = false,
        errorMessage = e.message ?: "网络连接失败"
      )
      Result.failure(e)
    }
  }

  /**
   * Lists ALL browsable stickers inside [repo] via fast jsDelivr flat-tree -> GitHub recursive Tree API,
   * caching in memory so reopening the Pack Detail page renders in 0ms.
   */
  suspend fun loadPackStickers(
    repo: BoundGitHubRepo,
    forceRefresh: Boolean = false
  ): Result<Pair<List<RemotePackSticker>, String>> = withContext(Dispatchers.IO) {
    if (!forceRefresh) {
      packStickerCache[repo.id]?.let { return@withContext Result.success(it) }
    }
    runCatching {
      val fetched = GitHubMemePackSource.listAllPackStickers(appContext, repo)
      packStickerCache[repo.id] = fetched
      fetched
    }
  }

  /**
   * Imports a chosen list of stickers (from Pack Detail selective pick OR one-tap full-pack import),
   * reusing bundled assets and already-viewed preview cache files in 0ms without double-downloading.
   */
  suspend fun importRemoteStickers(
    repo: BoundGitHubRepo,
    stickers: List<RemotePackSticker>
  ): ImportResult = withContext(Dispatchers.IO) {
    if (stickers.isEmpty()) {
      return@withContext ImportResult(0, 0, 0, "没有可导入的新表情")
    }
    _repoSyncProgress.value = RepoSyncProgress(
      isRunning = true,
      repoId = repo.id,
      repoTitle = repo.title,
      completed = 0,
      total = stickers.size
    )
    val colName = repo.title.substringBefore("·").trim().ifBlank { repo.repo }
    val colId = ensureCollection(colName, repo.emoji)
    var imported = 0
    var duplicates = 0
    var failed = 0
    val newlyMapped = mutableMapOf<String, String>()

    try {
      stickers.forEachIndexed { idx, sticker ->
        coroutineContext.ensureActive()
        val bytes = GitHubMemePackSource.readCachedOrDownloadSticker(appContext, sticker)
        if (bytes == null || bytes.isEmpty()) {
          failed++
        } else {
          val sha256 = sha256Hex(bytes)
          val cleanBase = sticker.bundledDisplayName?.takeIf { it.isNotBlank() }
            ?: sticker.fileName
              .substringBeforeLast('.')
              .replace(Regex("^[0-9]+_"), "")
              .replace('_', ' ')
              .replace('-', ' ')
              .trim()
              .takeIf { it.isNotBlank() && !isRandomHashName(it) }

          val tags = buildList {
            if (!sticker.bundledTags.isNullOrBlank()) add(sticker.bundledTags)
            add(colName)
            if (sticker.category.isNotBlank()) add(sticker.category)
            add("GitHub")
          }.distinct().joinToString(" ")

          val res = importRawBytes(
            bytes = bytes,
            rawName = sticker.fileName,
            explicitDisplayName = cleanBase,
            explicitTags = tags
          )
          when (res.status) {
            SingleImportStatus.IMPORTED -> {
              imported++
              newlyMapped[sticker.remoteKey] = sha256
              if (res.memeId > 0 && colId > 0) db.addMemesToCollection(listOf(res.memeId), colId)
            }
            SingleImportStatus.DUPLICATE -> {
              duplicates++
              newlyMapped[sticker.remoteKey] = sha256
            }
            SingleImportStatus.FAILED -> failed++
          }
        }
        _repoSyncProgress.value = RepoSyncProgress(
          isRunning = true,
          repoId = repo.id,
          repoTitle = repo.title,
          completed = idx + 1,
          total = stickers.size
        )
      }
      ImportResult(imported = imported, duplicates = duplicates, failed = failed)
    } catch (e: CancellationException) {
      ImportResult(imported = imported, duplicates = duplicates, failed = failed, errorMessage = "已取消导入（已完成 $imported 张）")
    } catch (e: Exception) {
      ImportResult(imported = imported, duplicates = duplicates, failed = failed, errorMessage = "拉取中断：${e.message ?: "网络异常"}")
    } finally {
      if (newlyMapped.isNotEmpty()) preferences.recordImportedRemotes(newlyMapped)
      if (imported > 0) {
        reloadAll()
        schedulePendingOcr()
      }
      _repoSyncProgress.value = RepoSyncProgress()
    }
  }

  /**
   * One-tap pack import: resolves full sticker list, skips already-imported ones, and downloads cleanly.
   */
  suspend fun syncOnlineFromGitHubRepo(repo: BoundGitHubRepo, limit: Int = 60): ImportResult =
    withContext(Dispatchers.IO) {
      _repoSyncProgress.value = RepoSyncProgress(
        isRunning = true,
        repoId = repo.id,
        repoTitle = repo.title,
        completed = 0,
        total = 0
      )
      val loaded = loadPackStickers(repo, forceRefresh = false)
      val allStickers = loaded.getOrElse { err ->
        _repoSyncProgress.value = RepoSyncProgress()
        return@withContext ImportResult(0, 0, 0, "读取目录失败：${err.message ?: "网络连接异常"}")
      }.first

      if (allStickers.isEmpty()) {
        _repoSyncProgress.value = RepoSyncProgress()
        return@withContext ImportResult(0, 0, 0, "该目录下未找到可导入的 PNG/GIF/WebP 表情图")
      }

      val already = importedRemoteKeys.value
      val pending = allStickers.filterNot { it.remoteKey in already }
      if (pending.isEmpty()) {
        _repoSyncProgress.value = RepoSyncProgress()
        return@withContext ImportResult(0, allStickers.size, 0)
      }

      importRemoteStickers(repo, pending.take(limit))
    }

  fun bindCustomGitHubRepo(rawSpec: String, title: String, subpath: String): BoundGitHubRepo? {
    val parsed = GitHubMemePackSource.parseGitHubRepoSpec(rawSpec, title, subpath) ?: return null
    preferences.addCustomRepo(parsed)
    return parsed
  }

  fun unbindCustomGitHubRepo(repoId: String) {
    preferences.removeCustomRepo(repoId)
  }

  private fun ensureCollection(name: String, emoji: String): Long {
    val existing = db.getAllCollections().firstOrNull { it.name == name }
    if (existing != null) return existing.id
    val created = db.createCollection(name, emoji)
    if (created > 0) return created
    return db.getAllCollections().firstOrNull { it.name == name }?.id ?: -1L
  }

  private enum class SingleImportStatus { IMPORTED, DUPLICATE, FAILED }
  private data class SingleImportOutcome(val status: SingleImportStatus, val memeId: Long = -1L)

  private fun importRawBytes(
    bytes: ByteArray,
    rawName: String?,
    explicitDisplayName: String? = null,
    explicitTags: String = ""
  ): SingleImportOutcome {
    if (bytes.size > 25 * 1024 * 1024) return SingleImportOutcome(SingleImportStatus.FAILED)

    val sha256 = sha256Hex(bytes)
    if (db.existsBySha256(sha256)) return SingleImportOutcome(SingleImportStatus.DUPLICATE)

    val detected = detectImageFormat(bytes) ?: return SingleImportOutcome(SingleImportStatus.FAILED)
    val fileName = "${sha256.take(16)}.${detected.ext}"
    val targetFile = File(memesDir, fileName)
    runCatching { targetFile.writeBytes(bytes) }.getOrElse {
      return SingleImportOutcome(SingleImportStatus.FAILED)
    }

    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeFile(targetFile.absolutePath, bounds)
    var width = bounds.outWidth.coerceAtLeast(0)
    var height = bounds.outHeight.coerceAtLeast(0)

    val bitmap = OfflineOcrEngine.decodeSafeBitmap(targetFile, maxEdge = 512)
    val pHash = if (bitmap != null) {
      if (width == 0 || height == 0) {
        width = bitmap.width
        height = bitmap.height
      }
      // Write ultra-light 256px WebP gallery thumbnail while bitmap is already decoded (0 extra decode!)
      LocalThumbCache.writeFromBitmap(appContext, sha256, bitmap)
      val h = PerceptualHash.computeFromBitmap(bitmap)
      bitmap.recycle()
      h
    } else {
      0L
    }

    val cleanBase = explicitDisplayName?.trim()?.takeIf { it.isNotBlank() }
      ?: rawName
        ?.substringBeforeLast('.')
        ?.trim()
        ?.takeIf { it.isNotBlank() && !isRandomHashName(it) }
      ?: ""

    val cleanTags = explicitTags.trim()
    val initialPinyin = PinyinIndexer.buildIndex(cleanBase, cleanTags)
    val rowId = db.insertMeme(
      fileName = fileName,
      displayName = cleanBase,
      mimeType = detected.mimeType,
      isAnimated = detected.isAnimated,
      width = width,
      height = height,
      fileSize = bytes.size.toLong(),
      sha256 = sha256,
      pHash = pHash,
      pinyinFull = initialPinyin.full,
      pinyinInitials = initialPinyin.initials,
      tags = cleanTags,
      ocrStatus = OcrStatus.PENDING
    )
    return if (rowId > 0) {
      SingleImportOutcome(SingleImportStatus.IMPORTED, rowId)
    } else {
      SingleImportOutcome(SingleImportStatus.DUPLICATE)
    }
  }

  data class OcrBatchSummary(
    val scanned: Int,
    val recognized: Int,
    val empty: Int,
    val failed: Int,
    val firstError: String? = null
  )

  fun schedulePendingOcr(
    includeFailed: Boolean = false,
    includeEmpty: Boolean = false,
    manual: Boolean = false,
    onCompleted: ((OcrBatchSummary) -> Unit)? = null
  ) {
    ocrDirty.set(true)
    if (includeFailed) ocrIncludeFailed.set(true)
    if (includeEmpty) ocrIncludeEmpty.set(true)
    if (manual) manualOcrOverride.set(true)
    if (onCompleted != null) pendingOcrCallback = onCompleted
    if (semanticEngine.isModelInstalled()) {
      semanticDirty.set(true)
    }
    triggerForegroundIndexingLoop()
  }

  fun setUiScrolling(scrolling: Boolean) {
    uiScrolling.value = scrolling
  }

  fun setAutoBackgroundIndexing(enabled: Boolean) {
    preferences.update { it.copy(autoBackgroundIndexing = enabled) }
    if (!enabled) {
      foregroundIndexJob?.cancel()
      foregroundIndexJob = null
      BackgroundIndexWorker.cancel(appContext)
      _ocrProgress.value = _ocrProgress.value.copy(isRunning = false)
      _semanticState.value = _semanticState.value.copy(isIndexing = false)
      _indexingPauseReason.value = IndexingPauseReason.USER_DISABLED
    } else {
      _indexingPauseReason.value = IndexingPauseReason.NONE
      ocrDirty.set(true)
      if (semanticEngine.isModelInstalled()) semanticDirty.set(true)
      triggerForegroundIndexingLoop()
    }
  }

  fun onAppForegrounded() {
    BackgroundIndexWorker.cancel(appContext)
    if (preferences.settings.value.autoBackgroundIndexing) {
      ocrDirty.set(true)
      if (semanticEngine.isModelInstalled()) semanticDirty.set(true)
      triggerForegroundIndexingLoop()
    }
  }

  fun onAppBackgrounded() {
    foregroundIndexJob?.cancel()
    foregroundIndexJob = null
    _ocrProgress.value = _ocrProgress.value.copy(isRunning = false)
    _semanticState.value = _semanticState.value.copy(isIndexing = false)
    if (!preferences.settings.value.autoBackgroundIndexing) return
    scope.launch {
      val allMemes = db.getAllMemes()
      val pendingOcr = allMemes.count { it.ocrStatus == OcrStatus.PENDING }
      val modelInstalled = semanticEngine.isModelInstalled()
      val pendingSemantic = if (modelInstalled) {
        val indexed = db.getEmbeddedMemeIds(SemanticSearchEngine.MODEL_ID)
        allMemes.count { it.id !in indexed }
      } else {
        0
      }
      if (IndexingPolicy.shouldEnqueueBackgroundWork(pendingOcr, pendingSemantic, modelInstalled, autoIndexingEnabled = true)) {
        BackgroundIndexWorker.enqueue(appContext)
      }
    }
  }

  private fun triggerForegroundIndexingLoop() {
    if (foregroundIndexJob?.isActive == true) return
    foregroundIndexJob = scope.launch {
      indexingMutex.withLock {
        drainIndexingQueues(yieldForUi = true, onWorkerProgress = null)
      }
    }
  }

  /**
   * Called by [BackgroundIndexWorker] when the app is in the background.
   * Returns `true` when all pending work finished cleanly (or indexing is disabled), `false` if paused
   * by low battery and should be retried later by WorkManager.
   */
  suspend fun runBackgroundWorkerIndexingPass(
    onProgress: suspend (stageLabel: String, done: Int, total: Int) -> Unit
  ): Boolean = withContext(Dispatchers.IO) {
    ocrDirty.set(true)
    if (semanticEngine.isModelInstalled()) semanticDirty.set(true)
    indexingMutex.withLock {
      drainIndexingQueues(yieldForUi = false, onWorkerProgress = onProgress)
    }
  }

  private suspend fun awaitUiIdle() {
    if (uiScrolling.value) {
      uiScrolling.first { !it }
      delay(40L)
    }
  }

  private fun isLowBatteryUnplugged(): Boolean = runCatching {
    val intent = appContext.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
      ?: return false
    val level = intent.getIntExtra(BatteryManager.EXTRA_LEVEL, -1)
    val scale = intent.getIntExtra(BatteryManager.EXTRA_SCALE, 100).coerceAtLeast(1)
    val plugged = intent.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0)
    val pct = if (level >= 0) (level * 100) / scale else -1
    IndexingPolicy.isLowBatteryUnplugged(batteryPct = pct, isCharging = plugged != 0)
  }.getOrDefault(false)

  /**
   * Unified serialized drain loop:
   * - Drains fast OCR before heavier Chinese-CLIP embeddings (preempting CLIP if new memes arrive).
   * - Loops on dirty flags so mid-scan imports are never missed until restart.
   * - Yields cleanly during active UI scrolling in foreground and respects low-battery/user pause.
   */
  private suspend fun drainIndexingQueues(
    yieldForUi: Boolean,
    onWorkerProgress: (suspend (stageLabel: String, done: Int, total: Int) -> Unit)?
  ): Boolean {
    while (ocrDirty.get() || semanticDirty.get()) {
      coroutineContext.ensureActive()
      val autoEnabled = preferences.settings.value.autoBackgroundIndexing
      val allowOcr = autoEnabled || manualOcrOverride.get()
      val allowSemantic = autoEnabled || manualSemanticOverride.get()

      val allMemes = db.getAllMemes()
      val includeFailed = ocrIncludeFailed.get()
      val includeEmpty = ocrIncludeEmpty.get()
      val pendingOcr = if (ocrDirty.get()) {
        allMemes.filter { meme ->
          when (meme.ocrStatus) {
            OcrStatus.PENDING -> true
            OcrStatus.FAILED -> includeFailed
            OcrStatus.EMPTY -> includeEmpty && meme.ocrText.isBlank()
            OcrStatus.DONE -> false
          }
        }
      } else {
        emptyList()
      }

      val modelInstalled = semanticEngine.isModelInstalled()
      val alreadyIndexed = if (modelInstalled && semanticDirty.get()) {
        db.getEmbeddedMemeIds(SemanticSearchEngine.MODEL_ID)
      } else {
        emptySet()
      }
      val pendingSemantic = if (modelInstalled && semanticDirty.get()) {
        allMemes.filter { it.id !in alreadyIndexed }
      } else {
        emptyList()
      }

      val next = IndexingPolicy.selectNextTask(
        pendingOcrCount = if (allowOcr) pendingOcr.size else 0,
        pendingSemanticCount = if (allowSemantic) pendingSemantic.size else 0,
        semanticModelInstalled = modelInstalled,
        autoIndexingEnabled = autoEnabled,
        lowBatteryUnplugged = isLowBatteryUnplugged(),
        allowWhenAutoDisabled = manualOcrOverride.get() || manualSemanticOverride.get()
      )

      when (next) {
        IndexingPolicy.NextTask.PAUSED_DISABLED -> {
          ocrDirty.set(false)
          semanticDirty.set(false)
          _indexingPauseReason.value = IndexingPauseReason.USER_DISABLED
          pendingOcrCallback?.invoke(OcrBatchSummary(0, 0, 0, 0))
          pendingOcrCallback = null
          return true
        }

        IndexingPolicy.NextTask.PAUSED_LOW_BATTERY -> {
          _indexingPauseReason.value = IndexingPauseReason.LOW_BATTERY
          _ocrProgress.value = _ocrProgress.value.copy(isRunning = false)
          _semanticState.value = _semanticState.value.copy(isIndexing = false)
          return false
        }

        IndexingPolicy.NextTask.IDLE -> {
          ocrDirty.set(false)
          ocrIncludeFailed.set(false)
          ocrIncludeEmpty.set(false)
          manualOcrOverride.set(false)
          semanticDirty.set(false)
          manualSemanticOverride.set(false)
          _indexingPauseReason.value = IndexingPauseReason.NONE
          if (modelInstalled) {
            val vecs = db.getAllEmbeddings(SemanticSearchEngine.MODEL_ID)
            _semanticEmbeddings.value = vecs
            _semanticState.value = _semanticState.value.copy(
              phase = SemanticModelPhase.READY,
              indexedCount = vecs.size,
              totalMemes = allMemes.size,
              isIndexing = false,
              indexCompleted = 0,
              indexTotal = 0
            )
          }
          pendingOcrCallback?.invoke(OcrBatchSummary(0, 0, 0, 0))
          pendingOcrCallback = null
          return true
        }

        IndexingPolicy.NextTask.OCR -> {
          _indexingPauseReason.value = IndexingPauseReason.NONE
          ocrDirty.set(false)
          ocrIncludeFailed.set(false)
          ocrIncludeEmpty.set(false)
          val wasManual = manualOcrOverride.getAndSet(false)
          val cb = pendingOcrCallback.also { pendingOcrCallback = null }
          val pausedByBattery = runOcrDrainPass(
            pending = pendingOcr,
            yieldForUi = yieldForUi,
            allowWhenAutoDisabled = wasManual,
            onWorkerProgress = onWorkerProgress,
            onCompleted = cb
          )
          if (pausedByBattery) return false
        }

        IndexingPolicy.NextTask.SEMANTIC -> {
          _indexingPauseReason.value = IndexingPauseReason.NONE
          semanticDirty.set(false)
          val wasManual = manualSemanticOverride.getAndSet(false)
          val pausedByBattery = runSemanticDrainPass(
            allMemes = allMemes,
            alreadyIndexed = alreadyIndexed,
            pending = pendingSemantic,
            yieldForUi = yieldForUi,
            allowWhenAutoDisabled = wasManual,
            onWorkerProgress = onWorkerProgress
          )
          if (pausedByBattery) return false
        }
      }
    }
    return true
  }

  private suspend fun runOcrDrainPass(
    pending: List<MemeItem>,
    yieldForUi: Boolean,
    allowWhenAutoDisabled: Boolean,
    onWorkerProgress: (suspend (stageLabel: String, done: Int, total: Int) -> Unit)?,
    onCompleted: ((OcrBatchSummary) -> Unit)?
  ): Boolean {
    Log.i("MemeVaultOCR", "Starting offline Chinese OCR batch: total=${pending.size}, yieldForUi=$yieldForUi")
    _ocrProgress.value = OcrProgress(isRunning = true, completed = 0, total = pending.size)
    var recognized = 0
    var empty = 0
    var failed = 0
    var consecutiveFailed = 0
    var firstError: String? = null
    var processed = 0
    var pausedByBattery = false

    try {
      for (meme in pending) {
        coroutineContext.ensureActive()
        if (!allowWhenAutoDisabled && !preferences.settings.value.autoBackgroundIndexing) {
          _indexingPauseReason.value = IndexingPauseReason.USER_DISABLED
          break
        }
        if (processed % 5 == 0 && isLowBatteryUnplugged()) {
          _indexingPauseReason.value = IndexingPauseReason.LOW_BATTERY
          ocrDirty.set(true)
          pausedByBattery = true
          break
        }
        if (yieldForUi) awaitUiIdle()

        val outcome = runOcrForSingle(meme)
        processed++
        if (outcome.isSuccess) {
          consecutiveFailed = 0
          val recognizedText = outcome.getOrNull().orEmpty()
          if (recognizedText.isNotBlank()) {
            recognized++
            if (recognized <= 5 || recognized % 25 == 0) {
              Log.i("MemeVaultOCR", "OCR hit #$recognized (memeId=${meme.id}): ${recognizedText.take(32)}")
            }
          } else {
            empty++
          }
        } else {
          failed++
          consecutiveFailed++
          if (firstError == null) {
            firstError = outcome.exceptionOrNull()?.let { "${it.javaClass.simpleName}: ${it.message}" }
          }
        }
        _ocrProgress.value = OcrProgress(isRunning = true, completed = processed, total = pending.size)
        onWorkerProgress?.invoke("正在离线构建 OCR 索引", processed, pending.size)
        if (processed % 10 == 0) {
          reloadAll()
        }
        if (consecutiveFailed >= 5 && recognized == 0 && empty == 0) {
          Log.e("MemeVaultOCR", "Circuit-breaker triggered after 5 consecutive OCR failures: $firstError")
          break
        }
      }
      reloadAll()
    } finally {
      _ocrProgress.value = OcrProgress(isRunning = false, completed = processed, total = pending.size)
    }

    Log.i("MemeVaultOCR", "Finished OCR batch: scanned=$processed, recognized=$recognized, empty=$empty, failed=$failed, firstError=$firstError")
    onCompleted?.invoke(OcrBatchSummary(processed, recognized, empty, failed, firstError))
    return pausedByBattery
  }

  private suspend fun runSemanticDrainPass(
    allMemes: List<MemeItem>,
    alreadyIndexed: Set<Long>,
    pending: List<MemeItem>,
    yieldForUi: Boolean,
    allowWhenAutoDisabled: Boolean,
    onWorkerProgress: (suspend (stageLabel: String, done: Int, total: Int) -> Unit)?
  ): Boolean {
    if (!semanticEngine.isModelInstalled()) return false
    val liveCache = _semanticEmbeddings.value.toMutableMap()
    if (liveCache.size < alreadyIndexed.size) {
      liveCache.putAll(db.getAllEmbeddings(SemanticSearchEngine.MODEL_ID))
    }

    _semanticState.value = _semanticState.value.copy(
      phase = SemanticModelPhase.READY,
      totalMemes = allMemes.size,
      indexedCount = liveCache.size,
      isIndexing = true,
      indexCompleted = 0,
      indexTotal = pending.size
    )

    var processed = 0
    var pausedByBattery = false
    try {
      for ((idx, meme) in pending.withIndex()) {
        coroutineContext.ensureActive()
        if (!semanticEngine.isModelInstalled()) break
        if (!allowWhenAutoDisabled && !preferences.settings.value.autoBackgroundIndexing) {
          _indexingPauseReason.value = IndexingPauseReason.USER_DISABLED
          break
        }
        // Preempt heavy CLIP immediately if fresh OCR items arrived mid-scan; remaining CLIP resumes right after!
        if (ocrDirty.get()) {
          semanticDirty.set(true)
          break
        }
        if (idx % 4 == 0 && isLowBatteryUnplugged()) {
          _indexingPauseReason.value = IndexingPauseReason.LOW_BATTERY
          semanticDirty.set(true)
          pausedByBattery = true
          break
        }
        if (yieldForUi) awaitUiIdle()

        val vec = semanticEngine.encodeImage(fileFor(meme))
        processed++
        if (vec != null) {
          db.upsertMemeEmbedding(meme.id, SemanticSearchEngine.MODEL_ID, vec)
          liveCache[meme.id] = vec
          if (processed % 4 == 0 || idx == pending.lastIndex) {
            _semanticEmbeddings.value = HashMap(liveCache)
          }
        }
        _semanticState.value = _semanticState.value.copy(
          indexedCount = liveCache.size,
          totalMemes = allMemes.size,
          isIndexing = true,
          indexCompleted = processed,
          indexTotal = pending.size
        )
        onWorkerProgress?.invoke("正在离线构建视觉索引", processed, pending.size)
      }
      _semanticEmbeddings.value = HashMap(liveCache)
    } finally {
      _semanticState.value = _semanticState.value.copy(
        indexedCount = liveCache.size,
        totalMemes = allMemes.size,
        isIndexing = false,
        indexCompleted = processed,
        indexTotal = pending.size,
        statusDetail = null
      )
    }
    return pausedByBattery
  }

  fun setSemanticModelChannel(channel: SemanticModelChannel) {
    preferences.setSemanticModelChannel(channel)
    _semanticState.value = _semanticState.value.copy(channel = channel)
  }

  fun startSemanticModelDownload(channelOverride: SemanticModelChannel? = null) {
    if (semanticDownloadJob?.isActive == true) return
    val channel = channelOverride ?: _semanticState.value.channel
    preferences.setSemanticModelChannel(channel)
    semanticDownloadJob = scope.launch {
      _semanticState.value = _semanticState.value.copy(
        phase = SemanticModelPhase.DOWNLOADING,
        channel = channel,
        downloadedBytes = 0L,
        totalBytes = SemanticSearchEngine.EXPECTED_MODEL_BYTES + SemanticSearchEngine.EXPECTED_VOCAB_BYTES,
        statusDetail = "正在连接 ${channel.label}…",
        errorMessage = null
      )
      try {
        val result = semanticEngine.downloadModel(channel) { done, total, detail ->
          val isVerifying = detail.contains("SHA-256")
          _semanticState.value = _semanticState.value.copy(
            phase = if (isVerifying) SemanticModelPhase.VERIFYING else SemanticModelPhase.DOWNLOADING,
            downloadedBytes = done,
            totalBytes = total,
            statusDetail = detail,
            errorMessage = null
          )
        }
        if (result.isSuccess) {
          val installedBytes = result.getOrDefault(semanticEngine.installedModelBytes())
          val existingVecs = db.getAllEmbeddings(SemanticSearchEngine.MODEL_ID)
          _semanticEmbeddings.value = existingVecs
          _semanticState.value = _semanticState.value.copy(
            phase = SemanticModelPhase.READY,
            modelSizeBytes = installedBytes,
            indexedCount = existingVecs.size,
            totalMemes = _memes.value.size,
            statusDetail = "模型已就绪，正在后台为表情建立离线视觉索引…",
            errorMessage = null
          )
          schedulePendingSemanticIndexing()
        } else {
          val msg = result.exceptionOrNull()?.message ?: "下载模型失败，请切换镜像或检查网络"
          _semanticState.value = _semanticState.value.copy(
            phase = SemanticModelPhase.ERROR,
            statusDetail = null,
            errorMessage = msg
          )
        }
      } catch (_: CancellationException) {
        _semanticState.value = _semanticState.value.copy(
          phase = if (semanticEngine.isModelInstalled()) SemanticModelPhase.READY else SemanticModelPhase.NOT_INSTALLED,
          downloadedBytes = 0L,
          statusDetail = "已取消下载（支持下次断点续传）",
          errorMessage = null
        )
      } finally {
        semanticDownloadJob = null
      }
    }
  }

  fun cancelSemanticModelDownload() {
    semanticDownloadJob?.cancel()
    semanticDownloadJob = null
  }

  fun deleteSemanticModel() {
    semanticDownloadJob?.cancel()
    semanticDownloadJob = null
    foregroundIndexJob?.cancel()
    foregroundIndexJob = null
    BackgroundIndexWorker.cancel(appContext)
    semanticDirty.set(false)
    manualSemanticOverride.set(false)
    scope.launch {
      indexingMutex.withLock {
        semanticEngine.deleteModel()
        db.deleteEmbeddingsForModel(SemanticSearchEngine.MODEL_ID)
        synchronized(queryVectorCache) { queryVectorCache.clear() }
        _semanticEmbeddings.value = emptyMap()
        _semanticState.value = _semanticState.value.copy(
          phase = SemanticModelPhase.NOT_INSTALLED,
          downloadedBytes = 0L,
          totalBytes = 0L,
          modelSizeBytes = 0L,
          indexedCount = 0,
          isIndexing = false,
          indexCompleted = 0,
          indexTotal = 0,
          statusDetail = null,
          errorMessage = null
        )
      }
    }
  }

  fun reindexAllSemantic() {
    if (!semanticEngine.isModelInstalled()) return
    foregroundIndexJob?.cancel()
    foregroundIndexJob = null
    BackgroundIndexWorker.cancel(appContext)
    scope.launch {
      indexingMutex.withLock {
        db.deleteEmbeddingsForModel(SemanticSearchEngine.MODEL_ID)
        _semanticEmbeddings.value = emptyMap()
        _semanticState.value = _semanticState.value.copy(indexedCount = 0)
      }
      schedulePendingSemanticIndexing(manual = true)
    }
  }

  fun schedulePendingSemanticIndexing(manual: Boolean = false) {
    if (!semanticEngine.isModelInstalled()) return
    semanticDirty.set(true)
    if (manual) manualSemanticOverride.set(true)
    triggerForegroundIndexingLoop()
  }

  /**
   * Computes offline visual-semantic matches for [query] against all locally indexed meme vectors.
   * Returns empty immediately when the model is not downloaded or embeddings are empty.
   */
  suspend fun searchSemanticMatches(query: String): List<SemanticMatch> = withContext(Dispatchers.Default) {
    val clean = query.trim()
    if (clean.length < 2 || !_semanticState.value.isReady) return@withContext emptyList()
    val embeddings = _semanticEmbeddings.value
    if (embeddings.isEmpty()) return@withContext emptyList()

    val cachedVec = synchronized(queryVectorCache) { queryVectorCache[clean] }
    val queryVec = cachedVec ?: semanticEngine.encodeText(clean)?.also { vec ->
      synchronized(queryVectorCache) { queryVectorCache[clean] = vec }
    } ?: return@withContext emptyList()

    SemanticSearchMath.rankByCosine(
      queryVector = queryVec,
      memeEmbeddings = embeddings,
      minScore = SemanticSearchMath.DEFAULT_MIN_SCORE,
      maxResults = SemanticSearchMath.DEFAULT_MAX_RESULTS
    )
  }

  suspend fun reRunOcrForMeme(memeId: Long): Result<String> = withContext(Dispatchers.IO) {
    val meme = _memes.value.firstOrNull { it.id == memeId }
      ?: return@withContext Result.failure(IllegalArgumentException("未找到对应表情"))
    val outcome = runOcrForSingle(meme)
    reloadAll()
    outcome
  }

  private suspend fun runOcrForSingle(meme: MemeItem): Result<String> {
    val file = fileFor(meme)
    val res = ocrEngine.recognizeText(file)
    return if (res.isSuccess) {
      val text = res.getOrNull().orEmpty()
      val py = PinyinIndexer.buildIndex(meme.displayName, text, meme.tags)
      db.updateOcrAndPinyin(
        memeId = meme.id,
        ocrText = text,
        pinyinFull = py.full,
        pinyinInitials = py.initials,
        status = if (text.isNotBlank()) OcrStatus.DONE else OcrStatus.EMPTY
      )
      Result.success(text)
    } else {
      db.updateOcrAndPinyin(
        memeId = meme.id,
        ocrText = meme.ocrText,
        pinyinFull = meme.pinyinFull,
        pinyinInitials = meme.pinyinInitials,
        status = OcrStatus.FAILED
      )
      Result.failure(res.exceptionOrNull() ?: IllegalStateException("离线 OCR 引擎异常"))
    }
  }

  suspend fun updateMemeMetadata(
    memeId: Long,
    displayName: String,
    ocrText: String,
    tags: String
  ) = withContext(Dispatchers.IO) {
    val py = PinyinIndexer.buildIndex(displayName, ocrText, tags)
    db.updateMetadata(
      memeId = memeId,
      displayName = displayName.trim(),
      ocrText = ocrText.trim(),
      tags = tags.trim(),
      pinyinFull = py.full,
      pinyinInitials = py.initials
    )
    reloadAll()
  }

  suspend fun toggleFavorite(meme: MemeItem) = withContext(Dispatchers.IO) {
    db.setFavorite(meme.id, !meme.isFavorite)
    reloadAll()
  }

  suspend fun deleteMemes(memeIds: Collection<Long>) = withContext(Dispatchers.IO) {
    val idSet = memeIds.toSet()
    val deletedShas = _memes.value.filter { it.id in idSet }.map { it.sha256 }
    val files = db.deleteMemes(memeIds)
    files.forEach { name -> runCatching { File(memesDir, name).delete() } }
    deletedShas.forEach { sha -> LocalThumbCache.deleteThumb(appContext, sha) }
    reloadAll()
  }

  suspend fun createCollection(name: String, emoji: String): Long = withContext(Dispatchers.IO) {
    val id = db.createCollection(name, emoji)
    reloadAll()
    id
  }

  suspend fun deleteCollection(collectionId: Long) = withContext(Dispatchers.IO) {
    db.deleteCollection(collectionId)
    reloadAll()
  }

  suspend fun setMemeCollections(memeId: Long, collectionIds: Set<Long>) = withContext(Dispatchers.IO) {
    db.setMemeCollections(memeId, collectionIds)
    reloadAll()
  }

  suspend fun addMemesToCollection(memeIds: Collection<Long>, collectionId: Long) = withContext(Dispatchers.IO) {
    db.addMemesToCollection(memeIds, collectionId)
    reloadAll()
  }

  fun detectInstalledShareTargets(): List<DirectShareTarget> =
    MemeSender.detectInstalledTargets(appContext)

  suspend fun sendDirectToApp(
    context: Context,
    target: DirectShareTarget,
    meme: MemeItem,
    recordTargetUsageImmediately: Boolean = true
  ): Result<Unit> {
    val settings = preferences.settings.value
    val result = MemeSender.sendDirectToApp(
      context = context,
      target = target,
      meme = meme,
      sourceFile = fileFor(meme),
      convertStaticToRealGif = settings.convertStaticToRealGif
    )
    if (result.isSuccess) {
      if (recordTargetUsageImmediately) {
        preferences.recordShareTargetUse(target)
      }
      withContext(Dispatchers.IO) {
        db.recordUsage(meme.id)
        reloadAll()
      }
    }
    return result
  }

  fun commitShareTargetUses(targets: Collection<DirectShareTarget>) {
    preferences.recordShareTargetUses(targets)
  }

  suspend fun saveToGallery(meme: MemeItem): Result<Unit> =
    MemeSender.saveToGallery(appContext, meme, fileFor(meme))

  suspend fun sendViaShareSheet(context: Context, meme: MemeItem): Result<Unit> {
    val settings = preferences.settings.value
    val result = MemeSender.shareToApps(
      context = context,
      meme = meme,
      sourceFile = fileFor(meme),
      convertStaticToRealGif = settings.convertStaticToRealGif
    )
    if (result.isSuccess) {
      withContext(Dispatchers.IO) {
        db.recordUsage(meme.id)
        reloadAll()
      }
    }
    return result
  }

  suspend fun copyToClipboard(meme: MemeItem): Result<Unit> {
    val settings = preferences.settings.value
    val result = MemeSender.copyToClipboard(
      context = appContext,
      meme = meme,
      sourceFile = fileFor(meme),
      convertStaticToRealGif = settings.convertStaticToRealGif
    )
    if (result.isSuccess) {
      withContext(Dispatchers.IO) {
        db.recordUsage(meme.id)
        reloadAll()
      }
    }
    return result
  }

  fun findSimilarGroups(maxDistance: Int): List<SimilarGroup> =
    PerceptualHash.findSimilarGroups(_memes.value, maxDistance)

  suspend fun prepareCollectionShareZip(collection: MemeCollection): Result<Triple<File, Uri, Int>> =
    withContext(Dispatchers.IO) {
      runCatching {
        val members = _memes.value.filter { collection.id in it.collectionIds }
        require(members.isNotEmpty()) { "分组「${collection.name}」内还没有表情" }

        val shareDir = File(appContext.cacheDir, "share_tmp").apply { mkdirs() }
        shareDir.listFiles { f -> f.name.startsWith("MemeVault_") && f.name.endsWith(".zip") }
          ?.sortedByDescending { it.lastModified() }
          ?.drop(3)
          ?.forEach { it.delete() }

        val outFile = File(shareDir, MemeBackupEngine.suggestCollectionShareFileName(collection.name))
        val (count, _) = outFile.outputStream().use { os ->
          MemeBackupEngine.writeCollectionShareZip(
            outputStream = os,
            collectionName = collection.name,
            memesDir = memesDir,
            memes = members
          )
        }
        require(count > 0 && outFile.length() > 0L) { "打包分组失败，未找到有效原图文件" }
        val uri = FileProvider.getUriForFile(appContext, "${appContext.packageName}.fileprovider", outFile)
        Triple(outFile, uri, count)
      }
    }

  suspend fun exportFullBackup(
    destUri: Uri,
    appVersion: String,
    onProgress: (completed: Int, total: Int) -> Unit = { _, _ -> }
  ): BackupExportResult = withContext(Dispatchers.IO) {
    runCatching {
      val allMemes = db.getAllMemes()
      val allCollections = db.getAllCollections()
      val manifestJson = MemeBackupEngine.buildManifestJson(
        appVersion = appVersion,
        collections = allCollections,
        memes = allMemes,
        shareUsage = preferences.shareUsage.value,
        customRepos = preferences.customRepos.value,
        importedRemoteMap = preferences.importedRemoteMap.value
      )
      val outStream = appContext.contentResolver.openOutputStream(destUri)
        ?: return@withContext BackupExportResult(0, 0, 0L, "无法写入所选备份位置")
      val (exportedCount, totalBytes) = MemeBackupEngine.writeBackupZip(
        outputStream = outStream,
        manifestJson = manifestJson,
        memesDir = memesDir,
        memes = allMemes,
        onProgress = onProgress
      )
      BackupExportResult(
        exportedMemes = exportedCount,
        exportedCollections = allCollections.size,
        totalBytes = totalBytes
      )
    }.getOrElse { err ->
      BackupExportResult(0, 0, 0L, err.message ?: "导出备份失败")
    }
  }

  suspend fun restoreFullBackup(
    sourceUri: Uri,
    onProgress: (completed: Int, total: Int) -> Unit = { _, _ -> }
  ): BackupRestoreResult = withContext(Dispatchers.IO) {
    val stagingDir = File(appContext.cacheDir, "restore_tmp_${System.currentTimeMillis()}")
    try {
      val inputStream = appContext.contentResolver.openInputStream(sourceUri)
        ?: return@withContext BackupRestoreResult(0, 0, 0, 0, "无法读取所选备份文件")
      val unpacked = MemeBackupEngine.unpackBackupZip(inputStream, stagingDir)
        ?: return@withContext BackupRestoreResult(
          0,
          0,
          0,
          0,
          "未检测到 MemeVault 备份清单（backup_manifest.json），普通图片压缩包请使用「导入 → 压缩包」"
        )

      val manifest = unpacked.manifest
      val existingColsByName = db.getAllCollections().associateBy { it.name }.toMutableMap()
      var restoredCols = 0
      manifest.collections.forEach { col ->
        if (col.name !in existingColsByName) {
          val id = ensureCollection(col.name, col.emoji)
          if (id > 0L) {
            existingColsByName[col.name] = MemeCollection(id, col.name, col.emoji, col.createdAt)
            restoredCols++
          }
        }
      }

      var restoredMemes = 0
      var mergedExisting = 0
      var failed = 0
      var needsOcr = false
      val total = manifest.memes.size

      manifest.memes.forEachIndexed { idx, record ->
        val extractedFile = unpacked.extractedFilesByName[record.fileName]
        val computedSha = record.sha256.takeIf { it.length == 64 }
          ?: extractedFile?.let { MemeBackupEngine.sha256OfFile(it) }
        if (computedSha.isNullOrBlank()) {
          failed++
          return@forEachIndexed
        }

        val targetColIds = record.collectionNames.mapNotNull { colName ->
          existingColsByName[colName]?.id ?: run {
            val createdId = ensureCollection(colName, "📁")
            if (createdId > 0L) {
              existingColsByName[colName] = MemeCollection(createdId, colName, "📁", System.currentTimeMillis())
              restoredCols++
              createdId
            } else {
              null
            }
          }
        }.toSet()

        val existing = db.findMemeBySha256(computedSha)
        if (existing != null) {
          db.mergeRestoredMemeMetadata(
            existing = existing,
            displayName = record.displayName,
            ocrText = record.ocrText,
            pinyinFull = record.pinyinFull,
            pinyinInitials = record.pinyinInitials,
            tags = record.tags,
            isFavorite = record.isFavorite,
            useCount = record.useCount,
            lastUsedAt = record.lastUsedAt,
            ocrStatus = record.ocrStatus
          )
          targetColIds.forEach { cId -> db.addMemesToCollection(listOf(existing.id), cId) }
          mergedExisting++
        } else {
          if (extractedFile == null || !extractedFile.isFile || extractedFile.length() <= 0L) {
            failed++
            return@forEachIndexed
          }
          val finalFileName = allocateUniqueMemeFileName(record.fileName, computedSha)
          val destFile = File(memesDir, finalFileName)
          extractedFile.copyTo(destFile, overwrite = true)

          val insertedId = db.insertRestoredMeme(
            fileName = finalFileName,
            displayName = record.displayName,
            mimeType = record.mimeType,
            isAnimated = record.isAnimated,
            width = record.width,
            height = record.height,
            fileSize = destFile.length(),
            sha256 = computedSha,
            pHash = record.pHash,
            ocrText = record.ocrText,
            pinyinFull = record.pinyinFull,
            pinyinInitials = record.pinyinInitials,
            tags = record.tags,
            isFavorite = record.isFavorite,
            useCount = record.useCount,
            lastUsedAt = record.lastUsedAt,
            createdAt = record.createdAt,
            ocrStatus = record.ocrStatus
          )
          if (insertedId > 0L) {
            targetColIds.forEach { cId -> db.addMemesToCollection(listOf(insertedId), cId) }
            restoredMemes++
            if (record.ocrStatus == OcrStatus.PENDING) needsOcr = true
          } else {
            destFile.delete()
            failed++
          }
        }

        if (idx == total - 1 || idx % 8 == 0) {
          onProgress(idx + 1, total)
        }
      }

      preferences.mergeShareUsage(manifest.shareUsage)
      manifest.customRepos.forEach { preferences.addCustomRepo(it) }
      if (manifest.importedRemoteMap.isNotEmpty()) {
        preferences.recordImportedRemotes(manifest.importedRemoteMap)
      }

      reloadAll()
      if (needsOcr) schedulePendingOcr()

      BackupRestoreResult(
        restoredMemes = restoredMemes,
        mergedExisting = mergedExisting,
        restoredCollections = restoredCols,
        failed = failed
      )
    } catch (t: Throwable) {
      BackupRestoreResult(0, 0, 0, 0, t.message ?: "恢复备份失败")
    } finally {
      stagingDir.deleteRecursively()
    }
  }

  private fun allocateUniqueMemeFileName(preferred: String, sha256: String): String {
    val clean = MemeBackupEngine.sanitizeSingleFileName(preferred) ?: "mv_${sha256.take(16)}.png"
    if (!File(memesDir, clean).exists()) return clean
    val ext = clean.substringAfterLast('.', "png")
    val candidate = "mv_${sha256.take(16)}.$ext"
    if (!File(memesDir, candidate).exists()) return candidate
    return "mv_${sha256.take(12)}_${System.currentTimeMillis()}.$ext"
  }

  private fun queryDisplayName(uri: Uri): String? = runCatching {
    appContext.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
      ?.use { cursor -> if (cursor.moveToFirst()) cursor.getString(0) else null }
  }.getOrNull()

  private data class DetectedFormat(val ext: String, val mimeType: String, val isAnimated: Boolean)

  private fun detectImageFormat(bytes: ByteArray): DetectedFormat? {
    if (bytes.size < 12) return null
    if (bytes[0] == 0x47.toByte() && bytes[1] == 0x49.toByte() && bytes[2] == 0x46.toByte()) {
      return DetectedFormat("gif", "image/gif", isAnimated = true)
    }
    if (bytes[0] == 0x89.toByte() && bytes[1] == 0x50.toByte() &&
      bytes[2] == 0x4E.toByte() && bytes[3] == 0x47.toByte()
    ) {
      return DetectedFormat("png", "image/png", isAnimated = false)
    }
    if (bytes[0] == 0xFF.toByte() && bytes[1] == 0xD8.toByte() && bytes[2] == 0xFF.toByte()) {
      return DetectedFormat("jpg", "image/jpeg", isAnimated = false)
    }
    if (bytes[0] == 0x52.toByte() && bytes[1] == 0x49.toByte() &&
      bytes[2] == 0x46.toByte() && bytes[3] == 0x46.toByte() &&
      bytes[8] == 0x57.toByte() && bytes[9] == 0x45.toByte() &&
      bytes[10] == 0x42.toByte() && bytes[11] == 0x50.toByte()
    ) {
      val animated = isAnimatedWebp(bytes)
      return DetectedFormat("webp", "image/webp", isAnimated = animated)
    }
    return null
  }

  private fun isAnimatedWebp(bytes: ByteArray): Boolean {
    if (bytes.size >= 21 &&
      bytes[12] == 'V'.code.toByte() && bytes[13] == 'P'.code.toByte() &&
      bytes[14] == '8'.code.toByte() && bytes[15] == 'X'.code.toByte()
    ) {
      val flags = bytes[20].toInt() and 0xFF
      if ((flags and 0x02) != 0) return true
    }
    val scanLen = minOf(bytes.size, 4096) - 4
    for (i in 12..scanLen) {
      if (bytes[i] == 'A'.code.toByte() && bytes[i + 1] == 'N'.code.toByte() &&
        bytes[i + 2] == 'I'.code.toByte() && bytes[i + 3] == 'M'.code.toByte()
      ) {
        return true
      }
    }
    return false
  }

  private fun isRandomHashName(name: String): Boolean {
    val n = name.trim()
    if (n.matches(Regex("^[0-9a-fA-F]{16,}$"))) return true
    if (n.matches(Regex("^AgAD[A-Za-z0-9_-]{6,}$"))) return true
    if (n.matches(Regex("^(IMG|WX|QQ|QQ_cache|mmexport|Screenshot|Photo)[_-]?[0-9a-fA-F_-]{4,}$", RegexOption.IGNORE_CASE))) {
      return true
    }
    return false
  }

  private fun sha256Hex(bytes: ByteArray): String {
    val digest = MessageDigest.getInstance("SHA-256").digest(bytes)
    return digest.joinToString("") { "%02x".format(it) }
  }
}
