package com.example.memevault.ui.main

import android.content.Intent
import android.net.Uri
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.automirrored.rounded.OpenInNew
import androidx.compose.material.icons.outlined.CloudDownload
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.FolderZip
import androidx.compose.material.icons.outlined.GridView
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.RadioButtonUnchecked
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil3.compose.AsyncImage
import coil3.decode.BitmapFactoryDecoder
import coil3.request.ImageRequest
import com.example.memevault.data.BoundGitHubRepo
import com.example.memevault.data.PackDetailState
import com.example.memevault.data.RegistrySyncState
import com.example.memevault.data.RemotePackSticker
import com.example.memevault.data.RepoSyncProgress
import com.example.memevault.engine.GitHubMemePackSource
import java.io.File
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch

@Composable
fun MemePlazaScreen(
  repos: List<BoundGitHubRepo>,
  importedCountByRepoId: Map<String, Int>,
  newPackIds: Set<String> = emptySet(),
  registryState: RegistrySyncState,
  syncProgress: RepoSyncProgress,
  isImporting: Boolean,
  bundledTotal: Int,
  onRefreshRegistry: () -> Unit,
  onOpenPackDetail: (BoundGitHubRepo) -> Unit,
  onImportAllBundled: () -> Unit,
  onQuickImportPack: (BoundGitHubRepo) -> Unit,
  onCancelSync: () -> Unit,
  onOpenBindDialog: () -> Unit,
  onUnbindCustomRepo: (String) -> Unit,
  onBack: () -> Unit
) {
  val context = LocalContext.current
  var searchQuery by remember { mutableStateOf("") }
  var selectedTag by remember { mutableStateOf("全部") }

  // Background 3-node jsDelivr CDN race once per session so both thumb zips and images pick fastest edge!
  LaunchedEffect(Unit) {
    GitHubMemePackSource.warmBestCdnHost()
  }

  val availableTags = remember(repos, importedCountByRepoId, newPackIds) {
    val dynamicTags = repos.flatMap { it.tags }.distinct().filterNot { it == "自定义" }
    buildList {
      add("全部")
      if (newPackIds.isNotEmpty()) add("上新")
      if (repos.any { it.isFeatured }) add("精选")
      if (importedCountByRepoId.values.any { it > 0 }) add("已收")
      addAll(dynamicTags)
      if (repos.any { it.isCustom }) add("自定义")
    }.distinct()
  }

  val filteredRepos = remember(repos, searchQuery, selectedTag, importedCountByRepoId, newPackIds) {
    val q = searchQuery.trim().lowercase()
    repos.filter { repo ->
      val tagOk = when (selectedTag) {
        "全部" -> true
        "上新" -> repo.id in newPackIds
        "精选" -> repo.isFeatured
        "已收" -> (importedCountByRepoId[repo.id] ?: 0) > 0
        "自定义" -> repo.isCustom
        else -> selectedTag in repo.tags || repo.styleTag.contains(selectedTag, ignoreCase = true)
      }
      val queryOk = if (q.isEmpty()) {
        true
      } else {
        repo.title.lowercase().contains(q) ||
          repo.description.lowercase().contains(q) ||
          repo.author.lowercase().contains(q) ||
          repo.repoSlug.lowercase().contains(q) ||
          repo.tags.any { it.lowercase().contains(q) }
      }
      tagOk && queryOk
    }.sortedByDescending { it.id in newPackIds }
  }

  fun openExternalUrl(url: String) {
    runCatching {
      context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
    }
  }

  Box(
    modifier = Modifier
      .fillMaxSize()
      .background(MaterialTheme.colorScheme.background)
      .statusBarsPadding()
      .navigationBarsPadding()
  ) {
    Column(modifier = Modifier.fillMaxSize()) {
      // 1. Compact Top Bar (~54dp)
      Row(
        modifier = Modifier
          .fillMaxWidth()
          .padding(start = 4.dp, end = 10.dp, top = 6.dp, bottom = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
      ) {
        Row(
          verticalAlignment = Alignment.CenterVertically,
          modifier = Modifier.weight(1f)
        ) {
          IconButton(onClick = onBack) {
            Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = "返回")
          }
          Column {
            Text("表情包广场", style = MaterialTheme.typography.titleLarge)
            Text(
              text = if (registryState.isLoading) "同步云端索引中…" else "${registryState.sourceLabel} · ${repos.size} 套",
              style = MaterialTheme.typography.labelSmall,
              color = MaterialTheme.colorScheme.onSurfaceVariant
            )
          }
        }
        Row(
          verticalAlignment = Alignment.CenterVertically,
          horizontalArrangement = Arrangement.spacedBy(2.dp)
        ) {
          IconButton(
            onClick = onRefreshRegistry,
            enabled = !registryState.isLoading
          ) {
            if (registryState.isLoading) {
              CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
            } else {
              Icon(Icons.Rounded.Refresh, contentDescription = "刷新云端广场")
            }
          }
          IconButton(onClick = { openExternalUrl(GitHubMemePackSource.SUBMIT_PACK_ISSUE_URL) }) {
            Icon(Icons.AutoMirrored.Rounded.OpenInNew, contentDescription = "投稿表情包", modifier = Modifier.size(20.dp))
          }
          FilledTonalButton(
            onClick = onOpenBindDialog,
            shape = CircleShape,
            contentPadding = PaddingValues(horizontal = 11.dp, vertical = 5.dp),
            modifier = Modifier.height(34.dp)
          ) {
            Icon(Icons.Rounded.Add, contentDescription = null, modifier = Modifier.size(15.dp))
            Spacer(Modifier.width(3.dp))
            Text("仓库", style = MaterialTheme.typography.labelMedium)
          }
        }
      }

      // 2. Sticky Search Capsule + Filter Chips (always pinned while browsing!)
      Column(
        modifier = Modifier
          .fillMaxWidth()
          .background(MaterialTheme.colorScheme.background)
          .padding(horizontal = 14.dp, vertical = 6.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
      ) {
        Surface(
          shape = CircleShape,
          color = MaterialTheme.colorScheme.surfaceContainerHigh,
          modifier = Modifier
            .fillMaxWidth()
            .height(40.dp)
        ) {
          Row(
            modifier = Modifier
              .fillMaxSize()
              .padding(horizontal = 13.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
          ) {
            Icon(
              Icons.Rounded.Search,
              contentDescription = null,
              tint = MaterialTheme.colorScheme.onSurfaceVariant,
              modifier = Modifier.size(18.dp)
            )
            Box(modifier = Modifier.weight(1f)) {
              if (searchQuery.isEmpty()) {
                Text(
                  text = "搜表情包、角色、画师或标签…",
                  style = MaterialTheme.typography.bodyMedium,
                  color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.72f),
                  maxLines = 1,
                  overflow = TextOverflow.Ellipsis
                )
              }
              BasicTextField(
                value = searchQuery,
                onValueChange = { searchQuery = it },
                singleLine = true,
                textStyle = MaterialTheme.typography.bodyMedium.copy(color = MaterialTheme.colorScheme.onSurface),
                cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                modifier = Modifier.fillMaxWidth()
              )
            }
            if (searchQuery.isNotEmpty()) {
              IconButton(onClick = { searchQuery = "" }, modifier = Modifier.size(26.dp)) {
                Icon(Icons.Rounded.Close, contentDescription = "清除搜索", modifier = Modifier.size(15.dp))
              }
            }
          }
        }

        LazyRow(horizontalArrangement = Arrangement.spacedBy(7.dp)) {
          items(availableTags, key = { it }) { tag ->
            val active = selectedTag == tag
            Surface(
              onClick = { selectedTag = tag },
              shape = CircleShape,
              color = if (active) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceContainerLow
            ) {
              Text(
                text = tag,
                style = MaterialTheme.typography.labelMedium,
                fontWeight = if (active) FontWeight.SemiBold else FontWeight.Normal,
                color = if (active) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp)
              )
            }
          }
        }
      }

      // 3. Compact Store Pack List (2.5-3 cards visible on first viewport!)
      LazyColumn(
        modifier = Modifier
          .weight(1f)
          .fillMaxWidth(),
        contentPadding = PaddingValues(
          start = 14.dp,
          end = 14.dp,
          top = 6.dp,
          bottom = if (syncProgress.isRunning) 80.dp else 18.dp
        ),
        verticalArrangement = Arrangement.spacedBy(11.dp)
      ) {
        if (filteredRepos.isEmpty()) {
          item {
            Surface(
              shape = RoundedCornerShape(22.dp),
              color = MaterialTheme.colorScheme.surfaceContainerLow,
              modifier = Modifier.fillMaxWidth()
            ) {
              Column(
                modifier = Modifier
                  .fillMaxWidth()
                  .padding(vertical = 36.dp, horizontal = 20.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(6.dp)
              ) {
                Text("没有找到匹配的表情包", style = MaterialTheme.typography.titleSmall)
                Text(
                  text = "试试清空搜索词，或点右上角「+ 仓库」接入任意公开 GitHub 表情仓",
                  style = MaterialTheme.typography.bodySmall,
                  color = MaterialTheme.colorScheme.onSurfaceVariant
                )
              }
            }
          }
        } else {
          items(filteredRepos, key = { it.id }) { repo ->
            val importedCount = importedCountByRepoId[repo.id] ?: 0
            val isThisSyncing = syncProgress.isRunning && syncProgress.repoId == repo.id

            CompactPlazaPackCard(
              repo = repo,
              importedCount = importedCount,
              isNewPack = repo.id in newPackIds,
              isThisSyncing = isThisSyncing,
              syncProgress = syncProgress,
              isAnyBusy = isImporting || syncProgress.isRunning,
              onOpenDetail = { onOpenPackDetail(repo) },
              onQuickImport = { onQuickImportPack(repo) },
              onCancelSync = onCancelSync,
              onUnbindCustom = { onUnbindCustomRepo(repo.id) }
            )
          }
        }

        // Compact Footer: Offline Quick-Try + Community Submission & Copyright Takedown
        item {
          Surface(
            shape = RoundedCornerShape(20.dp),
            color = MaterialTheme.colorScheme.surfaceContainerLow,
            modifier = Modifier
              .fillMaxWidth()
              .padding(top = 4.dp)
          ) {
            Column(
              modifier = Modifier.padding(14.dp),
              verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
              if (bundledTotal > 0) {
                Row(
                  modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(14.dp))
                    .background(MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.55f))
                    .clickable(enabled = !isImporting && !syncProgress.isRunning, onClick = onImportAllBundled)
                    .padding(horizontal = 12.dp, vertical = 10.dp),
                  verticalAlignment = Alignment.CenterVertically,
                  horizontalArrangement = Arrangement.SpaceBetween
                ) {
                  Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.weight(1f)
                  ) {
                    Icon(
                      Icons.Outlined.FolderZip,
                      contentDescription = null,
                      tint = MaterialTheme.colorScheme.primary,
                      modifier = Modifier.size(18.dp)
                    )
                    Text(
                      text = "离线体验包 · 一键秒导预置 $bundledTotal 张",
                      style = MaterialTheme.typography.labelLarge,
                      color = MaterialTheme.colorScheme.onPrimaryContainer
                    )
                  }
                  Icon(
                    Icons.AutoMirrored.Rounded.KeyboardArrowRight,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onPrimaryContainer,
                    modifier = Modifier.size(18.dp)
                  )
                }
              }

              Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
              ) {
                Text(
                  text = "支持单图最高 25 MB · 欢迎社区投稿",
                  style = MaterialTheme.typography.labelSmall,
                  color = MaterialTheme.colorScheme.onSurfaceVariant,
                  modifier = Modifier.weight(1f)
                )
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                  TextButton(
                    onClick = { openExternalUrl(GitHubMemePackSource.SUBMIT_PACK_ISSUE_URL) },
                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp)
                  ) {
                    Text("去投稿", style = MaterialTheme.typography.labelMedium)
                  }
                  TextButton(
                    onClick = { openExternalUrl(GitHubMemePackSource.TAKEDOWN_ISSUE_URL) },
                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp)
                  ) {
                    Text("版权反馈", style = MaterialTheme.typography.labelMedium)
                  }
                }
              }
            }
          }
        }
      }
    }

    // Floating Bottom Sync Bar (always visible in thumb zone even when scrolled away!)
    if (syncProgress.isRunning) {
      FloatingSyncProgressBar(
        syncProgress = syncProgress,
        onCancel = onCancelSync,
        modifier = Modifier
          .align(Alignment.BottomCenter)
          .padding(horizontal = 14.dp, vertical = 10.dp)
      )
    }
  }
}

@Composable
private fun CompactPlazaPackCard(
  repo: BoundGitHubRepo,
  importedCount: Int,
  isNewPack: Boolean,
  isThisSyncing: Boolean,
  syncProgress: RepoSyncProgress,
  isAnyBusy: Boolean,
  onOpenDetail: () -> Unit,
  onQuickImport: () -> Unit,
  onCancelSync: () -> Unit,
  onUnbindCustom: () -> Unit
) {
  Surface(
    onClick = onOpenDetail,
    shape = RoundedCornerShape(22.dp),
    color = MaterialTheme.colorScheme.surfaceContainerLow,
    modifier = Modifier.fillMaxWidth()
  ) {
    Column(
      modifier = Modifier.padding(13.dp),
      verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
      // Compact Header Row: Emoji + Title + Clean Human Subtitle + Collected/Featured Badge
      Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp)
      ) {
        Surface(
          shape = RoundedCornerShape(13.dp),
          color = MaterialTheme.colorScheme.surfaceContainerHigh,
          modifier = Modifier.size(38.dp)
        ) {
          Box(contentAlignment = Alignment.Center) {
            Text(repo.emoji, style = MaterialTheme.typography.titleMedium)
          }
        }

        Column(modifier = Modifier.weight(1f)) {
          Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp)
          ) {
            Text(
              text = repo.title,
              style = MaterialTheme.typography.titleSmall,
              fontWeight = FontWeight.SemiBold,
              maxLines = 1,
              overflow = TextOverflow.Ellipsis,
              modifier = Modifier.weight(1f, fill = false)
            )
            if (isNewPack) {
              Surface(
                shape = CircleShape,
                color = MaterialTheme.colorScheme.errorContainer
              ) {
                Text(
                  text = "NEW",
                  style = MaterialTheme.typography.labelSmall,
                  fontWeight = FontWeight.Bold,
                  color = MaterialTheme.colorScheme.onErrorContainer,
                  modifier = Modifier.padding(horizontal = 6.dp, vertical = 1.dp)
                )
              }
            }
          }
          val metaParts = buildList {
            if (repo.approxCount > 0) add("共 ${repo.approxCount} 张")
            else if (repo.bundledCount > 0) add("内置 ${repo.bundledCount} 张")
            val topTags = repo.tags.filterNot { it == "自定义" }.take(2)
            if (topTags.isNotEmpty()) addAll(topTags)
            else if (repo.isCustom) add(repo.repoSlug)
          }
          Text(
            text = metaParts.joinToString(" · ").ifBlank { repo.styleTag },
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
          )
        }

        when {
          importedCount > 0 -> {
            Surface(
              shape = CircleShape,
              color = MaterialTheme.colorScheme.primaryContainer
            ) {
              Text(
                text = "已收 $importedCount 张",
                style = MaterialTheme.typography.labelSmall,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onPrimaryContainer,
                modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
              )
            }
          }
          repo.isFeatured -> {
            Surface(
              shape = CircleShape,
              color = MaterialTheme.colorScheme.tertiaryContainer
            ) {
              Text(
                text = "精选",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onTertiaryContainer,
                modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
              )
            }
          }
          else -> {
            Icon(
              Icons.AutoMirrored.Rounded.KeyboardArrowRight,
              contentDescription = "进入挑图",
              tint = MaterialTheme.colorScheme.onSurfaceVariant,
              modifier = Modifier.size(18.dp)
            )
          }
        }

        if (repo.isCustom) {
          IconButton(onClick = onUnbindCustom, modifier = Modifier.size(28.dp)) {
            Icon(
              Icons.Outlined.DeleteOutline,
              contentDescription = "移除自定义仓库",
              tint = MaterialTheme.colorScheme.error,
              modifier = Modifier.size(17.dp)
            )
          }
        }
      }

      // Generous 4-Thumbnail Preview Strip (tap anywhere -> Pack Detail Browser!)
      if (repo.bundledPreviewAssets.isNotEmpty() || repo.previewPaths.isNotEmpty()) {
        PlazaPreviewStrip(repo = repo)
      }

      // Clean Unified Action Row: 「浏览挑图」 + 「一键收整包」 (inline progress when downloading)
      Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically
      ) {
        FilledTonalButton(
          onClick = onOpenDetail,
          shape = CircleShape,
          colors = ButtonDefaults.filledTonalButtonColors(
            containerColor = MaterialTheme.colorScheme.surfaceContainerHighest,
            contentColor = MaterialTheme.colorScheme.onSurface
          ),
          contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
          modifier = Modifier
            .weight(1f)
            .height(38.dp)
        ) {
          Icon(Icons.Outlined.GridView, contentDescription = null, modifier = Modifier.size(15.dp))
          Spacer(Modifier.width(5.dp))
          Text("浏览挑图", style = MaterialTheme.typography.labelLarge)
        }

        if (isThisSyncing) {
          FilledTonalButton(
            onClick = onCancelSync,
            shape = CircleShape,
            colors = ButtonDefaults.filledTonalButtonColors(
              containerColor = MaterialTheme.colorScheme.secondaryContainer,
              contentColor = MaterialTheme.colorScheme.onSecondaryContainer
            ),
            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
            modifier = Modifier
              .weight(1.05f)
              .height(38.dp)
          ) {
            val label = if (syncProgress.total > 0) {
              "导入中 ${syncProgress.completed}/${syncProgress.total} · 取消"
            } else {
              "读取目录… · 取消"
            }
            Text(label, style = MaterialTheme.typography.labelMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
          }
        } else {
          val isFullyCollected = repo.approxCount > 0 && importedCount >= repo.approxCount
          FilledTonalButton(
            onClick = onQuickImport,
            enabled = !isAnyBusy,
            shape = CircleShape,
            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
            modifier = Modifier
              .weight(1.05f)
              .height(38.dp)
          ) {
            Icon(Icons.Outlined.CloudDownload, contentDescription = null, modifier = Modifier.size(15.dp))
            Spacer(Modifier.width(5.dp))
            Text(
              text = when {
                isFullyCollected -> "检查更新"
                importedCount > 0 -> "续收剩余"
                else -> "一键收整包"
              },
              style = MaterialTheme.typography.labelLarge
            )
          }
        }
      }

      if (isThisSyncing) {
        if (syncProgress.total > 0) {
          LinearProgressIndicator(
            progress = { syncProgress.completed.toFloat() / syncProgress.total.coerceAtLeast(1) },
            modifier = Modifier
              .fillMaxWidth()
              .clip(CircleShape)
          )
        } else {
          LinearProgressIndicator(
            modifier = Modifier
              .fillMaxWidth()
              .clip(CircleShape)
          )
        }
      }
    }
  }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun PackDetailScreen(
  repo: BoundGitHubRepo,
  detailState: PackDetailState,
  importedRemoteKeys: Set<String>,
  syncProgress: RepoSyncProgress,
  isImporting: Boolean,
  onRefresh: () -> Unit,
  onImportSelected: (List<RemotePackSticker>) -> Unit,
  onCancelSync: () -> Unit,
  onUnbindCustomRepo: (String) -> Unit,
  onBack: () -> Unit
) {
  val context = LocalContext.current
  val haptics = LocalHapticFeedback.current
  val gridState = rememberLazyGridState()
  var selectedKeys by remember(repo.id) { mutableStateOf(emptySet<String>()) }
  var activeCategory by remember(repo.id) { mutableStateOf("全部") }
  var previewSticker by remember { mutableStateOf<RemotePackSticker?>(null) }

  // Avoid firing remote thumbnail downloads for skipped items during a fast fling;
  // already-cached thumbnails still display instantaneously while scrolling!
  var scrollSettled by remember { mutableStateOf(true) }
  LaunchedEffect(gridState) {
    snapshotFlow { gridState.isScrollInProgress }
      .distinctUntilChanged()
      .collectLatest { scrolling ->
        if (scrolling) {
          scrollSettled = false
        } else {
          delay(70L)
          scrollSettled = true
        }
      }
  }

  // Plan B: Single-request pre-built WebP thumb-pack hydration (downloads ~300KB-1.2MB zip once -> all 200+ thumbs 0ms local!)
  var thumbRevision by remember(repo.id) { mutableIntStateOf(0) }
  var isHydratingBundle by remember(repo.id) { mutableStateOf(false) }
  val stickers = detailState.stickers

  LaunchedEffect(repo.id, stickers.size) {
    if (stickers.isEmpty()) return@LaunchedEffect
    // 1) Instant disk index hydration (~1ms)
    val localHits = GitHubMemePackSource.warmThumbIndexForStickers(context, stickers)
    if (localHits > 0) thumbRevision++

    // 2) For official registry packs not yet cached on disk, pull the 1-shot pre-built thumb zip over HTTP/2 CDN
    if (repo.isFromRegistry && !repo.isCustom && !GitHubMemePackSource.isPackThumbBundleReady(context, repo.id)) {
      isHydratingBundle = true
      try {
        val unpacked = GitHubMemePackSource.ensurePackThumbBundle(context, repo, stickers)
        if (unpacked > 0) thumbRevision++
      } finally {
        isHydratingBundle = false
      }
    }
  }

  val importedCount = remember(stickers, importedRemoteKeys) {
    stickers.count { it.remoteKey in importedRemoteKeys }
  }
  val unimportedStickers = remember(stickers, importedRemoteKeys) {
    stickers.filterNot { it.remoteKey in importedRemoteKeys }
  }

  val categoryChips = remember(stickers, importedCount) {
    val subCats = stickers.map { it.category }.filter { it.isNotBlank() }.distinct()
    val hasAnimated = stickers.any { it.isAnimated }
    val hasStatic = stickers.any { !it.isAnimated }
    buildList {
      add("全部")
      if (importedCount > 0 && importedCount < stickers.size) add("未入库")
      if (hasAnimated && hasStatic) add("仅动图")
      addAll(subCats)
    }
  }

  val visibleStickers = remember(stickers, activeCategory, importedRemoteKeys) {
    when (activeCategory) {
      "全部" -> stickers
      "未入库" -> stickers.filterNot { it.remoteKey in importedRemoteKeys }
      "仅动图" -> stickers.filter { it.isAnimated }
      else -> stickers.filter { it.category == activeCategory }
    }
  }

  // Plan A Lookahead Prefetch: when browsing custom repos (or fallback), silently warm next 12 tiles below viewport
  LaunchedEffect(gridState, visibleStickers, isHydratingBundle, scrollSettled) {
    if (!scrollSettled || isHydratingBundle || visibleStickers.isEmpty()) return@LaunchedEffect
    snapshotFlow { gridState.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: 0 }
      .distinctUntilChanged()
      .collectLatest { lastVisibleIdx ->
        // Account for 1 full-width header item at index 0
        val stickerTailIdx = (lastVisibleIdx - 1).coerceAtLeast(0)
        val ahead = visibleStickers.drop(stickerTailIdx + 1).take(12)
        ahead.forEach { st ->
          if (st.bundledAssetPath == null && GitHubMemePackSource.getReadyThumb(st.remoteKey) == null) {
            launch { GitHubMemePackSource.resolveStickerThumbFile(context, st) }
          }
        }
      }
  }

  val isThisSyncing = syncProgress.isRunning && syncProgress.repoId == repo.id
  val selectedStickers = remember(stickers, selectedKeys) {
    stickers.filter { it.remoteKey in selectedKeys }
  }

  fun openExternalUrl(url: String) {
    runCatching {
      context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
    }
  }

  Column(
    modifier = Modifier
      .fillMaxSize()
      .background(MaterialTheme.colorScheme.background)
      .statusBarsPadding()
      .navigationBarsPadding()
  ) {
    // 1. Top Bar
    Row(
      modifier = Modifier
        .fillMaxWidth()
        .padding(start = 4.dp, end = 10.dp, top = 6.dp, bottom = 4.dp),
      verticalAlignment = Alignment.CenterVertically,
      horizontalArrangement = Arrangement.SpaceBetween
    ) {
      Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier.weight(1f)
      ) {
        IconButton(onClick = onBack) {
          Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = "返回广场")
        }
        Column(modifier = Modifier.weight(1f)) {
          Text(
            text = "${repo.emoji} ${repo.title}",
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
          )
          Text(
            text = when {
              detailState.isLoading -> "正在读取全部表情目录…"
              stickers.isNotEmpty() -> buildString {
                append("共 ${stickers.size} 张")
                if (importedCount > 0) append(" · 已入库 $importedCount 张")
                if (detailState.sourceLabel.isNotBlank()) append(" · ${detailState.sourceLabel}")
              }
              else -> repo.repoSlug
            },
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
          )
        }
      }

      Row(verticalAlignment = Alignment.CenterVertically) {
        IconButton(onClick = onRefresh, enabled = !detailState.isLoading) {
          Icon(Icons.Rounded.Refresh, contentDescription = "刷新表情目录")
        }
        if (visibleStickers.isNotEmpty()) {
          val unimportedVisible = visibleStickers.filterNot { it.remoteKey in importedRemoteKeys }
          val targetPool = unimportedVisible.ifEmpty { visibleStickers }
          val allTargetSelected = targetPool.isNotEmpty() && targetPool.all { it.remoteKey in selectedKeys }
          FilledTonalButton(
            onClick = {
              selectedKeys = if (allTargetSelected) {
                selectedKeys - targetPool.map { it.remoteKey }.toSet()
              } else {
                selectedKeys + targetPool.map { it.remoteKey }
              }
            },
            shape = CircleShape,
            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
            modifier = Modifier.height(34.dp)
          ) {
            Text(
              text = if (allTargetSelected) "取消全选" else "全选未收",
              style = MaterialTheme.typography.labelMedium
            )
          }
        }
      }
    }

    // 2. Sticky Category / Format Filter Chips
    if (categoryChips.size > 1) {
      LazyRow(
        modifier = Modifier
          .fillMaxWidth()
          .padding(horizontal = 14.dp, vertical = 6.dp),
        horizontalArrangement = Arrangement.spacedBy(7.dp)
      ) {
        items(categoryChips, key = { it }) { cat ->
          val active = activeCategory == cat
          val count = when (cat) {
            "全部" -> stickers.size
            "未入库" -> unimportedStickers.size
            "仅动图" -> stickers.count { it.isAnimated }
            else -> stickers.count { it.category == cat }
          }
          Surface(
            onClick = { activeCategory = cat },
            shape = CircleShape,
            color = if (active) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceContainerLow
          ) {
            Text(
              text = "$cat ($count)",
              style = MaterialTheme.typography.labelMedium,
              fontWeight = if (active) FontWeight.SemiBold else FontWeight.Normal,
              color = if (active) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurfaceVariant,
              modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp)
            )
          }
        }
      }
    }

    // 3. Main Browsable Sticker Grid
    when {
      detailState.isLoading && stickers.isEmpty() -> {
        Box(
          modifier = Modifier
            .weight(1f)
            .fillMaxWidth(),
          contentAlignment = Alignment.Center
        ) {
          Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(12.dp)
          ) {
            CircularProgressIndicator()
            Text("正在加载表情包目录…", style = MaterialTheme.typography.bodyMedium)
            Text(
              text = "优先通过 jsDelivr / GitHub 递归接口一次拉取全量列表",
              style = MaterialTheme.typography.labelSmall,
              color = MaterialTheme.colorScheme.onSurfaceVariant
            )
          }
        }
      }

      detailState.errorMessage != null && stickers.isEmpty() -> {
        Box(
          modifier = Modifier
            .weight(1f)
            .fillMaxWidth()
            .padding(24.dp),
          contentAlignment = Alignment.Center
        ) {
          Surface(
            shape = RoundedCornerShape(22.dp),
            color = MaterialTheme.colorScheme.surfaceContainerLow,
            modifier = Modifier.fillMaxWidth()
          ) {
            Column(
              modifier = Modifier.padding(22.dp),
              horizontalAlignment = Alignment.CenterHorizontally,
              verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
              Text("目录加载失败", style = MaterialTheme.typography.titleMedium)
              Text(
                text = detailState.errorMessage,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
              )
              Button(onClick = onRefresh, shape = CircleShape) {
                Text("重试加载")
              }
            }
          }
        }
      }

      else -> {
        LazyVerticalGrid(
          state = gridState,
          columns = GridCells.Fixed(4),
          modifier = Modifier
            .weight(1f)
            .fillMaxWidth(),
          contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
          horizontalArrangement = Arrangement.spacedBy(8.dp),
          verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
          // Compact Pack Info Header (description, author, license, GitHub link — neatly tucked here!)
          item(span = { GridItemSpan(maxLineSpan) }) {
            Surface(
              shape = RoundedCornerShape(18.dp),
              color = MaterialTheme.colorScheme.surfaceContainerLow,
              modifier = Modifier
                .fillMaxWidth()
                .padding(bottom = 4.dp)
            ) {
              Column(
                modifier = Modifier.padding(horizontal = 13.dp, vertical = 11.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
              ) {
                if (repo.description.isNotBlank()) {
                  Text(
                    text = repo.description,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurface
                  )
                }
                Text(
                  text = buildString {
                    if (repo.author.isNotBlank()) append("作者：${repo.author} · ")
                    append("协议：${repo.license}")
                  },
                  style = MaterialTheme.typography.labelSmall,
                  color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Row(
                  modifier = Modifier.fillMaxWidth(),
                  verticalAlignment = Alignment.CenterVertically,
                  horizontalArrangement = Arrangement.SpaceBetween
                ) {
                  Text(
                    text = if (isHydratingBundle) {
                      "⚡ 正在一次拉取整包高速缩略图…"
                    } else {
                      "点选勾挑 · 长按看高清大图与动效"
                    },
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.primary
                  )
                  Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Surface(
                      onClick = { openExternalUrl(repo.htmlUrl) },
                      shape = CircleShape,
                      color = MaterialTheme.colorScheme.surfaceContainerHigh
                    ) {
                      Row(
                        modifier = Modifier.padding(horizontal = 9.dp, vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(3.dp)
                      ) {
                        Text("GitHub 原仓", style = MaterialTheme.typography.labelSmall)
                        Icon(Icons.AutoMirrored.Rounded.OpenInNew, contentDescription = null, modifier = Modifier.size(12.dp))
                      }
                    }
                    if (repo.isCustom) {
                      Surface(
                        onClick = {
                          onUnbindCustomRepo(repo.id)
                          onBack()
                        },
                        shape = CircleShape,
                        color = MaterialTheme.colorScheme.errorContainer
                      ) {
                        Text(
                          text = "移除",
                          style = MaterialTheme.typography.labelSmall,
                          color = MaterialTheme.colorScheme.onErrorContainer,
                          modifier = Modifier.padding(horizontal = 9.dp, vertical = 4.dp)
                        )
                      }
                    }
                  }
                }
              }
            }
          }

          items(visibleStickers, key = { it.remoteKey }) { sticker ->
            val isSelected = sticker.remoteKey in selectedKeys
            val isImported = sticker.remoteKey in importedRemoteKeys
            PackStickerTile(
              sticker = sticker,
              thumbRevision = thumbRevision,
              allowPerTileFetch = scrollSettled && !isHydratingBundle,
              isSelected = isSelected,
              isImported = isImported,
              onToggleSelect = {
                selectedKeys = if (isSelected) selectedKeys - sticker.remoteKey else selectedKeys + sticker.remoteKey
              },
              onLongPressPreview = {
                haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                previewSticker = sticker
              }
            )
          }
        }
      }
    }

    // 4. Sticky One-Thumb Bottom Action Bar
    Surface(
      color = MaterialTheme.colorScheme.surfaceContainerLow,
      tonalElevation = 2.dp,
      modifier = Modifier.fillMaxWidth()
    ) {
      Column(
        modifier = Modifier
          .fillMaxWidth()
          .padding(horizontal = 14.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
      ) {
        if (isThisSyncing) {
          Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
          ) {
            Text(
              text = if (syncProgress.total > 0) {
                "正在收入宝库：${syncProgress.completed} / ${syncProgress.total}"
              } else {
                "正在准备下载…"
              },
              style = MaterialTheme.typography.labelLarge,
              color = MaterialTheme.colorScheme.primary
            )
            TextButton(onClick = onCancelSync) {
              Text("取消")
            }
          }
          if (syncProgress.total > 0) {
            LinearProgressIndicator(
              progress = { syncProgress.completed.toFloat() / syncProgress.total.coerceAtLeast(1) },
              modifier = Modifier
                .fillMaxWidth()
                .clip(CircleShape)
            )
          } else {
            LinearProgressIndicator(
              modifier = Modifier
                .fillMaxWidth()
                .clip(CircleShape)
            )
          }
        } else if (selectedStickers.isNotEmpty()) {
          Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically
          ) {
            TextButton(onClick = { selectedKeys = emptySet() }) {
              Text("清空")
            }
            Button(
              onClick = {
                val chosen = selectedStickers
                selectedKeys = emptySet()
                onImportSelected(chosen)
              },
              enabled = !isImporting && !syncProgress.isRunning,
              shape = CircleShape,
              modifier = Modifier
                .weight(1f)
                .height(44.dp)
            ) {
              Icon(Icons.Outlined.CloudDownload, contentDescription = null, modifier = Modifier.size(18.dp))
              Spacer(Modifier.width(6.dp))
              Text("导入已选的 ${selectedStickers.size} 张", fontWeight = FontWeight.SemiBold)
            }
          }
        } else {
          Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically
          ) {
            FilledTonalButton(
              onClick = {
                val pool = visibleStickers.filterNot { it.remoteKey in importedRemoteKeys }.ifEmpty { visibleStickers }
                selectedKeys = pool.map { it.remoteKey }.toSet()
              },
              enabled = visibleStickers.isNotEmpty(),
              shape = CircleShape,
              modifier = Modifier
                .weight(0.9f)
                .height(44.dp)
            ) {
              Text("勾选当前 (${visibleStickers.size})", style = MaterialTheme.typography.labelLarge)
            }
            Button(
              onClick = {
                val targets = unimportedStickers.ifEmpty { stickers }
                onImportSelected(targets)
              },
              enabled = stickers.isNotEmpty() && !isImporting && !syncProgress.isRunning,
              shape = CircleShape,
              modifier = Modifier
                .weight(1.2f)
                .height(44.dp)
            ) {
              Icon(Icons.Outlined.CloudDownload, contentDescription = null, modifier = Modifier.size(18.dp))
              Spacer(Modifier.width(5.dp))
              Text(
                text = if (unimportedStickers.isEmpty() && stickers.isNotEmpty()) {
                  "已全部入库 (${stickers.size})"
                } else {
                  "收整包未入库 (${unimportedStickers.size})"
                },
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
              )
            }
          }
        }
      }
    }
  }

  // Full-Size Preview Dialog on Long-Press (plays full GIF animation + shows size + 1-tap import!)
  previewSticker?.let { target ->
    StickerZoomPreviewDialog(
      sticker = target,
      isImported = target.remoteKey in importedRemoteKeys,
      onImportSingle = {
        previewSticker = null
        onImportSelected(listOf(target))
      },
      onDismiss = { previewSticker = null }
    )
  }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun PackStickerTile(
  sticker: RemotePackSticker,
  thumbRevision: Int,
  allowPerTileFetch: Boolean,
  isSelected: Boolean,
  isImported: Boolean,
  onToggleSelect: () -> Unit,
  onLongPressPreview: () -> Unit
) {
  val context = LocalContext.current
  val readyThumb = remember(sticker.remoteKey, thumbRevision) {
    GitHubMemePackSource.getReadyThumb(sticker.remoteKey)
  }
  val cachedFile by produceState<File?>(
    initialValue = readyThumb,
    sticker.remoteKey,
    thumbRevision,
    allowPerTileFetch
  ) {
    val latest = GitHubMemePackSource.getReadyThumb(sticker.remoteKey)
    if (latest != null) {
      value = latest
      return@produceState
    }
    if (sticker.bundledAssetPath != null) return@produceState
    if (allowPerTileFetch) {
      value = GitHubMemePackSource.resolveStickerThumbFile(context, sticker)
    }
  }

  val modelData: Any? = sticker.bundledAssetPath?.let { "file:///android_asset/$it" } ?: cachedFile
  val shimmerAlpha = if (modelData == null) {
    val transition = rememberInfiniteTransition(label = "TileShimmer")
    transition.animateFloat(
      initialValue = 0.45f,
      targetValue = 0.92f,
      animationSpec = infiniteRepeatable(tween(700), RepeatMode.Reverse),
      label = "TileShimmerAlpha"
    ).value
  } else {
    1f
  }

  Box(
    modifier = Modifier
      .fillMaxWidth()
      .aspectRatio(1f)
      .clip(RoundedCornerShape(14.dp))
      .background(MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = shimmerAlpha))
      .then(
        if (isSelected) {
          Modifier.border(2.2.dp, MaterialTheme.colorScheme.primary, RoundedCornerShape(14.dp))
        } else {
          Modifier
        }
      )
      .combinedClickable(
        onClick = onToggleSelect,
        onLongClick = onLongPressPreview
      )
  ) {
    if (modelData != null) {
      val req = remember(modelData) {
        ImageRequest.Builder(context)
          .data(modelData)
          .size(220)
          .decoderFactory(BitmapFactoryDecoder.Factory())
          .build()
      }
      AsyncImage(
        model = req,
        contentDescription = sticker.fileName,
        contentScale = ContentScale.Fit,
        modifier = Modifier
          .fillMaxSize()
          .padding(5.dp)
      )
    }

    // Top-left format / large-size tag
    val badgeText = when {
      sticker.sizeBytes > GitHubMemePackSource.SOFT_RECOMMENDED_IMAGE_BYTES -> {
        "%.1fM".format(sticker.sizeBytes / (1024.0 * 1024.0))
      }
      sticker.isAnimated -> "GIF"
      else -> ""
    }
    if (badgeText.isNotEmpty()) {
      Surface(
        shape = RoundedCornerShape(6.dp),
        color = Color.Black.copy(alpha = 0.56f),
        modifier = Modifier
          .align(Alignment.TopStart)
          .padding(4.dp)
      ) {
        Text(
          text = badgeText,
          color = Color.White,
          fontSize = 9.sp,
          fontWeight = FontWeight.SemiBold,
          modifier = Modifier.padding(horizontal = 4.dp, vertical = 1.dp)
        )
      }
    }

    // Top-right selection indicator
    Icon(
      imageVector = if (isSelected) Icons.Rounded.CheckCircle else Icons.Rounded.RadioButtonUnchecked,
      contentDescription = null,
      tint = if (isSelected) MaterialTheme.colorScheme.primary else Color.White.copy(alpha = 0.82f),
      modifier = Modifier
        .align(Alignment.TopEnd)
        .padding(4.dp)
        .size(20.dp)
        .background(Color.Black.copy(alpha = if (isSelected) 0.12f else 0.32f), CircleShape)
    )

    // Bottom-right already-in-vault badge
    if (isImported) {
      Surface(
        shape = CircleShape,
        color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.94f),
        modifier = Modifier
          .align(Alignment.BottomEnd)
          .padding(4.dp)
      ) {
        Text(
          text = "已入库",
          fontSize = 9.sp,
          fontWeight = FontWeight.SemiBold,
          color = MaterialTheme.colorScheme.onPrimaryContainer,
          modifier = Modifier.padding(horizontal = 5.dp, vertical = 1.dp)
        )
      }
    }
  }
}

@Composable
private fun StickerZoomPreviewDialog(
  sticker: RemotePackSticker,
  isImported: Boolean,
  onImportSingle: () -> Unit,
  onDismiss: () -> Unit
) {
  val context = LocalContext.current
  val thumbFallback = remember(sticker.remoteKey) { GitHubMemePackSource.getReadyThumb(sticker.remoteKey) }
  val fullFile by produceState<File?>(initialValue = null, sticker.remoteKey) {
    if (sticker.bundledAssetPath == null) {
      value = GitHubMemePackSource.resolveStickerOriginalFile(context, sticker)
    }
  }
  val modelData: Any? = sticker.bundledAssetPath?.let { "file:///android_asset/$it" } ?: fullFile ?: thumbFallback
  val sizeLabel = remember(sticker.sizeBytes) {
    when {
      sticker.sizeBytes >= 1024 * 1024 -> "%.2f MB".format(sticker.sizeBytes / (1024.0 * 1024.0))
      sticker.sizeBytes > 0 -> "${(sticker.sizeBytes / 1024.0).coerceAtLeast(1.0).toInt()} KB"
      else -> "未知大小"
    }
  }

  AlertDialog(
    onDismissRequest = onDismiss,
    containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
    shape = RoundedCornerShape(26.dp),
    title = {
      Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(
          text = sticker.fileName.substringBeforeLast('.'),
          style = MaterialTheme.typography.titleMedium,
          maxLines = 1,
          overflow = TextOverflow.Ellipsis
        )
        Text(
          text = buildString {
            append(sticker.cacheExt.uppercase())
            append(" · ")
            append(sizeLabel)
            if (sticker.category.isNotBlank()) append(" · ${sticker.category}")
            if (isImported) append(" · 已在宝库")
          },
          style = MaterialTheme.typography.labelSmall,
          color = MaterialTheme.colorScheme.onSurfaceVariant
        )
      }
    },
    text = {
      Box(
        modifier = Modifier
          .fillMaxWidth()
          .height(260.dp)
          .clip(RoundedCornerShape(18.dp))
          .background(MaterialTheme.colorScheme.surfaceContainerLowest),
        contentAlignment = Alignment.Center
      ) {
        if (modelData != null) {
          // Full animated playback in preview dialog (no static BitmapFactoryDecoder override!)
          val req = remember(modelData) {
            ImageRequest.Builder(context)
              .data(modelData)
              .build()
          }
          AsyncImage(
            model = req,
            contentDescription = sticker.fileName,
            contentScale = ContentScale.Fit,
            modifier = Modifier
              .fillMaxSize()
              .padding(8.dp)
          )
        } else {
          CircularProgressIndicator(modifier = Modifier.size(28.dp))
        }
      }
    },
    confirmButton = {
      Button(onClick = onImportSingle, shape = CircleShape) {
        Text(if (isImported) "已在宝库（跳过重复）" else "收入宝库")
      }
    },
    dismissButton = {
      TextButton(onClick = onDismiss) { Text("关闭") }
    }
  )
}

@Composable
private fun FloatingSyncProgressBar(
  syncProgress: RepoSyncProgress,
  onCancel: () -> Unit,
  modifier: Modifier = Modifier
) {
  Surface(
    shape = RoundedCornerShape(20.dp),
    color = MaterialTheme.colorScheme.secondaryContainer,
    tonalElevation = 4.dp,
    modifier = modifier.fillMaxWidth()
  ) {
    Column(
      modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
      verticalArrangement = Arrangement.spacedBy(6.dp)
    ) {
      Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
      ) {
        Text(
          text = if (syncProgress.total > 0) {
            "正在导入「${syncProgress.repoTitle}」 ${syncProgress.completed}/${syncProgress.total}"
          } else {
            "正在连接「${syncProgress.repoTitle}」…"
          },
          style = MaterialTheme.typography.labelLarge,
          color = MaterialTheme.colorScheme.onSecondaryContainer,
          maxLines = 1,
          overflow = TextOverflow.Ellipsis,
          modifier = Modifier.weight(1f)
        )
        TextButton(
          onClick = onCancel,
          contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp),
          modifier = Modifier.height(28.dp)
        ) {
          Text("取消", style = MaterialTheme.typography.labelMedium)
        }
      }
      if (syncProgress.total > 0) {
        LinearProgressIndicator(
          progress = { syncProgress.completed.toFloat() / syncProgress.total.coerceAtLeast(1) },
          modifier = Modifier
            .fillMaxWidth()
            .clip(CircleShape)
        )
      } else {
        LinearProgressIndicator(
          modifier = Modifier
            .fillMaxWidth()
            .clip(CircleShape)
        )
      }
    }
  }
}

@Composable
private fun PlazaPreviewStrip(repo: BoundGitHubRepo) {
  val context = LocalContext.current
  val localAssets = repo.bundledPreviewAssets
  Row(
    modifier = Modifier.fillMaxWidth(),
    horizontalArrangement = Arrangement.spacedBy(8.dp)
  ) {
    if (localAssets.isNotEmpty()) {
      localAssets.take(4).forEach { assetPath ->
        Box(
          modifier = Modifier
            .weight(1f)
            .aspectRatio(1f)
            .clip(RoundedCornerShape(14.dp))
            .background(MaterialTheme.colorScheme.surfaceContainerHigh),
          contentAlignment = Alignment.Center
        ) {
          val req = remember(assetPath) {
            ImageRequest.Builder(context)
              .data("file:///android_asset/$assetPath")
              .size(192)
              .decoderFactory(BitmapFactoryDecoder.Factory())
              .build()
          }
          AsyncImage(
            model = req,
            contentDescription = null,
            contentScale = ContentScale.Fit,
            modifier = Modifier
              .fillMaxSize()
              .padding(4.dp)
          )
        }
      }
    } else {
      repo.previewPaths.take(4).forEach { relPath ->
        val fullPath = if (repo.subpath.isBlank()) relPath else "${repo.subpath.trim('/')}/$relPath"
        val key = remember(repo.id, fullPath) {
          GitHubMemePackSource.canonicalRemoteKey(repo.owner, repo.repo, fullPath)
        }
        val ready = remember(key) { GitHubMemePackSource.getReadyThumb(key) }
        val cachedFile by produceState<File?>(initialValue = ready, repo.id, relPath) {
          if (value == null) {
            value = GitHubMemePackSource.resolvePreviewFile(context, repo, relPath)
          }
        }
        Box(
          modifier = Modifier
            .weight(1f)
            .aspectRatio(1f)
            .clip(RoundedCornerShape(14.dp))
            .background(MaterialTheme.colorScheme.surfaceContainerHigh),
          contentAlignment = Alignment.Center
        ) {
          if (cachedFile != null) {
            val req = remember(cachedFile) {
              ImageRequest.Builder(context)
                .data(cachedFile)
                .size(192)
                .decoderFactory(BitmapFactoryDecoder.Factory())
                .build()
            }
            AsyncImage(
              model = req,
              contentDescription = null,
              contentScale = ContentScale.Fit,
              modifier = Modifier
                .fillMaxSize()
                .padding(4.dp)
            )
          }
        }
      }
    }
  }
}
