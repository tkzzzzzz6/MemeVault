package com.example.memevault.ui.main

import android.net.Uri
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.HelpOutline
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.outlined.AddPhotoAlternate
import androidx.compose.material.icons.outlined.BrokenImage
import androidx.compose.material.icons.outlined.ContentPaste
import androidx.compose.material.icons.outlined.FolderOpen
import androidx.compose.material.icons.outlined.FolderZip
import androidx.compose.material.icons.outlined.Forum
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.Security
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.DownloadDone
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil3.compose.AsyncImage
import coil3.decode.BitmapFactoryDecoder
import coil3.request.ImageRequest
import coil3.size.Precision
import com.example.memevault.R
import com.example.memevault.data.ChatImportSource
import com.example.memevault.data.ChatMediaCandidate
import com.example.memevault.data.DirectShareTarget
import com.example.memevault.data.MediaAccessLevel
import com.example.memevault.data.ShizukuCacheEntry
import com.example.memevault.data.ShizukuState
import com.example.memevault.engine.ChatAppMediaImporter
import com.example.memevault.engine.MemeSender
import com.example.memevault.engine.ShizukuCacheImporter

private enum class ImportSourceTab(val label: String) {
  SHIZUKU_CACHE("Shizuku 深度缓存"),
  MEDIA_ALBUMS("聊天相册")
}

/**
 * Borderless Material 3 Expressive Import Action Sheet opened from the main "+" FAB.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ImportHubBottomSheet(
  installedTargets: List<DirectShareTarget>,
  onDismiss: () -> Unit,
  onOpenChatImport: () -> Unit,
  onPasteClipboard: () -> Unit,
  onPickFromGallery: () -> Unit,
  onPickSafFolder: () -> Unit,
  onPickZipPack: () -> Unit
) {
  val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
  val context = LocalContext.current
  val previewTargets = remember(installedTargets) {
    val preferred = listOf(
      DirectShareTarget.WECHAT,
      DirectShareTarget.QQ,
      DirectShareTarget.TELEGRAM,
      DirectShareTarget.WHATSAPP,
      DirectShareTarget.DISCORD,
      DirectShareTarget.FEISHU
    )
    preferred.filter { it in installedTargets }.ifEmpty { installedTargets.take(4) }.take(4)
  }

  ModalBottomSheet(
    onDismissRequest = onDismiss,
    sheetState = sheetState,
    containerColor = MaterialTheme.colorScheme.surfaceContainer,
    shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp)
  ) {
    Column(
      modifier = Modifier
        .fillMaxWidth()
        .navigationBarsPadding()
        .padding(start = 18.dp, end = 18.dp, bottom = 20.dp),
      verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
      Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(
          text = "导入表情包",
          style = MaterialTheme.typography.titleLarge,
          color = MaterialTheme.colorScheme.onSurface
        )
        Text(
          text = "支持 Shizuku 直读 QQ / 微信 / Telegram 私有缓存、聊天相册与压缩包",
          style = MaterialTheme.typography.bodySmall,
          color = MaterialTheme.colorScheme.onSurfaceVariant
        )
      }

      // Hero Card: Shizuku Deep Private Cache + Chat Albums Importer
      Surface(
        onClick = onOpenChatImport,
        shape = RoundedCornerShape(22.dp),
        color = MaterialTheme.colorScheme.primaryContainer,
        modifier = Modifier.fillMaxWidth()
      ) {
        Row(
          modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 16.dp),
          verticalAlignment = Alignment.CenterVertically,
          horizontalArrangement = Arrangement.spacedBy(14.dp)
        ) {
          Surface(
            shape = RoundedCornerShape(16.dp),
            color = MaterialTheme.colorScheme.primary,
            modifier = Modifier.size(46.dp)
          ) {
            Box(contentAlignment = Alignment.Center) {
              Icon(
                Icons.Outlined.Forum,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onPrimary,
                modifier = Modifier.size(24.dp)
              )
            }
          }

          Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(5.dp)
          ) {
            Text(
              text = "从 QQ / 微信 / Telegram 缓存导入",
              style = MaterialTheme.typography.titleSmall,
              fontWeight = FontWeight.Bold,
              color = MaterialTheme.colorScheme.onPrimaryContainer
            )
            Text(
              text = "支持 Shizuku 直扫 QQ_Favorite、微信 emoji、TG 缓存及实时缩略图勾选",
              style = MaterialTheme.typography.bodySmall,
              color = MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.82f)
            )
            if (previewTargets.isNotEmpty()) {
              Row(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.padding(top = 2.dp)
              ) {
                previewTargets.forEach { target ->
                  val iconBmp = remember(target) { MemeSender.loadAppIconBitmap(context, target, sizePx = 64) }
                  if (iconBmp != null) {
                    Image(
                      bitmap = iconBmp,
                      contentDescription = target.label,
                      contentScale = ContentScale.Crop,
                      modifier = Modifier
                        .size(20.dp)
                        .clip(RoundedCornerShape(6.dp))
                    )
                  }
                }
                Text(
                  text = "等已安装应用",
                  style = MaterialTheme.typography.labelSmall,
                  color = MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.74f)
                )
              }
            }
          }
        }
      }

      // Segmented M3 Expressive Secondary Import Channels
      Column(verticalArrangement = Arrangement.spacedBy(2.5.dp)) {
        ImportActionRow(
          icon = Icons.Outlined.ContentPaste,
          title = "粘贴剪贴板里的图片",
          subtitle = "在微信 / QQ / Telegram 长按图片点「复制」后一键入库",
          shape = RoundedCornerShape(topStart = 20.dp, topEnd = 20.dp, bottomStart = 6.dp, bottomEnd = 6.dp),
          onClick = onPasteClipboard
        )
        ImportActionRow(
          icon = Icons.Outlined.AddPhotoAlternate,
          title = "从系统相册挑选",
          subtitle = "原生相册选择器，零权限批量勾选",
          shape = RoundedCornerShape(6.dp),
          onClick = onPickFromGallery
        )
        ImportActionRow(
          icon = Icons.Outlined.FolderOpen,
          title = "选择表情目录批量导入（SAF）",
          subtitle = "支持 Android/media 贴纸、无后缀缓存与微信 .dat",
          shape = RoundedCornerShape(6.dp),
          onClick = onPickSafFolder
        )
        ImportActionRow(
          icon = Icons.Outlined.FolderZip,
          title = "导入 .zip 表情包压缩包",
          subtitle = "直接解析电脑端 QQ NT / 微信导出的压缩包（含无后缀与 .dat）",
          shape = RoundedCornerShape(topStart = 6.dp, topEnd = 6.dp, bottomStart = 20.dp, bottomEnd = 20.dp),
          onClick = onPickZipPack
        )
      }

      Surface(
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        modifier = Modifier.fillMaxWidth()
      ) {
        Text(
          text = "💡 也可以在微信 / QQ / Telegram / Discord 点开图片后选择「分享 → 存进 MemeVault」，自动识别来源软件并归入对应合集。",
          style = MaterialTheme.typography.bodySmall,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
          modifier = Modifier.padding(horizontal = 14.dp, vertical = 11.dp)
        )
      }
    }
  }
}

@Composable
private fun ImportActionRow(
  icon: ImageVector,
  title: String,
  subtitle: String,
  shape: RoundedCornerShape,
  onClick: () -> Unit
) {
  Surface(
    onClick = onClick,
    shape = shape,
    color = MaterialTheme.colorScheme.surfaceContainerHigh,
    modifier = Modifier.fillMaxWidth()
  ) {
    Row(
      modifier = Modifier
        .fillMaxWidth()
        .padding(horizontal = 15.dp, vertical = 13.dp),
      verticalAlignment = Alignment.CenterVertically,
      horizontalArrangement = Arrangement.spacedBy(13.dp)
    ) {
      Surface(
        shape = CircleShape,
        color = MaterialTheme.colorScheme.surfaceContainerHighest,
        modifier = Modifier.size(38.dp)
      ) {
        Box(contentAlignment = Alignment.Center) {
          Icon(
            icon,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.primary,
            modifier = Modifier.size(19.dp)
          )
        }
      }
      Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(title, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium)
        Text(subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
      }
    }
  }
}

/**
 * Full-screen Borderless M3 Expressive Chat-App Importer with two live modes:
 * 1. Shizuku Deep Private Cache (reads Android/data QQ_Favorite, chatpic, WeChat MicroMsg/emoji,
 *    Telegram cache, Discord cache, WhatsApp stickers directly with live visual thumbnails!)
 * 2. Chat Media Albums (MediaStore scan for saved Pictures/WeiXin, QQ, Telegram, Bilibili, XHS, etc.)
 */
@Composable
fun ChatImportScreen(
  shizukuState: ShizukuState,
  shizukuEntries: List<ShizukuCacheEntry>,
  isScanningShizuku: Boolean,
  mediaAccess: MediaAccessLevel,
  candidates: List<ChatMediaCandidate>,
  isScanningMedia: Boolean,
  isImporting: Boolean,
  onRequestShizuku: () -> Unit,
  onRefreshShizuku: () -> Unit,
  onImportShizukuSelected: (entries: List<ShizukuCacheEntry>, groupBySource: Boolean) -> Unit,
  onRequestPermission: () -> Unit,
  onRefreshMedia: () -> Unit,
  onImportMediaSelected: (candidates: List<ChatMediaCandidate>, groupBySource: Boolean) -> Unit,
  onPasteClipboard: () -> Unit,
  onPickSafFolder: (initialUri: Uri?) -> Unit,
  onPickZipPack: () -> Unit,
  onPickSystemGallery: () -> Unit,
  onBack: () -> Unit
) {
  val context = LocalContext.current
  val haptics = LocalHapticFeedback.current
  val safPresets = remember(context) { ChatAppMediaImporter.buildSafPresets(context) }

  var activeTab by remember { mutableStateOf(ImportSourceTab.SHIZUKU_CACHE) }
  var groupBySource by remember { mutableStateOf(true) }
  var showPathGuide by remember { mutableStateOf(false) }

  // Shizuku tab state
  var shizukuSourceFilter by remember { mutableStateOf<ChatImportSource?>(null) }
  var shizukuFolderFilter by remember { mutableStateOf<String?>(null) }
  var selectedShizukuPaths by remember { mutableStateOf(setOf<String>()) }

  // MediaStore album tab state
  var mediaSourceFilter by remember { mutableStateOf<ChatImportSource?>(null) }
  var memeOnlyFilter by remember { mutableStateOf(true) }
  var selectedMediaIds by remember { mutableStateOf(setOf<Long>()) }

  // Derived Shizuku filters
  val shizukuSourceCounts = remember(shizukuEntries) {
    shizukuEntries.groupingBy { it.source }.eachCount()
      .entries
      .sortedWith(compareByDescending<Map.Entry<ChatImportSource, Int>> { it.value }.thenBy { it.key.ordinal })
  }
  val effectiveShizukuSource = if (shizukuSourceFilter != null && shizukuSourceCounts.any { it.key == shizukuSourceFilter }) {
    shizukuSourceFilter
  } else {
    null
  }
  val shizukuBySource = remember(shizukuEntries, effectiveShizukuSource) {
    if (effectiveShizukuSource == null) shizukuEntries else shizukuEntries.filter { it.source == effectiveShizukuSource }
  }
  val shizukuFolderCounts = remember(shizukuBySource) {
    shizukuBySource.groupingBy { it.folderLabel }.eachCount()
      .entries
      .sortedByDescending { it.value }
  }
  val effectiveShizukuFolder = if (shizukuFolderFilter != null && shizukuFolderCounts.any { it.key == shizukuFolderFilter }) {
    shizukuFolderFilter
  } else {
    null
  }
  val visibleShizukuEntries = remember(shizukuBySource, effectiveShizukuFolder) {
    if (effectiveShizukuFolder == null) shizukuBySource else shizukuBySource.filter { it.folderLabel == effectiveShizukuFolder }
  }
  val selectedShizukuList = remember(shizukuEntries, selectedShizukuPaths) {
    shizukuEntries.filter { it.path in selectedShizukuPaths }
  }

  // Derived MediaStore album filters
  val baseMediaFiltered = remember(candidates, memeOnlyFilter) {
    if (memeOnlyFilter) candidates.filter { it.isLikelyMeme } else candidates
  }
  val mediaSourceCounts = remember(baseMediaFiltered) {
    baseMediaFiltered.groupingBy { it.source }.eachCount()
      .entries
      .sortedWith(compareByDescending<Map.Entry<ChatImportSource, Int>> { it.value }.thenBy { it.key.ordinal })
  }
  val effectiveMediaSource = if (mediaSourceFilter != null && mediaSourceCounts.any { it.key == mediaSourceFilter }) {
    mediaSourceFilter
  } else {
    null
  }
  val visibleMediaCandidates = remember(baseMediaFiltered, effectiveMediaSource) {
    if (effectiveMediaSource == null) baseMediaFiltered else baseMediaFiltered.filter { it.source == effectiveMediaSource }
  }
  val selectedMediaList = remember(candidates, selectedMediaIds) {
    candidates.filter { it.mediaId in selectedMediaIds }
  }

  val activeSelectedCount = if (activeTab == ImportSourceTab.SHIZUKU_CACHE) {
    selectedShizukuList.size
  } else {
    selectedMediaList.size
  }

  Box(
    modifier = Modifier
      .fillMaxSize()
      .background(MaterialTheme.colorScheme.background)
      .statusBarsPadding()
      .navigationBarsPadding()
  ) {
    Column(modifier = Modifier.fillMaxSize()) {
      // Top Bar
      Row(
        modifier = Modifier
          .fillMaxWidth()
          .padding(horizontal = 8.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
      ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
          IconButton(onClick = onBack) {
            Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = "返回")
          }
          Column {
            Text("从聊天软件导入", style = MaterialTheme.typography.titleLarge)
            val subtitle = when (activeTab) {
              ImportSourceTab.SHIZUKU_CACHE -> when {
                shizukuState == ShizukuState.READY && shizukuEntries.isNotEmpty() ->
                  "Shizuku 已扫出 ${shizukuSourceCounts.size} 个应用 · ${shizukuEntries.size} 个缓存"
                shizukuState == ShizukuState.READY -> "Shizuku 已授权 · 深度读取私有表情缓存"
                else -> "QQ / 微信 / Telegram 私有缓存直扫（参照 OhMyMeme）"
              }
              ImportSourceTab.MEDIA_ALBUMS -> if (candidates.isNotEmpty()) {
                "相册已发现 ${mediaSourceCounts.size} 个应用 · ${baseMediaFiltered.size} 张候选"
              } else {
                "扫描已保存到相册的聊天图片"
              }
            }
            Text(
              text = subtitle,
              style = MaterialTheme.typography.labelSmall,
              color = MaterialTheme.colorScheme.onSurfaceVariant
            )
          }
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
          IconButton(onClick = { showPathGuide = true }) {
            Icon(Icons.AutoMirrored.Outlined.HelpOutline, contentDescription = "路径说明")
          }
          IconButton(onClick = onPickZipPack) {
            Icon(Icons.Outlined.FolderZip, contentDescription = "导入ZIP表情包")
          }
          IconButton(
            onClick = {
              if (activeTab == ImportSourceTab.SHIZUKU_CACHE) onRefreshShizuku() else onRefreshMedia()
            }
          ) {
            Icon(Icons.Outlined.Refresh, contentDescription = "刷新扫描")
          }
        }
      }

      // Segmented Mode Switcher: Shizuku Deep Private Cache vs Chat Media Albums
      Surface(
        shape = CircleShape,
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        modifier = Modifier
          .fillMaxWidth()
          .padding(horizontal = 14.dp, vertical = 4.dp)
      ) {
        Row(
          modifier = Modifier
            .fillMaxWidth()
            .padding(4.dp),
          horizontalArrangement = Arrangement.spacedBy(4.dp)
        ) {
          ImportSourceTab.entries.forEach { tab ->
            val selected = activeTab == tab
            Surface(
              onClick = { activeTab = tab },
              shape = CircleShape,
              color = if (selected) MaterialTheme.colorScheme.primary else Color.Transparent,
              modifier = Modifier.weight(1f)
            ) {
              Text(
                text = tab.label,
                style = MaterialTheme.typography.labelLarge,
                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                color = if (selected) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
                modifier = Modifier.padding(vertical = 9.dp)
              )
            }
          }
        }
      }

      if (activeTab == ImportSourceTab.SHIZUKU_CACHE) {
        // ======================== TAB 1: SHIZUKU DEEP PRIVATE CACHE ========================
        if (shizukuState != ShizukuState.READY) {
          Box(
            modifier = Modifier
              .weight(1f)
              .fillMaxWidth()
              .padding(horizontal = 20.dp),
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
                  .padding(horizontal = 22.dp, vertical = 26.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(12.dp)
              ) {
                Image(
                  painter = painterResource(R.drawable.mascot_chibi),
                  contentDescription = "MemeVault 小鲸宝",
                  contentScale = ContentScale.Fit,
                  modifier = Modifier.size(110.dp)
                )

                val (title, desc, primaryBtn) = when (shizukuState) {
                  ShizukuState.NOT_INSTALLED -> Triple(
                    "需要 Shizuku 才能直读 QQ / 微信私有缓存",
                    "参照 OhMyMeme 方案：安装并启动 Shizuku（无需 Root，用无线调试即可启动）后，MemeVault 可直接扫描 QQ_Favorite、QQ chatpic、微信 MicroMsg/emoji、Telegram 缓存并预览勾选导入。",
                    "检查 Shizuku 状态"
                  )
                  ShizukuState.NOT_RUNNING -> Triple(
                    "已检测到 Shizuku，服务尚未启动",
                    "你手机上已经安装了 Shizuku！先点下方打开 Shizuku 并通过「无线调试」启动服务，切回点刷新即可直扫 QQ / 微信 / Telegram 私有表情缓存。",
                    "打开 Shizuku 启动服务"
                  )
                  ShizukuState.NEEDS_PERMISSION -> Triple(
                    "Shizuku 服务运行中，等待授权",
                    "授权后 MemeVault 将直接读取 QQ（QQ_Favorite / chatpic / .emotionsm）、微信（MicroMsg/emoji & image2）、Telegram 与 WhatsApp 缓存，全程离线本地处理。",
                    "一键授权 Shizuku 并扫描"
                  )
                  ShizukuState.READY -> Triple("", "", "")
                }

                Text(
                  text = title,
                  style = MaterialTheme.typography.titleMedium,
                  fontWeight = FontWeight.Bold,
                  textAlign = TextAlign.Center
                )
                Text(
                  text = desc,
                  style = MaterialTheme.typography.bodySmall,
                  color = MaterialTheme.colorScheme.onSurfaceVariant,
                  textAlign = TextAlign.Center
                )

                Button(
                  onClick = {
                    if (shizukuState == ShizukuState.NOT_INSTALLED) onRefreshShizuku() else onRequestShizuku()
                  },
                  shape = CircleShape,
                  modifier = Modifier
                    .fillMaxWidth()
                    .height(48.dp)
                ) {
                  Icon(Icons.Outlined.Security, contentDescription = null, modifier = Modifier.size(18.dp))
                  Spacer(Modifier.width(7.dp))
                  Text(primaryBtn, fontWeight = FontWeight.SemiBold)
                }

                if (shizukuState == ShizukuState.NOT_RUNNING) {
                  FilledTonalButton(
                    onClick = onRefreshShizuku,
                    shape = CircleShape,
                    modifier = Modifier.fillMaxWidth()
                  ) {
                    Text("我已启动 Shizuku，立即检测")
                  }
                }

                Row(
                  modifier = Modifier.fillMaxWidth(),
                  horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                  FilledTonalButton(
                    onClick = { activeTab = ImportSourceTab.MEDIA_ALBUMS },
                    shape = CircleShape,
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 8.dp),
                    modifier = Modifier.weight(1f)
                  ) {
                    Text("改扫聊天相册", style = MaterialTheme.typography.labelMedium)
                  }
                  FilledTonalButton(
                    onClick = onPickZipPack,
                    shape = CircleShape,
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 8.dp),
                    modifier = Modifier.weight(1f)
                  ) {
                    Text("导入 ZIP", style = MaterialTheme.typography.labelMedium)
                  }
                }
              }
            }
          }
        } else {
          // App Filter Strip (QQ / WeChat / Telegram / WhatsApp / TIM / Discord)
          if (shizukuSourceCounts.isNotEmpty()) {
            LazyRow(
              contentPadding = PaddingValues(horizontal = 14.dp, vertical = 5.dp),
              horizontalArrangement = Arrangement.spacedBy(8.dp),
              modifier = Modifier.fillMaxWidth()
            ) {
              item(key = "shizuku_all") {
                val selected = effectiveShizukuSource == null
                Surface(
                  onClick = {
                    shizukuSourceFilter = null
                    shizukuFolderFilter = null
                  },
                  shape = if (selected) CircleShape else RoundedCornerShape(12.dp),
                  color = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surfaceContainerHigh
                ) {
                  Text(
                    text = "全部 ${shizukuEntries.size}",
                    style = MaterialTheme.typography.labelLarge,
                    color = if (selected) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.padding(horizontal = 13.dp, vertical = 8.dp)
                  )
                }
              }

              items(shizukuSourceCounts, key = { "sz_${it.key.name}" }) { (source, count) ->
                val selected = effectiveShizukuSource == source
                val iconBmp = remember(source) {
                  source.shareTarget?.let { MemeSender.loadAppIconBitmap(context, it, sizePx = 64) }
                }
                Surface(
                  onClick = {
                    shizukuSourceFilter = source
                    shizukuFolderFilter = null
                  },
                  shape = if (selected) CircleShape else RoundedCornerShape(12.dp),
                  color = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surfaceContainerHigh
                ) {
                  Row(
                    modifier = Modifier.padding(horizontal = 11.dp, vertical = 7.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                  ) {
                    if (iconBmp != null) {
                      Image(
                        bitmap = iconBmp,
                        contentDescription = null,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier
                          .size(18.dp)
                          .clip(RoundedCornerShape(5.dp))
                      )
                    }
                    Text(
                      text = "${source.label} $count",
                      style = MaterialTheme.typography.labelLarge,
                      color = if (selected) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurface
                    )
                  }
                }
              }
            }
          }

          // Sub-folder Strip (QQ 收藏表情 / QQ 聊天缓存 / 微信收藏表情 / TG 缓存表情 ...)
          if (shizukuFolderCounts.size > 1) {
            LazyRow(
              contentPadding = PaddingValues(horizontal = 14.dp, vertical = 3.dp),
              horizontalArrangement = Arrangement.spacedBy(6.dp),
              modifier = Modifier.fillMaxWidth()
            ) {
              item(key = "folder_all") {
                val selected = effectiveShizukuFolder == null
                Surface(
                  onClick = { shizukuFolderFilter = null },
                  shape = CircleShape,
                  color = if (selected) MaterialTheme.colorScheme.secondaryContainer else MaterialTheme.colorScheme.surfaceContainerLow
                ) {
                  Text(
                    text = "全部目录",
                    style = MaterialTheme.typography.labelMedium,
                    color = if (selected) MaterialTheme.colorScheme.onSecondaryContainer else MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp)
                  )
                }
              }
              items(shizukuFolderCounts, key = { it.key }) { (folder, count) ->
                val selected = effectiveShizukuFolder == folder
                Surface(
                  onClick = { shizukuFolderFilter = folder },
                  shape = CircleShape,
                  color = if (selected) MaterialTheme.colorScheme.secondaryContainer else MaterialTheme.colorScheme.surfaceContainerLow
                ) {
                  Text(
                    text = "$folder ($count)",
                    style = MaterialTheme.typography.labelMedium,
                    color = if (selected) MaterialTheme.colorScheme.onSecondaryContainer else MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp)
                  )
                }
              }
            }
          }

          // Batch Action Row
          Row(
            modifier = Modifier
              .fillMaxWidth()
              .padding(horizontal = 14.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
          ) {
            Surface(
              onClick = { groupBySource = !groupBySource },
              shape = CircleShape,
              color = if (groupBySource) MaterialTheme.colorScheme.secondaryContainer else MaterialTheme.colorScheme.surfaceContainerHigh
            ) {
              Row(
                modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp)
              ) {
                if (groupBySource) {
                  Icon(
                    Icons.Rounded.Check,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSecondaryContainer,
                    modifier = Modifier.size(14.dp)
                  )
                }
                Text(
                  text = "自动按来源建合集",
                  style = MaterialTheme.typography.labelMedium,
                  color = if (groupBySource) MaterialTheme.colorScheme.onSecondaryContainer else MaterialTheme.colorScheme.onSurfaceVariant
                )
              }
            }

            if (visibleShizukuEntries.isNotEmpty()) {
              val allSelected = visibleShizukuEntries.all { it.path in selectedShizukuPaths }
              TextButton(
                onClick = {
                  selectedShizukuPaths = if (allSelected) {
                    selectedShizukuPaths - visibleShizukuEntries.map { it.path }.toSet()
                  } else {
                    selectedShizukuPaths + visibleShizukuEntries.map { it.path }
                  }
                },
                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp)
              ) {
                Text(
                  text = if (allSelected) "取消全选" else "全选当前 (${visibleShizukuEntries.size})",
                  style = MaterialTheme.typography.labelLarge
                )
              }
            }
          }

          // Shizuku Live Visual Thumbnail Grid
          when {
            isScanningShizuku -> {
              Box(modifier = Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                Column(
                  horizontalAlignment = Alignment.CenterHorizontally,
                  verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                  CircularProgressIndicator(strokeWidth = 2.6.dp, modifier = Modifier.size(30.dp))
                  Text(
                    text = "正在通过 Shizuku 扫描 QQ / 微信 / Telegram 私有表情缓存…",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                  )
                }
              }
            }

            visibleShizukuEntries.isEmpty() -> {
              Box(
                modifier = Modifier
                  .weight(1f)
                  .fillMaxWidth()
                  .padding(horizontal = 24.dp),
                contentAlignment = Alignment.Center
              ) {
                Surface(
                  shape = RoundedCornerShape(24.dp),
                  color = MaterialTheme.colorScheme.surfaceContainerLow,
                  modifier = Modifier.fillMaxWidth()
                ) {
                  Column(
                    modifier = Modifier.padding(horizontal = 20.dp, vertical = 28.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                  ) {
                    Text("暂未发现可读取的私有缓存表情", style = MaterialTheme.typography.titleMedium)
                    Text(
                      text = "请先在 QQ / 微信 / Telegram 打开过表情面板或聊天图片以生成本地缓存，或点刷新重扫，也可以切到「聊天相册」或导入 ZIP。",
                      style = MaterialTheme.typography.bodySmall,
                      color = MaterialTheme.colorScheme.onSurfaceVariant,
                      textAlign = TextAlign.Center
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                      FilledTonalButton(onClick = onRefreshShizuku, shape = CircleShape) {
                        Text("重新扫描")
                      }
                      FilledTonalButton(onClick = { activeTab = ImportSourceTab.MEDIA_ALBUMS }, shape = CircleShape) {
                        Text("看聊天相册")
                      }
                    }
                  }
                }
              }
            }

            else -> {
              LazyVerticalGrid(
                columns = GridCells.Fixed(4),
                contentPadding = PaddingValues(start = 10.dp, end = 10.dp, top = 6.dp, bottom = 96.dp),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
                modifier = Modifier
                  .weight(1f)
                  .fillMaxWidth()
              ) {
                items(visibleShizukuEntries, key = { it.path }) { entry ->
                  val isSelected = entry.path in selectedShizukuPaths
                  ShizukuCacheTile(
                    entry = entry,
                    isSelected = isSelected,
                    showSourceBadge = effectiveShizukuSource == null,
                    onToggle = {
                      haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                      selectedShizukuPaths = if (isSelected) {
                        selectedShizukuPaths - entry.path
                      } else {
                        selectedShizukuPaths + entry.path
                      }
                    }
                  )
                }
              }
            }
          }
        }
      } else {
        // ======================== TAB 2: MEDIASTORE CHAT ALBUMS + SAF ========================
        LazyRow(
          contentPadding = PaddingValues(horizontal = 14.dp, vertical = 4.dp),
          horizontalArrangement = Arrangement.spacedBy(8.dp),
          modifier = Modifier.fillMaxWidth()
        ) {
          items(safPresets, key = { it.id }) { preset ->
            val iconBmp = remember(preset.source) {
              preset.source.shareTarget?.let { MemeSender.loadAppIconBitmap(context, it, sizePx = 56) }
            }
            Surface(
              onClick = { onPickSafFolder(ChatAppMediaImporter.buildSafInitialUri(preset.relativePath)) },
              shape = RoundedCornerShape(14.dp),
              color = MaterialTheme.colorScheme.surfaceContainerLow
            ) {
              Row(
                modifier = Modifier.padding(horizontal = 10.dp, vertical = 7.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
              ) {
                if (iconBmp != null) {
                  Image(
                    bitmap = iconBmp,
                    contentDescription = null,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier
                      .size(16.dp)
                      .clip(RoundedCornerShape(4.dp))
                  )
                } else {
                  Icon(
                    Icons.Outlined.FolderOpen,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(15.dp)
                  )
                }
                Text(
                  text = preset.label,
                  style = MaterialTheme.typography.labelMedium,
                  color = MaterialTheme.colorScheme.onSurface
                )
              }
            }
          }
        }

        if (mediaAccess == MediaAccessLevel.NONE) {
          Box(
            modifier = Modifier
              .weight(1f)
              .fillMaxWidth()
              .padding(horizontal = 20.dp),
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
                  .padding(horizontal = 22.dp, vertical = 26.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(12.dp)
              ) {
                Text(
                  text = "扫描已保存到相册的聊天图片",
                  style = MaterialTheme.typography.titleMedium,
                  fontWeight = FontWeight.Bold,
                  textAlign = TextAlign.Center
                )
                Text(
                  text = "读取 Pictures/WeiXin、QQ、Telegram、飞书、B站、小红书等已保存图片并过滤长截图与相机照。",
                  style = MaterialTheme.typography.bodySmall,
                  color = MaterialTheme.colorScheme.onSurfaceVariant,
                  textAlign = TextAlign.Center
                )
                Button(
                  onClick = onRequestPermission,
                  shape = CircleShape,
                  modifier = Modifier
                    .fillMaxWidth()
                    .height(48.dp)
                ) {
                  Text("授权读取聊天相册", fontWeight = FontWeight.SemiBold)
                }
                Row(
                  modifier = Modifier.fillMaxWidth(),
                  horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                  FilledTonalButton(
                    onClick = onPasteClipboard,
                    shape = CircleShape,
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 8.dp),
                    modifier = Modifier.weight(1f)
                  ) {
                    Text("粘贴剪贴板", style = MaterialTheme.typography.labelMedium)
                  }
                  FilledTonalButton(
                    onClick = { onPickSafFolder(null) },
                    shape = CircleShape,
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 8.dp),
                    modifier = Modifier.weight(1f)
                  ) {
                    Text("选目录", style = MaterialTheme.typography.labelMedium)
                  }
                  FilledTonalButton(
                    onClick = onPickSystemGallery,
                    shape = CircleShape,
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 8.dp),
                    modifier = Modifier.weight(1f)
                  ) {
                    Text("系统相册", style = MaterialTheme.typography.labelMedium)
                  }
                }
              }
            }
          }
        } else {
          if (mediaAccess == MediaAccessLevel.PARTIAL) {
            Surface(
              onClick = onRequestPermission,
              shape = RoundedCornerShape(16.dp),
              color = MaterialTheme.colorScheme.secondaryContainer,
              modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 4.dp)
            ) {
              Text(
                text = "当前仅授权了部分图片；点此允许访问全部照片即可扫描所有聊天相册",
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSecondaryContainer,
                modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp)
              )
            }
          }

          if (mediaSourceCounts.isNotEmpty()) {
            LazyRow(
              contentPadding = PaddingValues(horizontal = 14.dp, vertical = 5.dp),
              horizontalArrangement = Arrangement.spacedBy(8.dp),
              modifier = Modifier.fillMaxWidth()
            ) {
              item(key = "all_sources") {
                val selected = effectiveMediaSource == null
                Surface(
                  onClick = { mediaSourceFilter = null },
                  shape = if (selected) CircleShape else RoundedCornerShape(12.dp),
                  color = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surfaceContainerHigh
                ) {
                  Text(
                    text = "全部 ${baseMediaFiltered.size}",
                    style = MaterialTheme.typography.labelLarge,
                    color = if (selected) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.padding(horizontal = 13.dp, vertical = 8.dp)
                  )
                }
              }

              items(mediaSourceCounts, key = { it.key.name }) { (source, count) ->
                val selected = effectiveMediaSource == source
                val iconBmp = remember(source) {
                  source.shareTarget?.let { MemeSender.loadAppIconBitmap(context, it, sizePx = 64) }
                }
                Surface(
                  onClick = { mediaSourceFilter = source },
                  shape = if (selected) CircleShape else RoundedCornerShape(12.dp),
                  color = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surfaceContainerHigh
                ) {
                  Row(
                    modifier = Modifier.padding(horizontal = 11.dp, vertical = 7.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                  ) {
                    if (iconBmp != null) {
                      Image(
                        bitmap = iconBmp,
                        contentDescription = null,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier
                          .size(18.dp)
                          .clip(RoundedCornerShape(5.dp))
                      )
                    }
                    Text(
                      text = "${source.label} $count",
                      style = MaterialTheme.typography.labelLarge,
                      color = if (selected) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurface
                    )
                  }
                }
              }
            }
          }

          Row(
            modifier = Modifier
              .fillMaxWidth()
              .padding(horizontal = 14.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
          ) {
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
              Surface(
                onClick = { memeOnlyFilter = !memeOnlyFilter },
                shape = CircleShape,
                color = if (memeOnlyFilter) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceContainerHigh
              ) {
                Row(
                  modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                  verticalAlignment = Alignment.CenterVertically,
                  horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                  if (memeOnlyFilter) {
                    Icon(
                      Icons.Rounded.Check,
                      contentDescription = null,
                      tint = MaterialTheme.colorScheme.onPrimaryContainer,
                      modifier = Modifier.size(14.dp)
                    )
                  }
                  Text(
                    text = "仅表情包尺寸",
                    style = MaterialTheme.typography.labelMedium,
                    color = if (memeOnlyFilter) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurfaceVariant
                  )
                }
              }

              Surface(
                onClick = { groupBySource = !groupBySource },
                shape = CircleShape,
                color = if (groupBySource) MaterialTheme.colorScheme.secondaryContainer else MaterialTheme.colorScheme.surfaceContainerHigh
              ) {
                Row(
                  modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                  verticalAlignment = Alignment.CenterVertically,
                  horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                  if (groupBySource) {
                    Icon(
                      Icons.Rounded.Check,
                      contentDescription = null,
                      tint = MaterialTheme.colorScheme.onSecondaryContainer,
                      modifier = Modifier.size(14.dp)
                    )
                  }
                  Text(
                    text = "自动归类",
                    style = MaterialTheme.typography.labelMedium,
                    color = if (groupBySource) MaterialTheme.colorScheme.onSecondaryContainer else MaterialTheme.colorScheme.onSurfaceVariant
                  )
                }
              }
            }

            if (visibleMediaCandidates.isNotEmpty()) {
              val allVisibleSelected = visibleMediaCandidates.all { it.mediaId in selectedMediaIds }
              TextButton(
                onClick = {
                  selectedMediaIds = if (allVisibleSelected) {
                    selectedMediaIds - visibleMediaCandidates.map { it.mediaId }.toSet()
                  } else {
                    selectedMediaIds + visibleMediaCandidates.map { it.mediaId }
                  }
                },
                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp)
              ) {
                Text(
                  text = if (allVisibleSelected) "取消全选" else "全选当前",
                  style = MaterialTheme.typography.labelLarge
                )
              }
            }
          }

          when {
            isScanningMedia -> {
              Box(modifier = Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                CircularProgressIndicator(strokeWidth = 2.6.dp, modifier = Modifier.size(30.dp))
              }
            }

            visibleMediaCandidates.isEmpty() -> {
              Box(
                modifier = Modifier
                  .weight(1f)
                  .fillMaxWidth()
                  .padding(horizontal = 24.dp),
                contentAlignment = Alignment.Center
              ) {
                Surface(
                  shape = RoundedCornerShape(24.dp),
                  color = MaterialTheme.colorScheme.surfaceContainerLow,
                  modifier = Modifier.fillMaxWidth()
                ) {
                  Column(
                    modifier = Modifier.padding(horizontal = 20.dp, vertical = 28.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                  ) {
                    Text("当前筛选下暂无聊天相册图片", style = MaterialTheme.typography.titleMedium)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                      if (memeOnlyFilter && candidates.isNotEmpty()) {
                        FilledTonalButton(onClick = { memeOnlyFilter = false }, shape = CircleShape) {
                          Text("显示全部 ${candidates.size} 张")
                        }
                      }
                      FilledTonalButton(onClick = { activeTab = ImportSourceTab.SHIZUKU_CACHE }, shape = CircleShape) {
                        Text("切 Shizuku 深度缓存")
                      }
                    }
                  }
                }
              }
            }

            else -> {
              LazyVerticalGrid(
                columns = GridCells.Fixed(4),
                contentPadding = PaddingValues(start = 10.dp, end = 10.dp, top = 6.dp, bottom = 96.dp),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
                modifier = Modifier
                  .weight(1f)
                  .fillMaxWidth()
              ) {
                items(visibleMediaCandidates, key = { it.mediaId }) { item ->
                  val isSelected = item.mediaId in selectedMediaIds
                  val shape = RoundedCornerShape(15.dp)
                  val uri = remember(item.uriString) { Uri.parse(item.uriString) }
                  val thumbReq = remember(item.uriString) {
                    ImageRequest.Builder(context)
                      .data(uri)
                      .size(192)
                      .precision(Precision.INEXACT)
                      .decoderFactory(BitmapFactoryDecoder.Factory())
                      .build()
                  }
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
                      .clickable {
                        haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        selectedMediaIds = if (isSelected) selectedMediaIds - item.mediaId else selectedMediaIds + item.mediaId
                      }
                  ) {
                    AsyncImage(
                      model = thumbReq,
                      contentDescription = item.displayName,
                      contentScale = ContentScale.Crop,
                      modifier = Modifier.fillMaxSize()
                    )

                    if (isSelected) {
                      Icon(
                        imageVector = Icons.Rounded.CheckCircle,
                        contentDescription = "已选中",
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier
                          .align(Alignment.TopEnd)
                          .padding(5.dp)
                          .size(22.dp)
                          .background(Color.White, CircleShape)
                      )
                    } else if (item.isAnimatedFormat) {
                      Surface(
                        shape = CircleShape,
                        color = Color.Black.copy(alpha = 0.56f),
                        modifier = Modifier
                          .align(Alignment.TopEnd)
                          .padding(5.dp)
                      ) {
                        Text(
                          text = "GIF",
                          fontSize = 8.5.sp,
                          lineHeight = 10.sp,
                          fontWeight = FontWeight.Bold,
                          color = Color.White,
                          modifier = Modifier.padding(horizontal = 5.dp, vertical = 2.dp)
                        )
                      }
                    }

                    if (effectiveMediaSource == null) {
                      Surface(
                        shape = CircleShape,
                        color = Color.Black.copy(alpha = 0.54f),
                        modifier = Modifier
                          .align(Alignment.BottomStart)
                          .padding(5.dp)
                      ) {
                        Text(
                          text = item.source.label,
                          fontSize = 8.5.sp,
                          lineHeight = 10.sp,
                          maxLines = 1,
                          overflow = TextOverflow.Ellipsis,
                          color = Color.White,
                          modifier = Modifier.padding(horizontal = 5.dp, vertical = 2.dp)
                        )
                      }
                    }
                  }
                }
              }
            }
          }
        }
      }
    }

    // Floating Confirm Import Pill
    AnimatedVisibility(
      visible = activeSelectedCount > 0,
      enter = fadeIn() + slideInVertically { it / 2 },
      exit = fadeOut() + slideOutVertically { it / 2 },
      modifier = Modifier
        .align(Alignment.BottomCenter)
        .padding(horizontal = 18.dp, vertical = 14.dp)
    ) {
      Surface(
        onClick = {
          if (!isImporting) {
            if (activeTab == ImportSourceTab.SHIZUKU_CACHE) {
              onImportShizukuSelected(selectedShizukuList, groupBySource)
            } else {
              onImportMediaSelected(selectedMediaList, groupBySource)
            }
          }
        },
        shape = CircleShape,
        color = MaterialTheme.colorScheme.primary,
        shadowElevation = 6.dp,
        modifier = Modifier
          .fillMaxWidth()
          .height(52.dp)
      ) {
        Row(
          modifier = Modifier.fillMaxSize(),
          verticalAlignment = Alignment.CenterVertically,
          horizontalArrangement = Arrangement.Center
        ) {
          if (isImporting) {
            CircularProgressIndicator(
              strokeWidth = 2.2.dp,
              color = MaterialTheme.colorScheme.onPrimary,
              modifier = Modifier.size(18.dp)
            )
            Spacer(Modifier.width(8.dp))
            Text(
              text = "正在导入并去重…",
              style = MaterialTheme.typography.titleSmall,
              color = MaterialTheme.colorScheme.onPrimary
            )
          } else {
            Icon(
              Icons.Rounded.DownloadDone,
              contentDescription = null,
              tint = MaterialTheme.colorScheme.onPrimary,
              modifier = Modifier.size(20.dp)
            )
            Spacer(Modifier.width(8.dp))
            Text(
              text = "导入已选 $activeSelectedCount 张到 MemeVault",
              style = MaterialTheme.typography.titleSmall,
              fontWeight = FontWeight.SemiBold,
              color = MaterialTheme.colorScheme.onPrimary
            )
          }
        }
      }
    }
  }

  if (showPathGuide) {
    AlertDialog(
      onDismissRequest = { showPathGuide = false },
      shape = RoundedCornerShape(24.dp),
      containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
      title = { Text("Shizuku 扫描路径说明") },
      text = {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
          Text(
            text = "• QQ / TIM：\nAndroid/data/com.tencent.mobileqq/Tencent/QQ_Favorite、chatpic、MobileQQ/diskcache、QQfile_recv、.emotionsm 与 nt_qq",
            style = MaterialTheme.typography.bodySmall
          )
          Text(
            text = "• 微信：\nAndroid/data/com.tencent.mm/MicroMsg/*/emoji、image2 与 WeiXin",
            style = MaterialTheme.typography.bodySmall
          )
          Text(
            text = "• Telegram / WhatsApp / Discord：\nAndroid/media/org.telegram.messenger(.web)/Telegram/、Android/data/org.telegram.messenger(.web)/cache、WhatsApp Stickers、Discord image cache",
            style = MaterialTheme.typography.bodySmall
          )
          Text(
            text = "已内置无后缀文件魔数探测与微信 .dat 单字节异或自动解码；点击缩略图多选后一键导入，自动 SHA-256 去重与离线中文 OCR。",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
          )
        }
      },
      confirmButton = {
        Button(onClick = { showPathGuide = false }, shape = CircleShape) {
          Text("知道了")
        }
      }
    )
  }
}

@Composable
private fun ShizukuCacheTile(
  entry: ShizukuCacheEntry,
  isSelected: Boolean,
  showSourceBadge: Boolean,
  onToggle: () -> Unit
) {
  val shape = RoundedCornerShape(15.dp)
  var loaded by remember(entry.path) { mutableStateOf(false) }
  var bitmap by remember(entry.path) { mutableStateOf<ImageBitmap?>(null) }

  LaunchedEffect(entry.path) {
    bitmap = ShizukuCacheImporter.loadThumbnail(entry.path)
    loaded = true
  }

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
      .clickable(onClick = onToggle),
    contentAlignment = Alignment.Center
  ) {
    val bmp = bitmap
    when {
      bmp != null -> {
        Image(
          bitmap = bmp,
          contentDescription = entry.fileName,
          contentScale = ContentScale.Crop,
          modifier = Modifier.fillMaxSize()
        )
      }
      !loaded -> {
        CircularProgressIndicator(
          strokeWidth = 1.8.dp,
          modifier = Modifier.size(18.dp),
          color = MaterialTheme.colorScheme.primary.copy(alpha = 0.55f)
        )
      }
      else -> {
        Column(
          horizontalAlignment = Alignment.CenterHorizontally,
          verticalArrangement = Arrangement.spacedBy(2.dp),
          modifier = Modifier.padding(6.dp)
        ) {
          Icon(
            Icons.Outlined.BrokenImage,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.5f),
            modifier = Modifier.size(20.dp)
          )
          Text(
            text = entry.fileName.take(8),
            fontSize = 8.sp,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.65f)
          )
        }
      }
    }

    if (isSelected) {
      Icon(
        imageVector = Icons.Rounded.CheckCircle,
        contentDescription = "已选中",
        tint = MaterialTheme.colorScheme.primary,
        modifier = Modifier
          .align(Alignment.TopEnd)
          .padding(5.dp)
          .size(22.dp)
          .background(Color.White, CircleShape)
      )
    }

    if (showSourceBadge) {
      Surface(
        shape = CircleShape,
        color = Color.Black.copy(alpha = 0.56f),
        modifier = Modifier
          .align(Alignment.BottomStart)
          .padding(5.dp)
      ) {
        Text(
          text = entry.source.label,
          fontSize = 8.5.sp,
          lineHeight = 10.sp,
          maxLines = 1,
          color = Color.White,
          modifier = Modifier.padding(horizontal = 5.dp, vertical = 2.dp)
        )
      }
    }
  }
}
