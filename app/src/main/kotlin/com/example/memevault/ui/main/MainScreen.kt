package com.example.memevault.ui.main

import android.content.pm.PackageManager
import androidx.activity.compose.BackHandler
import androidx.activity.compose.PredictiveBackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandHorizontally
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.shrinkHorizontally
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.clearText
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.automirrored.rounded.Sort
import androidx.compose.material.icons.outlined.AddPhotoAlternate
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.CloudDownload
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.FolderOpen
import androidx.compose.material.icons.outlined.SelectAll
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.outlined.SystemUpdate
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Snackbar
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil3.compose.AsyncImage
import coil3.decode.BitmapFactoryDecoder
import coil3.request.ImageRequest
import coil3.size.Precision
import com.example.memevault.R
import com.example.memevault.data.FilterMode
import com.example.memevault.data.GridContentMode
import com.example.memevault.data.MemeItem
import com.example.memevault.data.SortMode
import com.example.memevault.data.UpdatePhase
import com.example.memevault.engine.AppUpdateEngine
import com.example.memevault.engine.ChatAppMediaImporter
import com.example.memevault.engine.LocalThumbCache
import com.example.memevault.engine.MemeBackupEngine
import com.example.memevault.engine.MemeSender
import com.example.memevault.engine.ShizukuBridge
import java.io.File
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import rikka.shizuku.Shizuku

@Composable
fun MainScreen(viewModel: MemeVaultViewModel) {
  val state by viewModel.uiState.collectAsStateWithLifecycle()
  val snackbarHostState = remember { SnackbarHostState() }
  val context = LocalContext.current

  // Keep the most recent viewer meme, subpage & pack detail cached so exit spring animations never flash empty
  var activeViewerMeme by remember { mutableStateOf<MemeItem?>(null) }
  var lastSubpage by remember { mutableStateOf<AppDestination>(AppDestination.Settings) }
  var lastPackRepo by remember { mutableStateOf<com.example.memevault.data.BoundGitHubRepo?>(null) }

  val currentViewerMeme = (state.destination as? AppDestination.Viewer)?.let { state.findMemeById(it.memeId) }
  if (currentViewerMeme != null) {
    activeViewerMeme = currentViewerMeme
  }
  val currentPackRepo = (state.destination as? AppDestination.PackDetail)?.let { dest ->
    state.boundRepos.firstOrNull { it.id == dest.repoId }
  }
  if (currentPackRepo != null) {
    lastPackRepo = currentPackRepo
  }
  val isPackDetailOpen = currentPackRepo != null
  val isSubpageOpen = state.destination == AppDestination.ChatImport ||
    state.destination == AppDestination.SimilarCleanup ||
    state.destination == AppDestination.GitHubRepos ||
    state.destination == AppDestination.Settings ||
    isPackDetailOpen
  if (isSubpageOpen && !isPackDetailOpen) {
    lastSubpage = state.destination
  }

  val isViewerOpen = currentViewerMeme != null
  val isOverlayOpen = isViewerOpen || isSubpageOpen

  val photoPickerLauncher = rememberLauncherForActivityResult(
    contract = ActivityResultContracts.PickMultipleVisualMedia(maxItems = 50)
  ) { uris ->
    if (uris.isNotEmpty()) viewModel.importUris(uris)
  }

  val safFolderLauncher = rememberLauncherForActivityResult(
    contract = ActivityResultContracts.OpenDocumentTree()
  ) { treeUri ->
    if (treeUri != null) viewModel.importFromSafFolder(treeUri)
  }

  val zipPickerLauncher = rememberLauncherForActivityResult(
    contract = ActivityResultContracts.OpenDocument()
  ) { zipUri ->
    if (zipUri != null) viewModel.importFromZipPack(zipUri)
  }

  val backupExportLauncher = rememberLauncherForActivityResult(
    contract = ActivityResultContracts.CreateDocument("application/zip")
  ) { destUri ->
    if (destUri != null) viewModel.exportFullBackup(destUri)
  }

  val backupRestoreLauncher = rememberLauncherForActivityResult(
    contract = ActivityResultContracts.OpenDocument()
  ) { srcUri ->
    if (srcUri != null) viewModel.restoreFullBackup(srcUri)
  }

  val mediaPermissionLauncher = rememberLauncherForActivityResult(
    contract = ActivityResultContracts.RequestMultiplePermissions()
  ) {
    viewModel.refreshChatMediaScan(context)
  }

  LaunchedEffect(Unit) {
    viewModel.messages.collect { msg ->
      snackbarHostState.currentSnackbarData?.dismiss()
      snackbarHostState.showSnackbar(msg)
    }
  }

  // Live Shizuku Binder & permission listener so granting Shizuku auto-triggers QQ/WeChat/TG cache scan!
  DisposableEffect(Unit) {
    val permListener = Shizuku.OnRequestPermissionResultListener { requestCode, grantResult ->
      if (requestCode == ShizukuBridge.PERMISSION_REQUEST_CODE) {
        viewModel.refreshShizukuState(
          context = context,
          autoScanIfReady = grantResult == PackageManager.PERMISSION_GRANTED
        )
      }
    }
    val onBinderReceived = Shizuku.OnBinderReceivedListener {
      viewModel.refreshShizukuState(context = context, autoScanIfReady = false)
    }
    val onBinderDead = Shizuku.OnBinderDeadListener {
      viewModel.refreshShizukuState(context = context, autoScanIfReady = false)
    }
    ShizukuBridge.addPermissionListener(permListener)
    ShizukuBridge.addBinderListener(onBinderReceived, onBinderDead)
    onDispose {
      ShizukuBridge.removePermissionListener(permListener)
      ShizukuBridge.removeBinderListener(onBinderReceived, onBinderDead)
    }
  }

  // Selection-mode back press on Gallery
  BackHandler(enabled = !isOverlayOpen && state.isSelectionMode) {
    viewModel.clearSelection()
  }

  // Predictive Back gesture progress for subpages & stacked Pack Detail browser
  val subpageBackProgress = remember { Animatable(0f) }
  val packDetailBackProgress = remember { Animatable(0f) }
  LaunchedEffect(isSubpageOpen) {
    if (isSubpageOpen) subpageBackProgress.snapTo(0f)
  }
  LaunchedEffect(isPackDetailOpen) {
    if (isPackDetailOpen) packDetailBackProgress.snapTo(0f)
  }
  PredictiveBackHandler(enabled = isSubpageOpen && !isPackDetailOpen) { progressFlow ->
    try {
      progressFlow.collect { event ->
        subpageBackProgress.snapTo(event.progress)
      }
      viewModel.navigateBackToGallery()
    } catch (_: CancellationException) {
      subpageBackProgress.animateTo(0f, spring(dampingRatio = 0.85f, stiffness = 500f))
    }
  }
  PredictiveBackHandler(enabled = isPackDetailOpen) { progressFlow ->
    try {
      progressFlow.collect { event ->
        packDetailBackProgress.snapTo(event.progress)
      }
      viewModel.navigateBackFromPackDetail()
    } catch (_: CancellationException) {
      packDetailBackProgress.animateTo(0f, spring(dampingRatio = 0.85f, stiffness = 500f))
    }
  }

  Box(modifier = Modifier.fillMaxSize()) {
    // 1. PERSISTENT BASE LAYER: GalleryHomeScreen stays mounted (0ms rebuild on back,
    //    preserves 100% scroll position, and shows live right behind Viewer pull-to-dismiss!)
    GalleryHomeScreen(
      state = state,
      isOverlayOpen = isOverlayOpen,
      fileFor = { viewModel.fileFor(it) },
      onSearchQueryChange = { viewModel.onSearchQueryChange(it) },
      onFilterChange = { viewModel.onFilterChange(it) },
      onSortChange = { viewModel.onSortChange(it) },
      onMemeClick = { viewModel.onMemeClick(context, it) },
      onMemeLongClick = { viewModel.onMemeLongClick(it) },
      onImportClick = { viewModel.setShowImportSheet(true) },
      onImportBundledGitHubClick = { viewModel.importBundledGitHubPack() },
      onOpenGitHubRepos = { viewModel.openGitHubRepos() },
      onOpenSimilar = { viewModel.openSimilarCleanup() },
      onOpenSettings = { viewModel.openSettings() },
      onOpenUpdateDialog = { viewModel.openUpdateDialog() },
      onCompactWindowChanged = { viewModel.setCompactWindowMode(it) },
      onScrollingChanged = { viewModel.setUiScrolling(it) },
      onOpenNewCollection = { viewModel.setShowNewCollectionDialog(true) },
      onShareCollection = { col -> viewModel.shareCollectionAsZip(context, col) },
      onClearSelection = { viewModel.clearSelection() },
      onSelectAll = { viewModel.selectAllVisible() },
      onBatchAddCollection = { viewModel.setShowBatchCollectionDialog(true) },
      onBatchDelete = { viewModel.deleteMemesBatch(state.selectedIds) }
    )

    // 2. EXPRESSIVE SPRING VIEWER OVERLAY (lives on top of the intact Gallery)
    AnimatedVisibility(
      visible = isViewerOpen,
      enter = fadeIn(tween(150)) + scaleIn(
        initialScale = 0.90f,
        animationSpec = spring(dampingRatio = 0.88f, stiffness = 540f)
      ),
      exit = fadeOut(tween(140)) + scaleOut(
        targetScale = 0.92f,
        animationSpec = spring(dampingRatio = 0.94f, stiffness = 620f)
      )
    ) {
      activeViewerMeme?.let { meme ->
        MemeViewerScreen(
          meme = meme,
          file = viewModel.fileFor(meme),
          collections = state.collections,
          installedTargets = state.installedShareTargets,
          shareUsage = state.shareUsage,
          animateGridGifs = state.settings.animateGridGifs,
          onBack = { viewModel.navigateBackToGallery() },
          onSendDirect = { target -> viewModel.sendDirectToApp(context, target, meme, deferTargetOrder = true) },
          onShare = { viewModel.shareMeme(context, meme) },
          onCopy = { viewModel.copyMeme(meme) },
          onSaveToGallery = { viewModel.saveToGallery(meme) },
          onToggleFavorite = { viewModel.toggleFavorite(meme) },
          onToggleCollection = { colId -> viewModel.toggleMemeCollection(meme, colId) },
          onSaveMetadata = { name, ocr, tags -> viewModel.updateMetadata(meme.id, name, ocr, tags) },
          onReRunOcr = { viewModel.reRunOcrSingle(meme.id) },
          onDelete = { viewModel.deleteMeme(meme.id) }
        )
      }
    }

    // 3. EXPRESSIVE SPRING SUBPAGES OVERLAY (with live Predictive Back tracking)
    AnimatedVisibility(
      visible = isSubpageOpen,
      enter = slideInHorizontally(
        animationSpec = spring(dampingRatio = 0.90f, stiffness = 480f)
      ) { (it * 0.22f).toInt() } + fadeIn(tween(160)),
      exit = slideOutHorizontally(
        animationSpec = spring(dampingRatio = 0.95f, stiffness = 540f)
      ) { (it * 0.28f).toInt() } + fadeOut(tween(140))
    ) {
      Box(
        modifier = Modifier
          .fillMaxSize()
          .graphicsLayer {
            val p = subpageBackProgress.value
            if (p > 0f) {
              val s = 1f - p * 0.08f
              scaleX = s
              scaleY = s
              translationX = size.width * 0.12f * p
              alpha = 1f - p * 0.18f
            }
          }
      ) {
        when (lastSubpage) {
          AppDestination.ChatImport -> {
            ChatImportScreen(
              shizukuState = state.shizukuState,
              shizukuEntries = state.shizukuEntries,
              isScanningShizuku = state.isScanningShizuku,
              mediaAccess = state.chatMediaAccess,
              candidates = state.chatCandidates,
              isScanningMedia = state.isScanningChatMedia,
              isImporting = state.isImporting,
              onRequestShizuku = { viewModel.requestShizukuPermission(context) },
              onRefreshShizuku = {
                viewModel.refreshShizukuState(context, autoScanIfReady = true)
              },
              onImportShizukuSelected = { entries, groupBySource ->
                viewModel.importShizukuEntries(entries, groupBySource)
              },
              onRequestPermission = {
                mediaPermissionLauncher.launch(ChatAppMediaImporter.requiredMediaPermissions())
              },
              onRefreshMedia = { viewModel.refreshChatMediaScan(context) },
              onImportMediaSelected = { items, groupBySource ->
                viewModel.importChatCandidates(items, groupBySource)
              },
              onPasteClipboard = { viewModel.importFromClipboard(context) },
              onPickSafFolder = { initialUri -> safFolderLauncher.launch(initialUri) },
              onPickZipPack = {
                zipPickerLauncher.launch(
                  arrayOf("application/zip", "application/x-zip-compressed", "application/octet-stream")
                )
              },
              onPickSystemGallery = {
                photoPickerLauncher.launch(
                  PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
                )
              },
              onBack = { viewModel.navigateBackToGallery() }
            )
          }

          AppDestination.SimilarCleanup -> {
            SimilarCleanupScreen(
              groups = state.similarGroups,
              threshold = state.settings.similarityThreshold,
              fileFor = { viewModel.fileFor(it) },
              onThresholdChange = { viewModel.updateSimilarityThreshold(it) },
              onDeleteSelected = { ids -> viewModel.deleteMemesBatch(ids) },
              onBack = { viewModel.navigateBackToGallery() }
            )
          }

          AppDestination.GitHubRepos -> {
            MemePlazaScreen(
              repos = state.boundRepos,
              importedCountByRepoId = state.packImportedCounts,
              newPackIds = state.newPlazaPackIds,
              registryState = state.registryState,
              syncProgress = state.repoSyncProgress,
              isImporting = state.isImporting,
              bundledTotal = state.bundledTestCount,
              onRefreshRegistry = { viewModel.refreshMemeRegistry(force = true) },
              onOpenPackDetail = { repo -> viewModel.openPackDetail(repo) },
              onImportAllBundled = { viewModel.importBundledGitHubPack(repoId = null, navigateToGallery = true) },
              onQuickImportPack = { repo -> viewModel.syncOnlineFromGitHubRepo(repo) },
              onCancelSync = { viewModel.cancelActiveRepoSync() },
              onOpenBindDialog = { viewModel.setShowBindRepoDialog(true) },
              onUnbindCustomRepo = { repoId -> viewModel.unbindCustomGitHubRepo(repoId) },
              onBack = { viewModel.navigateBackToGallery() }
            )
          }

          AppDestination.Settings -> {
            SettingsScreen(
              state = state,
              onThemeChange = { viewModel.updateThemeMode(it) },
              onPaletteSeedChange = { viewModel.updatePaletteSeed(it) },
              onGridContentModeChange = { viewModel.updateGridContentMode(it) },
              onDefaultShareTargetChange = { viewModel.updateDefaultShareTarget(it) },
              onTapDirectSendChange = { viewModel.updateTapForDirectSend(it) },
              onLongPressDragChange = { viewModel.updateLongPressDragToChat(it) },
              onConvertStaticGifChange = { viewModel.updateConvertStaticToRealGif(it) },
              onAnimateGifsChange = { viewModel.updateAnimateGridGifs(it) },
              onAutoCheckUpdatesChange = { viewModel.updateAutoCheckUpdates(it) },
              onAutoBackgroundIndexingChange = { viewModel.updateAutoBackgroundIndexing(it) },
              onCheckUpdate = { viewModel.checkForAppUpdate(manual = true) },
              onOpenUpdateDialog = { viewModel.openUpdateDialog() },
              onOpenReleasesPage = { viewModel.openReleasesInBrowser(context) },
              onExportBackup = { backupExportLauncher.launch(MemeBackupEngine.suggestBackupFileName()) },
              onRestoreBackup = {
                backupRestoreLauncher.launch(
                  arrayOf("application/zip", "application/x-zip-compressed", "application/octet-stream")
                )
              },
              onSelectSemanticChannel = { viewModel.selectSemanticChannel(it) },
              onDownloadSemanticModel = { viewModel.startSemanticModelDownload() },
              onCancelSemanticDownload = { viewModel.cancelSemanticModelDownload() },
              onReindexSemantic = { viewModel.reindexAllSemantic() },
              onDeleteSemanticModel = { viewModel.deleteSemanticModel() },
              onReScanOcr = { viewModel.reScanAllOcr() },
              onOpenChatImport = { viewModel.openChatImport(context) },
              onOpenGitHubRepos = { viewModel.openGitHubRepos() },
              onImportBundledGitHub = { viewModel.importBundledGitHubPack(navigateToGallery = true) },
              onBack = { viewModel.navigateBackToGallery() }
            )
          }

          else -> Unit
        }
      }
    }

    // 4. STACKED PACK DETAIL BROWSER (keeps MemePlazaScreen mounted underneath with 100% preserved scroll!)
    AnimatedVisibility(
      visible = isPackDetailOpen,
      enter = slideInHorizontally(
        animationSpec = spring(dampingRatio = 0.90f, stiffness = 480f)
      ) { (it * 0.24f).toInt() } + fadeIn(tween(150)),
      exit = slideOutHorizontally(
        animationSpec = spring(dampingRatio = 0.95f, stiffness = 540f)
      ) { (it * 0.28f).toInt() } + fadeOut(tween(130))
    ) {
      lastPackRepo?.let { packRepo ->
        Box(
          modifier = Modifier
            .fillMaxSize()
            .graphicsLayer {
              val p = packDetailBackProgress.value
              if (p > 0f) {
                val s = 1f - p * 0.08f
                scaleX = s
                scaleY = s
                translationX = size.width * 0.12f * p
                alpha = 1f - p * 0.18f
              }
            }
        ) {
          PackDetailScreen(
            repo = packRepo,
            detailState = state.packDetailState,
            importedRemoteKeys = state.importedRemoteKeys,
            syncProgress = state.repoSyncProgress,
            isImporting = state.isImporting,
            onRefresh = { viewModel.refreshPackDetail(packRepo) },
            onImportSelected = { stickers -> viewModel.importSelectedPackStickers(packRepo, stickers) },
            onCancelSync = { viewModel.cancelActiveRepoSync() },
            onUnbindCustomRepo = { repoId -> viewModel.unbindCustomGitHubRepo(repoId) },
            onBack = { viewModel.navigateBackFromPackDetail() }
          )
        }
      }
    }

    // Material 3 Expressive Floating Pill Snackbar
    val snackbarBottomPadding = if (!isOverlayOpen && !state.isSelectionMode) 82.dp else 16.dp
    SnackbarHost(
      hostState = snackbarHostState,
      modifier = Modifier
        .align(Alignment.BottomCenter)
        .windowInsetsPadding(WindowInsets.ime.union(WindowInsets.navigationBars))
        .padding(start = 20.dp, end = 20.dp, bottom = snackbarBottomPadding)
    ) { data ->
      Snackbar(
        shape = CircleShape,
        containerColor = MaterialTheme.colorScheme.inverseSurface,
        contentColor = MaterialTheme.colorScheme.inverseOnSurface
      ) {
        Text(
          text = data.visuals.message,
          style = MaterialTheme.typography.bodySmall,
          fontWeight = FontWeight.Medium
        )
      }
    }
  }

  if (state.showImportSheet) {
    ImportHubBottomSheet(
      installedTargets = state.installedShareTargets,
      onDismiss = { viewModel.setShowImportSheet(false) },
      onOpenChatImport = { viewModel.openChatImport(context) },
      onPasteClipboard = { viewModel.importFromClipboard(context) },
      onPickFromGallery = {
        viewModel.setShowImportSheet(false)
        photoPickerLauncher.launch(
          PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
        )
      },
      onPickSafFolder = {
        viewModel.setShowImportSheet(false)
        safFolderLauncher.launch(null)
      },
      onPickZipPack = {
        viewModel.setShowImportSheet(false)
        zipPickerLauncher.launch(
          arrayOf("application/zip", "application/x-zip-compressed", "application/octet-stream")
        )
      }
    )
  }

  if (state.showNewCollectionDialog) {
    CreateCollectionDialog(
      onConfirm = { name, emoji -> viewModel.createCollection(name, emoji) },
      onDismiss = { viewModel.setShowNewCollectionDialog(false) }
    )
  }

  if (state.showBatchCollectionDialog) {
    BatchAddCollectionDialog(
      collections = state.collections,
      selectedCount = state.selectedIds.size,
      onPickCollection = { colId -> viewModel.addSelectedToCollection(colId) },
      onDismiss = { viewModel.setShowBatchCollectionDialog(false) }
    )
  }

  if (state.showBindRepoDialog) {
    BindGitHubRepoDialog(
      onConfirm = { spec, title, subpath -> viewModel.bindCustomGitHubRepo(spec, title, subpath) },
      onDismiss = { viewModel.setShowBindRepoDialog(false) }
    )
  }

  if (state.updateState.showDialog && state.updateState.latestRelease != null) {
    AppUpdateDialog(
      updateState = state.updateState,
      onSelectChannel = { viewModel.selectUpdateChannel(it) },
      onStartDownload = { viewModel.startUpdateDownload(context) },
      onConfirmMeteredDownload = { viewModel.startUpdateDownload(context, allowMetered = true) },
      onDismissMeteredPrompt = { viewModel.dismissMeteredPrompt() },
      onRetryWithMirror = {
        viewModel.startUpdateDownload(
          context,
          overrideChannel = com.example.memevault.data.UpdateDownloadChannel.MIRROR_GHPROXY
        )
      },
      onCancelDownload = { viewModel.cancelUpdateDownload() },
      onInstallNow = { viewModel.triggerApkInstall(context) },
      onOpenInBrowser = { viewModel.openReleasesInBrowser(context) },
      onIgnoreVersion = { viewModel.ignoreCurrentUpdate() },
      onSnoozeUpdate = { viewModel.snoozeCurrentUpdate() },
      onDismiss = { viewModel.dismissUpdateDialog() }
    )
  }
}

@Composable
private fun GalleryHomeScreen(
  state: MemeVaultUiState,
  isOverlayOpen: Boolean,
  fileFor: (MemeItem) -> File,
  onSearchQueryChange: (String) -> Unit,
  onFilterChange: (FilterMode) -> Unit,
  onSortChange: (SortMode) -> Unit,
  onMemeClick: (MemeItem) -> Unit,
  onMemeLongClick: (MemeItem) -> Unit,
  onImportClick: () -> Unit,
  onImportBundledGitHubClick: () -> Unit,
  onOpenGitHubRepos: () -> Unit,
  onOpenSimilar: () -> Unit,
  onOpenSettings: () -> Unit,
  onOpenUpdateDialog: () -> Unit,
  onCompactWindowChanged: (Boolean) -> Unit,
  onScrollingChanged: (Boolean) -> Unit,
  onOpenNewCollection: () -> Unit,
  onShareCollection: (com.example.memevault.data.MemeCollection) -> Unit,
  onClearSelection: () -> Unit,
  onSelectAll: () -> Unit,
  onBatchAddCollection: () -> Unit,
  onBatchDelete: () -> Unit
) {
  val gridState = rememberLazyGridState()
  val haptics = LocalHapticFeedback.current
  val density = LocalDensity.current
  val focusManager = LocalFocusManager.current
  val searchFocusRequester = remember { FocusRequester() }
  val searchTextFieldState = rememberTextFieldState(initialText = state.searchQuery)
  val keyboardController = LocalSoftwareKeyboardController.current
  var sortMenuExpanded by remember { mutableStateOf(false) }

  // Feed synchronous TextFieldState edits into ViewModel without async round-trip resetting cursor/IME composition
  LaunchedEffect(searchTextFieldState) {
    snapshotFlow { searchTextFieldState.text.toString() }
      .distinctUntilChanged()
      .collect { query -> onSearchQueryChange(query) }
  }

  val imeBottomPx = WindowInsets.ime.getBottom(density)
  val navBarBottomPx = WindowInsets.navigationBars.getBottom(density)
  val isImeVisible = imeBottomPx > 0
  val currentImeVisible by rememberUpdatedState(isImeVisible)

  LaunchedEffect(state.focusSearchTrigger) {
    if (state.focusSearchTrigger > 0) {
      delay(140L)
      runCatching {
        searchFocusRequester.requestFocus()
        keyboardController?.show()
      }
    }
  }

  // Dismiss soft keyboard automatically when the user starts scrolling through search results
  LaunchedEffect(gridState) {
    snapshotFlow { gridState.isScrollInProgress }
      .distinctUntilChanged()
      .collectLatest { scrolling ->
        if (scrolling && currentImeVisible) {
          keyboardController?.hide()
          focusManager.clearFocus(force = false)
        }
      }
  }

  // Pause grid GIF animation AND yield background OCR/CLIP indexing while actively scrolling (120Hz guard)
  var scrollSettled by remember { mutableStateOf(true) }
  LaunchedEffect(gridState) {
    snapshotFlow { gridState.isScrollInProgress }
      .distinctUntilChanged()
      .collectLatest { scrolling ->
        if (scrolling) {
          scrollSettled = false
          onScrollingChanged(true)
        } else {
          delay(180L)
          scrollSettled = true
          onScrollingChanged(false)
        }
      }
  }
  val effectiveAnimateGridGifs = state.settings.animateGridGifs && !isOverlayOpen && scrollSettled

  BoxWithConstraints(
    modifier = Modifier
      .fillMaxSize()
      .background(MaterialTheme.colorScheme.background)
  ) {
    // Detect ColorOS / Android floating-window or half split-screen dimensions for compact UX
    val isCompactWindow = maxWidth < 360.dp || maxHeight < 540.dp
    LaunchedEffect(isCompactWindow) {
      onCompactWindowChanged(isCompactWindow)
    }
    val actionCircleSize = if (isCompactWindow) 32.dp else 38.dp
    val actionIconSize = if (isCompactWindow) 17.dp else 19.dp
    val gridColumns = if (isCompactWindow) 3 else 4

    Column(
      modifier = Modifier
        .fillMaxSize()
        .statusBarsPadding()
        .then(if (isCompactWindow) Modifier.imePadding() else Modifier)
    ) {
      if (state.isSelectionMode) {
        Surface(
          color = MaterialTheme.colorScheme.primaryContainer,
          shape = RoundedCornerShape(bottomStart = 20.dp, bottomEnd = 20.dp),
          modifier = Modifier.fillMaxWidth()
        ) {
          Row(
            modifier = Modifier
              .fillMaxWidth()
              .padding(horizontal = 10.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
          ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
              IconButton(onClick = onClearSelection) {
                Icon(
                  Icons.Rounded.Close,
                  contentDescription = "退出多选",
                  tint = MaterialTheme.colorScheme.onPrimaryContainer
                )
              }
              Text(
                text = "已选 ${state.selectedIds.size} 张",
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.onPrimaryContainer
              )
            }
            Row {
              IconButton(onClick = onSelectAll) {
                Icon(
                  Icons.Outlined.SelectAll,
                  contentDescription = "全选",
                  tint = MaterialTheme.colorScheme.onPrimaryContainer
                )
              }
              IconButton(onClick = onBatchAddCollection) {
                Icon(
                  Icons.Outlined.FolderOpen,
                  contentDescription = "加入分组",
                  tint = MaterialTheme.colorScheme.onPrimaryContainer
                )
              }
              IconButton(onClick = onBatchDelete) {
                Icon(
                  Icons.Outlined.DeleteOutline,
                  contentDescription = "删除",
                  tint = MaterialTheme.colorScheme.error
                )
              }
            }
          }
        }
      } else {
        // M3 Expressive Title + Count Pill + Symmetrical Action Circles (adapts to floating window)
        Row(
          modifier = Modifier
            .fillMaxWidth()
            .padding(
              start = if (isCompactWindow) 12.dp else 16.dp,
              end = if (isCompactWindow) 10.dp else 14.dp,
              top = if (isCompactWindow) 6.dp else 12.dp,
              bottom = if (isCompactWindow) 4.dp else 8.dp
            ),
          verticalAlignment = Alignment.CenterVertically,
          horizontalArrangement = Arrangement.spacedBy(if (isCompactWindow) 6.dp else 8.dp)
        ) {
          Row(
            modifier = Modifier.weight(1f),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(if (isCompactWindow) 6.dp else 8.dp)
          ) {
            Image(
              painter = painterResource(R.drawable.ic_brand_avatar),
              contentDescription = "MemeVault 吉祥物图标",
              contentScale = ContentScale.Crop,
              modifier = Modifier
                .size(if (isCompactWindow) 26.dp else 32.dp)
                .clip(CircleShape)
                .clickable(onClick = onOpenSettings)
            )
            Text(
              text = "MemeVault",
              style = if (isCompactWindow) MaterialTheme.typography.titleMedium else MaterialTheme.typography.titleLarge,
              color = MaterialTheme.colorScheme.onBackground,
              maxLines = 1,
              overflow = TextOverflow.Ellipsis,
              modifier = Modifier.weight(1f, fill = false)
            )

            when {
              state.ocrProgress.isRunning -> {
                Surface(
                  shape = CircleShape,
                  color = MaterialTheme.colorScheme.secondaryContainer
                ) {
                  Row(
                    modifier = Modifier.padding(horizontal = 9.dp, vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(5.dp)
                  ) {
                    CircularProgressIndicator(
                      modifier = Modifier.size(11.dp),
                      strokeWidth = 1.8.dp,
                      color = MaterialTheme.colorScheme.onSecondaryContainer
                    )
                    Text(
                      text = "OCR ${state.ocrProgress.completed}/${state.ocrProgress.total}",
                      style = MaterialTheme.typography.labelSmall,
                      color = MaterialTheme.colorScheme.onSecondaryContainer,
                      maxLines = 1
                    )
                  }
                }
              }

              state.repoSyncProgress.isRunning -> {
                Surface(
                  shape = CircleShape,
                  color = MaterialTheme.colorScheme.tertiaryContainer
                ) {
                  Row(
                    modifier = Modifier.padding(horizontal = 9.dp, vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(5.dp)
                  ) {
                    CircularProgressIndicator(
                      modifier = Modifier.size(11.dp),
                      strokeWidth = 1.8.dp,
                      color = MaterialTheme.colorScheme.onTertiaryContainer
                    )
                    Text(
                      text = if (state.repoSyncProgress.total > 0) {
                        "拉取 ${state.repoSyncProgress.completed}/${state.repoSyncProgress.total}"
                      } else {
                        "连接中…"
                      },
                      style = MaterialTheme.typography.labelSmall,
                      color = MaterialTheme.colorScheme.onTertiaryContainer,
                      maxLines = 1
                    )
                  }
                }
              }

              state.updateState.phase == UpdatePhase.DOWNLOADING || state.updateState.phase == UpdatePhase.VERIFYING -> {
                Surface(
                  onClick = onOpenUpdateDialog,
                  shape = CircleShape,
                  color = MaterialTheme.colorScheme.tertiaryContainer
                ) {
                  Row(
                    modifier = Modifier.padding(horizontal = 9.dp, vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(5.dp)
                  ) {
                    CircularProgressIndicator(
                      modifier = Modifier.size(11.dp),
                      strokeWidth = 1.8.dp,
                      color = MaterialTheme.colorScheme.onTertiaryContainer
                    )
                    Text(
                      text = if (state.updateState.phase == UpdatePhase.VERIFYING) {
                        "校验中…"
                      } else {
                        "更新 ${(state.updateState.progressFraction * 100).toInt()}%"
                      },
                      style = MaterialTheme.typography.labelSmall,
                      color = MaterialTheme.colorScheme.onTertiaryContainer,
                      maxLines = 1
                    )
                  }
                }
              }

              state.semanticState.isIndexing -> {
                Surface(
                  shape = CircleShape,
                  color = MaterialTheme.colorScheme.secondaryContainer
                ) {
                  Row(
                    modifier = Modifier.padding(horizontal = 9.dp, vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(5.dp)
                  ) {
                    CircularProgressIndicator(
                      modifier = Modifier.size(11.dp),
                      strokeWidth = 1.8.dp,
                      color = MaterialTheme.colorScheme.onSecondaryContainer
                    )
                    Text(
                      text = "视觉 ${state.semanticState.indexCompleted}/${state.semanticState.indexTotal}",
                      style = MaterialTheme.typography.labelSmall,
                      color = MaterialTheme.colorScheme.onSecondaryContainer,
                      maxLines = 1
                    )
                  }
                }
              }

              state.allMemes.isNotEmpty() -> {
                Surface(
                  shape = CircleShape,
                  color = MaterialTheme.colorScheme.primaryContainer
                ) {
                  Text(
                    text = "${state.visibleMemes.size} 张",
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onPrimaryContainer,
                    maxLines = 1,
                    modifier = Modifier.padding(horizontal = 9.dp, vertical = 3.dp)
                  )
                }
              }
            }
          }

          Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(if (isCompactWindow) 6.dp else 8.dp)
          ) {
            Box(
              modifier = Modifier
                .size(actionCircleSize)
                .clip(CircleShape)
                .background(MaterialTheme.colorScheme.surfaceContainerHigh)
                .clickable(onClick = onOpenGitHubRepos),
              contentAlignment = Alignment.Center
            ) {
              Icon(
                Icons.Outlined.CloudDownload,
                contentDescription = "表情包广场",
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(actionIconSize)
              )
              if (state.newPlazaPackIds.isNotEmpty()) {
                Box(
                  modifier = Modifier
                    .align(Alignment.TopEnd)
                    .padding(if (isCompactWindow) 5.dp else 7.dp)
                    .size(if (isCompactWindow) 7.dp else 8.dp)
                    .clip(CircleShape)
                    .background(MaterialTheme.colorScheme.error)
                )
              }
            }

            Box(
              modifier = Modifier
                .size(actionCircleSize)
                .clip(CircleShape)
                .background(MaterialTheme.colorScheme.surfaceContainerHigh)
                .clickable(onClick = onOpenSimilar),
              contentAlignment = Alignment.Center
            ) {
              Icon(
                Icons.Outlined.AutoAwesome,
                contentDescription = "相似去重",
                tint = MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.size(actionIconSize)
              )
              if (state.similarGroups.isNotEmpty()) {
                Box(
                  modifier = Modifier
                    .align(Alignment.TopEnd)
                    .padding(if (isCompactWindow) 5.dp else 7.dp)
                    .size(if (isCompactWindow) 7.dp else 8.dp)
                    .clip(CircleShape)
                    .background(MaterialTheme.colorScheme.primary)
                )
              }
            }

            Box(
              modifier = Modifier
                .size(actionCircleSize)
                .clip(CircleShape)
                .background(MaterialTheme.colorScheme.surfaceContainerHigh)
                .clickable(onClick = onOpenSettings),
              contentAlignment = Alignment.Center
            ) {
              Icon(
                Icons.Outlined.Settings,
                contentDescription = "设置",
                tint = MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.size(actionIconSize)
              )
              if (state.showUpdateBadge) {
                Box(
                  modifier = Modifier
                    .align(Alignment.TopEnd)
                    .padding(if (isCompactWindow) 5.dp else 7.dp)
                    .size(if (isCompactWindow) 7.dp else 8.dp)
                    .clip(CircleShape)
                    .background(MaterialTheme.colorScheme.error)
                )
              }
            }
          }
        }

        val latestUpdate = state.updateState.latestRelease
        if (state.showUpdateBadge && latestUpdate != null && !state.updateState.showDialog) {
          val updateSummary = remember(latestUpdate.changelog) {
            AppUpdateEngine.formatReleaseSummary(AppUpdateEngine.parseReleaseNotes(latestUpdate.changelog))
          }
          Surface(
            onClick = onOpenUpdateDialog,
            shape = RoundedCornerShape(16.dp),
            color = MaterialTheme.colorScheme.primaryContainer,
            modifier = Modifier
              .fillMaxWidth()
              .padding(
                horizontal = if (isCompactWindow) 10.dp else 14.dp,
                vertical = if (isCompactWindow) 3.dp else 4.dp
              )
          ) {
            Row(
              modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = if (isCompactWindow) 8.dp else 11.dp),
              verticalAlignment = Alignment.CenterVertically,
              horizontalArrangement = Arrangement.SpaceBetween
            ) {
              Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                modifier = Modifier.weight(1f)
              ) {
                Surface(
                  shape = CircleShape,
                  color = MaterialTheme.colorScheme.primary,
                  modifier = Modifier.size(if (isCompactWindow) 28.dp else 32.dp)
                ) {
                  Box(contentAlignment = Alignment.Center) {
                    Icon(
                      Icons.Outlined.SystemUpdate,
                      contentDescription = null,
                      tint = MaterialTheme.colorScheme.onPrimary,
                      modifier = Modifier.size(if (isCompactWindow) 16.dp else 18.dp)
                    )
                  }
                }
                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                  Text(
                    text = "发现新版本 ${latestUpdate.tagName}",
                    style = if (isCompactWindow) MaterialTheme.typography.labelLarge else MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onPrimaryContainer,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                  )
                  Text(
                    text = updateSummary,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.86f),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                  )
                }
              }
              Surface(
                shape = CircleShape,
                color = MaterialTheme.colorScheme.onPrimaryContainer
              ) {
                Row(
                  modifier = Modifier.padding(start = 11.dp, end = 7.dp, top = 6.dp, bottom = 6.dp),
                  verticalAlignment = Alignment.CenterVertically,
                  horizontalArrangement = Arrangement.spacedBy(2.dp)
                ) {
                  Text(
                    text = "查看",
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.primaryContainer
                  )
                  Icon(
                    Icons.AutoMirrored.Rounded.KeyboardArrowRight,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primaryContainer,
                    modifier = Modifier.size(16.dp)
                  )
                }
              }
            }
          }
        }

        // M3 Expressive Morphing Filter Chips
        LazyRow(
          contentPadding = PaddingValues(horizontal = 14.dp, vertical = 6.dp),
          horizontalArrangement = Arrangement.spacedBy(7.dp),
          modifier = Modifier.fillMaxWidth()
        ) {
          item {
            ExpressiveFilterChip("全部", state.filterMode == FilterMode.All) {
              onFilterChange(FilterMode.All)
            }
          }
          item {
            ExpressiveFilterChip("收藏", state.filterMode == FilterMode.Favorites) {
              onFilterChange(FilterMode.Favorites)
            }
          }
          item {
            ExpressiveFilterChip("最近", state.filterMode == FilterMode.Recent) {
              onFilterChange(FilterMode.Recent)
            }
          }
          item {
            ExpressiveFilterChip("动图", state.filterMode == FilterMode.Animated) {
              onFilterChange(FilterMode.Animated)
            }
          }
          item {
            ExpressiveFilterChip("未分组", state.filterMode == FilterMode.Ungrouped) {
              onFilterChange(FilterMode.Ungrouped)
            }
          }
          items(state.collections, key = { it.id }) { col ->
            ExpressiveFilterChip(
              label = "${col.emoji} ${col.name}",
              selected = state.filterMode == FilterMode.ByCollection(col.id)
            ) {
              onFilterChange(FilterMode.ByCollection(col.id))
            }
          }
          item {
            Surface(
              onClick = onOpenNewCollection,
              shape = RoundedCornerShape(10.dp),
              color = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.72f)
            ) {
              Text(
                text = "+ 分组",
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.onSecondaryContainer,
                modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp)
              )
            }
          }
        }

        val activeCollection = (state.filterMode as? FilterMode.ByCollection)?.let { f ->
          state.collections.firstOrNull { it.id == f.collectionId }
        }
        val showShareColPill = activeCollection != null && activeCollection.memeCount > 0
        val showSemanticHitPill = state.searchQuery.isNotBlank() && state.semanticExtraHitCount > 0

        if (state.settings.tapForDirectSend || state.settings.longPressDragToChat || showShareColPill || showSemanticHitPill) {
          Row(
            modifier = Modifier
              .fillMaxWidth()
              .padding(horizontal = 14.dp, vertical = 2.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically
          ) {
            if (showSemanticHitPill) {
              Surface(
                shape = CircleShape,
                color = MaterialTheme.colorScheme.tertiaryContainer
              ) {
                Text(
                  text = "✨ 视觉语义额外召回 ${state.semanticExtraHitCount} 张无字图",
                  style = MaterialTheme.typography.labelSmall,
                  fontWeight = FontWeight.SemiBold,
                  color = MaterialTheme.colorScheme.onTertiaryContainer,
                  modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                )
              }
            }
            if (activeCollection != null && activeCollection.memeCount > 0) {
              Surface(
                onClick = { if (!state.isSharingCollection) onShareCollection(activeCollection) },
                shape = CircleShape,
                color = MaterialTheme.colorScheme.primaryContainer
              ) {
                Row(
                  modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                  verticalAlignment = Alignment.CenterVertically,
                  horizontalArrangement = Arrangement.spacedBy(5.dp)
                ) {
                  if (state.isSharingCollection) {
                    CircularProgressIndicator(
                      modifier = Modifier.size(11.dp),
                      strokeWidth = 1.8.dp,
                      color = MaterialTheme.colorScheme.onPrimaryContainer
                    )
                  }
                  Text(
                    text = if (state.isSharingCollection) {
                      "正在打包…"
                    } else {
                      "📦 打包分享「${activeCollection.name}」(${activeCollection.memeCount} 张)"
                    },
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onPrimaryContainer
                  )
                }
              }
            }
            if (state.settings.tapForDirectSend) {
              Surface(
                onClick = onOpenSettings,
                shape = CircleShape,
                color = MaterialTheme.colorScheme.secondaryContainer
              ) {
                Text(
                  text = "⚡ 单击直发：${state.settings.defaultShareTarget.label}",
                  style = MaterialTheme.typography.labelSmall,
                  color = MaterialTheme.colorScheme.onSecondaryContainer,
                  modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                )
              }
            }
            if (state.settings.longPressDragToChat) {
              Surface(
                onClick = onOpenSettings,
                shape = CircleShape,
                color = MaterialTheme.colorScheme.tertiaryContainer
              ) {
                Text(
                  text = "✋ 长按可拖入微信/QQ 小窗",
                  style = MaterialTheme.typography.labelSmall,
                  color = MaterialTheme.colorScheme.onTertiaryContainer,
                  modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                )
              }
            }
          }
        }
      }

      // In compact floating-window / split-screen mode, dock search bar at the top so soft keyboard
      // never crushes the meme grid while searching and dragging into WeChat / QQ!
      if (isCompactWindow && !state.isSelectionMode && state.allMemes.isNotEmpty()) {
        GallerySearchToolbarRow(
          textFieldState = searchTextFieldState,
          sortMode = state.sortMode,
          sortMenuExpanded = sortMenuExpanded,
          compact = true,
          hideImportFab = false,
          semanticReady = state.semanticState.isReady,
          focusRequester = searchFocusRequester,
          onSortMenuExpandedChange = { sortMenuExpanded = it },
          onSortChange = onSortChange,
          onImportClick = onImportClick,
          onDismissKeyboard = {
            keyboardController?.hide()
            focusManager.clearFocus()
          },
          modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 10.dp, vertical = 4.dp)
        )
      }

      // Main Gallery Grid / States
      when {
        state.isImporting -> {
          Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            Column(
              horizontalAlignment = Alignment.CenterHorizontally,
              verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
              CircularProgressIndicator(strokeWidth = 2.6.dp, modifier = Modifier.size(32.dp))
              Text(
                text = "正在导入并计算感知哈希…",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
              )
            }
          }
        }

        state.allMemes.isEmpty() -> {
          ExpressiveEmptyState(
            bundledCount = state.bundledTestCount,
            repoCount = state.boundRepos.size,
            onImportBundledGitHub = onImportBundledGitHubClick,
            onImportFromGallery = onImportClick,
            onOpenGitHubRepos = onOpenGitHubRepos
          )
        }

        state.visibleMemes.isEmpty() -> {
          Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            Column(
              horizontalAlignment = Alignment.CenterHorizontally,
              verticalArrangement = Arrangement.spacedBy(10.dp),
              modifier = Modifier.padding(horizontal = 32.dp, vertical = 48.dp)
            ) {
              Text("没有找到匹配的表情", style = MaterialTheme.typography.titleMedium)
              Text(
                text = "试试搜角色名（如 大肥鱼 / 白龙娘 / seio）、台词或拼音首字母",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center
              )
              if (searchTextFieldState.text.isNotEmpty() || state.searchQuery.isNotEmpty() || state.filterMode != FilterMode.All) {
                FilledTonalButton(
                  onClick = {
                    searchTextFieldState.clearText()
                    onSearchQueryChange("")
                    onFilterChange(FilterMode.All)
                  },
                  shape = CircleShape
                ) { Text("重置筛选") }
              }
            }
          }
        }

        else -> {
          val gridBottomPadding = if (isCompactWindow) {
            24.dp
          } else {
            with(density) { maxOf(imeBottomPx, navBarBottomPx).toDp() } + 84.dp
          }
          LazyVerticalGrid(
            state = gridState,
            columns = GridCells.Fixed(gridColumns),
            contentPadding = PaddingValues(
              start = if (isCompactWindow) 8.dp else 10.dp,
              end = if (isCompactWindow) 8.dp else 10.dp,
              top = 6.dp,
              bottom = gridBottomPadding
            ),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
            modifier = Modifier.fillMaxSize()
          ) {
            items(
              items = state.visibleMemes,
              key = { it.id },
              contentType = { if (it.isAnimated) "gif_tile" else "img_tile" }
            ) { meme ->
              val file = remember(meme.fileName) { fileFor(meme) }
              ExpressiveGalleryTile(
                meme = meme,
                file = file,
                isSelected = meme.id in state.selectedIds,
                selectionMode = state.isSelectionMode,
                animateGifs = effectiveAnimateGridGifs,
                gridContentMode = state.settings.gridContentMode,
                enableLongPressDrag = state.settings.longPressDragToChat && !state.isSelectionMode,
                convertStaticToRealGif = state.settings.convertStaticToRealGif,
                onClick = { onMemeClick(meme) },
                onLongClick = {
                  haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                  onMemeLongClick(meme)
                }
              )
            }
          }
        }
      }
    }

    // M3 Expressive Bottom Floating Capsule Search Toolbar + Detached Squircle Import FAB (Full-Screen Mode)
    // Uses ime.union(navigationBars) so the capsule docks flush 8dp above the keyboard with zero double offset.
    if (!isCompactWindow && !state.isSelectionMode && state.allMemes.isNotEmpty()) {
      GallerySearchToolbarRow(
        textFieldState = searchTextFieldState,
        sortMode = state.sortMode,
        sortMenuExpanded = sortMenuExpanded,
        compact = false,
        hideImportFab = isImeVisible,
        semanticReady = state.semanticState.isReady,
        focusRequester = searchFocusRequester,
        onSortMenuExpandedChange = { sortMenuExpanded = it },
        onSortChange = onSortChange,
        onImportClick = onImportClick,
        onDismissKeyboard = {
          keyboardController?.hide()
          focusManager.clearFocus()
        },
        modifier = Modifier
          .align(Alignment.BottomCenter)
          .fillMaxWidth()
          .windowInsetsPadding(WindowInsets.ime.union(WindowInsets.navigationBars))
          .padding(horizontal = 14.dp, vertical = if (isImeVisible) 8.dp else 12.dp)
      )
    }
  }
}

@Composable
private fun GallerySearchToolbarRow(
  textFieldState: TextFieldState,
  sortMode: SortMode,
  sortMenuExpanded: Boolean,
  compact: Boolean,
  hideImportFab: Boolean,
  semanticReady: Boolean,
  focusRequester: FocusRequester,
  onSortMenuExpandedChange: (Boolean) -> Unit,
  onSortChange: (SortMode) -> Unit,
  onImportClick: () -> Unit,
  onDismissKeyboard: () -> Unit,
  modifier: Modifier = Modifier
) {
  val barHeight = if (compact) 42.dp else 52.dp
  Row(
    modifier = modifier,
    verticalAlignment = Alignment.CenterVertically
  ) {
    Surface(
      shape = CircleShape,
      color = MaterialTheme.colorScheme.surfaceContainerHighest,
      shadowElevation = if (compact) 1.dp else 4.dp,
      modifier = Modifier
        .weight(1f)
        .height(barHeight)
    ) {
      Row(
        modifier = Modifier
          .fillMaxSize()
          .padding(start = if (compact) 12.dp else 16.dp, end = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(if (compact) 6.dp else 8.dp)
      ) {
        Icon(
          Icons.Rounded.Search,
          contentDescription = null,
          tint = MaterialTheme.colorScheme.primary,
          modifier = Modifier.size(if (compact) 18.dp else 20.dp)
        )
        BasicTextField(
          state = textFieldState,
          lineLimits = TextFieldLineLimits.SingleLine,
          keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
          onKeyboardAction = { _ -> onDismissKeyboard() },
          textStyle = MaterialTheme.typography.bodyMedium.copy(color = MaterialTheme.colorScheme.onSurface),
          cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
          decorator = { innerTextField ->
            Box(contentAlignment = Alignment.CenterStart) {
              if (textFieldState.text.isEmpty()) {
                Text(
                  text = if (semanticReady) "搜台词、拼音或画面（如：委屈猫猫）…" else "搜拼音 / 情绪 / 台词…",
                  style = MaterialTheme.typography.bodyMedium,
                  color = MaterialTheme.colorScheme.onSurfaceVariant,
                  maxLines = 1,
                  overflow = TextOverflow.Ellipsis
                )
              }
              innerTextField()
            }
          },
          modifier = Modifier
            .weight(1f)
            .focusRequester(focusRequester)
        )
        if (textFieldState.text.isNotEmpty()) {
          IconButton(onClick = { textFieldState.clearText() }, modifier = Modifier.size(30.dp)) {
            Icon(
              Icons.Rounded.Close,
              contentDescription = "清空搜索",
              tint = MaterialTheme.colorScheme.onSurfaceVariant,
              modifier = Modifier.size(17.dp)
            )
          }
        }
        Box {
          IconButton(
            onClick = { onSortMenuExpandedChange(true) },
            modifier = Modifier.size(if (compact) 32.dp else 36.dp)
          ) {
            Icon(
              Icons.AutoMirrored.Rounded.Sort,
              contentDescription = "排序方式",
              tint = MaterialTheme.colorScheme.onSurfaceVariant,
              modifier = Modifier.size(if (compact) 18.dp else 19.dp)
            )
          }
          DropdownMenu(
            expanded = sortMenuExpanded,
            onDismissRequest = { onSortMenuExpandedChange(false) },
            containerColor = MaterialTheme.colorScheme.surfaceContainerHigh
          ) {
            SortMode.entries.forEach { mode ->
              DropdownMenuItem(
                text = {
                  Text(
                    text = if (sortMode == mode) "✓  ${mode.label}" else mode.label,
                    fontWeight = if (sortMode == mode) FontWeight.SemiBold else FontWeight.Normal,
                    color = if (sortMode == mode) {
                      MaterialTheme.colorScheme.primary
                    } else {
                      MaterialTheme.colorScheme.onSurface
                    }
                  )
                },
                onClick = {
                  onSortChange(mode)
                  onSortMenuExpandedChange(false)
                }
              )
            }
          }
        }
      }
    }

    AnimatedVisibility(
      visible = !hideImportFab,
      enter = fadeIn(tween(140)) + expandHorizontally(tween(160)),
      exit = fadeOut(tween(100)) + shrinkHorizontally(tween(140))
    ) {
      Row(verticalAlignment = Alignment.CenterVertically) {
        Spacer(Modifier.width(if (compact) 8.dp else 10.dp))
        Surface(
          onClick = onImportClick,
          shape = RoundedCornerShape(if (compact) 14.dp else 18.dp),
          color = MaterialTheme.colorScheme.primaryContainer,
          contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
          shadowElevation = if (compact) 2.dp else 6.dp,
          modifier = Modifier.size(barHeight)
        ) {
          Box(contentAlignment = Alignment.Center) {
            Icon(
              Icons.Rounded.Add,
              contentDescription = "导入表情包",
              modifier = Modifier.size(if (compact) 21.dp else 25.dp)
            )
          }
        }
      }
    }
  }
}

@Composable
private fun ExpressiveFilterChip(
  label: String,
  selected: Boolean,
  onClick: () -> Unit
) {
  val cornerRadius by animateDpAsState(
    targetValue = if (selected) 24.dp else 10.dp,
    animationSpec = spring(
      dampingRatio = Spring.DampingRatioMediumBouncy,
      stiffness = Spring.StiffnessMediumLow
    ),
    label = "ChipCornerMorph"
  )
  Surface(
    onClick = onClick,
    shape = RoundedCornerShape(cornerRadius),
    color = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surfaceContainerHigh
  ) {
    Text(
      text = label,
      style = MaterialTheme.typography.labelLarge,
      fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
      color = if (selected) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurface,
      modifier = Modifier.padding(horizontal = 13.dp, vertical = 7.dp)
    )
  }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun ExpressiveGalleryTile(
  meme: MemeItem,
  file: File,
  isSelected: Boolean,
  selectionMode: Boolean,
  animateGifs: Boolean,
  gridContentMode: GridContentMode,
  enableLongPressDrag: Boolean,
  convertStaticToRealGif: Boolean,
  onClick: () -> Unit,
  onLongClick: () -> Unit
) {
  val shape = remember { RoundedCornerShape(15.dp) }
  val containMode = gridContentMode == GridContentMode.CONTAIN
  val context = LocalContext.current
  val localView = LocalView.current
  val haptics = LocalHapticFeedback.current

  // O(1) non-blocking hit to pre-generated 256px WebP static thumbnail (~5-15 KB)
  val readyThumb = LocalThumbCache.getReadyThumb(meme.sha256)
  val playAnimated = animateGifs && meme.isAnimated

  val request = remember(file.path, readyThumb?.path, playAnimated, meme.sha256) {
    val modelFile = if (playAnimated) file else (readyThumb ?: file)
    val thumbKey = if (playAnimated) {
      MemeSender.thumbnailMemoryCacheKey(file, animateGifs = true, isAnimated = true)
    } else {
      "${meme.sha256.take(16)}_static_256"
    }
    ImageRequest.Builder(context)
      .data(modelFile)
      .memoryCacheKey(thumbKey)
      .size(if (playAnimated) 192 else 256)
      .precision(Precision.INEXACT)
      .apply {
        if (!playAnimated) {
          decoderFactory(BitmapFactoryDecoder.Factory())
        }
      }
      .build()
  }

  val interactionMod = Modifier.combinedClickable(
    onClick = onClick,
    onLongClick = {
      if (enableLongPressDrag) {
        haptics.performHapticFeedback(HapticFeedbackType.LongPress)
        val started = MemeSender.startDragMeme(
          anchorView = localView,
          context = context,
          meme = meme,
          sourceFile = file,
          convertStaticToRealGif = convertStaticToRealGif
        )
        if (!started) {
          onLongClick()
        }
      } else {
        onLongClick()
      }
    }
  )

  Box(
    modifier = Modifier
      .fillMaxWidth()
      .aspectRatio(1f)
      .clip(shape)
      .background(MaterialTheme.colorScheme.surfaceContainerLow)
      .then(
        if (isSelected) {
          Modifier.border(2.5.dp, MaterialTheme.colorScheme.primary, shape)
        } else {
          Modifier
        }
      )
      .then(interactionMod)
  ) {
    AsyncImage(
      model = request,
      contentDescription = meme.cardTitle,
      contentScale = if (containMode) ContentScale.Fit else ContentScale.Crop,
      modifier = Modifier
        .fillMaxSize()
        .padding(if (containMode) 3.dp else 0.dp)
    )

    if (selectionMode) {
      Icon(
        imageVector = Icons.Rounded.CheckCircle,
        contentDescription = null,
        tint = if (isSelected) MaterialTheme.colorScheme.primary else Color.White.copy(alpha = 0.78f),
        modifier = Modifier
          .align(Alignment.TopEnd)
          .padding(5.dp)
          .size(20.dp)
          .background(Color.Black.copy(alpha = 0.35f), CircleShape)
      )
    } else if (meme.isAnimated) {
      Surface(
        shape = CircleShape,
        color = Color.Black.copy(alpha = 0.56f),
        modifier = Modifier
          .align(Alignment.TopEnd)
          .padding(5.dp)
      ) {
        Text(
          text = meme.formatBadge.ifEmpty { "GIF" },
          fontSize = 8.5.sp,
          lineHeight = 10.sp,
          fontWeight = FontWeight.Bold,
          color = Color.White,
          modifier = Modifier.padding(horizontal = 5.dp, vertical = 2.dp)
        )
      }
    }
  }
}

@Composable
private fun ExpressiveEmptyState(
  bundledCount: Int,
  repoCount: Int,
  onImportBundledGitHub: () -> Unit,
  onImportFromGallery: () -> Unit,
  onOpenGitHubRepos: () -> Unit
) {
  Box(
    modifier = Modifier
      .fillMaxSize()
      .padding(horizontal = 24.dp),
    contentAlignment = Alignment.Center
  ) {
    Surface(
      shape = RoundedCornerShape(28.dp),
      color = MaterialTheme.colorScheme.surfaceContainerLow,
      modifier = Modifier.fillMaxWidth()
    ) {
      Column(
        modifier = Modifier
          .fillMaxWidth()
          .padding(horizontal = 22.dp, vertical = 28.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(12.dp)
      ) {
        Image(
          painter = painterResource(R.drawable.mascot_chibi),
          contentDescription = "MemeVault 看板娘小宝",
          contentScale = ContentScale.Fit,
          modifier = Modifier.size(144.dp)
        )

        Text(
          text = "欢迎来到 MemeVault",
          style = MaterialTheme.typography.titleLarge,
          color = MaterialTheme.colorScheme.onSurface
        )

        Text(
          text = "已为你绑定 $repoCount 个真实 GitHub 动漫 / AI 小人表情包仓库，并预置 $bundledCount 张真实静态图与 GIF 动图用于离线测试（非生成假图）。",
          style = MaterialTheme.typography.bodyMedium,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
          textAlign = TextAlign.Center
        )

        Spacer(Modifier.height(4.dp))

        Button(
          onClick = onImportBundledGitHub,
          shape = CircleShape,
          modifier = Modifier
            .fillMaxWidth()
            .height(50.dp)
        ) {
          Icon(Icons.Outlined.CloudDownload, contentDescription = null, modifier = Modifier.size(19.dp))
          Spacer(Modifier.width(8.dp))
          Text("导入 GitHub 动漫测试包（$bundledCount 张真实图）", fontWeight = FontWeight.SemiBold)
        }

        FilledTonalButton(
          onClick = onImportFromGallery,
          shape = CircleShape,
          modifier = Modifier
            .fillMaxWidth()
            .height(48.dp)
        ) {
          Icon(Icons.Outlined.AddPhotoAlternate, contentDescription = null, modifier = Modifier.size(19.dp))
          Spacer(Modifier.width(8.dp))
          Text("从微信 / QQ / Telegram 或相册导入", fontWeight = FontWeight.Medium)
        }

        FilledTonalButton(
          onClick = onOpenGitHubRepos,
          shape = CircleShape,
          colors = ButtonDefaults.filledTonalButtonColors(
            containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
            contentColor = MaterialTheme.colorScheme.onSurface
          ),
          modifier = Modifier
            .fillMaxWidth()
            .height(46.dp)
        ) {
          Text("查看已绑定的 GitHub 动漫仓库 & 联网拉取", fontWeight = FontWeight.Medium)
        }
      }
    }
  }
}
