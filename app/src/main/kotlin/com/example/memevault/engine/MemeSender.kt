package com.example.memevault.engine

import android.content.ClipData
import android.content.ClipDescription
import android.content.ClipboardManager
import android.content.ComponentName
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Point
import android.graphics.Rect
import android.graphics.RectF
import android.media.MediaScannerConnection
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.util.Log
import android.view.View
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.core.content.FileProvider
import com.example.memevault.data.DirectShareTarget
import com.example.memevault.data.MemeItem
import com.example.memevault.data.ShareTargetUsage
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Cross-app meme sending toolkit supporting:
 * 1. Explicit direct-jump Intents into WeChat (ShareImgUI), QQ (JumpActivity), TIM, WeWork, Telegram & Discord
 * 2. Authentic MIME/format preservation (auto-converting static WebP -> PNG for WeChat/QQ compatibility)
 * 3. Optional real single-frame GIF89a encoding for static memes (never faking a .gif extension on PNG bytes)
 * 4. Native Android Drag-and-Drop URI preparation for floating-window / split-screen chat drops
 * 5. Clean Gallery saving & Clipboard image copy
 */
object MemeSender {
  private const val GALLERY_ALBUM_NAME = "MemeVault"
  private val iconCache = ConcurrentHashMap<DirectShareTarget, ImageBitmap>()

  data class PreparedShareAsset(
    val file: File,
    val uri: Uri,
    val mimeType: String
  )

  /** Returns installed chat targets in curated default priority order. */
  fun detectInstalledTargets(context: Context): List<DirectShareTarget> {
    val pm = context.packageManager
    return DirectShareTarget.entries.filter { target ->
      target != DirectShareTarget.SYSTEM_CHOOSER && resolveInstalledPackage(pm, target) != null
    }
  }

  /**
   * Orders installed share targets automatically by user frequency:
   * 1. Higher send count first
   * 2. More recently used first
   * 3. Natural curated priority order (WeChat -> QQ -> TIM -> WeWork -> ...)
   */
  fun sortTargetsByUsage(
    targets: List<DirectShareTarget>,
    usageMap: Map<DirectShareTarget, ShareTargetUsage>
  ): List<DirectShareTarget> {
    return targets.sortedWith(
      compareByDescending<DirectShareTarget> { usageMap[it]?.count ?: 0 }
        .thenByDescending { usageMap[it]?.lastUsedAt ?: 0L }
        .thenBy { it.ordinal }
    )
  }

  /** Deterministic Coil memory-cache key shared between grid thumbnails and Viewer placeholders. */
  fun thumbnailMemoryCacheKey(file: File, animateGifs: Boolean, isAnimated: Boolean): String {
    val mode = if (isAnimated && animateGifs) "anim" else "static"
    return "mv_thumb_${file.name}_$mode"
  }

  /** Pre-warms native app icon bitmaps on a background thread so opening Viewer never stalls Frame 1. */
  fun prewarmAppIcons(context: Context, targets: List<DirectShareTarget>, sizePx: Int = 128) {
    targets.forEach { target ->
      if (target != DirectShareTarget.SYSTEM_CHOOSER) {
        loadAppIconBitmap(context, target, sizePx)
      }
    }
  }

  /**
   * Loads and caches the real native Android app icon for [target] directly from PackageManager
   * (automatically matching the user's system icon pack and adaptive shape).
   */
  fun loadAppIconBitmap(context: Context, target: DirectShareTarget, sizePx: Int = 128): ImageBitmap? {
    iconCache[target]?.let { return it }
    val pm = context.packageManager
    val resolvedPkg = resolveInstalledPackage(pm, target) ?: return null
    return runCatching {
      val drawable = pm.getApplicationIcon(resolvedPkg)
      val bmp = Bitmap.createBitmap(sizePx, sizePx, Bitmap.Config.ARGB_8888)
      val canvas = Canvas(bmp)
      drawable.setBounds(0, 0, sizePx, sizePx)
      drawable.draw(canvas)
      val img = bmp.asImageBitmap()
      iconCache[target] = img
      img
    }.getOrNull()
  }

  /**
   * Jumps directly into a specific chat app's friend/group picker (e.g. WeChat ShareImgUI or QQ JumpActivity)
   * without showing the intermediate Android share chooser.
   */
  suspend fun sendDirectToApp(
    context: Context,
    target: DirectShareTarget,
    meme: MemeItem,
    sourceFile: File,
    convertStaticToRealGif: Boolean
  ): Result<Unit> = runCatching {
    if (target == DirectShareTarget.SYSTEM_CHOOSER) {
      shareToApps(context, meme, sourceFile, convertStaticToRealGif).getOrThrow()
      return@runCatching
    }

    val resolvedPkg = resolveInstalledPackage(context.packageManager, target)
      ?: error("未检测到已安装「${target.label}」")

    val asset = withContext(Dispatchers.IO) {
      prepareShareAsset(
        context = context,
        meme = meme,
        sourceFile = sourceFile,
        convertStaticToRealGif = convertStaticToRealGif,
        convertStaticWebpToPng = true
      )
    }

    // Explicitly grant FileProvider URI permission to target package for strict Android 11-16 / ColorOS ROMs
    runCatching {
      context.grantUriPermission(resolvedPkg, asset.uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
    }

    val startedExplicit = if (target.activityClass.isNotBlank()) {
      val explicitIntent = Intent(Intent.ACTION_SEND).apply {
        type = asset.mimeType
        component = ComponentName(resolvedPkg, target.activityClass)
        putExtra(Intent.EXTRA_STREAM, asset.uri)
        clipData = ClipData.newRawUri(meme.cardTitle, asset.uri)
        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
      }
      runCatching {
        context.startActivity(explicitIntent)
        true
      }.getOrDefault(false)
    } else {
      false
    }

    if (!startedExplicit) {
      // Fallback 1: Package-scoped SEND (resilient if WeChat/QQ renames an internal Activity)
      val pkgIntent = Intent(Intent.ACTION_SEND).apply {
        type = asset.mimeType
        setPackage(resolvedPkg)
        putExtra(Intent.EXTRA_STREAM, asset.uri)
        clipData = ClipData.newRawUri(meme.cardTitle, asset.uri)
        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
      }
      val startedPkg = runCatching {
        context.startActivity(pkgIntent)
        true
      }.getOrDefault(false)

      if (!startedPkg) {
        // Fallback 2: System Share Sheet
        launchSystemChooser(context, meme.cardTitle, asset)
      }
    }
  }

  /** Opens the system Share Sheet with a properly formatted FileProvider URI. */
  suspend fun shareToApps(
    context: Context,
    meme: MemeItem,
    sourceFile: File,
    convertStaticToRealGif: Boolean
  ): Result<Unit> = runCatching {
    val asset = withContext(Dispatchers.IO) {
      prepareShareAsset(
        context = context,
        meme = meme,
        sourceFile = sourceFile,
        convertStaticToRealGif = convertStaticToRealGif,
        convertStaticWebpToPng = true
      )
    }
    launchSystemChooser(context, meme.cardTitle, asset)
  }

  /**
   * Starts a native Android cross-app drag-and-drop session directly on [anchorView] with a crisp
   * floating rounded meme thumbnail shadow and `DRAG_FLAG_GLOBAL | DRAG_FLAG_GLOBAL_URI_READ`.
   * Works reliably inside LazyVerticalGrid without Compose `dragAndDropSource` + `clickable` conflicts.
   */
  fun startDragMeme(
    anchorView: View,
    context: Context,
    meme: MemeItem,
    sourceFile: File,
    convertStaticToRealGif: Boolean = false
  ): Boolean {
    val asset = runCatching {
      prepareFastDragAsset(
        context = context,
        meme = meme,
        sourceFile = sourceFile,
        convertStaticToRealGif = convertStaticToRealGif
      )
    }.onFailure { err ->
      Log.w("MemeVault", "prepareFastDragAsset failed: ${err.message}", err)
    }.getOrNull() ?: return false

    // Proactively grant read permission to popular floating/split-screen chat apps & ColorOS Transfer Dock
    val preGrantPackages = listOf(
      "com.tencent.mm",
      "com.tencent.mobileqq",
      "com.tencent.tim",
      "com.tencent.wework",
      "org.telegram.messenger",
      "com.discord",
      "com.coloros.smartsidebar"
    )
    preGrantPackages.forEach { pkg ->
      runCatching {
        context.grantUriPermission(pkg, asset.uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
      }
    }

    val mimeTypes = arrayOf(asset.mimeType)
    val clip = ClipData(
      ClipDescription(meme.cardTitle.ifBlank { "MemeVault" }, mimeTypes),
      ClipData.Item(asset.uri)
    )

    val thumbBitmap = loadDragShadowBitmap(meme, sourceFile)
    val density = context.resources.displayMetrics.density
    val shadowSizePx = (108f * density).toInt().coerceIn(180, 360)
    val cornerRadiusPx = 18f * density
    val shadowBuilder = MemeDragShadowBuilder(
      bitmap = thumbBitmap,
      sizePx = shadowSizePx,
      cornerRadiusPx = cornerRadiusPx
    )

    val flags = View.DRAG_FLAG_GLOBAL or View.DRAG_FLAG_GLOBAL_URI_READ or View.DRAG_FLAG_OPAQUE
    val started = runCatching {
      anchorView.startDragAndDrop(clip, shadowBuilder, null, flags)
    }.onFailure { err ->
      Log.w("MemeVault", "startDragAndDrop failed: ${err.message}", err)
    }.getOrDefault(false)
    Log.d("MemeVault", "startDragAndDrop started=$started mime=${asset.mimeType} uri=${asset.uri}")
    return started
  }

  private fun prepareFastDragAsset(
    context: Context,
    meme: MemeItem,
    sourceFile: File,
    convertStaticToRealGif: Boolean
  ): PreparedShareAsset {
    val needsTransform = (convertStaticToRealGif && !meme.isAnimated) ||
      (!meme.isAnimated && meme.mimeType.equals("image/webp", ignoreCase = true))
    if (!needsTransform && sourceFile.isFile) {
      // Zero-copy fast path: `filesDir/memes/` is already declared in res/xml/file_paths.xml!
      val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", sourceFile)
      val mime = meme.mimeType.ifBlank {
        when (sourceFile.extension.lowercase()) {
          "gif" -> "image/gif"
          "jpg", "jpeg" -> "image/jpeg"
          "webp" -> "image/webp"
          else -> "image/png"
        }
      }
      return PreparedShareAsset(sourceFile, uri, mime)
    }
    return prepareShareAsset(
      context = context,
      meme = meme,
      sourceFile = sourceFile,
      convertStaticToRealGif = convertStaticToRealGif,
      convertStaticWebpToPng = true
    )
  }

  private fun loadDragShadowBitmap(meme: MemeItem, sourceFile: File): Bitmap? {
    val thumb = LocalThumbCache.getReadyThumb(meme.sha256)
    if (thumb != null && thumb.isFile) {
      runCatching { BitmapFactory.decodeFile(thumb.absolutePath) }.getOrNull()?.let { return it }
    }
    return OfflineOcrEngine.decodeSafeBitmap(sourceFile, maxEdge = 256)
  }

  private class MemeDragShadowBuilder(
    private val bitmap: Bitmap?,
    private val sizePx: Int,
    private val cornerRadiusPx: Float
  ) : View.DragShadowBuilder() {
    override fun onProvideShadowMetrics(outShadowSize: Point, outShadowTouchPoint: Point) {
      outShadowSize.set(sizePx, sizePx)
      outShadowTouchPoint.set(sizePx / 2, sizePx / 2)
    }

    override fun onDrawShadow(canvas: Canvas) {
      val pad = sizePx * 0.05f
      val cardRect = RectF(pad, pad, sizePx - pad, sizePx - pad)
      val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(242, 32, 34, 42)
      }
      val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = (sizePx * 0.02f).coerceAtLeast(2f)
        color = Color.argb(180, 255, 255, 255)
      }
      canvas.drawRoundRect(cardRect, cornerRadiusPx, cornerRadiusPx, bgPaint)

      val bmp = bitmap
      if (bmp != null && !bmp.isRecycled && bmp.width > 0 && bmp.height > 0) {
        val innerPad = sizePx * 0.10f
        val avail = sizePx - innerPad * 2f
        val scale = minOf(avail / bmp.width.toFloat(), avail / bmp.height.toFloat())
        val dw = bmp.width * scale
        val dh = bmp.height * scale
        val left = (sizePx - dw) / 2f
        val top = (sizePx - dh) / 2f
        val dst = RectF(left, top, left + dw, top + dh)

        val clipPath = Path().apply {
          addRoundRect(cardRect, cornerRadiusPx, cornerRadiusPx, Path.Direction.CW)
        }
        canvas.save()
        canvas.clipPath(clipPath)
        val bmpPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
        canvas.drawBitmap(bmp, Rect(0, 0, bmp.width, bmp.height), dst, bmpPaint)
        canvas.restore()
      }

      canvas.drawRoundRect(cardRect, cornerRadiusPx, cornerRadiusPx, borderPaint)
    }
  }

  /** Saves the meme cleanly into the system Pictures/MemeVault gallery in its true image format. */
  suspend fun saveToGallery(
    context: Context,
    meme: MemeItem,
    sourceFile: File
  ): Result<Unit> = withContext(Dispatchers.IO) {
    runCatching {
      val (ext, outMime) = when {
        meme.mimeType.equals("image/gif", true) -> "gif" to "image/gif"
        meme.mimeType.equals("image/jpeg", true) -> "jpg" to "image/jpeg"
        meme.mimeType.equals("image/webp", true) -> "webp" to "image/webp"
        else -> "png" to "image/png"
      }
      val nowMs = System.currentTimeMillis()
      val nowSec = nowMs / 1000L
      val displayName = "MemeVault_${nowMs}.$ext"

      if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
        val resolver = context.contentResolver
        val relPath = "${Environment.DIRECTORY_PICTURES}/$GALLERY_ALBUM_NAME/"
        val values = ContentValues().apply {
          put(MediaStore.Images.Media.DISPLAY_NAME, displayName)
          put(MediaStore.Images.Media.MIME_TYPE, outMime)
          put(MediaStore.Images.Media.RELATIVE_PATH, relPath)
          put(MediaStore.Images.Media.DATE_ADDED, nowSec)
          put(MediaStore.Images.Media.DATE_MODIFIED, nowSec)
          put(MediaStore.Images.Media.DATE_TAKEN, nowMs)
          put(MediaStore.Images.Media.IS_PENDING, 1)
        }
        val uri = resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values)
          ?: error("写入系统相册失败")
        resolver.openOutputStream(uri)?.use { out ->
          sourceFile.inputStream().use { input -> input.copyTo(out) }
        } ?: error("无法写入相册流")

        val done = ContentValues().apply {
          put(MediaStore.Images.Media.IS_PENDING, 0)
          put(MediaStore.Images.Media.DATE_MODIFIED, System.currentTimeMillis() / 1000L)
        }
        resolver.update(uri, done, null, null)
      } else {
        @Suppress("DEPRECATION")
        val picturesDir = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_PICTURES)
        val outDir = File(picturesDir, GALLERY_ALBUM_NAME).apply { mkdirs() }
        val target = File(outDir, displayName)
        sourceFile.copyTo(target, overwrite = true)
        MediaScannerConnection.scanFile(context, arrayOf(target.absolutePath), arrayOf(outMime), null)
      }
      Unit
    }
  }

  /** Copies a shareable FileProvider image URI to the system clipboard. */
  suspend fun copyToClipboard(
    context: Context,
    meme: MemeItem,
    sourceFile: File,
    convertStaticToRealGif: Boolean
  ): Result<Unit> = runCatching {
    val asset = withContext(Dispatchers.IO) {
      prepareShareAsset(
        context = context,
        meme = meme,
        sourceFile = sourceFile,
        convertStaticToRealGif = convertStaticToRealGif,
        convertStaticWebpToPng = true
      )
    }
    val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
    val clip = ClipData.newUri(context.contentResolver, meme.cardTitle, asset.uri)
    cm.setPrimaryClip(clip)
  }

  private fun launchSystemChooser(context: Context, title: String, asset: PreparedShareAsset) {
    val sendIntent = Intent(Intent.ACTION_SEND).apply {
      type = asset.mimeType
      putExtra(Intent.EXTRA_STREAM, asset.uri)
      clipData = ClipData.newRawUri(title, asset.uri)
      addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    }
    val chooser = Intent.createChooser(sendIntent, "发送表情包").apply {
      addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    }
    context.startActivity(chooser)
  }

  private fun resolveInstalledPackage(pm: PackageManager, target: DirectShareTarget): String? {
    val candidates = buildList {
      if (target.packageName.isNotBlank()) add(target.packageName)
      addAll(target.altPackages)
    }
    return candidates.firstOrNull { pkg ->
      runCatching {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
          pm.getPackageInfo(pkg, PackageManager.PackageInfoFlags.of(0))
        } else {
          @Suppress("DEPRECATION")
          pm.getPackageInfo(pkg, 0)
        }
        true
      }.getOrDefault(false)
    }
  }

  private fun prepareShareAsset(
    context: Context,
    meme: MemeItem,
    sourceFile: File,
    convertStaticToRealGif: Boolean,
    convertStaticWebpToPng: Boolean
  ): PreparedShareAsset {
    val dir = File(context.cacheDir, "share_tmp").apply { mkdirs() }
    dir.listFiles()?.sortedByDescending { it.lastModified() }?.drop(16)?.forEach { it.delete() }
    val stem = meme.fileName.substringBeforeLast('.')

    // 1. Real animated GIF: preserve raw animated bytes & explicit image/gif MIME
    if (meme.mimeType.equals("image/gif", ignoreCase = true)) {
      val out = File(dir, "${stem}.gif")
      if (!out.exists() || out.length() != sourceFile.length()) {
        sourceFile.copyTo(out, overwrite = true)
      }
      val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", out)
      return PreparedShareAsset(out, uri, "image/gif")
    }

    // 2. Optional: Encode static image into a genuine single-frame GIF89a (so WeChat can add as sticker)
    if (convertStaticToRealGif && !meme.isAnimated) {
      val out = File(dir, "${stem}_real.gif")
      if (!out.exists() || out.length() == 0L) {
        val bmp = OfflineOcrEngine.decodeSafeBitmap(sourceFile, maxEdge = 420)
        if (bmp != null) {
          val gifBytes = encodeSingleFrameGif89a(bmp)
          bmp.recycle()
          out.writeBytes(gifBytes)
        } else {
          sourceFile.copyTo(out, overwrite = true)
        }
      }
      val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", out)
      return PreparedShareAsset(out, uri, "image/gif")
    }

    // 3. Static WebP -> convert to lossless PNG so WeChat/QQ ShareImgUI never fails on static WebP
    if (convertStaticWebpToPng && !meme.isAnimated && meme.mimeType.equals("image/webp", ignoreCase = true)) {
      val out = File(dir, "${stem}_compat.png")
      if (!out.exists() || out.length() == 0L) {
        val bmp = OfflineOcrEngine.decodeSafeBitmap(sourceFile, maxEdge = 1080)
        if (bmp != null) {
          out.outputStream().use { stream -> bmp.compress(Bitmap.CompressFormat.PNG, 100, stream) }
          bmp.recycle()
        } else {
          sourceFile.copyTo(out, overwrite = true)
        }
      }
      val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", out)
      return PreparedShareAsset(out, uri, "image/png")
    }

    // 4. Authentic original format (PNG / JPG / animated WebP)
    val ext = meme.fileName.substringAfterLast('.', "png")
    val out = File(dir, "${stem}.$ext")
    if (!out.exists() || out.length() != sourceFile.length()) {
      sourceFile.copyTo(out, overwrite = true)
    }
    val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", out)
    return PreparedShareAsset(out, uri, meme.mimeType.ifBlank { "image/*" })
  }

  /**
   * Encodes a static bitmap into a standards-compliant 256-color single-frame GIF89a with transparent
   * background preservation (alpha < 128 maps to transparent index 255; RGB maps to a 6x6x6 web cube +
   * grayscale ramp so anime colors stay vibrant without external native libraries).
   */
  internal fun encodeSingleFrameGif89a(source: Bitmap): ByteArray {
    val w = source.width.coerceAtLeast(1)
    val h = source.height.coerceAtLeast(1)

    // Ensure ARGB_8888 readable bitmap
    val bmp = if (source.config == Bitmap.Config.ARGB_8888) {
      source
    } else {
      Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888).also { copy ->
        Canvas(copy).drawBitmap(source, 0f, 0f, null)
      }
    }

    val pixels = IntArray(w * h)
    bmp.getPixels(pixels, 0, w, 0, 0, w, h)
    if (bmp !== source) bmp.recycle()

    // 256-entry Global Color Table:
    // 0..215  : 6x6x6 RGB color cube (0, 51, 102, 153, 204, 255)
    // 216..254: 39 grayscale steps (for crisp anime skin/ink/anti-aliased linework)
    // 255     : transparent color index
    val transparentIdx = 255
    val paletteR = IntArray(256)
    val paletteG = IntArray(256)
    val paletteB = IntArray(256)
    val levels = intArrayOf(0, 51, 102, 153, 204, 255)
    var p = 0
    for (r in levels) {
      for (g in levels) {
        for (b in levels) {
          paletteR[p] = r
          paletteG[p] = g
          paletteB[p] = b
          p++
        }
      }
    }
    for (i in 0 until 39) {
      val v = (i * 255) / 38
      paletteR[216 + i] = v
      paletteG[216 + i] = v
      paletteB[216 + i] = v
    }
    paletteR[transparentIdx] = 255
    paletteG[transparentIdx] = 255
    paletteB[transparentIdx] = 255

    var hasTransparent = false
    val indices = ByteArray(pixels.size)
    for (i in pixels.indices) {
      val px = pixels[i]
      val a = (px ushr 24) and 0xFF
      if (a < 128) {
        indices[i] = transparentIdx.toByte()
        hasTransparent = true
      } else {
        val r = (px shr 16) and 0xFF
        val g = (px shr 8) and 0xFF
        val b = px and 0xFF
        // Fast near-grayscale check for cleaner anime black/white ink
        val maxC = maxOf(r, g, b)
        val minC = minOf(r, g, b)
        if (maxC - minC <= 14) {
          val lum = (r * 77 + g * 150 + b * 29) shr 8
          val graySlot = ((lum * 38 + 127) / 255).coerceIn(0, 38)
          indices[i] = (216 + graySlot).toByte()
        } else {
          val ri = ((r + 25) / 51).coerceIn(0, 5)
          val gi = ((g + 25) / 51).coerceIn(0, 5)
          val bi = ((b + 25) / 51).coerceIn(0, 5)
          indices[i] = (ri * 36 + gi * 6 + bi).toByte()
        }
      }
    }

    val out = ByteArrayOutputStream(w * h / 2 + 1024)
    out.write("GIF89a".toByteArray(Charsets.US_ASCII))
    writeLe16(out, w)
    writeLe16(out, h)
    out.write(0xF7) // Global Color Table flag=1, color res=7, size=7 (256 colors)
    out.write(transparentIdx)
    out.write(0x00)
    for (i in 0 until 256) {
      out.write(paletteR[i])
      out.write(paletteG[i])
      out.write(paletteB[i])
    }

    // Graphic Control Extension (transparent index if needed)
    if (hasTransparent) {
      out.write(byteArrayOf(0x21, 0xF9.toByte(), 0x04, 0x01, 0x00, 0x00, transparentIdx.toByte(), 0x00))
    }

    // Image Descriptor
    out.write(0x2C)
    writeLe16(out, 0)
    writeLe16(out, 0)
    writeLe16(out, w)
    writeLe16(out, h)
    out.write(0x00)

    encodeLzw(out, indices, minCodeSize = 8)
    out.write(0x3B)
    return out.toByteArray()
  }

  private fun encodeLzw(out: ByteArrayOutputStream, data: ByteArray, minCodeSize: Int) {
    out.write(minCodeSize)
    val clearCode = 1 shl minCodeSize
    val eoiCode = clearCode + 1
    var codeSize = minCodeSize + 1
    var nextCode = eoiCode + 1
    val maxTableSize = 4096

    val subBlock = ByteArray(255)
    var subPos = 0
    var bitBuf = 0
    var bitCount = 0

    fun flushSubBlock() {
      if (subPos > 0) {
        out.write(subPos)
        out.write(subBlock, 0, subPos)
        subPos = 0
      }
    }

    fun emit(code: Int) {
      bitBuf = bitBuf or (code shl bitCount)
      bitCount += codeSize
      while (bitCount >= 8) {
        subBlock[subPos++] = (bitBuf and 0xFF).toByte()
        if (subPos == 255) flushSubBlock()
        bitBuf = bitBuf ushr 8
        bitCount -= 8
      }
    }

    val table = HashMap<Int, Int>(4096)
    emit(clearCode)

    if (data.isNotEmpty()) {
      var prefix = data[0].toInt() and 0xFF
      for (i in 1 until data.size) {
        val ch = data[i].toInt() and 0xFF
        val key = (prefix shl 8) or ch
        val found = table[key]
        if (found != null) {
          prefix = found
        } else {
          emit(prefix)
          if (nextCode < maxTableSize) {
            table[key] = nextCode++
            if (nextCode > (1 shl codeSize) && codeSize < 12) {
              codeSize++
            }
          } else {
            emit(clearCode)
            table.clear()
            codeSize = minCodeSize + 1
            nextCode = eoiCode + 1
          }
          prefix = ch
        }
      }
      emit(prefix)
    }

    emit(eoiCode)
    if (bitCount > 0) {
      subBlock[subPos++] = (bitBuf and 0xFF).toByte()
      if (subPos == 255) flushSubBlock()
    }
    flushSubBlock()
    out.write(0x00)
  }

  private fun writeLe16(out: ByteArrayOutputStream, value: Int) {
    out.write(value and 0xFF)
    out.write((value ushr 8) and 0xFF)
  }
}
