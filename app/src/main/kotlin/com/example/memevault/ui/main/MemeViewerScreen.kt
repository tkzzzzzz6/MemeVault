package com.example.memevault.ui.main

import androidx.activity.compose.PredictiveBackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.spring
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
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
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.Send
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.SaveAlt
import androidx.compose.material.icons.outlined.Share
import androidx.compose.material.icons.outlined.StarOutline
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Star
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import coil3.request.ImageRequest
import coil3.size.Precision
import com.example.memevault.data.DirectShareTarget
import com.example.memevault.data.MemeCollection
import com.example.memevault.data.MemeItem
import com.example.memevault.data.OcrStatus
import com.example.memevault.data.ShareTargetUsage
import com.example.memevault.engine.MemeSender
import com.example.memevault.ui.theme.ExpressiveFavoriteAmber
import java.io.File
import kotlin.coroutines.cancellation.CancellationException
import kotlin.math.abs
import kotlinx.coroutines.launch

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun MemeViewerScreen(
  meme: MemeItem,
  file: File,
  collections: List<MemeCollection>,
  installedTargets: List<DirectShareTarget>,
  shareUsage: Map<DirectShareTarget, ShareTargetUsage>,
  animateGridGifs: Boolean,
  onBack: () -> Unit,
  onSendDirect: (DirectShareTarget) -> Unit,
  onShare: () -> Unit,
  onCopy: () -> Unit,
  onSaveToGallery: () -> Unit,
  onToggleFavorite: () -> Unit,
  onToggleCollection: (Long) -> Unit,
  onSaveMetadata: (displayName: String, ocrText: String, tags: String) -> Unit,
  onReRunOcr: () -> Unit,
  onDelete: () -> Unit
) {
  val scope = rememberCoroutineScope()
  val haptics = LocalHapticFeedback.current
  val density = LocalDensity.current
  val context = LocalContext.current

  var editing by remember(meme.id) { mutableStateOf(false) }
  var nameInput by remember(meme.id, meme.displayName) { mutableStateOf(meme.displayName) }
  var ocrInput by remember(meme.id, meme.ocrText) { mutableStateOf(meme.ocrText) }
  var tagsInput by remember(meme.id, meme.tags) { mutableStateOf(meme.tags) }

  // Pure draw-phase Animatables -> ZERO Compose recompositions during pinch, pull-to-dismiss, or predictive back!
  val zoomScale = remember(meme.id) { Animatable(1f) }
  val panX = remember(meme.id) { Animatable(0f) }
  val panY = remember(meme.id) { Animatable(0f) }
  val dragDismissY = remember(meme.id) { Animatable(0f) }
  val backProgress = remember(meme.id) { Animatable(0f) }
  val dismissThresholdPx = with(density) { 120.dp.toPx() }

  // Native Android 14-16 Predictive Back gesture (scales & fades live with finger)
  PredictiveBackHandler(enabled = true) { progressFlow ->
    try {
      progressFlow.collect { event ->
        backProgress.snapTo(event.progress)
      }
      onBack()
    } catch (_: CancellationException) {
      backProgress.animateTo(0f, spring(dampingRatio = 0.86f, stiffness = 520f))
    }
  }

  val bgColor = MaterialTheme.colorScheme.background
  val ext = remember(meme.fileName) { meme.fileName.substringAfterLast('.').uppercase() }
  val sizeLabel = remember(meme.fileSize) {
    val kb = meme.fileSize / 1024.0
    if (kb >= 1024) "%.1f MB".format(kb / 1024.0) else "%.0f KB".format(kb.coerceAtLeast(1.0))
  }

  // Reuses already-in-RAM grid thumbnail key as instant 0ms placeholder while upgrading to crisp 1280px
  val viewerRequest = remember(file.path, animateGridGifs, meme.isAnimated) {
    val thumbKey = MemeSender.thumbnailMemoryCacheKey(file, animateGridGifs, meme.isAnimated)
    ImageRequest.Builder(context)
      .data(file)
      .placeholderMemoryCacheKey(thumbKey)
      .size(1280)
      .precision(Precision.INEXACT)
      .build()
  }

  Box(
    modifier = Modifier
      .fillMaxSize()
      .drawBehind {
        val dragP = (abs(dragDismissY.value) / (dismissThresholdPx * 2.0f)).coerceIn(0f, 1f)
        val combinedP = maxOf(dragP, backProgress.value)
        val alpha = (1f - combinedP * 0.72f).coerceIn(0.18f, 1f)
        drawRect(bgColor.copy(alpha = alpha))
      }
      .statusBarsPadding()
      .navigationBarsPadding()
  ) {
    Column(modifier = Modifier.fillMaxSize()) {
      // Top Bar (fades smoothly in draw-phase during pull-to-dismiss or predictive back)
      Row(
        modifier = Modifier
          .fillMaxWidth()
          .graphicsLayer {
            val dragP = (abs(dragDismissY.value) / (dismissThresholdPx * 1.2f)).coerceIn(0f, 1f)
            val combinedP = maxOf(dragP, backProgress.value * 1.25f).coerceIn(0f, 1f)
            alpha = 1f - combinedP
            translationY = -24f * combinedP
          }
          .padding(horizontal = 14.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
      ) {
        Surface(
          onClick = onBack,
          shape = CircleShape,
          color = MaterialTheme.colorScheme.surfaceContainerHigh
        ) {
          Row(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp)
          ) {
            Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = "返回", modifier = Modifier.size(18.dp))
            Text("返回", style = MaterialTheme.typography.labelLarge)
          }
        }

        Surface(
          shape = CircleShape,
          color = MaterialTheme.colorScheme.surfaceContainerLow
        ) {
          Text(
            text = "${meme.width}×${meme.height} · $sizeLabel · $ext",
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp)
          )
        }

        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
          Surface(
            onClick = {
              haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
              onToggleFavorite()
            },
            shape = CircleShape,
            color = MaterialTheme.colorScheme.surfaceContainerHigh
          ) {
            Icon(
              imageVector = if (meme.isFavorite) Icons.Rounded.Star else Icons.Outlined.StarOutline,
              contentDescription = "收藏",
              tint = if (meme.isFavorite) ExpressiveFavoriteAmber else MaterialTheme.colorScheme.onSurface,
              modifier = Modifier
                .padding(9.dp)
                .size(19.dp)
            )
          }
          Surface(
            onClick = onDelete,
            shape = CircleShape,
            color = MaterialTheme.colorScheme.surfaceContainerHigh
          ) {
            Icon(
              imageVector = Icons.Outlined.DeleteOutline,
              contentDescription = "删除",
              tint = MaterialTheme.colorScheme.error,
              modifier = Modifier
                .padding(9.dp)
                .size(19.dp)
            )
          }
        }
      }

      // Hero Image Canvas (Spring Double-Tap Zoom + Pinch Pan + Live Pull-to-Dismiss revealing Gallery!)
      Box(
        modifier = Modifier
          .weight(1f)
          .fillMaxWidth()
          .padding(horizontal = 24.dp, vertical = 8.dp)
          .pointerInput(meme.id) {
            detectTapGestures(
              onDoubleTap = {
                scope.launch {
                  val target = if (zoomScale.value > 1.15f) 1f else 2.2f
                  launch {
                    zoomScale.animateTo(
                      target,
                      animationSpec = spring(dampingRatio = 0.84f, stiffness = 460f)
                    )
                  }
                  if (target <= 1.05f) {
                    launch { panX.animateTo(0f, spring(dampingRatio = 0.88f, stiffness = 480f)) }
                    launch { panY.animateTo(0f, spring(dampingRatio = 0.88f, stiffness = 480f)) }
                  }
                }
              }
            )
          }
          .pointerInput(meme.id) {
            detectTransformGestures { _, pan, zoom, _ ->
              scope.launch {
                val nextScale = (zoomScale.value * zoom).coerceIn(1f, 3.5f)
                zoomScale.snapTo(nextScale)
                if (nextScale > 1.02f) {
                  val maxPan = 380f * (nextScale - 1f)
                  panX.snapTo((panX.value + pan.x).coerceIn(-maxPan, maxPan))
                  panY.snapTo((panY.value + pan.y).coerceIn(-maxPan, maxPan))
                } else {
                  panX.snapTo(0f)
                  panY.snapTo(0f)
                }
              }
            }
          }
          .pointerInput(meme.id) {
            detectVerticalDragGestures(
              onVerticalDrag = { _, dragAmount ->
                if (zoomScale.value <= 1.04f) {
                  scope.launch {
                    val next = (dragDismissY.value + dragAmount).coerceAtLeast(-56f)
                    dragDismissY.snapTo(next)
                  }
                }
              },
              onDragEnd = {
                if (zoomScale.value <= 1.04f) {
                  if (dragDismissY.value > dismissThresholdPx) {
                    onBack()
                  } else {
                    scope.launch {
                      dragDismissY.animateTo(
                        0f,
                        animationSpec = spring(dampingRatio = 0.82f, stiffness = 480f)
                      )
                    }
                  }
                }
              },
              onDragCancel = {
                scope.launch {
                  dragDismissY.animateTo(0f, spring(dampingRatio = 0.86f, stiffness = 500f))
                }
              }
            )
          },
        contentAlignment = Alignment.Center
      ) {
        val stageGlowColor = MaterialTheme.colorScheme.primary.copy(alpha = 0.08f)
        Box(
          modifier = Modifier
            .fillMaxWidth()
            .aspectRatio(1f)
            .graphicsLayer {
              val dragP = (abs(dragDismissY.value) / (dismissThresholdPx * 2.2f)).coerceIn(0f, 1f)
              val pullScale = (1f - dragP * 0.20f).coerceIn(0.80f, 1f)
              val backScale = (1f - backProgress.value * 0.16f).coerceIn(0.84f, 1f)
              val combinedScale = zoomScale.value * pullScale * backScale
              translationX = panX.value + size.width * 0.06f * backProgress.value
              translationY = panY.value + dragDismissY.value
              scaleX = combinedScale
              scaleY = combinedScale
            }
            .drawBehind {
              drawCircle(
                brush = Brush.radialGradient(
                  colors = listOf(stageGlowColor, Color.Transparent),
                  radius = size.minDimension * 0.56f
                )
              )
            },
          contentAlignment = Alignment.Center
        ) {
          AsyncImage(
            model = viewerRequest,
            contentDescription = meme.cardTitle,
            contentScale = ContentScale.Fit,
            modifier = Modifier
              .fillMaxSize()
              .padding(6.dp)
              .clip(RoundedCornerShape(22.dp))
          )
        }
      }

      // Bottom M3 Expressive Metadata & Option A Native Icon Rail (borderless tonal sheet + drag handle)
      Surface(
        shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp),
        color = MaterialTheme.colorScheme.surfaceContainer,
        modifier = Modifier
          .fillMaxWidth()
          .graphicsLayer {
            val dragP = (abs(dragDismissY.value) / (dismissThresholdPx * 1.2f)).coerceIn(0f, 1f)
            val combinedP = maxOf(dragP, backProgress.value * 1.25f).coerceIn(0f, 1f)
            alpha = 1f - combinedP
            translationY = 72f * combinedP
          }
      ) {
        Column(
          modifier = Modifier
            .fillMaxWidth()
            .padding(start = 18.dp, end = 18.dp, top = 10.dp, bottom = 16.dp)
            .verticalScroll(rememberScrollState()),
          verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
          Box(
            modifier = Modifier
              .align(Alignment.CenterHorizontally)
              .width(36.dp)
              .height(4.dp)
              .clip(CircleShape)
              .background(MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.28f))
          )
          // OCR & Tag Summary Row
          Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
          ) {
            Column(
              modifier = Modifier.weight(1f),
              verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
              Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
              ) {
                val statusLabel = when (meme.ocrStatus) {
                  OcrStatus.PENDING -> "OCR 识别中"
                  OcrStatus.DONE -> "OCR 已索引"
                  OcrStatus.EMPTY -> "无明显文字"
                  OcrStatus.FAILED -> "待重试"
                }
                Surface(
                  shape = CircleShape,
                  color = MaterialTheme.colorScheme.secondaryContainer
                ) {
                  Text(
                    text = statusLabel,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSecondaryContainer,
                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                  )
                }
                if (meme.displayName.isNotBlank()) {
                  Text(
                    text = meme.displayName,
                    style = MaterialTheme.typography.titleSmall,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                  )
                }
              }

              val subtitle = listOf(meme.ocrText, meme.tags)
                .filter { it.isNotBlank() }
                .joinToString(" · ")
                .ifBlank { "点击右侧铅笔补充台词或情绪词" }
              Text(
                text = subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
              )
            }

            Row(verticalAlignment = Alignment.CenterVertically) {
              IconButton(onClick = onReRunOcr, modifier = Modifier.size(36.dp)) {
                Icon(Icons.Outlined.Refresh, contentDescription = "重新识别", modifier = Modifier.size(19.dp))
              }
              IconButton(onClick = { editing = !editing }, modifier = Modifier.size(36.dp)) {
                Icon(Icons.Outlined.Edit, contentDescription = "编辑索引", modifier = Modifier.size(19.dp))
              }
            }
          }

          AnimatedVisibility(visible = editing) {
            Column(
              modifier = Modifier.padding(top = 4.dp),
              verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
              OutlinedTextField(
                value = nameInput,
                onValueChange = { nameInput = it },
                label = { Text("自定义名称") },
                singleLine = true,
                shape = RoundedCornerShape(14.dp),
                modifier = Modifier.fillMaxWidth()
              )
              OutlinedTextField(
                value = ocrInput,
                onValueChange = { ocrInput = it },
                label = { Text("图内文字 / 台词") },
                maxLines = 2,
                shape = RoundedCornerShape(14.dp),
                modifier = Modifier.fillMaxWidth()
              )
              OutlinedTextField(
                value = tagsInput,
                onValueChange = { tagsInput = it },
                label = { Text("情绪/角色标签（如：大肥鱼 白龙娘 摸鱼）") },
                singleLine = true,
                shape = RoundedCornerShape(14.dp),
                modifier = Modifier.fillMaxWidth()
              )
              if (collections.isNotEmpty()) {
                FlowRow(
                  horizontalArrangement = Arrangement.spacedBy(6.dp),
                  verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                  collections.forEach { col ->
                    val inCol = col.id in meme.collectionIds
                    Surface(
                      shape = if (inCol) CircleShape else RoundedCornerShape(10.dp),
                      color = if (inCol) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surfaceContainerHigh,
                      modifier = Modifier.clickable { onToggleCollection(col.id) }
                    ) {
                      Row(
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                      ) {
                        if (inCol) {
                          Icon(
                            Icons.Rounded.Check,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onPrimary,
                            modifier = Modifier.size(13.dp)
                          )
                        }
                        Text(
                          text = "${col.emoji} ${col.name}",
                          style = MaterialTheme.typography.labelMedium,
                          color = if (inCol) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurface
                        )
                      }
                    }
                  }
                }
              }
              Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                TextButton(onClick = { editing = false }) { Text("收起") }
                Spacer(Modifier.width(8.dp))
                Button(
                  onClick = {
                    onSaveMetadata(nameInput, ocrInput, tagsInput)
                    editing = false
                  },
                  shape = CircleShape
                ) {
                  Text("保存索引")
                }
              }
            }
          }

          // Option A: Unified Single-Row Native App Icon Rail (order frozen while viewing, re-sorted on exit)
          if (installedTargets.isNotEmpty()) {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
              Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
              ) {
                Text(
                  text = "一键直发",
                  style = MaterialTheme.typography.labelMedium,
                  color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Text(
                  text = "退出当前图片后按频率重排",
                  style = MaterialTheme.typography.labelSmall,
                  color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.72f)
                )
              }

              LazyRow(
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                contentPadding = PaddingValues(horizontal = 2.dp),
                modifier = Modifier.fillMaxWidth()
              ) {
                itemsIndexed(installedTargets, key = { _, t -> t.name }) { index, target ->
                  val iconBmp = remember(target) { MemeSender.loadAppIconBitmap(context, target) }
                  val count = shareUsage[target]?.count ?: 0
                  val isTopFrequent = index == 0 && count > 0

                  Column(
                    modifier = Modifier
                      .animateItem()
                      .width(62.dp)
                      .clip(RoundedCornerShape(14.dp))
                      .clickable {
                        haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                        onSendDirect(target)
                      }
                      .padding(vertical = 4.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(5.dp)
                  ) {
                    Box(
                      modifier = Modifier
                        .size(48.dp)
                        .clip(RoundedCornerShape(14.dp))
                        .background(MaterialTheme.colorScheme.surfaceContainerHigh)
                        .then(
                          if (isTopFrequent) {
                            Modifier.border(
                              width = 2.dp,
                              color = MaterialTheme.colorScheme.primary,
                              shape = RoundedCornerShape(14.dp)
                            )
                          } else {
                            Modifier
                          }
                        ),
                      contentAlignment = Alignment.Center
                    ) {
                      if (iconBmp != null) {
                        Image(
                          bitmap = iconBmp,
                          contentDescription = target.label,
                          contentScale = ContentScale.Crop,
                          modifier = Modifier.fillMaxSize()
                        )
                      } else {
                        Icon(
                          Icons.AutoMirrored.Rounded.Send,
                          contentDescription = target.label,
                          tint = MaterialTheme.colorScheme.primary,
                          modifier = Modifier.size(22.dp)
                        )
                      }
                    }

                    Text(
                      text = target.label,
                      style = MaterialTheme.typography.labelSmall,
                      fontWeight = if (isTopFrequent) FontWeight.Bold else FontWeight.Medium,
                      color = if (isTopFrequent) {
                        MaterialTheme.colorScheme.primary
                      } else {
                        MaterialTheme.colorScheme.onSurface
                      },
                      maxLines = 1,
                      overflow = TextOverflow.Ellipsis,
                      textAlign = TextAlign.Center
                    )
                  }
                }
              }
            }
          }

          // Equal-Width Bottom Utility Strip
          Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
          ) {
            Surface(
              onClick = onShare,
              shape = CircleShape,
              color = MaterialTheme.colorScheme.surfaceContainerHigh,
              modifier = Modifier
                .weight(1f)
                .height(42.dp)
            ) {
              Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.Center,
                modifier = Modifier.fillMaxSize()
              ) {
                Icon(Icons.Outlined.Share, contentDescription = null, modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(5.dp))
                Text("更多分享", style = MaterialTheme.typography.labelLarge)
              }
            }

            Surface(
              onClick = onCopy,
              shape = CircleShape,
              color = MaterialTheme.colorScheme.surfaceContainerHigh,
              modifier = Modifier
                .weight(1f)
                .height(42.dp)
            ) {
              Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.Center,
                modifier = Modifier.fillMaxSize()
              ) {
                Icon(Icons.Outlined.ContentCopy, contentDescription = null, modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(5.dp))
                Text("复制", style = MaterialTheme.typography.labelLarge)
              }
            }

            Surface(
              onClick = onSaveToGallery,
              shape = CircleShape,
              color = MaterialTheme.colorScheme.surfaceContainerHigh,
              modifier = Modifier
                .weight(1f)
                .height(42.dp)
            ) {
              Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.Center,
                modifier = Modifier.fillMaxSize()
              ) {
                Icon(Icons.Outlined.SaveAlt, contentDescription = null, modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(5.dp))
                Text("存相册", style = MaterialTheme.typography.labelLarge)
              }
            }
          }
        }
      }
    }
  }
}
