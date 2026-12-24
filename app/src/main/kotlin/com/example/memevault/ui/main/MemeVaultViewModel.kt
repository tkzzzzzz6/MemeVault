package com.example.memevault.ui.main

import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.example.memevault.data.AppSettings
import com.example.memevault.data.AppUpdateState
import com.example.memevault.data.BackupProgressState
import com.example.memevault.data.BoundGitHubRepo
import com.example.memevault.data.ChatImportSource
import com.example.memevault.data.ChatMediaCandidate
import com.example.memevault.data.DirectShareTarget
import com.example.memevault.data.FilterMode
import com.example.memevault.data.GridContentMode
import com.example.memevault.data.IndexingPauseReason
import com.example.memevault.data.M3PaletteSeed
import com.example.memevault.data.MediaAccessLevel
import com.example.memevault.data.MemeCollection
import com.example.memevault.data.MemeItem
import com.example.memevault.data.MemeRepository
import com.example.memevault.data.OcrProgress
import com.example.memevault.data.OcrStatus
import com.example.memevault.data.PackDetailState
import com.example.memevault.data.RegistrySyncState
import com.example.memevault.data.RemotePackSticker
import com.example.memevault.data.RepoSyncProgress
import com.example.memevault.data.SemanticModelChannel
import com.example.memevault.data.SemanticSearchState
import com.example.memevault.data.ShareTargetUsage
import com.example.memevault.data.ShizukuCacheEntry
import com.example.memevault.data.ShizukuState
import com.example.memevault.data.SimilarGroup
import com.example.memevault.data.SortMode
import com.example.memevault.data.ThemeMode
import com.example.memevault.data.UpdateDownloadChannel
import com.example.memevault.data.UpdatePhase
import com.example.memevault.engine.AppUpdateEngine
import com.example.memevault.engine.ChatAppMediaImporter
import com.example.memevault.engine.MemeBackupEngine
import com.example.memevault.engine.MemeSender
import com.example.memevault.engine.PerceptualHash
import com.example.memevault.engine.SemanticMatch
import com.example.memevault.engine.SemanticSearchMath
import com.example.memevault.engine.ShizukuBridge
import java.io.File
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

sealed interface AppDestination {
  data object Gallery : AppDestination
  data class Viewer(val memeId: Long) : AppDestination
  data object ChatImport : AppDestination
  data object SimilarCleanup : AppDestination
  data object GitHubRepos : AppDestination
  data class PackDetail(val repoId: String) : AppDestination
  data object Settings : AppDestination
}

data class MemeVaultUiState(
  val allMemes: List<MemeItem> = emptyList(),
  val visibleMemes: List<MemeItem> = emptyList(),
  val collections: List<MemeCollection> = emptyList(),
  val boundRepos: List<BoundGitHubRepo> = emptyList(),
  val registryState: RegistrySyncState = RegistrySyncState(),
  val importedRemoteKeys: Set<String> = emptySet(),
  val packImportedCounts: Map<String, Int> = emptyMap(),
  val packDetailState: PackDetailState = PackDetailState(),
  val installedShareTargets: List<DirectShareTarget> = emptyList(),
  val shareUsage: Map<DirectShareTarget, ShareTargetUsage> = emptyMap(),
  val repoSyncProgress: RepoSyncProgress = RepoSyncProgress(),
  val searchQuery: String = "",
  val filterMode: FilterMode = FilterMode.All,
  val sortMode: SortMode = SortMode.RECENT_ADDED,
  val selectedIds: Set<Long> = emptySet(),
  val destination: AppDestination = AppDestination.Gallery,
  val ocrProgress: OcrProgress = OcrProgress(),
  val settings: AppSettings = AppSettings(),
  val similarGroups: List<SimilarGroup> = emptyList(),
  val showNewCollectionDialog: Boolean = false,
  val showBatchCollectionDialog: Boolean = false,
  val showBindRepoDialog: Boolean = false,
  val showImportSheet: Boolean = false,
  val isImporting: Boolean = false,
  val chatMediaAccess: MediaAccessLevel = MediaAccessLevel.NONE,
  val chatCandidates: List<ChatMediaCandidate> = emptyList(),
  val isScanningChatMedia: Boolean = false,
  val shizukuState: ShizukuState = ShizukuState.NOT_INSTALLED,
  val shizukuEntries: List<ShizukuCacheEntry> = emptyList(),
  val isScanningShizuku: Boolean = false,
  val updateState: AppUpdateState = AppUpdateState(),
  val showUpdateBadge: Boolean = false,
  val newPlazaPackIds: Set<String> = emptySet(),
  val isSharingCollection: Boolean = false,
  val semanticState: SemanticSearchState = SemanticSearchState(),
  val semanticExtraHitCount: Int = 0,
  val indexingPauseReason: IndexingPauseReason = IndexingPauseReason.NONE,
  val backupProgress: BackupProgressState = BackupProgressState(),
  val focusSearchTrigger: Int = 0
) {
  val isSelectionMode: Boolean get() = selectedIds.isNotEmpty()
  val ocrIndexedCount: Int get() = allMemes.count { it.ocrStatus == OcrStatus.DONE && it.ocrText.isNotBlank() }
  val animatedCount: Int get() = allMemes.count { it.isAnimated }
  val totalBytes: Long get() = allMemes.sumOf { it.fileSize }
  val bundledTestCount: Int get() = boundRepos.sumOf { it.bundledCount }

  fun findMemeById(id: Long): MemeItem? = allMemes.firstOrNull { it.id == id }
}

private data class LocalControls(
  val searchQuery: String = "",
  val filterMode: FilterMode = FilterMode.All,
  val sortMode: SortMode = SortMode.RECENT_ADDED,
  val selectedIds: Set<Long> = emptySet(),
  val destination: AppDestination = AppDestination.Gallery,
  val showNewCollectionDialog: Boolean = false,
  val showBatchCollectionDialog: Boolean = false,
  val showBindRepoDialog: Boolean = false,
  val showImportSheet: Boolean = false,
  val isImporting: Boolean = false,
  val chatMediaAccess: MediaAccessLevel = MediaAccessLevel.NONE,
  val chatCandidates: List<ChatMediaCandidate> = emptyList(),
  val isScanningChatMedia: Boolean = false,
  val shizukuState: ShizukuState = ShizukuState.NOT_INSTALLED,
  val shizukuEntries: List<ShizukuCacheEntry> = emptyList(),
  val isScanningShizuku: Boolean = false,
  val packDetailState: PackDetailState = PackDetailState(),
  val updateState: AppUpdateState = AppUpdateState(),
  val ignoredUpdateTag: String? = null,
  val isSharingCollection: Boolean = false,
  val backupProgress: BackupProgressState = BackupProgressState(),
  val focusSearchTrigger: Int = 0
)

private data class SystemStatusBundle(
  val ocrProgress: OcrProgress,
  val settings: AppSettings,
  val boundRepos: List<BoundGitHubRepo>,
  val repoSyncProgress: RepoSyncProgress,
  val shareUsage: Map<DirectShareTarget, ShareTargetUsage>,
  val registryState: RegistrySyncState,
  val importedRemoteKeys: Set<String>,
  val seenPlazaPackIds: Set<String> = emptySet(),
  val seenPlazaInitialized: Boolean = false
)

private data class SemanticQueryMatches(
  val query: String = "",
  val matches: List<SemanticMatch> = emptyList()
)

private data class DerivedSearchBundle(
  val similarGroups: List<SimilarGroup>,
  val semanticState: SemanticSearchState,
  val semanticMatches: SemanticQueryMatches,
  val indexingPauseReason: IndexingPauseReason
)

class MemeVaultViewModel(private val repo: MemeRepository) : ViewModel() {
  private val installedVersion = AppUpdateEngine.readInstalledVersion(repo.appContext)
  private val controls = MutableStateFlow(
    LocalControls(
      updateState = AppUpdateState(
        currentVersion = installedVersion,
        lastCheckedAt = repo.preferences.getLastUpdateCheckAt()
      ),
      ignoredUpdateTag = repo.preferences.getIgnoredUpdateTag()
    )
  )
  private val detectedTargets: List<DirectShareTarget> = repo.detectInstalledShareTargets()
  private val pendingViewerShareTargets = mutableListOf<DirectShareTarget>()
  private var activeRepoSyncJob: Job? = null
  private var activeUpdateDownloadJob: Job? = null
  @Volatile private var suppressAutoUpdatePopup: Boolean = false
  private val semanticMatches = MutableStateFlow(SemanticQueryMatches())

  private val _messages = MutableSharedFlow<String>(extraBufferCapacity = 8)
  val messages: SharedFlow<String> = _messages.asSharedFlow()

  init {
    viewModelScope.launch {
      combine(
        controls.map { it.searchQuery.trim() }.distinctUntilChanged(),
        repo.semanticState.map { it.isReady && it.indexedCount > 0 }.distinctUntilChanged()
      ) { query, ready ->
        query to ready
      }.collectLatest { (query, ready) ->
        if (!ready || query.length < 2) {
          semanticMatches.value = SemanticQueryMatches()
          return@collectLatest
        }
        delay(220L)
        val hits = repo.searchSemanticMatches(query)
        semanticMatches.value = SemanticQueryMatches(query = query, matches = hits)
      }
    }

    viewModelScope.launch {
      withContext(Dispatchers.IO) {
        AppUpdateEngine.cleanupStaleApks(repo.appContext)
      }
      delay(1_400L)
      val autoEnabled = repo.preferences.settings.value.autoCheckUpdates
      if (autoEnabled) {
        val lastChecked = repo.preferences.getLastUpdateCheckAt()
        val elapsed = System.currentTimeMillis() - lastChecked
        if (lastChecked <= 0L || elapsed >= AppUpdateEngine.AUTO_CHECK_COOLDOWN_MS) {
          checkForAppUpdate(manual = false)
        } else {
          hydrateCachedUpdateIfNewer()
        }
      }
      val regUpdatedAt = repo.preferences.getCachedRegistryUpdatedAt()
      if (regUpdatedAt <= 0L || (System.currentTimeMillis() - regUpdatedAt) >= 6L * 60L * 60L * 1000L) {
        repo.refreshMemeRegistry(force = false)
      }
    }
  }

  private val baseSystemBundle = combine(
    repo.ocrProgress,
    repo.preferences.settings,
    repo.boundRepos,
    repo.repoSyncProgress,
    repo.preferences.shareUsage
  ) { ocr, settings, repos, syncProg, usage ->
    SystemStatusBundle(ocr, settings, repos, syncProg, usage, RegistrySyncState(), emptySet())
  }

  private val systemBundle = combine(
    baseSystemBundle,
    repo.registryState,
    repo.importedRemoteKeys,
    repo.preferences.seenPlazaPackIds,
    repo.preferences.seenPlazaInitialized
  ) { base, regState, importedKeys, seenPacks, seenInit ->
    base.copy(
      registryState = regState,
      importedRemoteKeys = importedKeys,
      seenPlazaPackIds = seenPacks,
      seenPlazaInitialized = seenInit
    )
  }

  // Compute O(N^2) pHash clustering ONLY when memes or similarity threshold change, off the Main thread
  private val similarGroupsFlow: StateFlow<List<SimilarGroup>> = combine(
    repo.memes,
    repo.preferences.settings.map { it.similarityThreshold }.distinctUntilChanged()
  ) { memes, threshold ->
    PerceptualHash.findSimilarGroups(memes, threshold)
  }
    .flowOn(Dispatchers.Default)
    .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

  private val derivedSearchBundle = combine(
    similarGroupsFlow,
    repo.semanticState,
    semanticMatches,
    repo.indexingPauseReason
  ) { similarGroups, semState, semMatches, pauseReason ->
    DerivedSearchBundle(similarGroups, semState, semMatches, pauseReason)
  }

  val uiState: StateFlow<MemeVaultUiState> = combine(
    repo.memes,
    repo.collections,
    systemBundle,
    derivedSearchBundle,
    controls
  ) { memes, collections, sys, derived, ctrl ->
    val modeFiltered = memes.filter { meme ->
      when (val f = ctrl.filterMode) {
        FilterMode.All -> true
        FilterMode.Favorites -> meme.isFavorite
        FilterMode.Recent -> meme.lastUsedAt > 0L
        FilterMode.Animated -> meme.isAnimated
        FilterMode.Ungrouped -> meme.collectionIds.isEmpty()
        is FilterMode.ByCollection -> f.collectionId in meme.collectionIds
      }
    }

    val filtered = modeFiltered.filter { it.matchesQuery(ctrl.searchQuery) }

    val sortedLexical = when (ctrl.sortMode) {
      SortMode.RECENT_ADDED -> filtered.sortedByDescending { it.createdAt }
      SortMode.MOST_USED -> filtered.sortedWith(
        compareByDescending<MemeItem> { it.useCount }.thenByDescending { it.lastUsedAt }
      )
      SortMode.RECENT_USED -> filtered.sortedWith(
        compareByDescending<MemeItem> { it.lastUsedAt }.thenByDescending { it.createdAt }
      )
      SortMode.NAME_ASC -> filtered.sortedBy { it.cardTitle.lowercase() }
    }

    val trimmedQuery = ctrl.searchQuery.trim()
    val (sorted, semanticExtraCount) = if (
      trimmedQuery.length >= 2 &&
      derived.semanticMatches.query == trimmedQuery &&
      derived.semanticMatches.matches.isNotEmpty()
    ) {
      val candidatesById = modeFiltered.associateBy { it.id }
      SemanticSearchMath.mergeHybridResults(
        lexicalHits = sortedLexical,
        candidatesById = candidatesById,
        semanticMatches = derived.semanticMatches.matches
      )
    } else {
      sortedLexical to 0
    }

    val validSelected = ctrl.selectedIds.filter { id -> memes.any { it.id == id } }.toSet()

    val resolvedDest = when (val d = ctrl.destination) {
      is AppDestination.Viewer -> if (memes.any { it.id == d.memeId }) d else AppDestination.Gallery
      else -> d
    }

    val packCounts = buildMap<String, Int> {
      val colByName = collections.associateBy { it.name }
      sys.boundRepos.forEach { r ->
        val prefix = "${r.owner.lowercase()}/${r.repo.lowercase()}/"
        val byRemoteKey = sys.importedRemoteKeys.count { it.startsWith(prefix) }
        val colName = r.title.substringBefore("·").trim().ifBlank { r.repo }
        val byCollection = colByName[colName]?.memeCount ?: 0
        val count = maxOf(byRemoteKey, byCollection)
        if (count > 0) put(r.id, count)
      }
    }

    val newPlazaPackIds = MemeBackupEngine.computeNewPlazaPackIds(
      currentPackIds = sys.boundRepos.filterNot { it.isCustom }.map { it.id },
      seenPackIds = sys.seenPlazaPackIds,
      initialized = sys.seenPlazaInitialized
    )

    MemeVaultUiState(
      allMemes = memes,
      visibleMemes = sorted,
      collections = collections,
      boundRepos = sys.boundRepos,
      registryState = sys.registryState,
      importedRemoteKeys = sys.importedRemoteKeys,
      packImportedCounts = packCounts,
      packDetailState = ctrl.packDetailState,
      installedShareTargets = MemeSender.sortTargetsByUsage(detectedTargets, sys.shareUsage),
      shareUsage = sys.shareUsage,
      repoSyncProgress = sys.repoSyncProgress,
      searchQuery = ctrl.searchQuery,
      filterMode = ctrl.filterMode,
      sortMode = ctrl.sortMode,
      selectedIds = validSelected,
      destination = resolvedDest,
      ocrProgress = sys.ocrProgress,
      settings = sys.settings,
      similarGroups = derived.similarGroups,
      showNewCollectionDialog = ctrl.showNewCollectionDialog,
      showBatchCollectionDialog = ctrl.showBatchCollectionDialog,
      showBindRepoDialog = ctrl.showBindRepoDialog,
      showImportSheet = ctrl.showImportSheet,
      isImporting = ctrl.isImporting,
      chatMediaAccess = ctrl.chatMediaAccess,
      chatCandidates = ctrl.chatCandidates,
      isScanningChatMedia = ctrl.isScanningChatMedia,
      shizukuState = ctrl.shizukuState,
      shizukuEntries = ctrl.shizukuEntries,
      isScanningShizuku = ctrl.isScanningShizuku,
      updateState = ctrl.updateState,
      showUpdateBadge = ctrl.updateState.hasNewerRelease &&
        ctrl.updateState.latestRelease?.tagName != ctrl.ignoredUpdateTag,
      newPlazaPackIds = newPlazaPackIds,
      isSharingCollection = ctrl.isSharingCollection,
      semanticState = derived.semanticState,
      semanticExtraHitCount = semanticExtraCount,
      indexingPauseReason = derived.indexingPauseReason,
      backupProgress = ctrl.backupProgress,
      focusSearchTrigger = ctrl.focusSearchTrigger
    )
  }
    .flowOn(Dispatchers.Default)
    .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), MemeVaultUiState())

  fun fileFor(meme: MemeItem): File = repo.fileFor(meme)

  fun onSearchQueryChange(query: String) {
    controls.update { it.copy(searchQuery = query) }
  }

  fun onFilterChange(mode: FilterMode) {
    controls.update { it.copy(filterMode = mode) }
  }

  fun onSortChange(mode: SortMode) {
    controls.update { it.copy(sortMode = mode) }
  }

  fun onMemeClick(context: Context, meme: MemeItem) {
    val cur = controls.value
    if (cur.selectedIds.isNotEmpty()) {
      toggleSelection(meme.id)
    } else if (uiState.value.settings.tapForDirectSend) {
      sendDirectToApp(context, uiState.value.settings.defaultShareTarget, meme, deferTargetOrder = false)
    } else {
      flushPendingShareUsage()
      controls.update { it.copy(destination = AppDestination.Viewer(meme.id)) }
    }
  }

  fun onMemeLongClick(meme: MemeItem) {
    toggleSelection(meme.id)
  }

  private fun toggleSelection(memeId: Long) {
    controls.update { ctrl ->
      val next = if (memeId in ctrl.selectedIds) ctrl.selectedIds - memeId else ctrl.selectedIds + memeId
      ctrl.copy(selectedIds = next)
    }
  }

  fun clearSelection() {
    controls.update { it.copy(selectedIds = emptySet()) }
  }

  fun selectAllVisible() {
    val ids = uiState.value.visibleMemes.map { it.id }.toSet()
    controls.update { it.copy(selectedIds = ids) }
  }

  fun navigateBackToGallery() {
    flushPendingShareUsage()
    if (controls.value.destination == AppDestination.GitHubRepos) {
      markAllCurrentPlazaPacksSeen()
    }
    controls.update { it.copy(destination = AppDestination.Gallery) }
  }

  fun markAllCurrentPlazaPacksSeen() {
    val ids = repo.boundRepos.value.filterNot { it.isCustom }.map { it.id }
    if (ids.isNotEmpty()) {
      repo.preferences.markPlazaPacksSeen(ids)
    }
  }

  fun setCompactWindowMode(isCompact: Boolean) {
    if (isCompact) {
      suppressAutoUpdatePopup = true
    }
  }

  fun openQuickSearch() {
    flushPendingShareUsage()
    suppressAutoUpdatePopup = true
    controls.update {
      it.copy(
        destination = AppDestination.Gallery,
        selectedIds = emptySet(),
        focusSearchTrigger = it.focusSearchTrigger + 1
      )
    }
  }

  fun openChatImport(context: Context) {
    flushPendingShareUsage()
    val access = ChatAppMediaImporter.checkMediaAccess(context)
    val shizuku = ShizukuBridge.getState(context)
    controls.update {
      it.copy(
        destination = AppDestination.ChatImport,
        showImportSheet = false,
        chatMediaAccess = access,
        shizukuState = shizuku
      )
    }
    if (shizuku == ShizukuState.READY) {
      scanShizukuCaches(context)
    }
    if (access != MediaAccessLevel.NONE) {
      refreshChatMediaScan(context)
    }
  }

  fun refreshShizukuState(context: Context, autoScanIfReady: Boolean = false) {
    val st = ShizukuBridge.getState(context)
    controls.update { it.copy(shizukuState = st) }
    if (st == ShizukuState.READY && autoScanIfReady) {
      scanShizukuCaches(context)
    }
  }

  fun requestShizukuPermission(context: Context) {
    val st = ShizukuBridge.getState(context)
    controls.update { it.copy(shizukuState = st) }
    when (st) {
      ShizukuState.NOT_INSTALLED -> _messages.tryEmit("请先安装 Shizuku（无线调试即可启动，无需 Root）")
      ShizukuState.NOT_RUNNING -> {
        if (!ShizukuBridge.openShizukuApp(context)) {
          _messages.tryEmit("请先打开 Shizuku 启动服务，再返回点击刷新")
        }
      }
      ShizukuState.NEEDS_PERMISSION -> {
        if (!ShizukuBridge.requestPermission()) {
          _messages.tryEmit("发起 Shizuku 授权失败，请检查 Shizuku 服务状态")
        }
      }
      ShizukuState.READY -> scanShizukuCaches(context)
    }
  }

  fun scanShizukuCaches(context: Context) {
    val st = ShizukuBridge.getState(context)
    controls.update { it.copy(shizukuState = st) }
    if (st != ShizukuState.READY) return
    if (controls.value.isScanningShizuku) return
    viewModelScope.launch {
      controls.update { it.copy(isScanningShizuku = true) }
      val entries = repo.scanShizukuChatCaches()
      controls.update { it.copy(shizukuEntries = entries, isScanningShizuku = false) }
      if (entries.isEmpty()) {
        _messages.tryEmit("已通过 Shizuku 扫描，暂未发现 QQ / 微信 / Telegram 缓存图片")
      }
    }
  }

  fun importShizukuEntries(entries: List<ShizukuCacheEntry>, groupBySource: Boolean) {
    if (entries.isEmpty()) return
    viewModelScope.launch {
      controls.update { it.copy(isImporting = true) }
      val res = repo.importShizukuCacheEntries(entries, groupBySource)
      controls.update {
        it.copy(
          isImporting = false,
          destination = if (res.imported > 0) AppDestination.Gallery else it.destination
        )
      }
      val suffix = if (groupBySource && res.imported > 0) "（已按来源软件归类）" else ""
      emitImportSummary(res, prefix = "缓存导入：", suffix = suffix)
    }
  }

  fun refreshChatMediaScan(context: Context) {
    val access = ChatAppMediaImporter.checkMediaAccess(context)
    controls.update { it.copy(chatMediaAccess = access) }
    if (access == MediaAccessLevel.NONE) {
      controls.update { it.copy(chatCandidates = emptyList(), isScanningChatMedia = false) }
      return
    }
    viewModelScope.launch {
      controls.update { it.copy(isScanningChatMedia = true) }
      val found = repo.scanChatMedia()
      controls.update { it.copy(chatCandidates = found, isScanningChatMedia = false) }
    }
  }

  fun openSimilarCleanup() {
    flushPendingShareUsage()
    controls.update { it.copy(destination = AppDestination.SimilarCleanup) }
  }

  fun openGitHubRepos() {
    flushPendingShareUsage()
    controls.update { it.copy(destination = AppDestination.GitHubRepos) }
    refreshMemeRegistry(force = false)
  }

  fun openPackDetail(boundRepo: BoundGitHubRepo) {
    flushPendingShareUsage()
    controls.update {
      it.copy(
        destination = AppDestination.PackDetail(boundRepo.id),
        packDetailState = PackDetailState(repoId = boundRepo.id, isLoading = true)
      )
    }
    loadPackDetailStickers(boundRepo, forceRefresh = false)
  }

  fun refreshPackDetail(boundRepo: BoundGitHubRepo) {
    controls.update {
      it.copy(packDetailState = it.packDetailState.copy(isLoading = true, errorMessage = null))
    }
    loadPackDetailStickers(boundRepo, forceRefresh = true)
  }

  fun navigateBackFromPackDetail() {
    controls.update { it.copy(destination = AppDestination.GitHubRepos) }
  }

  private fun loadPackDetailStickers(boundRepo: BoundGitHubRepo, forceRefresh: Boolean) {
    viewModelScope.launch {
      val res = repo.loadPackStickers(boundRepo, forceRefresh = forceRefresh)
      controls.update { ctrl ->
        if (ctrl.packDetailState.repoId != boundRepo.id) return@update ctrl
        if (res.isSuccess) {
          val (list, sourceLabel) = res.getOrThrow()
          ctrl.copy(
            packDetailState = PackDetailState(
              repoId = boundRepo.id,
              isLoading = false,
              stickers = list,
              sourceLabel = sourceLabel,
              errorMessage = null
            )
          )
        } else {
          ctrl.copy(
            packDetailState = ctrl.packDetailState.copy(
              isLoading = false,
              errorMessage = res.exceptionOrNull()?.message ?: "无法读取仓库目录"
            )
          )
        }
      }
    }
  }

  fun importSelectedPackStickers(boundRepo: BoundGitHubRepo, stickers: List<RemotePackSticker>) {
    if (stickers.isEmpty()) return
    if (uiState.value.repoSyncProgress.isRunning) {
      _messages.tryEmit("已有表情包正在导入，请先等待或取消…")
      return
    }
    activeRepoSyncJob = viewModelScope.launch {
      val res = repo.importRemoteStickers(boundRepo, stickers)
      when {
        res.errorMessage != null -> _messages.tryEmit(res.errorMessage)
        res.imported > 0 -> {
          val dupNote = if (res.duplicates > 0) "（跳过 ${res.duplicates} 张重复）" else ""
          _messages.tryEmit("已将 ${res.imported} 张「${boundRepo.title.substringBefore("·").trim()}」表情收入宝库$dupNote")
        }
        res.duplicates > 0 -> _messages.tryEmit("选中的 ${res.duplicates} 张表情均已在宝库中")
        else -> _messages.tryEmit("未能导入新表情，请检查网络连接")
      }
    }
  }

  fun cancelActiveRepoSync() {
    activeRepoSyncJob?.cancel()
    activeRepoSyncJob = null
  }

  fun refreshMemeRegistry(force: Boolean = true) {
    viewModelScope.launch {
      val res = repo.refreshMemeRegistry(force = force)
      if (force) {
        if (res.isSuccess) {
          _messages.tryEmit("表情包广场已同步（共 ${res.getOrDefault(0)} 套精选表情包）")
        } else {
          _messages.tryEmit("刷新广场失败：${res.exceptionOrNull()?.message ?: "已使用本地缓存"}")
        }
      }
    }
  }

  fun openSettings() {
    flushPendingShareUsage()
    controls.update { it.copy(destination = AppDestination.Settings) }
  }

  private fun flushPendingShareUsage() {
    if (pendingViewerShareTargets.isEmpty()) return
    val toCommit = pendingViewerShareTargets.toList()
    pendingViewerShareTargets.clear()
    repo.commitShareTargetUses(toCommit)
  }

  override fun onCleared() {
    flushPendingShareUsage()
    super.onCleared()
  }

  fun setShowNewCollectionDialog(show: Boolean) {
    controls.update { it.copy(showNewCollectionDialog = show) }
  }

  fun setShowBatchCollectionDialog(show: Boolean) {
    controls.update { it.copy(showBatchCollectionDialog = show) }
  }

  fun setShowBindRepoDialog(show: Boolean) {
    controls.update { it.copy(showBindRepoDialog = show) }
  }

  fun setShowImportSheet(show: Boolean) {
    controls.update { it.copy(showImportSheet = show) }
  }

  fun importUris(uris: List<Uri>) {
    if (uris.isEmpty()) return
    viewModelScope.launch {
      controls.update { it.copy(isImporting = true) }
      val res = repo.importUris(uris)
      controls.update { it.copy(isImporting = false) }
      emitImportSummary(res)
    }
  }

  fun importFromExternalShare(uris: List<Uri>, source: ChatImportSource?) {
    if (uris.isEmpty()) return
    viewModelScope.launch {
      controls.update { it.copy(isImporting = true, destination = AppDestination.Gallery) }
      val res = repo.importUris(
        uris = uris,
        sourceTag = source?.label.orEmpty(),
        collectionName = source?.collectionName,
        collectionEmoji = source?.emoji ?: "💬"
      )
      controls.update { it.copy(isImporting = false) }
      val prefix = if (source != null) "来自 ${source.label}：" else ""
      emitImportSummary(res, prefix = prefix)
    }
  }

  fun importChatCandidates(candidates: List<ChatMediaCandidate>, groupBySource: Boolean) {
    if (candidates.isEmpty()) return
    viewModelScope.launch {
      controls.update { it.copy(isImporting = true) }
      val res = repo.importChatMediaCandidates(candidates, groupBySource)
      controls.update {
        it.copy(
          isImporting = false,
          destination = if (res.imported > 0) AppDestination.Gallery else it.destination
        )
      }
      val suffix = if (groupBySource && res.imported > 0) "（已按来源软件归类）" else ""
      emitImportSummary(res, suffix = suffix)
    }
  }

  fun importFromClipboard(context: Context) {
    val uris = ChatAppMediaImporter.readClipboardImageUris(context)
    if (uris.isEmpty()) {
      _messages.tryEmit("剪贴板里暂无图片，先在微信 / QQ / Telegram 长按图片点「复制」再试试")
      return
    }
    viewModelScope.launch {
      controls.update { it.copy(showImportSheet = false, isImporting = true) }
      val res = repo.importUris(uris, sourceTag = "剪贴板")
      controls.update { it.copy(isImporting = false) }
      emitImportSummary(res, prefix = "剪贴板：")
    }
  }

  fun importFromSafFolder(treeUri: Uri) {
    viewModelScope.launch {
      controls.update { it.copy(showImportSheet = false, isImporting = true) }
      val res = repo.importSafFolder(treeUri)
      controls.update {
        it.copy(
          isImporting = false,
          destination = if (res.imported > 0) AppDestination.Gallery else it.destination
        )
      }
      if (res.errorMessage != null) {
        _messages.tryEmit(res.errorMessage)
      } else {
        emitImportSummary(res, prefix = "目录导入：")
      }
    }
  }

  fun importFromZipPack(zipUri: Uri) {
    viewModelScope.launch {
      controls.update { it.copy(showImportSheet = false, isImporting = true) }
      val res = repo.importZipPack(zipUri)
      controls.update {
        it.copy(
          isImporting = false,
          destination = if (res.imported > 0) AppDestination.Gallery else it.destination
        )
      }
      if (res.errorMessage != null) {
        _messages.tryEmit(res.errorMessage)
      } else {
        emitImportSummary(res, prefix = "压缩包：")
      }
    }
  }

  private fun emitImportSummary(res: com.example.memevault.data.ImportResult, prefix: String = "", suffix: String = "") {
    val parts = buildList {
      if (res.imported > 0) add("已导入 ${res.imported} 张")
      if (res.duplicates > 0) add("跳过 ${res.duplicates} 张完全重复")
      if (res.failed > 0) add("${res.failed} 张非图片或读取失败")
    }
    val body = parts.joinToString("，").ifEmpty { "没有可导入的新表情" }
    _messages.tryEmit("$prefix$body$suffix")
  }

  fun importBundledGitHubPack(repoId: String? = null, navigateToGallery: Boolean = false) {
    viewModelScope.launch {
      if (navigateToGallery) controls.update { it.copy(destination = AppDestination.Gallery) }
      controls.update { it.copy(isImporting = true) }
      val res = repo.importBundledGitHubPack(repoId)
      controls.update { it.copy(isImporting = false) }
      when {
        res.errorMessage != null -> _messages.tryEmit(res.errorMessage)
        res.imported > 0 -> _messages.tryEmit("已导入 ${res.imported} 张 GitHub 动漫真实表情（含动图），离线 OCR 扫描中…")
        else -> _messages.tryEmit("该套 GitHub 动漫测试表情包已在库中，无需重复导入")
      }
    }
  }

  fun syncOnlineFromGitHubRepo(boundRepo: BoundGitHubRepo) {
    if (uiState.value.repoSyncProgress.isRunning) {
      _messages.tryEmit("已有表情包正在导入，请先等待或取消…")
      return
    }
    activeRepoSyncJob = viewModelScope.launch {
      val res = repo.syncOnlineFromGitHubRepo(boundRepo, limit = 60)
      when {
        res.errorMessage != null -> _messages.tryEmit(res.errorMessage)
        res.imported > 0 -> {
          val dupNote = if (res.duplicates > 0) "（跳过 ${res.duplicates} 张重复）" else ""
          _messages.tryEmit("已收入 ${res.imported} 张真实表情$dupNote")
        }
        res.duplicates > 0 -> _messages.tryEmit("这套表情包已全部在你的宝库中")
        else -> _messages.tryEmit("未拉取到新表情")
      }
    }
  }

  fun bindCustomGitHubRepo(rawSpec: String, title: String, subpath: String) {
    val added = repo.bindCustomGitHubRepo(rawSpec, title, subpath)
    if (added != null) {
      controls.update { it.copy(showBindRepoDialog = false) }
      _messages.tryEmit("已绑定仓库 ${added.repoSlug}，点击「联网拉取」即可下载测试")
    } else {
      _messages.tryEmit("格式不正确，请输入 owner/repo 或 GitHub 仓库链接")
    }
  }

  fun unbindCustomGitHubRepo(repoId: String) {
    repo.unbindCustomGitHubRepo(repoId)
    _messages.tryEmit("已移除自定义仓库绑定（已入库表情保留）")
  }

  fun toggleFavorite(meme: MemeItem) {
    viewModelScope.launch { repo.toggleFavorite(meme) }
  }

  fun updateMetadata(memeId: Long, displayName: String, ocrText: String, tags: String) {
    viewModelScope.launch {
      repo.updateMemeMetadata(memeId, displayName, ocrText, tags)
      _messages.tryEmit("已保存名称、OCR 文字与拼音检索索引")
    }
  }

  fun reRunOcrSingle(memeId: Long) {
    viewModelScope.launch {
      _messages.tryEmit("正在离线 OCR 重新识别…")
      val res = repo.reRunOcrForMeme(memeId)
      if (res.isSuccess) {
        val text = res.getOrNull().orEmpty()
        if (text.isNotBlank()) {
          _messages.tryEmit("识别成功：$text")
        } else {
          _messages.tryEmit("未识别到明显文字，可手动添加情绪标签")
        }
      } else {
        val reason = res.exceptionOrNull()?.message ?: "引擎初始化失败"
        _messages.tryEmit("离线 OCR 失败：$reason")
      }
    }
  }

  fun reScanAllOcr() {
    if (uiState.value.ocrProgress.isRunning) {
      _messages.tryEmit("后台离线 OCR 正在扫描中…")
      return
    }
    _messages.tryEmit("已启动后台离线中文 OCR 全量重扫…")
    repo.schedulePendingOcr(includeFailed = true, includeEmpty = true, manual = true) { summary ->
      val msg = when {
        summary.scanned == 0 -> "所有表情均已包含文字索引，无需重扫"
        summary.failed > 0 && summary.recognized == 0 && summary.empty == 0 ->
          "离线 OCR 引擎异常（${summary.firstError ?: "请检查日志"}）"
        else -> buildString {
          append("离线 OCR 完成：识别出文字 ${summary.recognized} 张")
          if (summary.empty > 0) append("，无明显文字 ${summary.empty} 张")
          if (summary.failed > 0) append("，失败 ${summary.failed} 张")
        }
      }
      _messages.tryEmit(msg)
    }
  }

  fun deleteMeme(memeId: Long) {
    viewModelScope.launch {
      flushPendingShareUsage()
      repo.deleteMemes(listOf(memeId))
      controls.update {
        if (it.destination is AppDestination.Viewer && it.destination.memeId == memeId) {
          it.copy(destination = AppDestination.Gallery)
        } else it
      }
      _messages.tryEmit("已删除表情包")
    }
  }

  fun deleteMemesBatch(ids: Collection<Long>) {
    if (ids.isEmpty()) return
    viewModelScope.launch {
      repo.deleteMemes(ids)
      controls.update { it.copy(selectedIds = emptySet()) }
      _messages.tryEmit("已清理 ${ids.size} 张表情包")
    }
  }

  fun createCollection(name: String, emoji: String) {
    viewModelScope.launch {
      val id = repo.createCollection(name, emoji)
      if (id > 0) {
        controls.update { it.copy(showNewCollectionDialog = false) }
        _messages.tryEmit("已新建分组「$emoji $name」")
      } else {
        _messages.tryEmit("分组名不能为空或已存在")
      }
    }
  }

  fun deleteCollection(collectionId: Long) {
    viewModelScope.launch {
      repo.deleteCollection(collectionId)
      controls.update { ctrl ->
        val nextFilter = if (ctrl.filterMode is FilterMode.ByCollection &&
          ctrl.filterMode.collectionId == collectionId
        ) FilterMode.All else ctrl.filterMode
        ctrl.copy(filterMode = nextFilter)
      }
      _messages.tryEmit("已删除分组（表情原图保留）")
    }
  }

  fun toggleMemeCollection(meme: MemeItem, collectionId: Long) {
    viewModelScope.launch {
      val next = if (collectionId in meme.collectionIds) {
        meme.collectionIds - collectionId
      } else {
        meme.collectionIds + collectionId
      }
      repo.setMemeCollections(meme.id, next)
    }
  }

  fun addSelectedToCollection(collectionId: Long) {
    val ids = controls.value.selectedIds
    if (ids.isEmpty()) return
    viewModelScope.launch {
      repo.addMemesToCollection(ids, collectionId)
      controls.update { it.copy(selectedIds = emptySet(), showBatchCollectionDialog = false) }
      _messages.tryEmit("已将 ${ids.size} 张表情加入分组")
    }
  }

  fun sendDirectToApp(
    context: Context,
    target: DirectShareTarget,
    meme: MemeItem,
    deferTargetOrder: Boolean = false
  ) {
    viewModelScope.launch {
      val res = repo.sendDirectToApp(
        context = context,
        target = target,
        meme = meme,
        recordTargetUsageImmediately = !deferTargetOrder
      )
      if (res.isSuccess) {
        if (deferTargetOrder) {
          pendingViewerShareTargets += target
        }
      } else {
        _messages.tryEmit("跳转${target.label}失败：${res.exceptionOrNull()?.message ?: "请检查是否已安装"}")
      }
    }
  }

  fun saveToGallery(meme: MemeItem) {
    viewModelScope.launch {
      val res = repo.saveToGallery(meme)
      if (res.isSuccess) {
        _messages.tryEmit("已保存到系统相册 Pictures/MemeVault")
      } else {
        _messages.tryEmit("保存相册失败：${res.exceptionOrNull()?.message ?: "权限受限"}")
      }
    }
  }

  fun shareMeme(context: Context, meme: MemeItem) {
    viewModelScope.launch {
      val res = repo.sendViaShareSheet(context, meme)
      if (res.isFailure) {
        _messages.tryEmit("调起分享失败：${res.exceptionOrNull()?.message}")
      }
    }
  }

  fun copyMeme(meme: MemeItem) {
    viewModelScope.launch {
      val res = repo.copyToClipboard(meme)
      if (res.isSuccess) {
        _messages.tryEmit("📋 已复制到剪贴板")
      } else {
        _messages.tryEmit("复制失败")
      }
    }
  }

  fun updateThemeMode(mode: ThemeMode) {
    repo.preferences.update { it.copy(themeMode = mode) }
  }

  fun updatePaletteSeed(seed: M3PaletteSeed) {
    repo.preferences.update { it.copy(paletteSeed = seed) }
  }

  fun updateGridContentMode(mode: GridContentMode) {
    repo.preferences.update { it.copy(gridContentMode = mode) }
  }

  fun updateDefaultShareTarget(target: DirectShareTarget) {
    repo.preferences.update { it.copy(defaultShareTarget = target) }
  }

  fun updateTapForDirectSend(enabled: Boolean) {
    repo.preferences.update { it.copy(tapForDirectSend = enabled) }
  }

  fun updateLongPressDragToChat(enabled: Boolean) {
    repo.preferences.update { it.copy(longPressDragToChat = enabled) }
  }

  fun updateConvertStaticToRealGif(enabled: Boolean) {
    repo.preferences.update { it.copy(convertStaticToRealGif = enabled) }
  }

  fun updateAnimateGridGifs(enabled: Boolean) {
    repo.preferences.update { it.copy(animateGridGifs = enabled) }
  }

  fun updateSimilarityThreshold(value: Int) {
    repo.preferences.update { it.copy(similarityThreshold = value.coerceIn(0, 16)) }
  }

  fun updateAutoCheckUpdates(enabled: Boolean) {
    repo.preferences.update { it.copy(autoCheckUpdates = enabled) }
  }

  fun updateAutoBackgroundIndexing(enabled: Boolean) {
    repo.setAutoBackgroundIndexing(enabled)
    _messages.tryEmit(
      if (enabled) "已开启自动构建 OCR 与视觉索引（切后台自动续跑）"
      else "已暂停自动后台索引，仍可在设置页随时手动触发"
    )
  }

  fun setUiScrolling(scrolling: Boolean) {
    repo.setUiScrolling(scrolling)
  }

  fun onActivityStarted() {
    repo.onAppForegrounded()
  }

  fun onActivityStopped() {
    repo.onAppBackgrounded()
  }

  fun checkForAppUpdate(manual: Boolean) {
    val cur = controls.value.updateState
    if (cur.phase == UpdatePhase.CHECKING ||
      cur.phase == UpdatePhase.DOWNLOADING ||
      cur.phase == UpdatePhase.VERIFYING
    ) {
      if (manual && cur.latestRelease != null) {
        controls.update { it.copy(updateState = it.updateState.copy(showDialog = true)) }
      }
      return
    }

    controls.update {
      it.copy(
        updateState = it.updateState.copy(
          phase = UpdatePhase.CHECKING,
          statusDetail = "正在检查 GitHub 最新正式版…",
          errorMessage = null
        )
      )
    }

    viewModelScope.launch {
      val result = AppUpdateEngine.checkForUpdate(
        currentVersionName = installedVersion.versionName,
        cachedEtag = repo.preferences.getUpdateReleaseEtag(),
        cachedRawJson = repo.preferences.getCachedLatestReleaseJson(),
        forceFresh = manual
      )
      val now = System.currentTimeMillis()
      result.onSuccess { check ->
        repo.preferences.setLastUpdateCheckAt(now)
        if (!check.rawJsonToCache.isNullOrBlank() || !check.newEtag.isNullOrBlank()) {
          repo.preferences.saveCachedLatestRelease(check.newEtag, check.rawJsonToCache)
        }
        val release = check.release
        val isNewer = AppUpdateEngine.isRemoteNewer(
          currentVersionName = installedVersion.versionName,
          currentVersionCode = installedVersion.versionCode,
          remoteTagOrVersion = release.tagName,
          remoteVersionCode = release.versionCode
        )
        if (isNewer) {
          if (manual) {
            repo.preferences.setIgnoredUpdateTag(null)
            repo.preferences.setSnoozedUpdate(null, 0L)
          }
          val ignoredTag = if (manual) null else repo.preferences.getIgnoredUpdateTag()
          val snoozedTag = if (manual) null else repo.preferences.getSnoozedUpdateTag()
          val snoozedUntil = if (manual) 0L else repo.preferences.getSnoozedUpdateUntilMs()
          val isSnoozed = snoozedTag == release.tagName && now < snoozedUntil
          val shouldPopup = manual || (ignoredTag != release.tagName && !isSnoozed && !suppressAutoUpdatePopup)
          controls.update {
            it.copy(
              ignoredUpdateTag = ignoredTag,
              updateState = it.updateState.copy(
                phase = UpdatePhase.UPDATE_AVAILABLE,
                latestRelease = release,
                hasNewerRelease = true,
                lastCheckedAt = now,
                statusDetail = "来源：${release.sourceLabel}",
                errorMessage = null,
                showDialog = shouldPopup
              )
            )
          }
        } else {
          controls.update {
            it.copy(
              updateState = it.updateState.copy(
                phase = UpdatePhase.UP_TO_DATE,
                latestRelease = release,
                hasNewerRelease = false,
                lastCheckedAt = now,
                statusDetail = "已是最新版本（${installedVersion.displayVersion}）",
                errorMessage = null,
                showDialog = false
              )
            )
          }
          if (manual) {
            _messages.tryEmit("当前已是最新版本 ${installedVersion.displayVersion}")
          }
        }
      }.onFailure { err ->
        val msg = err.message ?: "无法连接更新源"
        controls.update { ctrl ->
          val prev = ctrl.updateState
          ctrl.copy(
            updateState = prev.copy(
              phase = if (prev.hasNewerRelease) UpdatePhase.UPDATE_AVAILABLE else UpdatePhase.ERROR,
              statusDetail = null,
              errorMessage = if (manual) msg else prev.errorMessage
            )
          )
        }
        if (manual) {
          _messages.tryEmit("检查更新失败：$msg")
        }
      }
    }
  }

  private fun hydrateCachedUpdateIfNewer() {
    val cached = AppUpdateEngine.tryParseCachedRelease(repo.preferences.getCachedLatestReleaseJson()) ?: return
    val isNewer = AppUpdateEngine.isRemoteNewer(
      currentVersionName = installedVersion.versionName,
      currentVersionCode = installedVersion.versionCode,
      remoteTagOrVersion = cached.tagName,
      remoteVersionCode = cached.versionCode
    )
    if (!isNewer) return
    val now = System.currentTimeMillis()
    val ignoredTag = repo.preferences.getIgnoredUpdateTag()
    val snoozedTag = repo.preferences.getSnoozedUpdateTag()
    val snoozedUntil = repo.preferences.getSnoozedUpdateUntilMs()
    val isSnoozed = snoozedTag == cached.tagName && now < snoozedUntil
    val shouldPopup = ignoredTag != cached.tagName && !isSnoozed && !suppressAutoUpdatePopup
    controls.update {
      it.copy(
        ignoredUpdateTag = ignoredTag,
        updateState = it.updateState.copy(
          phase = UpdatePhase.UPDATE_AVAILABLE,
          latestRelease = cached,
          hasNewerRelease = true,
          statusDetail = "来源：${cached.sourceLabel}",
          errorMessage = null,
          showDialog = shouldPopup
        )
      )
    }
  }

  fun openUpdateDialog() {
    val cur = controls.value.updateState
    if (cur.latestRelease != null && cur.hasNewerRelease) {
      controls.update { it.copy(updateState = it.updateState.copy(showDialog = true)) }
    } else {
      checkForAppUpdate(manual = true)
    }
  }

  fun dismissUpdateDialog() {
    controls.update {
      it.copy(updateState = it.updateState.copy(showDialog = false, awaitingMeteredConfirm = false))
    }
  }

  fun snoozeCurrentUpdate() {
    val tag = controls.value.updateState.latestRelease?.tagName
    if (!tag.isNullOrBlank()) {
      repo.preferences.setSnoozedUpdate(tag, System.currentTimeMillis() + AppUpdateEngine.UPDATE_SNOOZE_MS)
    }
    controls.update {
      it.copy(updateState = it.updateState.copy(showDialog = false, awaitingMeteredConfirm = false))
    }
  }

  fun dismissMeteredPrompt() {
    controls.update {
      it.copy(updateState = it.updateState.copy(awaitingMeteredConfirm = false))
    }
  }

  fun ignoreCurrentUpdate() {
    val tag = controls.value.updateState.latestRelease?.tagName ?: return
    repo.preferences.setIgnoredUpdateTag(tag)
    controls.update {
      it.copy(
        ignoredUpdateTag = tag,
        updateState = it.updateState.copy(showDialog = false, awaitingMeteredConfirm = false)
      )
    }
    _messages.tryEmit("已忽略 $tag，仍可在设置页随时手动更新")
  }

  fun selectUpdateChannel(channel: UpdateDownloadChannel) {
    controls.update {
      it.copy(updateState = it.updateState.copy(downloadChannel = channel, awaitingMeteredConfirm = false))
    }
  }

  fun startUpdateDownload(
    context: Context,
    overrideChannel: UpdateDownloadChannel? = null,
    allowMetered: Boolean = false
  ) {
    val cur = controls.value.updateState
    val release = cur.latestRelease ?: return
    val channel = overrideChannel ?: cur.downloadChannel
    if (!allowMetered &&
      AppUpdateEngine.isMeteredNetwork(context) &&
      (release.apkSizeBytes <= 0L || release.apkSizeBytes >= AppUpdateEngine.METERED_WARN_THRESHOLD_BYTES)
    ) {
      controls.update {
        it.copy(
          updateState = it.updateState.copy(
            downloadChannel = channel,
            awaitingMeteredConfirm = true,
            showDialog = true
          )
        )
      }
      return
    }
    activeUpdateDownloadJob?.cancel()

    controls.update {
      it.copy(
        updateState = it.updateState.copy(
          phase = UpdatePhase.DOWNLOADING,
          downloadChannel = channel,
          downloadedBytes = 0L,
          totalBytes = release.apkSizeBytes,
          statusDetail = "正在通过「${channel.label}」下载安装包…",
          errorMessage = null,
          showDialog = true,
          awaitingMeteredConfirm = false
        )
      )
    }

    activeUpdateDownloadJob = viewModelScope.launch {
      try {
        val result = AppUpdateEngine.downloadAndVerifyApk(
          context = repo.appContext,
          release = release,
          channel = channel,
          onProgress = { downloaded, total ->
            controls.update {
              it.copy(
                updateState = it.updateState.copy(
                  phase = UpdatePhase.DOWNLOADING,
                  downloadedBytes = downloaded,
                  totalBytes = total
                )
              )
            }
          },
          onVerifying = {
            controls.update {
              it.copy(
                updateState = it.updateState.copy(
                  phase = UpdatePhase.VERIFYING,
                  statusDetail = "正在校验官方 SHA-256 安全指纹…"
                )
              )
            }
          }
        )

        result.onSuccess { apkFile ->
          when (val sig = AppUpdateEngine.verifyApkSigningMatchesInstalled(repo.appContext, apkFile, installedVersion)) {
            AppUpdateEngine.SigningCheckResult.Match -> {
              controls.update {
                it.copy(
                  updateState = it.updateState.copy(
                    phase = UpdatePhase.READY_TO_INSTALL,
                    downloadedApkPath = apkFile.absolutePath,
                    statusDetail = "SHA-256 与应用签名校验通过，正在拉起系统安装器…",
                    errorMessage = null,
                    showDialog = true
                  )
                )
              }
              triggerApkInstall(context)
            }
            is AppUpdateEngine.SigningCheckResult.Mismatch -> {
              val hint = if (sig.isInstalledDebug) {
                "当前运行的是本地调试签名包（${sig.installedDigestShort}…），与 GitHub 正式发布签名（${sig.apkDigestShort}…）不一致。Android 系统禁止跨签名覆盖安装，请使用正式签名包后再升级，或先备份本地表情。"
              } else {
                "当前安装包的签名指纹（${sig.installedDigestShort}…）与下载的新版本签名（${sig.apkDigestShort}…）不一致，Android 系统无法直接覆盖安装。"
              }
              controls.update {
                it.copy(
                  updateState = it.updateState.copy(
                    phase = UpdatePhase.SIGNING_MISMATCH,
                    downloadedApkPath = apkFile.absolutePath,
                    statusDetail = "安装包 SHA-256 完整，但签名证书与当前应用不同",
                    errorMessage = hint,
                    showDialog = true
                  )
                )
              }
            }
            is AppUpdateEngine.SigningCheckResult.InvalidPackage -> {
              apkFile.delete()
              controls.update {
                it.copy(
                  updateState = it.updateState.copy(
                    phase = UpdatePhase.ERROR,
                    downloadedApkPath = null,
                    errorMessage = sig.reason,
                    showDialog = true
                  )
                )
              }
            }
          }
        }.onFailure { err ->
          controls.update {
            it.copy(
              updateState = it.updateState.copy(
                phase = UpdatePhase.ERROR,
                statusDetail = null,
                errorMessage = err.message ?: "下载失败，可尝试切换国内镜像加速或使用浏览器下载",
                showDialog = true
              )
            )
          }
        }
      } catch (_: CancellationException) {
        controls.update {
          it.copy(
            updateState = it.updateState.copy(
              phase = UpdatePhase.UPDATE_AVAILABLE,
              downloadedBytes = 0L,
              statusDetail = "已取消下载"
            )
          )
        }
      } finally {
        activeUpdateDownloadJob = null
      }
    }
  }

  fun cancelUpdateDownload() {
    activeUpdateDownloadJob?.cancel()
    activeUpdateDownloadJob = null
    controls.update {
      it.copy(
        updateState = it.updateState.copy(
          phase = UpdatePhase.UPDATE_AVAILABLE,
          downloadedBytes = 0L,
          statusDetail = "已取消下载"
        )
      )
    }
  }

  fun triggerApkInstall(context: Context) {
    val apkPath = controls.value.updateState.downloadedApkPath ?: return
    val apkFile = File(apkPath)
    if (!apkFile.isFile) {
      controls.update {
        it.copy(
          updateState = it.updateState.copy(
            phase = UpdatePhase.UPDATE_AVAILABLE,
            downloadedApkPath = null,
            errorMessage = "缓存的安装包已被清理，请重新下载"
          )
        )
      }
      return
    }

    if (!AppUpdateEngine.canInstallPackages(context)) {
      controls.update {
        it.copy(
          updateState = it.updateState.copy(
            phase = UpdatePhase.NEEDS_INSTALL_PERMISSION,
            statusDetail = "请在系统设置中开启「允许来自此来源的应用」，返回后将自动继续安装",
            errorMessage = null,
            showDialog = true
          )
        )
      }
      runCatching {
        context.startActivity(AppUpdateEngine.createUnknownSourcesSettingsIntent(context))
      }.onFailure {
        _messages.tryEmit("请手动前往系统设置授予 MemeVault「安装未知应用」权限")
      }
      return
    }

    runCatching {
      context.startActivity(AppUpdateEngine.createInstallApkIntent(context, apkFile))
      controls.update {
        it.copy(
          updateState = it.updateState.copy(
            phase = UpdatePhase.READY_TO_INSTALL,
            statusDetail = "已拉起系统安装界面，请确认完成更新",
            errorMessage = null
          )
        )
      }
    }.onFailure { err ->
      controls.update {
        it.copy(
          updateState = it.updateState.copy(
            phase = UpdatePhase.ERROR,
            errorMessage = "调起系统安装器失败：${err.message ?: "请检查系统安装权限"}"
          )
        )
      }
    }
  }

  fun onActivityResumed(context: Context) {
    val cur = controls.value.updateState
    if (cur.phase == UpdatePhase.NEEDS_INSTALL_PERMISSION && AppUpdateEngine.canInstallPackages(context)) {
      triggerApkInstall(context)
    }
  }

  fun openReleasesInBrowser(context: Context) {
    val url = controls.value.updateState.latestRelease?.htmlUrl ?: AppUpdateEngine.RELEASES_HTML_URL
    runCatching {
      context.startActivity(
        Intent(Intent.ACTION_VIEW, Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
      )
    }.onFailure {
      _messages.tryEmit("无法打开浏览器：$url")
    }
  }

  fun selectSemanticChannel(channel: SemanticModelChannel) {
    repo.setSemanticModelChannel(channel)
  }

  fun startSemanticModelDownload() {
    repo.startSemanticModelDownload()
  }

  fun cancelSemanticModelDownload() {
    repo.cancelSemanticModelDownload()
  }

  fun deleteSemanticModel() {
    repo.deleteSemanticModel()
    semanticMatches.value = SemanticQueryMatches()
    _messages.tryEmit("已删除离线视觉语义模型并释放存储空间")
  }

  fun reindexAllSemantic() {
    if (!repo.semanticState.value.isReady) {
      _messages.tryEmit("请先按需下载离线视觉语义模型")
      return
    }
    repo.reindexAllSemantic()
    _messages.tryEmit("已在后台开始重建全部表情的离线视觉索引…")
  }

  fun shareCollectionAsZip(context: Context, collection: MemeCollection) {
    if (controls.value.isSharingCollection) return
    controls.update { it.copy(isSharingCollection = true) }
    viewModelScope.launch {
      val result = repo.prepareCollectionShareZip(collection)
      controls.update { it.copy(isSharingCollection = false) }
      if (result.isFailure) {
        _messages.tryEmit("打包分享失败：${result.exceptionOrNull()?.message ?: "请稍后重试"}")
        return@launch
      }
      val (zipFile, zipUri, count) = result.getOrThrow()
      val sendIntent = Intent(Intent.ACTION_SEND).apply {
        type = "application/zip"
        putExtra(Intent.EXTRA_STREAM, zipUri)
        putExtra(Intent.EXTRA_SUBJECT, "${collection.emoji} ${collection.name} 表情包（共 $count 张）")
        clipData = ClipData.newUri(context.contentResolver, zipFile.name, zipUri)
        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
      }
      val chooser = Intent.createChooser(sendIntent, "分享「${collection.name}」表情包（$count 张）").apply {
        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
      }
      runCatching {
        context.startActivity(chooser)
        _messages.tryEmit("已打包「${collection.name}」共 $count 张表情（${AppUpdateEngine.formatBytes(zipFile.length())}），好友可用导入压缩包一键收入")
      }.onFailure { err ->
        _messages.tryEmit("调起系统分享失败：${err.message ?: "请检查可用分享应用"}")
      }
    }
  }

  fun exportFullBackup(destUri: Uri) {
    if (controls.value.backupProgress.isRunning) return
    val total = uiState.value.allMemes.size
    controls.update {
      it.copy(backupProgress = BackupProgressState(isRunning = true, isRestore = false, completed = 0, total = total))
    }
    viewModelScope.launch {
      val res = repo.exportFullBackup(
        destUri = destUri,
        appVersion = installedVersion.versionName,
        onProgress = { done, all ->
          controls.update {
            it.copy(backupProgress = BackupProgressState(isRunning = true, isRestore = false, completed = done, total = all))
          }
        }
      )
      controls.update { it.copy(backupProgress = BackupProgressState()) }
      if (res.errorMessage != null) {
        _messages.tryEmit("导出备份失败：${res.errorMessage}")
      } else {
        _messages.tryEmit(
          "备份完成：已导出 ${res.exportedMemes} 张表情与 ${res.exportedCollections} 个分组（${AppUpdateEngine.formatBytes(res.totalBytes)}）"
        )
      }
    }
  }

  fun restoreFullBackup(sourceUri: Uri) {
    if (controls.value.backupProgress.isRunning) return
    controls.update {
      it.copy(backupProgress = BackupProgressState(isRunning = true, isRestore = true, completed = 0, total = 0))
    }
    viewModelScope.launch {
      val res = repo.restoreFullBackup(
        sourceUri = sourceUri,
        onProgress = { done, all ->
          controls.update {
            it.copy(backupProgress = BackupProgressState(isRunning = true, isRestore = true, completed = done, total = all))
          }
        }
      )
      controls.update { it.copy(backupProgress = BackupProgressState()) }
      if (res.errorMessage != null) {
        _messages.tryEmit("恢复备份失败：${res.errorMessage}")
      } else {
        val parts = buildList {
          if (res.restoredMemes > 0) add("恢复 ${res.restoredMemes} 张新表情")
          if (res.mergedExisting > 0) add("合并 ${res.mergedExisting} 张已有表情元数据")
          if (res.restoredCollections > 0) add("新增 ${res.restoredCollections} 个分组")
          if (res.failed > 0) add("${res.failed} 张失败")
        }.ifEmpty { listOf("所有表情与分组均已是最新") }
        _messages.tryEmit("备份恢复完成：${parts.joinToString("，")}")
      }
    }
  }

  class Factory(private val repo: MemeRepository) : ViewModelProvider.Factory {
    @Suppress("UNCHECKED_CAST")
    override fun <T : ViewModel> create(modelClass: Class<T>): T = MemeVaultViewModel(repo) as T
  }
}
