package com.example.memevault.ui.main

import android.os.Build
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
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
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.outlined.AutoFixHigh
import androidx.compose.material.icons.outlined.CloudDownload
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.FolderZip
import androidx.compose.material.icons.outlined.Forum
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.RadioButtonUnchecked
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import coil3.decode.BitmapFactoryDecoder
import coil3.request.ImageRequest
import com.example.memevault.R
import com.example.memevault.data.BoundGitHubRepo
import com.example.memevault.data.DirectShareTarget
import com.example.memevault.data.GridContentMode
import com.example.memevault.data.M3PaletteSeed
import com.example.memevault.data.MemeCollection
import com.example.memevault.data.MemeItem
import com.example.memevault.data.RepoSyncProgress
import com.example.memevault.data.SimilarGroup
import com.example.memevault.data.ThemeMode
import com.example.memevault.engine.MemeSender
import java.io.File
import kotlin.math.roundToInt

@Composable
fun SimilarCleanupScreen(
  groups: List<SimilarGroup>,
  threshold: Int,
  fileFor: (MemeItem) -> File,
  onThresholdChange: (Int) -> Unit,
  onDeleteSelected: (Set<Long>) -> Unit,
  onBack: () -> Unit
) {
  var markedForDelete by remember(groups) { mutableStateOf(emptySet<Long>()) }

  Column(
    modifier = Modifier
      .fillMaxSize()
      .background(MaterialTheme.colorScheme.background)
      .statusBarsPadding()
      .navigationBarsPadding()
  ) {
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
        Text("相似图去重", style = MaterialTheme.typography.titleLarge)
      }
      if (groups.isNotEmpty()) {
        FilledTonalButton(
          onClick = {
            markedForDelete = groups.flatMap { it.memes.drop(1).map { m -> m.id } }.toSet()
          },
          shape = CircleShape,
          contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp)
        ) {
          Text("勾选低清副本", style = MaterialTheme.typography.labelLarge)
        }
      }
    }

    LazyColumn(
      modifier = Modifier
        .weight(1f)
        .fillMaxWidth(),
      contentPadding = PaddingValues(16.dp),
      verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
      item {
        Surface(
          shape = RoundedCornerShape(20.dp),
          color = MaterialTheme.colorScheme.surfaceContainerLow,
          modifier = Modifier.fillMaxWidth()
        ) {
          Column(modifier = Modifier.padding(horizontal = 16.dp, vertical = 14.dp)) {
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
              Text("pHash 汉明距离阈值", style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold)
              Surface(shape = CircleShape, color = MaterialTheme.colorScheme.primaryContainer) {
                Text(
                  text = "≤ $threshold / 64",
                  style = MaterialTheme.typography.labelMedium,
                  color = MaterialTheme.colorScheme.onPrimaryContainer,
                  modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp)
                )
              }
            }
            Slider(
              value = threshold.toFloat(),
              onValueChange = { onThresholdChange(it.roundToInt()) },
              valueRange = 0f..16f,
              steps = 0
            )
            Text(
              text = "数值越小匹配越严格；每组按分辨率从高到低排布，绝不自动误删。",
              style = MaterialTheme.typography.bodySmall,
              color = MaterialTheme.colorScheme.onSurfaceVariant
            )
          }
        }
      }

      if (groups.isEmpty()) {
        item {
          Surface(
            shape = RoundedCornerShape(24.dp),
            color = MaterialTheme.colorScheme.surfaceContainerLow,
            modifier = Modifier
              .fillMaxWidth()
              .padding(top = 18.dp)
          ) {
            Column(
              modifier = Modifier.padding(vertical = 40.dp, horizontal = 24.dp),
              horizontalAlignment = Alignment.CenterHorizontally,
              verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
              Icon(
                Icons.Rounded.CheckCircle,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(38.dp)
              )
              Text("没有发现相似重复表情", style = MaterialTheme.typography.titleMedium)
              Text(
                text = "当前阈值下表情库十分干净，可向右调大阈值排查近似构图或压缩副本",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
              )
            }
          }
        }
      } else {
        items(groups, key = { it.id }) { group ->
          Surface(
            shape = RoundedCornerShape(20.dp),
            color = MaterialTheme.colorScheme.surfaceContainerLow,
            modifier = Modifier.fillMaxWidth()
          ) {
            Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
              Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text("相似组 #${group.id} · ${group.memes.size} 张", style = MaterialTheme.typography.labelLarge)
                Text(
                  text = "视觉距离 ≤ ${group.maxDistance}",
                  style = MaterialTheme.typography.labelMedium,
                  color = MaterialTheme.colorScheme.primary
                )
              }

              LazyRow(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                items(group.memes, key = { it.id }) { meme ->
                  val isMarked = meme.id in markedForDelete
                  Column(
                    modifier = Modifier
                      .width(120.dp)
                      .clip(RoundedCornerShape(14.dp))
                      .background(MaterialTheme.colorScheme.surfaceContainerHigh)
                      .then(
                        if (isMarked) {
                          Modifier.border(2.dp, MaterialTheme.colorScheme.error, RoundedCornerShape(14.dp))
                        } else {
                          Modifier
                        }
                      )
                      .clickable {
                        markedForDelete = if (isMarked) markedForDelete - meme.id else markedForDelete + meme.id
                      }
                      .padding(6.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                  ) {
                    Box(
                      modifier = Modifier
                        .fillMaxWidth()
                        .aspectRatio(1f)
                        .clip(RoundedCornerShape(10.dp))
                        .background(MaterialTheme.colorScheme.surfaceContainerLowest)
                    ) {
                      val context = LocalContext.current
                      val thumbReq = remember(meme.fileName) {
                        ImageRequest.Builder(context)
                          .data(fileFor(meme))
                          .size(256)
                          .apply {
                            if (meme.isAnimated) decoderFactory(BitmapFactoryDecoder.Factory())
                          }
                          .build()
                      }
                      AsyncImage(
                        model = thumbReq,
                        contentDescription = meme.cardTitle,
                        contentScale = ContentScale.Fit,
                        modifier = Modifier
                          .fillMaxSize()
                          .padding(3.dp)
                      )
                      Icon(
                        imageVector = if (isMarked) Icons.Rounded.CheckCircle else Icons.Rounded.RadioButtonUnchecked,
                        contentDescription = null,
                        tint = if (isMarked) MaterialTheme.colorScheme.error else Color.White,
                        modifier = Modifier
                          .align(Alignment.TopEnd)
                          .padding(4.dp)
                          .size(20.dp)
                          .background(Color.Black.copy(alpha = 0.38f), CircleShape)
                      )
                    }
                    Text("${meme.width}×${meme.height}", style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.SemiBold)
                    val kb = (meme.fileSize / 1024.0).coerceAtLeast(1.0)
                    Text(
                      text = "${"%.0f".format(kb)} KB · ${meme.fileName.substringAfterLast('.').uppercase()}",
                      style = MaterialTheme.typography.labelSmall,
                      color = MaterialTheme.colorScheme.onSurfaceVariant,
                      maxLines = 1,
                      overflow = TextOverflow.Ellipsis
                    )
                  }
                }
              }
            }
          }
        }
      }
    }

    if (groups.isNotEmpty()) {
      Box(
        modifier = Modifier
          .fillMaxWidth()
          .background(MaterialTheme.colorScheme.surfaceContainerLow)
          .padding(horizontal = 16.dp, vertical = 12.dp)
      ) {
        Button(
          onClick = {
            if (markedForDelete.isNotEmpty()) {
              onDeleteSelected(markedForDelete)
              markedForDelete = emptySet()
            }
          },
          enabled = markedForDelete.isNotEmpty(),
          colors = ButtonDefaults.buttonColors(
            containerColor = MaterialTheme.colorScheme.error,
            contentColor = MaterialTheme.colorScheme.onError
          ),
          shape = CircleShape,
          modifier = Modifier
            .fillMaxWidth()
            .height(48.dp)
        ) {
          Icon(Icons.Outlined.DeleteOutline, contentDescription = null, modifier = Modifier.size(18.dp))
          Spacer(Modifier.width(6.dp))
          Text(
            text = if (markedForDelete.isEmpty()) "点选上方图片标记要清理的副本" else "安全清理已选的 ${markedForDelete.size} 张副本",
            fontWeight = FontWeight.SemiBold
          )
        }
      }
    }
  }
}

@Composable
fun GitHubReposScreen(
  repos: List<BoundGitHubRepo>,
  syncProgress: RepoSyncProgress,
  isImporting: Boolean,
  bundledTotal: Int,
  onImportAllBundled: () -> Unit,
  onImportSingleBundled: (String) -> Unit,
  onSyncOnline: (BoundGitHubRepo) -> Unit,
  onOpenBindDialog: () -> Unit,
  onUnbindCustomRepo: (String) -> Unit,
  onBack: () -> Unit
) {
  Column(
    modifier = Modifier
      .fillMaxSize()
      .background(MaterialTheme.colorScheme.background)
      .statusBarsPadding()
      .navigationBarsPadding()
  ) {
    Row(
      modifier = Modifier
        .fillMaxWidth()
        .padding(start = 8.dp, end = 14.dp, top = 8.dp, bottom = 8.dp),
      verticalAlignment = Alignment.CenterVertically,
      horizontalArrangement = Arrangement.SpaceBetween
    ) {
      Row(verticalAlignment = Alignment.CenterVertically) {
        IconButton(onClick = onBack) {
          Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = "返回")
        }
        Text("GitHub 动漫表情仓库", style = MaterialTheme.typography.titleLarge)
      }
      FilledTonalButton(
        onClick = onOpenBindDialog,
        shape = CircleShape,
        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp)
      ) {
        Icon(Icons.Rounded.Add, contentDescription = null, modifier = Modifier.size(16.dp))
        Spacer(Modifier.width(4.dp))
        Text("绑定仓库", style = MaterialTheme.typography.labelLarge)
      }
    }

    LazyColumn(
      modifier = Modifier
        .weight(1f)
        .fillMaxWidth(),
      contentPadding = PaddingValues(16.dp),
      verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
      // Hero Banner for bundled real test stickers
      item {
        Surface(
          shape = RoundedCornerShape(24.dp),
          color = MaterialTheme.colorScheme.primaryContainer,
          modifier = Modifier.fillMaxWidth()
        ) {
          Column(
            modifier = Modifier.padding(18.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
          ) {
            Row(
              modifier = Modifier.fillMaxWidth(),
              verticalAlignment = Alignment.CenterVertically,
              horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
              Image(
                painter = painterResource(R.drawable.mascot_chibi),
                contentDescription = "MemeVault 看板娘",
                contentScale = ContentScale.Fit,
                modifier = Modifier.size(76.dp)
              )
              Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(4.dp)
              ) {
                Text(
                  text = "真实开源动漫 / AI 小人测试库",
                  style = MaterialTheme.typography.titleMedium,
                  color = MaterialTheme.colorScheme.onPrimaryContainer
                )
                Text(
                  text = "直接下载自真实 GitHub 仓库，涵盖 AI 鲸鱼娘、seio 娘透明 GIF、GPT 白龙娘 Q版与经典动漫角色；离线可导入 $bundledTotal 张，联网可持续拉取。",
                  style = MaterialTheme.typography.bodySmall,
                  color = MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.86f)
                )
              }
            }
            Button(
              onClick = onImportAllBundled,
              enabled = !isImporting && !syncProgress.isRunning,
              shape = CircleShape,
              modifier = Modifier.fillMaxWidth()
            ) {
              Icon(Icons.Outlined.FolderZip, contentDescription = null, modifier = Modifier.size(18.dp))
              Spacer(Modifier.width(6.dp))
              Text("一键导入全部预置真实测试图（$bundledTotal 张）", fontWeight = FontWeight.SemiBold)
            }
          }
        }
      }

      if (syncProgress.isRunning) {
        item {
          Surface(
            shape = RoundedCornerShape(18.dp),
            color = MaterialTheme.colorScheme.secondaryContainer,
            modifier = Modifier.fillMaxWidth()
          ) {
            Column(
              modifier = Modifier.padding(14.dp),
              verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
              Text(
                text = if (syncProgress.total > 0) {
                  "正在从「${syncProgress.repoTitle}」下载：${syncProgress.completed} / ${syncProgress.total}"
                } else {
                  "正在读取「${syncProgress.repoTitle}」仓库目录…"
                },
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.onSecondaryContainer
              )
              if (syncProgress.total > 0) {
                LinearProgressIndicator(
                  progress = { syncProgress.completed.toFloat() / syncProgress.total.coerceAtLeast(1) },
                  modifier = Modifier.fillMaxWidth()
                )
              } else {
                LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
              }
            }
          }
        }
      }

      items(repos, key = { it.id }) { repo ->
        Surface(
          shape = RoundedCornerShape(22.dp),
          color = MaterialTheme.colorScheme.surfaceContainerLow,
          modifier = Modifier.fillMaxWidth()
        ) {
          Column(
            modifier = Modifier.padding(15.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
          ) {
            Row(
              modifier = Modifier.fillMaxWidth(),
              verticalAlignment = Alignment.CenterVertically,
              horizontalArrangement = Arrangement.SpaceBetween
            ) {
              Row(
                modifier = Modifier.weight(1f),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
              ) {
                Surface(
                  shape = RoundedCornerShape(14.dp),
                  color = MaterialTheme.colorScheme.surfaceContainerHigh,
                  modifier = Modifier.size(42.dp)
                ) {
                  Box(contentAlignment = Alignment.Center) {
                    Text(repo.emoji, style = MaterialTheme.typography.titleMedium)
                  }
                }
                Column(modifier = Modifier.weight(1f)) {
                  Text(
                    text = repo.title,
                    style = MaterialTheme.typography.titleSmall,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                  )
                  Text(
                    text = if (repo.subpath.isNotBlank()) "${repo.repoSlug}/${repo.subpath}" else repo.repoSlug,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.primary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                  )
                }
              }

              if (repo.isCustom) {
                IconButton(onClick = { onUnbindCustomRepo(repo.id) }, modifier = Modifier.size(32.dp)) {
                  Icon(
                    Icons.Outlined.DeleteOutline,
                    contentDescription = "移除绑定",
                    tint = MaterialTheme.colorScheme.error,
                    modifier = Modifier.size(18.dp)
                  )
                }
              }
            }

            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
              Surface(
                shape = CircleShape,
                color = MaterialTheme.colorScheme.surfaceContainerHigh
              ) {
                Text(
                  text = repo.styleTag,
                  style = MaterialTheme.typography.labelSmall,
                  color = MaterialTheme.colorScheme.onSurfaceVariant,
                  modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                )
              }
            }

            Text(
              text = "协议 / 署名：${repo.license}",
              style = MaterialTheme.typography.bodySmall,
              color = MaterialTheme.colorScheme.onSurfaceVariant
            )

            Row(
              modifier = Modifier.fillMaxWidth(),
              horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
              if (repo.bundledCount > 0) {
                FilledTonalButton(
                  onClick = { onImportSingleBundled(repo.id) },
                  enabled = !isImporting && !syncProgress.isRunning,
                  shape = CircleShape,
                  contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
                  modifier = Modifier.weight(1f)
                ) {
                  Text("导入内置 ${repo.bundledCount} 张", style = MaterialTheme.typography.labelLarge)
                }
              }
              FilledTonalButton(
                onClick = { onSyncOnline(repo) },
                enabled = !isImporting && !syncProgress.isRunning,
                shape = CircleShape,
                colors = ButtonDefaults.filledTonalButtonColors(
                  containerColor = MaterialTheme.colorScheme.surfaceContainerHighest,
                  contentColor = MaterialTheme.colorScheme.onSurface
                ),
                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
                modifier = Modifier.weight(1f)
              ) {
                Icon(Icons.Outlined.CloudDownload, contentDescription = null, modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(5.dp))
                Text("联网拉取更多", style = MaterialTheme.typography.labelLarge)
              }
            }
          }
        }
      }
    }
  }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SettingsScreen(
  state: MemeVaultUiState,
  onThemeChange: (ThemeMode) -> Unit,
  onPaletteSeedChange: (M3PaletteSeed) -> Unit,
  onGridContentModeChange: (GridContentMode) -> Unit,
  onDefaultShareTargetChange: (DirectShareTarget) -> Unit,
  onTapDirectSendChange: (Boolean) -> Unit,
  onLongPressDragChange: (Boolean) -> Unit,
  onConvertStaticGifChange: (Boolean) -> Unit,
  onAnimateGifsChange: (Boolean) -> Unit,
  onReScanOcr: () -> Unit,
  onOpenChatImport: () -> Unit,
  onOpenGitHubRepos: () -> Unit,
  onImportBundledGitHub: () -> Unit,
  onBack: () -> Unit
) {
  val settings = state.settings
  val supportsDynamicColor = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S

  Column(
    modifier = Modifier
      .fillMaxSize()
      .background(MaterialTheme.colorScheme.background)
      .statusBarsPadding()
      .navigationBarsPadding()
  ) {
    Row(
      modifier = Modifier
        .fillMaxWidth()
        .padding(horizontal = 8.dp, vertical = 8.dp),
      verticalAlignment = Alignment.CenterVertically
    ) {
      IconButton(onClick = onBack) {
        Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = "返回")
      }
      Text("设置", style = MaterialTheme.typography.titleLarge)
    }

    Column(
      modifier = Modifier
        .weight(1f)
        .verticalScroll(rememberScrollState())
        .padding(16.dp),
      verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
      // Vault Brand Mascot & Statistics Summary
      Surface(
        shape = RoundedCornerShape(24.dp),
        color = MaterialTheme.colorScheme.primaryContainer,
        modifier = Modifier.fillMaxWidth()
      ) {
        Column(
          modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 16.dp),
          verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
          Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(14.dp)
          ) {
            Image(
              painter = painterResource(R.drawable.mascot_chibi),
              contentDescription = "MemeVault 看板娘小宝",
              contentScale = ContentScale.Fit,
              modifier = Modifier.size(82.dp)
            )
            Column(
              modifier = Modifier.weight(1f),
              verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
              Text(
                text = "MemeVault · 小鲸宝",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onPrimaryContainer
              )
              Text(
                text = "二次元表情包收纳宝库 · 离线 OCR 检索 & 一键直发",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.82f)
              )
            }
          }

          Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceEvenly
          ) {
            StatCell("总表情", "${state.allMemes.size}")
            StatCell("已 OCR", "${state.ocrIndexedCount}")
            StatCell("动图", "${state.animatedCount}")
            val mb = state.totalBytes / (1024.0 * 1024.0)
            StatCell("占用", if (mb < 0.1 && state.totalBytes > 0) "<0.1M" else "%.1fM".format(mb))
          }
        }
      }

      // Group 1: Material 3 Expressive + Dynamic Color Appearance (Segmented Cards, zero dividers)
      SettingsSection(title = "Material 3 外观与动态取色") {
        SegmentedCardItem(SegmentPosition.FIRST) {
          Column(
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
          ) {
            Text("深浅模式", style = MaterialTheme.typography.bodyLarge)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
              ThemeMode.entries.forEach { mode ->
                val selected = settings.themeMode == mode
                Surface(
                  onClick = { onThemeChange(mode) },
                  shape = if (selected) CircleShape else RoundedCornerShape(12.dp),
                  color = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surfaceContainerHigh
                ) {
                  Text(
                    text = mode.label,
                    style = MaterialTheme.typography.labelLarge,
                    color = if (selected) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 7.dp)
                  )
                }
              }
            }
          }
        }

        SegmentedCardItem(SegmentPosition.MIDDLE) {
          Column(
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
          ) {
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
              Text("动态取色与色彩种子", style = MaterialTheme.typography.bodyLarge)
              Text(
                text = if (supportsDynamicColor) {
                  "选「跟随壁纸」自动提取 Android 系统壁纸色阶，或切换 4 套精选色板"
                } else {
                  "当前系统低于 Android 12，「跟随壁纸」将自动使用鼠尾草绿色板"
                },
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
              )
            }
            FlowRow(
              horizontalArrangement = Arrangement.spacedBy(8.dp),
              verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
              M3PaletteSeed.entries.forEach { seed ->
                val selected = settings.paletteSeed == seed
                Surface(
                  onClick = { onPaletteSeedChange(seed) },
                  shape = if (selected) CircleShape else RoundedCornerShape(12.dp),
                  color = if (selected) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceContainerHigh
                ) {
                  Row(
                    modifier = Modifier.padding(horizontal = 11.dp, vertical = 7.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                  ) {
                    Box(
                      modifier = Modifier
                        .size(12.dp)
                        .clip(CircleShape)
                        .background(Color(seed.previewHex))
                    )
                    Text(
                      text = seed.label,
                      style = MaterialTheme.typography.labelMedium,
                      fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                      color = if (selected) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurface
                    )
                  }
                }
              }
            }
          }
        }

        SegmentedCardItem(SegmentPosition.MIDDLE) {
          Column(
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 14.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
          ) {
            Text("网格构图方式", style = MaterialTheme.typography.bodyLarge)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
              GridContentMode.entries.forEach { mode ->
                val selected = settings.gridContentMode == mode
                Surface(
                  onClick = { onGridContentModeChange(mode) },
                  shape = if (selected) CircleShape else RoundedCornerShape(12.dp),
                  color = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surfaceContainerHigh
                ) {
                  Text(
                    text = mode.label,
                    style = MaterialTheme.typography.labelLarge,
                    color = if (selected) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 7.dp)
                  )
                }
              }
            }
            Text(
              text = "推荐「完整留白」以完整露出动漫角色与底部台词，不被裁切。",
              style = MaterialTheme.typography.bodySmall,
              color = MaterialTheme.colorScheme.onSurfaceVariant
            )
          }
        }

        SegmentedCardItem(SegmentPosition.LAST) {
          SettingsToggleItem(
            title = "网格内自动播放动图",
            subtitle = "支持 GIF 与动态 WebP；关闭后仅点击大图时播放",
            checked = settings.animateGridGifs,
            onCheckedChange = onAnimateGifsChange
          )
        }
      }

      // Group 2: Direct Chat Sending (WeChat / QQ / Drag-and-Drop)
      SettingsSection(title = "微信 / QQ 一步直发") {
        SegmentedCardItem(SegmentPosition.FIRST) {
          Column(
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 14.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
          ) {
            Text("默认直发软件", style = MaterialTheme.typography.bodyLarge)
            Text(
              text = "已自动检测到你手机上安装的聊天软件，开启「单击直发」后点击表情直接跳该应用选好友发送",
              style = MaterialTheme.typography.bodySmall,
              color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            val settingsContext = LocalContext.current
            val targetChoices = (state.installedShareTargets + DirectShareTarget.SYSTEM_CHOOSER).distinct()
            FlowRow(
              horizontalArrangement = Arrangement.spacedBy(8.dp),
              verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
              targetChoices.forEach { target ->
                val selected = settings.defaultShareTarget == target
                val iconBmp = remember(target) {
                  if (target == DirectShareTarget.SYSTEM_CHOOSER) null
                  else MemeSender.loadAppIconBitmap(settingsContext, target, sizePx = 64)
                }
                Surface(
                  onClick = { onDefaultShareTargetChange(target) },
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
                      text = target.label,
                      style = MaterialTheme.typography.labelLarge,
                      color = if (selected) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurface
                    )
                  }
                }
              }
            }
          }
        }
        SegmentedCardItem(SegmentPosition.MIDDLE) {
          SettingsToggleItem(
            title = "单击网格直接跳转发送",
            subtitle = "开启后单击画廊表情直接拉起「${settings.defaultShareTarget.label}」选好友；关闭则先看大图",
            checked = settings.tapForDirectSend,
            onCheckedChange = onTapDirectSendChange
          )
        }
        SegmentedCardItem(SegmentPosition.MIDDLE) {
          SettingsToggleItem(
            title = "小窗长按拖入微信 / QQ",
            subtitle = "配合系统自由浮窗或分屏，长按网格表情直接拖进聊天框松手发送（开启时暂替长按多选）",
            checked = settings.longPressDragToChat,
            onCheckedChange = onLongPressDragChange
          )
        }
        SegmentedCardItem(SegmentPosition.LAST) {
          SettingsToggleItem(
            title = "静态图编码为真·单帧 GIF 发送",
            subtitle = "默认关闭按原图发送（静态 WebP 自动转 PNG）；开启后编码为标准单帧 GIF89a，便于微信存自定义表情",
            checked = settings.convertStaticToRealGif,
            onCheckedChange = onConvertStaticGifChange
          )
        }
      }

      // Group 3: Chat Import, GitHub Repositories & Offline OCR
      SettingsSection(title = "多渠道导入与离线检索") {
        SegmentedCardItem(SegmentPosition.FIRST) {
          Row(
            modifier = Modifier
              .fillMaxWidth()
              .clickable(onClick = onOpenChatImport)
              .padding(horizontal = 16.dp, vertical = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
          ) {
            Column(modifier = Modifier.weight(1f)) {
              Text("从微信 / QQ / Telegram 等聊天软件导入", style = MaterialTheme.typography.bodyLarge)
              Text(
                "自动识别各聊天软件相册，支持智能筛选表情包与剪贴板 / 文件夹导入",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
              )
            }
            Icon(Icons.Outlined.Forum, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(21.dp))
          }
        }
        SegmentedCardItem(SegmentPosition.MIDDLE) {
          Row(
            modifier = Modifier
              .fillMaxWidth()
              .clickable(onClick = onOpenGitHubRepos)
              .padding(horizontal = 16.dp, vertical = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
          ) {
            Column(modifier = Modifier.weight(1f)) {
              Text("管理已绑定的 GitHub 动漫表情仓库", style = MaterialTheme.typography.bodyLarge)
              Text(
                "已绑定 ${state.boundRepos.size} 个真实仓库 · 支持联网拉取与自定义绑定",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
              )
            }
            Icon(Icons.Outlined.CloudDownload, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(21.dp))
          }
        }
        SegmentedCardItem(SegmentPosition.MIDDLE) {
          Row(
            modifier = Modifier
              .fillMaxWidth()
              .clickable(onClick = onImportBundledGitHub)
              .padding(horizontal = 16.dp, vertical = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
          ) {
            Column(modifier = Modifier.weight(1f)) {
              Text("导入内置 GitHub 真实测试表情包", style = MaterialTheme.typography.bodyLarge)
              Text(
                "一键离线导入预置的 ${state.bundledTestCount} 张真实动漫/AI 小人 PNG、GIF 与 WebP",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
              )
            }
            Icon(Icons.Outlined.FolderZip, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(20.dp))
          }
        }
        SegmentedCardItem(SegmentPosition.LAST) {
          Row(
            modifier = Modifier
              .fillMaxWidth()
              .clickable(onClick = onReScanOcr)
              .padding(horizontal = 16.dp, vertical = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
          ) {
            Column(modifier = Modifier.weight(1f)) {
              Text("重扫离线中文 OCR", style = MaterialTheme.typography.bodyLarge)
              Text("仅使用本地 ML Kit 引擎补充未识别图片的文字索引", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Icon(Icons.Outlined.AutoFixHigh, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(20.dp))
          }
        }
      }
    }
  }
}

private enum class SegmentPosition { SINGLE, FIRST, MIDDLE, LAST }

@Composable
private fun SegmentedCardItem(
  position: SegmentPosition,
  content: @Composable () -> Unit
) {
  val shape = when (position) {
    SegmentPosition.SINGLE -> RoundedCornerShape(22.dp)
    SegmentPosition.FIRST -> RoundedCornerShape(topStart = 22.dp, topEnd = 22.dp, bottomStart = 6.dp, bottomEnd = 6.dp)
    SegmentPosition.MIDDLE -> RoundedCornerShape(6.dp)
    SegmentPosition.LAST -> RoundedCornerShape(topStart = 6.dp, topEnd = 6.dp, bottomStart = 22.dp, bottomEnd = 22.dp)
  }
  Surface(
    shape = shape,
    color = MaterialTheme.colorScheme.surfaceContainerLow,
    modifier = Modifier.fillMaxWidth()
  ) {
    content()
  }
}

@Composable
private fun SettingsSection(title: String, content: @Composable () -> Unit) {
  Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
    Text(
      text = title,
      style = MaterialTheme.typography.labelMedium,
      color = MaterialTheme.colorScheme.primary,
      modifier = Modifier.padding(start = 8.dp)
    )
    Column(verticalArrangement = Arrangement.spacedBy(2.5.dp)) {
      content()
    }
  }
}

@Composable
private fun SettingsToggleItem(
  title: String,
  subtitle: String,
  checked: Boolean,
  onCheckedChange: (Boolean) -> Unit
) {
  Row(
    modifier = Modifier
      .fillMaxWidth()
      .clickable { onCheckedChange(!checked) }
      .padding(horizontal = 16.dp, vertical = 13.dp),
    verticalAlignment = Alignment.CenterVertically,
    horizontalArrangement = Arrangement.SpaceBetween
  ) {
    Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
      Text(title, style = MaterialTheme.typography.bodyLarge)
      Text(subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
    Switch(checked = checked, onCheckedChange = onCheckedChange)
  }
}

@Composable
private fun StatCell(label: String, value: String) {
  Column(horizontalAlignment = Alignment.CenterHorizontally) {
    Text(value, style = MaterialTheme.typography.titleLarge, color = MaterialTheme.colorScheme.onPrimaryContainer)
    Text(label, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.78f))
  }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun BindGitHubRepoDialog(
  onConfirm: (rawSpec: String, title: String, subpath: String) -> Unit,
  onDismiss: () -> Unit
) {
  var repoInput by remember { mutableStateOf("") }
  var subpathInput by remember { mutableStateOf("") }
  var titleInput by remember { mutableStateOf("") }

  val quickPresets = listOf(
    Triple("泉此方 · 幸运星", "GitHub-Inull/konata-meme-pack", "memes/happy"),
    Triple("B站表情包", "walinejs/emojis", "bilibili"),
    Triple("B站萌系 bmoji", "walinejs/emojis", "bmoji")
  )

  AlertDialog(
    onDismissRequest = onDismiss,
    containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
    shape = RoundedCornerShape(24.dp),
    title = { Text("绑定自定义 GitHub 仓库", style = MaterialTheme.typography.titleMedium) },
    text = {
      Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text(
          text = "输入任意公开 GitHub 表情包仓库地址（owner/repo 或完整链接），绑定后即可一键联网下载测试：",
          style = MaterialTheme.typography.bodySmall,
          color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        FlowRow(
          horizontalArrangement = Arrangement.spacedBy(6.dp),
          verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
          quickPresets.forEach { (presetName, slug, path) ->
            Surface(
              onClick = {
                titleInput = presetName
                repoInput = slug
                subpathInput = path
              },
              shape = CircleShape,
              color = MaterialTheme.colorScheme.secondaryContainer
            ) {
              Text(
                text = "+ $presetName",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSecondaryContainer,
                modifier = Modifier.padding(horizontal = 9.dp, vertical = 5.dp)
              )
            }
          }
        }
        OutlinedTextField(
          value = repoInput,
          onValueChange = { repoInput = it },
          label = { Text("仓库（如 owner/repo）") },
          placeholder = { Text("GitHub-Inull/konata-meme-pack") },
          singleLine = true,
          shape = RoundedCornerShape(14.dp),
          modifier = Modifier.fillMaxWidth()
        )
        OutlinedTextField(
          value = subpathInput,
          onValueChange = { subpathInput = it },
          label = { Text("图片目录路径（可选）") },
          placeholder = { Text("例如：stickers 或 memes/happy") },
          singleLine = true,
          shape = RoundedCornerShape(14.dp),
          modifier = Modifier.fillMaxWidth()
        )
        OutlinedTextField(
          value = titleInput,
          onValueChange = { titleInput = it },
          label = { Text("分组显示名（可选）") },
          placeholder = { Text("例如：泉此方表情包") },
          singleLine = true,
          shape = RoundedCornerShape(14.dp),
          modifier = Modifier.fillMaxWidth()
        )
      }
    },
    confirmButton = {
      Button(
        onClick = { onConfirm(repoInput, titleInput, subpathInput) },
        enabled = repoInput.trim().contains('/'),
        shape = CircleShape
      ) { Text("绑定") }
    },
    dismissButton = {
      TextButton(onClick = onDismiss) { Text("取消") }
    }
  )
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun CreateCollectionDialog(
  onConfirm: (name: String, emoji: String) -> Unit,
  onDismiss: () -> Unit
) {
  var name by remember { mutableStateOf("") }
  val emojiOptions = listOf("📁", "🐳", "🐉", "🎀", "⚡", "🔥", "🐱", "😂", "💼", "✨")
  var chosenEmoji by remember { mutableStateOf("📁") }

  AlertDialog(
    onDismissRequest = onDismiss,
    containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
    shape = RoundedCornerShape(24.dp),
    title = { Text("新建表情分组", style = MaterialTheme.typography.titleMedium) },
    text = {
      Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        OutlinedTextField(
          value = name,
          onValueChange = { name = it },
          label = { Text("分组名称") },
          placeholder = { Text("例如：动漫小人、科研摸鱼") },
          singleLine = true,
          shape = RoundedCornerShape(14.dp),
          modifier = Modifier.fillMaxWidth()
        )
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
          emojiOptions.forEach { em ->
            val selected = chosenEmoji == em
            Surface(
              onClick = { chosenEmoji = em },
              shape = if (selected) CircleShape else RoundedCornerShape(10.dp),
              color = if (selected) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceContainerLow
            ) {
              Text(em, modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp))
            }
          }
        }
      }
    },
    confirmButton = {
      Button(onClick = { onConfirm(name, chosenEmoji) }, enabled = name.trim().isNotEmpty(), shape = CircleShape) {
        Text("创建")
      }
    },
    dismissButton = {
      TextButton(onClick = onDismiss) { Text("取消") }
    }
  )
}

@Composable
fun BatchAddCollectionDialog(
  collections: List<MemeCollection>,
  selectedCount: Int,
  onPickCollection: (Long) -> Unit,
  onDismiss: () -> Unit
) {
  AlertDialog(
    onDismissRequest = onDismiss,
    containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
    shape = RoundedCornerShape(24.dp),
    title = { Text("将 $selectedCount 张表情加入分组", style = MaterialTheme.typography.titleMedium) },
    text = {
      if (collections.isEmpty()) {
        Text("当前还没有自定义分组，请先新建一个分组。")
      } else {
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
          collections.forEach { col ->
            Surface(
              shape = RoundedCornerShape(14.dp),
              color = MaterialTheme.colorScheme.surfaceContainerLow,
              modifier = Modifier
                .fillMaxWidth()
                .clickable { onPickCollection(col.id) }
            ) {
              Row(
                modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
              ) {
                Text("${col.emoji}  ${col.name}", style = MaterialTheme.typography.bodyLarge)
                Text("${col.memeCount} 张", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
              }
            }
          }
        }
      }
    },
    confirmButton = {},
    dismissButton = {
      TextButton(onClick = onDismiss) { Text("关闭") }
    }
  )
}
