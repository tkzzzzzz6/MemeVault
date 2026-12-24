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
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.OpenInNew
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.outlined.AutoFixHigh
import androidx.compose.material.icons.outlined.Backup
import androidx.compose.material.icons.outlined.CloudDownload
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.FolderZip
import androidx.compose.material.icons.outlined.Forum
import androidx.compose.material.icons.outlined.Restore
import androidx.compose.material.icons.outlined.SystemUpdate
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.RadioButtonUnchecked
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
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
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import coil3.compose.AsyncImage
import coil3.decode.BitmapFactoryDecoder
import coil3.request.ImageRequest
import com.example.memevault.R
import com.example.memevault.data.AppUpdateState
import com.example.memevault.data.DirectShareTarget
import com.example.memevault.data.GridContentMode
import com.example.memevault.data.IndexingPauseReason
import com.example.memevault.data.M3PaletteSeed
import com.example.memevault.data.MemeCollection
import com.example.memevault.data.MemeItem
import com.example.memevault.data.ReleaseNoteCategory
import com.example.memevault.data.ReleaseNoteSection
import com.example.memevault.data.SemanticModelChannel
import com.example.memevault.data.SemanticModelPhase
import com.example.memevault.data.SimilarGroup
import com.example.memevault.data.ThemeMode
import com.example.memevault.data.UpdateDownloadChannel
import com.example.memevault.data.UpdatePhase
import com.example.memevault.engine.AppUpdateEngine
import com.example.memevault.engine.MemeSender
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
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
  onAutoCheckUpdatesChange: (Boolean) -> Unit,
  onAutoBackgroundIndexingChange: (Boolean) -> Unit,
  onCheckUpdate: () -> Unit,
  onOpenUpdateDialog: () -> Unit,
  onOpenReleasesPage: () -> Unit,
  onExportBackup: () -> Unit,
  onRestoreBackup: () -> Unit,
  onSelectSemanticChannel: (SemanticModelChannel) -> Unit,
  onDownloadSemanticModel: () -> Unit,
  onCancelSemanticDownload: () -> Unit,
  onReindexSemantic: () -> Unit,
  onDeleteSemanticModel: () -> Unit,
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
              Text("开源表情包广场 & 自定义仓库", style = MaterialTheme.typography.bodyLarge)
              Text(
                "已收录 ${state.boundRepos.size} 套社区/自定义表情包 · 云端动态更新与投稿",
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
        SegmentedCardItem(SegmentPosition.MIDDLE) {
          val pauseHint = when (state.indexingPauseReason) {
            IndexingPauseReason.LOW_BATTERY -> "当前电量低于 20% 且未充电，已自动暂缓；接通电源或电量恢复后继续"
            IndexingPauseReason.USER_DISABLED -> "已暂停自动构建，新入库图片不会自动排队，可随时手动点击重扫"
            IndexingPauseReason.NONE -> "使用软件时错峰建索引（滑动自动让步保 120Hz）；切到微信等应用后通过系统后台任务继续补完，低电量自动暂缓"
          }
          SettingsToggleItem(
            title = "后台自动构建 OCR 与视觉索引",
            subtitle = pauseHint,
            checked = settings.autoBackgroundIndexing,
            onCheckedChange = onAutoBackgroundIndexingChange
          )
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

      // Group 3.5: On-Demand Offline Visual-Semantic Search (Chinese-CLIP ViT-B/16 INT8 ONNX)
      val sem = state.semanticState
      SettingsSection(title = "离线 AI 视觉搜图（以文搜纯图）") {
        SegmentedCardItem(SegmentPosition.SINGLE) {
          Column(
            modifier = Modifier
              .fillMaxWidth()
              .padding(horizontal = 16.dp, vertical = 14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
          ) {
            Row(
              modifier = Modifier.fillMaxWidth(),
              verticalAlignment = Alignment.CenterVertically,
              horizontalArrangement = Arrangement.SpaceBetween
            ) {
              Column(modifier = Modifier.weight(1f).padding(end = 10.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Row(
                  verticalAlignment = Alignment.CenterVertically,
                  horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                  Text("Chinese-CLIP ViT-B/16 (INT8)", style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.SemiBold)
                  Surface(
                    shape = CircleShape,
                    color = when (sem.phase) {
                      SemanticModelPhase.READY -> MaterialTheme.colorScheme.primaryContainer
                      SemanticModelPhase.ERROR -> MaterialTheme.colorScheme.errorContainer
                      else -> MaterialTheme.colorScheme.surfaceContainerHighest
                    }
                  ) {
                    Text(
                      text = when (sem.phase) {
                        SemanticModelPhase.NOT_INSTALLED -> "未下载 · ~182 MB"
                        SemanticModelPhase.DOWNLOADING -> "下载中 ${(sem.downloadProgress * 100).toInt()}%"
                        SemanticModelPhase.VERIFYING -> "校验中"
                        SemanticModelPhase.READY -> "已就绪"
                        SemanticModelPhase.ERROR -> "下载失败"
                      },
                      style = MaterialTheme.typography.labelSmall,
                      fontWeight = FontWeight.SemiBold,
                      color = when (sem.phase) {
                        SemanticModelPhase.READY -> MaterialTheme.colorScheme.onPrimaryContainer
                        SemanticModelPhase.ERROR -> MaterialTheme.colorScheme.onErrorContainer
                        else -> MaterialTheme.colorScheme.onSurfaceVariant
                      },
                      modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp)
                    )
                  }
                }
                Text(
                  text = "模型不打进主安装包，按需下载后纯离线运行。搜「委屈猫猫」「比心」「笑死」可直接语义召回无字纯图表情。",
                  style = MaterialTheme.typography.bodySmall,
                  color = MaterialTheme.colorScheme.onSurfaceVariant
                )
              }
            }

            if (sem.phase != SemanticModelPhase.READY) {
              Row(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
              ) {
                SemanticModelChannel.entries.forEach { ch ->
                  val selected = sem.channel == ch
                  Surface(
                    onClick = {
                      if (sem.phase != SemanticModelPhase.DOWNLOADING && sem.phase != SemanticModelPhase.VERIFYING) {
                        onSelectSemanticChannel(ch)
                      }
                    },
                    shape = if (selected) CircleShape else RoundedCornerShape(12.dp),
                    color = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surfaceContainerHigh
                  ) {
                    Text(
                      text = ch.label,
                      style = MaterialTheme.typography.labelMedium,
                      color = if (selected) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurface,
                      modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp)
                    )
                  }
                }
              }
            }

            when (sem.phase) {
              SemanticModelPhase.NOT_INSTALLED, SemanticModelPhase.ERROR -> {
                if (!sem.errorMessage.isNullOrBlank()) {
                  Text(
                    text = sem.errorMessage,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error
                  )
                } else if (!sem.statusDetail.isNullOrBlank()) {
                  Text(
                    text = sem.statusDetail,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                  )
                }
                Button(
                  onClick = onDownloadSemanticModel,
                  shape = CircleShape,
                  modifier = Modifier.fillMaxWidth()
                ) {
                  Icon(Icons.Outlined.CloudDownload, contentDescription = null, modifier = Modifier.size(18.dp))
                  Spacer(Modifier.width(6.dp))
                  Text(
                    text = if (sem.phase == SemanticModelPhase.ERROR) "重试下载模型（支持断点续传）" else "按需下载离线视觉模型 (~182 MB)",
                    fontWeight = FontWeight.SemiBold
                  )
                }
              }

              SemanticModelPhase.DOWNLOADING, SemanticModelPhase.VERIFYING -> {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                  if (sem.phase == SemanticModelPhase.VERIFYING) {
                    LinearProgressIndicator(modifier = Modifier.fillMaxWidth().clip(CircleShape))
                  } else {
                    LinearProgressIndicator(
                      progress = { sem.downloadProgress },
                      modifier = Modifier.fillMaxWidth().clip(CircleShape)
                    )
                  }
                  Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                  ) {
                    Text(
                      text = sem.statusDetail ?: "${AppUpdateEngine.formatBytes(sem.downloadedBytes)} / ${AppUpdateEngine.formatBytes(sem.totalBytes)}",
                      style = MaterialTheme.typography.labelSmall,
                      color = MaterialTheme.colorScheme.onSurfaceVariant,
                      maxLines = 1,
                      overflow = TextOverflow.Ellipsis,
                      modifier = Modifier.weight(1f)
                    )
                    TextButton(onClick = onCancelSemanticDownload) {
                      Text("取消")
                    }
                  }
                }
              }

              SemanticModelPhase.READY -> {
                val totalCount = maxOf(sem.totalMemes, state.allMemes.size)
                Text(
                  text = if (sem.isIndexing) {
                    "正在后台建立离线视觉索引 ${sem.indexCompleted}/${sem.indexTotal}（已索引 ${sem.indexedCount}/$totalCount 张）…"
                  } else {
                    "已离线索引 ${sem.indexedCount}/$totalCount 张表情 · 模型占用 ${AppUpdateEngine.formatBytes(sem.modelSizeBytes)}"
                  },
                  style = MaterialTheme.typography.bodySmall,
                  color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                if (sem.isIndexing && sem.indexTotal > 0) {
                  LinearProgressIndicator(
                    progress = { (sem.indexCompleted.toFloat() / sem.indexTotal.toFloat()).coerceIn(0f, 1f) },
                    modifier = Modifier.fillMaxWidth().clip(CircleShape)
                  )
                }
                Row(
                  modifier = Modifier.fillMaxWidth(),
                  horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                  FilledTonalButton(
                    onClick = onReindexSemantic,
                    enabled = !sem.isIndexing,
                    shape = CircleShape,
                    modifier = Modifier.weight(1f)
                  ) {
                    Text("重建视觉索引")
                  }
                  TextButton(
                    onClick = onDeleteSemanticModel,
                    colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error)
                  ) {
                    Icon(Icons.Outlined.DeleteOutline, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(4.dp))
                    Text("删除模型")
                  }
                }
              }
            }
          }
        }
      }

      // Group 4: Full Lossless Backup & Migration (.zip with originals + SQLite metadata)
      val backupState = state.backupProgress
      SettingsSection(title = "完整备份与迁移") {
        SegmentedCardItem(SegmentPosition.FIRST) {
          val exporting = backupState.isRunning && !backupState.isRestore
          Row(
            modifier = Modifier
              .fillMaxWidth()
              .clickable(enabled = !backupState.isRunning, onClick = onExportBackup)
              .padding(horizontal = 16.dp, vertical = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
          ) {
            Column(modifier = Modifier.weight(1f).padding(end = 12.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
              Text("一键导出完整备份 (.zip)", style = MaterialTheme.typography.bodyLarge)
              Text(
                text = if (exporting) {
                  "正在打包原图与元数据 ${backupState.completed}/${backupState.total}…"
                } else {
                  "打包全部 ${state.allMemes.size} 张原图、OCR 文字、分组、收藏与常用排序，换机或迁移正式版零丢失"
                },
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
              )
            }
            if (exporting) {
              CircularProgressIndicator(
                modifier = Modifier.size(20.dp),
                strokeWidth = 2.2.dp,
                color = MaterialTheme.colorScheme.primary
              )
            } else {
              Icon(
                Icons.Outlined.Backup,
                contentDescription = "导出完整备份",
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(21.dp)
              )
            }
          }
        }

        SegmentedCardItem(SegmentPosition.LAST) {
          val restoring = backupState.isRunning && backupState.isRestore
          Row(
            modifier = Modifier
              .fillMaxWidth()
              .clickable(enabled = !backupState.isRunning, onClick = onRestoreBackup)
              .padding(horizontal = 16.dp, vertical = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
          ) {
            Column(modifier = Modifier.weight(1f).padding(end = 12.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
              Text("从备份恢复与合并 (.zip)", style = MaterialTheme.typography.bodyLarge)
              Text(
                text = if (restoring) {
                  if (backupState.total > 0) "正在无损恢复 ${backupState.completed}/${backupState.total}…" else "正在解析备份包…"
                } else {
                  "按 SHA-256 防重并无损合并 OCR、分组与收藏，不会覆盖清空现有表情库"
                },
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
              )
            }
            if (restoring) {
              CircularProgressIndicator(
                modifier = Modifier.size(20.dp),
                strokeWidth = 2.2.dp,
                color = MaterialTheme.colorScheme.primary
              )
            } else {
              Icon(
                Icons.Outlined.Restore,
                contentDescription = "从备份恢复",
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(21.dp)
              )
            }
          }
        }
      }

      // Group 5: Version & In-App Updates (GitHub Releases + CDN Fallback + SHA-256 Verification)
      val updateState = state.updateState
      SettingsSection(title = "版本与更新") {
        SegmentedCardItem(SegmentPosition.FIRST) {
          Row(
            modifier = Modifier
              .fillMaxWidth()
              .clickable(onClick = onOpenReleasesPage)
              .padding(horizontal = 16.dp, vertical = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
          ) {
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
              Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
              ) {
                Text(
                  text = "当前版本 ${updateState.currentVersion.displayVersion}",
                  style = MaterialTheme.typography.bodyLarge
                )
                Surface(
                  shape = CircleShape,
                  color = if (updateState.currentVersion.isDebugBuild) {
                    MaterialTheme.colorScheme.tertiaryContainer
                  } else {
                    MaterialTheme.colorScheme.secondaryContainer
                  }
                ) {
                  Text(
                    text = if (updateState.currentVersion.isDebugBuild) "调试版" else "正式版",
                    style = MaterialTheme.typography.labelSmall,
                    color = if (updateState.currentVersion.isDebugBuild) {
                      MaterialTheme.colorScheme.onTertiaryContainer
                    } else {
                      MaterialTheme.colorScheme.onSecondaryContainer
                    },
                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp)
                  )
                }
              }
              Text(
                text = "Build ${updateState.currentVersion.versionCode} · 点击前往 GitHub Releases",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
              )
            }
            Icon(
              Icons.AutoMirrored.Outlined.OpenInNew,
              contentDescription = "打开 GitHub Releases",
              tint = MaterialTheme.colorScheme.onSurfaceVariant,
              modifier = Modifier.size(19.dp)
            )
          }
        }

        SegmentedCardItem(SegmentPosition.MIDDLE) {
          SettingsToggleItem(
            title = "启动时自动检查更新",
            subtitle = "冷启动静默检查 GitHub 正式版（ETag 零限流），发现新版自动展示分类更新公告",
            checked = settings.autoCheckUpdates,
            onCheckedChange = onAutoCheckUpdatesChange
          )
        }

        SegmentedCardItem(SegmentPosition.LAST) {
          val isChecking = updateState.phase == UpdatePhase.CHECKING
          val isDownloading = updateState.phase == UpdatePhase.DOWNLOADING || updateState.phase == UpdatePhase.VERIFYING
          val subtitleText = when {
            isChecking -> "正在连接 GitHub Releases 检查最新版本…"
            isDownloading -> if (updateState.phase == UpdatePhase.VERIFYING) {
              "正在校验官方 SHA-256 指纹…"
            } else {
              "正在下载 ${(updateState.progressFraction * 100).toInt()}%（点此查看进度）"
            }
            updateState.hasNewerRelease && updateState.latestRelease != null ->
              "发现新版本 ${updateState.latestRelease.tagName}（${AppUpdateEngine.formatBytes(updateState.latestRelease.apkSizeBytes)}），点击查看更新日志并升级"
            updateState.phase == UpdatePhase.ERROR && !updateState.errorMessage.isNullOrBlank() ->
              "上次检查失败：${updateState.errorMessage}（点此重试）"
            updateState.lastCheckedAt > 0L -> {
              val fmt = remember { SimpleDateFormat("MM-dd HH:mm", Locale.getDefault()) }
              "当前已是最新版 · 上次检查 ${fmt.format(Date(updateState.lastCheckedAt))}"
            }
            else -> "点击立即检查 GitHub 最新签名正式版，下载后自动校验 SHA-256"
          }
          Row(
            modifier = Modifier
              .fillMaxWidth()
              .clickable(enabled = !isChecking) {
                if (updateState.hasNewerRelease && updateState.latestRelease != null) {
                  onOpenUpdateDialog()
                } else {
                  onCheckUpdate()
                }
              }
              .padding(horizontal = 16.dp, vertical = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
          ) {
            Column(modifier = Modifier.weight(1f).padding(end = 12.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
              Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
              ) {
                Text(
                  text = if (updateState.hasNewerRelease) "立即更新" else "检查更新",
                  style = MaterialTheme.typography.bodyLarge
                )
                if (updateState.hasNewerRelease && updateState.latestRelease != null) {
                  Surface(
                    shape = CircleShape,
                    color = MaterialTheme.colorScheme.errorContainer
                  ) {
                    Text(
                      text = "NEW ${updateState.latestRelease.tagName}",
                      style = MaterialTheme.typography.labelSmall,
                      fontWeight = FontWeight.Bold,
                      color = MaterialTheme.colorScheme.onErrorContainer,
                      modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp)
                    )
                  }
                }
              }
              Text(
                text = subtitleText,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
              )
            }
            if (isChecking || isDownloading) {
              CircularProgressIndicator(
                modifier = Modifier.size(20.dp),
                strokeWidth = 2.2.dp,
                color = MaterialTheme.colorScheme.primary
              )
            } else {
              Icon(
                Icons.Outlined.SystemUpdate,
                contentDescription = "检查更新",
                tint = if (updateState.hasNewerRelease) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(21.dp)
              )
            }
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

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun AppUpdateDialog(
  updateState: AppUpdateState,
  onSelectChannel: (UpdateDownloadChannel) -> Unit,
  onStartDownload: () -> Unit,
  onConfirmMeteredDownload: () -> Unit,
  onDismissMeteredPrompt: () -> Unit,
  onRetryWithMirror: () -> Unit,
  onCancelDownload: () -> Unit,
  onInstallNow: () -> Unit,
  onOpenInBrowser: () -> Unit,
  onIgnoreVersion: () -> Unit,
  onSnoozeUpdate: () -> Unit,
  onDismiss: () -> Unit
) {
  val release = updateState.latestRelease ?: return
  val phase = updateState.phase
  val isBusy = phase == UpdatePhase.DOWNLOADING || phase == UpdatePhase.VERIFYING
  val abiTag = remember(release.apkName) { AppUpdateEngine.detectAbiFromApkName(release.apkName) }
  val noteSections = remember(release.changelog) { AppUpdateEngine.parseReleaseNotes(release.changelog) }
  val publishedDate = remember(release.publishedAt) { AppUpdateEngine.formatPublishedDate(release.publishedAt) }

  Dialog(
    onDismissRequest = onDismiss,
    properties = DialogProperties(usePlatformDefaultWidth = false)
  ) {
    Surface(
      shape = RoundedCornerShape(28.dp),
      color = MaterialTheme.colorScheme.surfaceContainerHigh,
      tonalElevation = 6.dp,
      modifier = Modifier
        .fillMaxWidth(0.92f)
        .widthIn(max = 460.dp)
        .padding(vertical = 20.dp)
    ) {
      Column(
        modifier = Modifier
          .fillMaxWidth()
          .padding(horizontal = 20.dp, vertical = 20.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
      ) {
        // Header: icon + title + date + version pill + compact meta pills
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
          Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
          ) {
            Row(
              verticalAlignment = Alignment.CenterVertically,
              horizontalArrangement = Arrangement.spacedBy(12.dp),
              modifier = Modifier.weight(1f)
            ) {
              Surface(
                shape = CircleShape,
                color = MaterialTheme.colorScheme.primaryContainer,
                modifier = Modifier.size(42.dp)
              ) {
                Box(contentAlignment = Alignment.Center) {
                  Icon(
                    Icons.Outlined.SystemUpdate,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onPrimaryContainer,
                    modifier = Modifier.size(22.dp)
                  )
                }
              }
              Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                  text = "发现新版本",
                  style = MaterialTheme.typography.titleLarge,
                  fontWeight = FontWeight.Bold,
                  color = MaterialTheme.colorScheme.onSurface
                )
                val sub = buildList {
                  if (publishedDate.isNotEmpty()) add(publishedDate)
                  add("官方正式版")
                }.joinToString(" · ")
                Text(
                  text = sub,
                  style = MaterialTheme.typography.bodySmall,
                  color = MaterialTheme.colorScheme.onSurfaceVariant
                )
              }
            }
            Surface(shape = CircleShape, color = MaterialTheme.colorScheme.primaryContainer) {
              Text(
                text = release.tagName,
                style = MaterialTheme.typography.labelLarge,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onPrimaryContainer,
                modifier = Modifier.padding(horizontal = 12.dp, vertical = 5.dp)
              )
            }
          }
          FlowRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
          ) {
            Surface(shape = CircleShape, color = MaterialTheme.colorScheme.surfaceContainerLowest) {
              Text(
                text = "${updateState.currentVersion.displayVersion} → ${release.tagName}",
                style = MaterialTheme.typography.labelMedium,
                fontWeight = FontWeight.Medium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp)
              )
            }
            if (abiTag == "arm64-v8a" || release.apkSizeBytes > 0L) {
              val sizeLabel = buildList {
                if (abiTag == "arm64-v8a") add("arm64 精简包")
                if (release.apkSizeBytes > 0L) add(AppUpdateEngine.formatBytes(release.apkSizeBytes))
              }.joinToString(" · ")
              Surface(shape = CircleShape, color = MaterialTheme.colorScheme.secondaryContainer) {
                Text(
                  text = sizeLabel,
                  style = MaterialTheme.typography.labelMedium,
                  color = MaterialTheme.colorScheme.onSecondaryContainer,
                  modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp)
                )
              }
            }
            Surface(shape = CircleShape, color = MaterialTheme.colorScheme.surfaceContainerLowest) {
              Text(
                text = release.sourceLabel,
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp)
              )
            }
          }
        }

        // Style 1: Spacious Emoji-Free Release Notes (Semantic Tonal Pill + Segmented Cards + Ordered List)
        Column(
          modifier = Modifier
            .fillMaxWidth()
            .heightIn(max = 360.dp)
            .verticalScroll(rememberScrollState()),
          verticalArrangement = Arrangement.spacedBy(5.dp)
        ) {
          if (noteSections.isEmpty()) {
            Surface(
              shape = RoundedCornerShape(18.dp),
              color = MaterialTheme.colorScheme.surfaceContainerLow,
              modifier = Modifier.fillMaxWidth()
            ) {
              Text(
                text = "包含体验优化与常规问题修复。",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(14.dp)
              )
            }
          } else {
            noteSections.forEachIndexed { secIdx, section ->
              val segShape = when {
                noteSections.size == 1 -> RoundedCornerShape(18.dp)
                secIdx == 0 -> RoundedCornerShape(topStart = 18.dp, topEnd = 18.dp, bottomStart = 6.dp, bottomEnd = 6.dp)
                secIdx == noteSections.lastIndex -> RoundedCornerShape(topStart = 6.dp, topEnd = 6.dp, bottomStart = 18.dp, bottomEnd = 18.dp)
                else -> RoundedCornerShape(6.dp)
              }
              ReleaseNoteSectionCard(section = section, shape = segShape)
            }
          }
        }

        // Download channel selector (when not actively downloading/verifying)
        if (!isBusy && phase != UpdatePhase.SIGNING_MISMATCH) {
          Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(
              horizontalArrangement = Arrangement.spacedBy(8.dp),
              verticalAlignment = Alignment.CenterVertically
            ) {
              UpdateDownloadChannel.entries.forEach { ch ->
                val selected = updateState.downloadChannel == ch
                Surface(
                  onClick = { onSelectChannel(ch) },
                  shape = if (selected) CircleShape else RoundedCornerShape(12.dp),
                  color = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surfaceContainerLow
                ) {
                  Text(
                    text = ch.label,
                    style = MaterialTheme.typography.labelMedium,
                    color = if (selected) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.padding(horizontal = 11.dp, vertical = 6.dp)
                  )
                }
              }
            }
            Text(
              text = "下载后强制校验官方 SHA-256 哈希，镜像加速也可确保零篡改。",
              style = MaterialTheme.typography.labelSmall,
              color = MaterialTheme.colorScheme.onSurfaceVariant
            )
          }
        }

        // Metered / cellular network download confirmation banner
        if (updateState.awaitingMeteredConfirm && !isBusy) {
          Surface(
            shape = RoundedCornerShape(14.dp),
            color = MaterialTheme.colorScheme.tertiaryContainer,
            modifier = Modifier.fillMaxWidth()
          ) {
            Text(
              text = "当前正在使用移动数据网络，安装包约 ${AppUpdateEngine.formatBytes(release.apkSizeBytes)}，是否继续使用流量下载？",
              style = MaterialTheme.typography.bodySmall,
              color = MaterialTheme.colorScheme.onTertiaryContainer,
              modifier = Modifier.padding(12.dp)
            )
          }
        }

        // Progress / verification / permission / mismatch / error feedback
        when (phase) {
          UpdatePhase.DOWNLOADING -> {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
              if (updateState.totalBytes > 0L) {
                LinearProgressIndicator(
                  progress = { updateState.progressFraction },
                  modifier = Modifier.fillMaxWidth()
                )
              } else {
                LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
              }
              Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween
              ) {
                Text(
                  text = "${AppUpdateEngine.formatBytes(updateState.downloadedBytes)} / ${AppUpdateEngine.formatBytes(updateState.totalBytes)}",
                  style = MaterialTheme.typography.labelSmall,
                  color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Text(
                  text = "${(updateState.progressFraction * 100).toInt()}%",
                  style = MaterialTheme.typography.labelSmall,
                  fontWeight = FontWeight.SemiBold,
                  color = MaterialTheme.colorScheme.primary
                )
              }
            }
          }

          UpdatePhase.VERIFYING -> {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
              LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
              Text(
                text = updateState.statusDetail ?: "正在校验 SHA-256 安全指纹…",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.primary
              )
            }
          }

          UpdatePhase.NEEDS_INSTALL_PERMISSION -> {
            Surface(
              shape = RoundedCornerShape(14.dp),
              color = MaterialTheme.colorScheme.secondaryContainer,
              modifier = Modifier.fillMaxWidth()
            ) {
              Text(
                text = updateState.statusDetail ?: "请在系统设置中允许 MemeVault 安装未知应用，返回后将自动继续安装。",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSecondaryContainer,
                modifier = Modifier.padding(12.dp)
              )
            }
          }

          UpdatePhase.SIGNING_MISMATCH -> {
            Surface(
              shape = RoundedCornerShape(14.dp),
              color = MaterialTheme.colorScheme.errorContainer,
              modifier = Modifier.fillMaxWidth()
            ) {
              Text(
                text = updateState.errorMessage ?: "当前安装包签名与官方发布版不一致，无法直接覆盖安装。",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onErrorContainer,
                modifier = Modifier.padding(12.dp)
              )
            }
          }

          UpdatePhase.ERROR -> {
            Surface(
              shape = RoundedCornerShape(14.dp),
              color = MaterialTheme.colorScheme.errorContainer,
              modifier = Modifier.fillMaxWidth()
            ) {
              Text(
                text = updateState.errorMessage ?: "下载或验证失败，请切换国内镜像加速或使用浏览器下载。",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onErrorContainer,
                modifier = Modifier.padding(12.dp)
              )
            }
          }

          UpdatePhase.READY_TO_INSTALL -> {
            Surface(
              shape = RoundedCornerShape(14.dp),
              color = MaterialTheme.colorScheme.primaryContainer,
              modifier = Modifier.fillMaxWidth()
            ) {
              Text(
                text = updateState.statusDetail ?: "安装包校验通过，点击下方按钮立即覆盖更新。",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onPrimaryContainer,
                modifier = Modifier.padding(12.dp)
              )
            }
          }

          else -> Unit
        }

        // Spacious mobile-friendly action bar: full-width primary CTA + secondary actions row
        Column(
          modifier = Modifier.fillMaxWidth(),
          verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
          when (phase) {
            UpdatePhase.DOWNLOADING -> {
              Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
              ) {
                FilledTonalButton(
                  onClick = onDismiss,
                  shape = CircleShape,
                  modifier = Modifier.weight(1f).height(46.dp)
                ) {
                  Text("后台下载", style = MaterialTheme.typography.labelLarge)
                }
                TextButton(
                  onClick = onCancelDownload,
                  modifier = Modifier.height(46.dp)
                ) {
                  Text("取消下载", style = MaterialTheme.typography.labelLarge)
                }
              }
            }
            UpdatePhase.VERIFYING -> {
              Button(
                onClick = {},
                enabled = false,
                shape = CircleShape,
                modifier = Modifier.fillMaxWidth().height(48.dp)
              ) {
                Text("正在校验 SHA-256…", style = MaterialTheme.typography.labelLarge)
              }
            }
            UpdatePhase.READY_TO_INSTALL -> {
              Button(
                onClick = onInstallNow,
                shape = CircleShape,
                modifier = Modifier.fillMaxWidth().height(48.dp)
              ) {
                Text("立即安装", style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold)
              }
              TextButton(
                onClick = onDismiss,
                modifier = Modifier.align(Alignment.CenterHorizontally)
              ) {
                Text("稍后安装", style = MaterialTheme.typography.labelMedium)
              }
            }
            UpdatePhase.NEEDS_INSTALL_PERMISSION -> {
              Button(
                onClick = onInstallNow,
                shape = CircleShape,
                modifier = Modifier.fillMaxWidth().height(48.dp)
              ) {
                Text("前往授权安装", style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold)
              }
              TextButton(
                onClick = onDismiss,
                modifier = Modifier.align(Alignment.CenterHorizontally)
              ) {
                Text("关闭", style = MaterialTheme.typography.labelMedium)
              }
            }
            UpdatePhase.SIGNING_MISMATCH -> {
              Button(
                onClick = onOpenInBrowser,
                shape = CircleShape,
                modifier = Modifier.fillMaxWidth().height(48.dp)
              ) {
                Text("打开 Releases 页面", style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold)
              }
              TextButton(
                onClick = onDismiss,
                modifier = Modifier.align(Alignment.CenterHorizontally)
              ) {
                Text("关闭", style = MaterialTheme.typography.labelMedium)
              }
            }
            UpdatePhase.ERROR -> {
              Button(
                onClick = if (updateState.downloadChannel == UpdateDownloadChannel.DIRECT) onRetryWithMirror else onStartDownload,
                shape = CircleShape,
                modifier = Modifier.fillMaxWidth().height(48.dp)
              ) {
                Text(
                  text = if (updateState.downloadChannel == UpdateDownloadChannel.DIRECT) "国内加速重试" else "重试下载",
                  style = MaterialTheme.typography.labelLarge,
                  fontWeight = FontWeight.SemiBold
                )
              }
              Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceEvenly
              ) {
                TextButton(onClick = onOpenInBrowser) { Text("浏览器下载", style = MaterialTheme.typography.labelMedium) }
                TextButton(onClick = onDismiss) { Text("关闭", style = MaterialTheme.typography.labelMedium) }
              }
            }
            else -> {
              if (updateState.awaitingMeteredConfirm) {
                Button(
                  onClick = onConfirmMeteredDownload,
                  shape = CircleShape,
                  modifier = Modifier.fillMaxWidth().height(48.dp)
                ) {
                  Text("继续使用流量下载", style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold)
                }
                TextButton(
                  onClick = onDismissMeteredPrompt,
                  modifier = Modifier.align(Alignment.CenterHorizontally)
                ) {
                  Text("暂不下载", style = MaterialTheme.typography.labelMedium)
                }
              } else {
                Row(
                  modifier = Modifier.fillMaxWidth(),
                  horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                  Button(
                    onClick = onStartDownload,
                    shape = CircleShape,
                    modifier = Modifier.weight(1f).height(48.dp)
                  ) {
                    Text("立即更新", style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold)
                  }
                  FilledTonalButton(
                    onClick = onSnoozeUpdate,
                    shape = CircleShape,
                    modifier = Modifier.height(48.dp)
                  ) {
                    Text("稍后再说", style = MaterialTheme.typography.labelLarge)
                  }
                }
                Row(
                  modifier = Modifier.fillMaxWidth(),
                  horizontalArrangement = Arrangement.SpaceBetween,
                  verticalAlignment = Alignment.CenterVertically
                ) {
                  TextButton(onClick = onOpenInBrowser) {
                    Text(
                      text = "前往浏览器查看",
                      style = MaterialTheme.typography.labelMedium,
                      color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                  }
                  TextButton(onClick = onIgnoreVersion) {
                    Text(
                      text = "忽略此版本",
                      style = MaterialTheme.typography.labelMedium,
                      color = MaterialTheme.colorScheme.onSurfaceVariant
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

@Composable
private fun ReleaseNoteSectionCard(
  section: ReleaseNoteSection,
  shape: RoundedCornerShape
) {
  val (badgeBg, badgeFg, numberTint) = when (section.category) {
    ReleaseNoteCategory.ADDED -> Triple(
      MaterialTheme.colorScheme.primaryContainer,
      MaterialTheme.colorScheme.onPrimaryContainer,
      MaterialTheme.colorScheme.primary
    )
    ReleaseNoteCategory.FIXED -> Triple(
      MaterialTheme.colorScheme.errorContainer,
      MaterialTheme.colorScheme.onErrorContainer,
      MaterialTheme.colorScheme.error
    )
    ReleaseNoteCategory.IMPROVED -> Triple(
      MaterialTheme.colorScheme.secondaryContainer,
      MaterialTheme.colorScheme.onSecondaryContainer,
      MaterialTheme.colorScheme.secondary
    )
    ReleaseNoteCategory.OTHER -> Triple(
      MaterialTheme.colorScheme.surfaceContainerHighest,
      MaterialTheme.colorScheme.onSurfaceVariant,
      MaterialTheme.colorScheme.onSurfaceVariant
    )
  }

  Surface(
    shape = shape,
    color = MaterialTheme.colorScheme.surfaceContainerLow,
    modifier = Modifier.fillMaxWidth()
  ) {
    Column(
      modifier = Modifier
        .fillMaxWidth()
        .padding(horizontal = 15.dp, vertical = 13.dp),
      verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
      Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
      ) {
        Surface(shape = CircleShape, color = badgeBg) {
          Text(
            text = section.category.badgeLabel,
            style = MaterialTheme.typography.labelMedium,
            fontWeight = FontWeight.Bold,
            color = badgeFg,
            modifier = Modifier.padding(horizontal = 11.dp, vertical = 3.5.dp)
          )
        }
        Text(
          text = "${section.items.size} 项",
          style = MaterialTheme.typography.labelMedium,
          color = MaterialTheme.colorScheme.onSurfaceVariant
        )
      }

      val scopeColor = MaterialTheme.colorScheme.onSurfaceVariant
      val bodyColor = MaterialTheme.colorScheme.onSurface
      Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        section.items.forEachIndexed { idx, item ->
          Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.Top,
            horizontalArrangement = Arrangement.spacedBy(6.dp)
          ) {
            Text(
              text = "${idx + 1}.",
              fontSize = 14.5.sp,
              lineHeight = 22.sp,
              fontWeight = FontWeight.SemiBold,
              color = numberTint,
              modifier = Modifier.widthIn(min = 22.dp)
            )
            val annotated = remember(item, scopeColor, bodyColor) {
              buildAnnotatedString {
                if (!item.scopeLabel.isNullOrBlank()) {
                  withStyle(SpanStyle(color = scopeColor, fontWeight = FontWeight.SemiBold)) {
                    append("[${item.scopeLabel}] ")
                  }
                }
                withStyle(SpanStyle(color = bodyColor)) {
                  append(item.description)
                }
              }
            }
            Text(
              text = annotated,
              fontSize = 14.5.sp,
              lineHeight = 22.sp,
              modifier = Modifier.weight(1f)
            )
          }
        }
      }
    }
  }
}
