package com.example.memevault.engine

import android.Manifest
import android.content.ClipboardManager
import android.content.ContentUris
import android.content.Context
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.DocumentsContract
import android.provider.MediaStore
import androidx.core.content.ContextCompat
import com.example.memevault.data.ChatImportSource
import com.example.memevault.data.ChatMediaCandidate
import com.example.memevault.data.MediaAccessLevel
import java.io.ByteArrayOutputStream
import java.util.zip.ZipInputStream
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Multi-channel importer discovering and reading memes saved by QQ, WeChat, Telegram, Discord,
 * Feishu, WeWork, DingTalk, WhatsApp, Bilibili, Xiaohongshu, X, Pixiv, Android/media sticker
 * folders, custom SAF folders (including extension-less emoji caches and WeChat .dat XOR files),
 * and .zip sticker archives using strictly sanctioned Android 11-16 APIs.
 */
object ChatAppMediaImporter {
  private val IMAGE_EXTENSIONS = setOf("png", "jpg", "jpeg", "gif", "webp", "bmp")

  data class SafPresetFolder(
    val id: String,
    val label: String,
    val subtitle: String,
    val relativePath: String,
    val source: ChatImportSource
  )

  data class RawImportedEntry(
    val bytes: ByteArray,
    val displayName: String
  )

  /**
   * Builds a standard Android ExternalStorage DocumentsProvider URI for SAF EXTRA_INITIAL_URI
   * (supported natively on Android 8-16 for public & Android/media folders).
   */
  fun buildSafInitialUri(relativePath: String): Uri {
    val clean = relativePath.trim('/')
    return DocumentsContract.buildDocumentUri(
      "com.android.externalstorage.documents",
      "primary:$clean"
    )
  }

  /**
   * Returns relevant SAF quick-jump presets tailored to the apps installed on this device,
   * prioritizing sanctioned Android/media sticker folders (which often contain .nomedia so
   * MediaStore hides them) plus Download / QQ / WeChat export folders.
   */
  fun buildSafPresets(context: Context): List<SafPresetFolder> {
    val pm = context.packageManager
    fun installed(pkg: String): Boolean = runCatching {
      if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
        pm.getPackageInfo(pkg, PackageManager.PackageInfoFlags.of(0))
      } else {
        @Suppress("DEPRECATION")
        pm.getPackageInfo(pkg, 0)
      }
      true
    }.getOrDefault(false)

    val list = mutableListOf<SafPresetFolder>()
    when {
      installed("org.telegram.messenger.web") -> list += SafPresetFolder(
        id = "tg_web",
        label = "Telegram 媒体目录",
        subtitle = "Android/media/org.telegram.messenger.web/Telegram",
        relativePath = "Android/media/org.telegram.messenger.web/Telegram",
        source = ChatImportSource.TELEGRAM
      )
      installed("org.telegram.messenger") -> list += SafPresetFolder(
        id = "tg_play",
        label = "Telegram 媒体目录",
        subtitle = "Android/media/org.telegram.messenger/Telegram",
        relativePath = "Android/media/org.telegram.messenger/Telegram",
        source = ChatImportSource.TELEGRAM
      )
    }
    if (installed("com.whatsapp")) {
      list += SafPresetFolder(
        id = "wa_stickers",
        label = "WhatsApp 贴纸目录",
        subtitle = "Android/media/com.whatsapp/WhatsApp/Media/WhatsApp Stickers",
        relativePath = "Android/media/com.whatsapp/WhatsApp/Media/WhatsApp Stickers",
        source = ChatImportSource.WHATSAPP
      )
    }
    list += SafPresetFolder(
      id = "download_dir",
      label = "Download 导出目录",
      subtitle = "适合从电脑 QQ NT / 微信传来的表情目录（含无后缀与 .dat）",
      relativePath = "Download",
      source = ChatImportSource.STICKERS
    )
    list += SafPresetFolder(
      id = "tencent_qq",
      label = "Tencent 传统目录",
      subtitle = "Tencent/MobileQQ（旧版或手动复制的 QQ 表情目录）",
      relativePath = "Tencent/MobileQQ",
      source = ChatImportSource.QQ
    )
    return list
  }

  /**
   * Checks whether [bytes] starts with a standard PNG/GIF/WebP/JPEG magic header.
   * If not, checks whether [bytes] is a WeChat PC single-byte XOR `.dat` encoded image and
   * decodes it cleanly; returns `null` if neither matches (e.g. non-image binary / SQLite DB).
   */
  fun decodeRawOrWeChatXorImage(bytes: ByteArray): ByteArray? {
    if (bytes.size < 12) return null
    if (hasStandardImageHeader(bytes)) return bytes

    val b0 = bytes[0].toInt() and 0xFF
    val b1 = bytes[1].toInt() and 0xFF
    val b2 = bytes[2].toInt() and 0xFF
    val b3 = bytes[3].toInt() and 0xFF

    val key: Int? = when {
      // JPEG: FF D8 FF
      ((b1 xor (b0 xor 0xFF)) == 0xD8 && (b2 xor (b0 xor 0xFF)) == 0xFF) -> b0 xor 0xFF
      // PNG: 89 50 4E 47
      ((b1 xor (b0 xor 0x89)) == 0x50 && (b2 xor (b0 xor 0x89)) == 0x4E && (b3 xor (b0 xor 0x89)) == 0x47) -> b0 xor 0x89
      // GIF: 47 49 46 38 ("GIF8")
      ((b1 xor (b0 xor 0x47)) == 0x49 && (b2 xor (b0 xor 0x47)) == 0x46 && (b3 xor (b0 xor 0x47)) == 0x38) -> b0 xor 0x47
      // WebP: "RIFF" ... "WEBP"
      ((b1 xor (b0 xor 0x52)) == 0x49 && (b2 xor (b0 xor 0x52)) == 0x46 && (b3 xor (b0 xor 0x52)) == 0x46 &&
        ((bytes[8].toInt() and 0xFF) xor (b0 xor 0x52)) == 0x57 &&
        ((bytes[9].toInt() and 0xFF) xor (b0 xor 0x52)) == 0x45 &&
        ((bytes[10].toInt() and 0xFF) xor (b0 xor 0x52)) == 0x42 &&
        ((bytes[11].toInt() and 0xFF) xor (b0 xor 0x52)) == 0x50) -> b0 xor 0x52
      else -> null
    }

    if (key == null || key == 0) return null
    val decoded = ByteArray(bytes.size)
    for (i in bytes.indices) {
      decoded[i] = ((bytes[i].toInt() and 0xFF) xor key).toByte()
    }
    return if (hasStandardImageHeader(decoded)) decoded else null
  }

  private fun hasStandardImageHeader(bytes: ByteArray): Boolean {
    if (bytes.size < 12) return false
    val isGif = bytes[0] == 0x47.toByte() && bytes[1] == 0x49.toByte() && bytes[2] == 0x46.toByte() &&
      bytes[3] == 0x38.toByte()
    val isPng = bytes[0] == 0x89.toByte() && bytes[1] == 0x50.toByte() && bytes[2] == 0x4E.toByte() &&
      bytes[3] == 0x47.toByte()
    val isWebp = bytes[0] == 0x52.toByte() && bytes[1] == 0x49.toByte() && bytes[2] == 0x46.toByte() &&
      bytes[3] == 0x46.toByte() && bytes[8] == 0x57.toByte() && bytes[9] == 0x45.toByte() &&
      bytes[10] == 0x42.toByte() && bytes[11] == 0x50.toByte()
    val isJpeg = bytes[0] == 0xFF.toByte() && bytes[1] == 0xD8.toByte() && bytes[2] == 0xFF.toByte()
    return isGif || isPng || isWebp || isJpeg
  }

  fun requiredMediaPermissions(): Array<String> = when {
    Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE -> arrayOf(
      Manifest.permission.READ_MEDIA_IMAGES,
      Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED
    )
    Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU -> arrayOf(
      Manifest.permission.READ_MEDIA_IMAGES
    )
    else -> arrayOf(
      Manifest.permission.READ_EXTERNAL_STORAGE
    )
  }

  fun checkMediaAccess(context: Context): MediaAccessLevel {
    return when {
      Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE -> {
        val full = ContextCompat.checkSelfPermission(
          context,
          Manifest.permission.READ_MEDIA_IMAGES
        ) == PackageManager.PERMISSION_GRANTED
        if (full) {
          MediaAccessLevel.FULL
        } else {
          val partial = ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED
          ) == PackageManager.PERMISSION_GRANTED
          if (partial) MediaAccessLevel.PARTIAL else MediaAccessLevel.NONE
        }
      }
      Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU -> {
        val full = ContextCompat.checkSelfPermission(
          context,
          Manifest.permission.READ_MEDIA_IMAGES
        ) == PackageManager.PERMISSION_GRANTED
        if (full) MediaAccessLevel.FULL else MediaAccessLevel.NONE
      }
      else -> {
        val granted = ContextCompat.checkSelfPermission(
          context,
          Manifest.permission.READ_EXTERNAL_STORAGE
        ) == PackageManager.PERMISSION_GRANTED
        if (granted) MediaAccessLevel.FULL else MediaAccessLevel.NONE
      }
    }
  }

  /**
   * Maps an incoming Share Intent's calling package ([Activity.getReferrer]?.host) to a known
   * chat/social app so shared memes get automatically tagged and grouped.
   */
  fun sourceFromReferrerPackage(packageName: String?): ChatImportSource? {
    val pkg = packageName?.trim()?.lowercase() ?: return null
    return when {
      pkg == "com.tencent.mm" -> ChatImportSource.WECHAT
      pkg == "com.tencent.mobileqq" || pkg == "com.tencent.qqlite" -> ChatImportSource.QQ
      pkg == "com.tencent.tim" -> ChatImportSource.TIM
      pkg.startsWith("org.telegram.messenger") || pkg.startsWith("org.thunderdog.challegram") || pkg == "tw.nekomimi.nekogram" ->
        ChatImportSource.TELEGRAM
      pkg == "com.discord" -> ChatImportSource.DISCORD
      pkg.startsWith("com.whatsapp") -> ChatImportSource.WHATSAPP
      pkg == "com.ss.android.lark" || pkg == "com.larksuite.suite" -> ChatImportSource.FEISHU
      pkg == "com.tencent.wework" -> ChatImportSource.WEWORK
      pkg == "com.alibaba.android.rimet" -> ChatImportSource.DINGTALK
      pkg == "jp.naver.line.android" -> ChatImportSource.LINE
      pkg == "cn.kaiheila" -> ChatImportSource.KOOK
      pkg.startsWith("tv.danmaku.bili") || pkg == "com.bilibili.app.in" -> ChatImportSource.BILIBILI
      pkg == "com.xingin.xhs" -> ChatImportSource.XIAOHONGSHU
      pkg == "com.sina.weibo" || pkg == "com.weico.international" -> ChatImportSource.WEIBO
      pkg == "com.twitter.android" -> ChatImportSource.X_TWITTER
      pkg == "jp.pxv.android" -> ChatImportSource.PIXIV
      else -> null
    }
  }

  /**
   * Pure classifier matching real-world MediaStore relative paths, bucket names, and filenames
   * across ColorOS, HyperOS, HarmonyOS, OneUI, and Pixel Android.
   * Returns `null` for personal camera folders, screenshots, and MemeVault's own export folders.
   */
  fun classifyMediaPath(
    relativePath: String,
    bucketName: String,
    displayName: String = ""
  ): ChatImportSource? {
    val normalizedPath = relativePath.replace('\\', '/').trim('/').lowercase()
    val segments = normalizedPath.split('/').filter { it.isNotBlank() }
    val bucket = bucketName.trim().lowercase()
    val name = displayName.trim().lowercase()
    val allTokens = (segments + bucket).filter { it.isNotBlank() }

    // Never re-scan MemeVault's own exported albums
    if (allTokens.any { it == "memevault" || it == "memevaultquick" }) return null

    // Filename-based Xiaohongshu saves inside DCIM/Camera (e.g. Camera_XHS_*.jpg)
    if (name.startsWith("camera_xhs_") || name.startsWith("xhs_") || name.contains("xiaohongshu")) {
      return ChatImportSource.XIAOHONGSHU
    }

    // Match explicit chat & social folders by path segment / bucket name (including Android/media/<pkg>)
    for (token in allTokens) {
      when {
        token == "weixin" || token == "wechat" || token == "micromsg" || token == "com.tencent.mm" ||
          token == "customemotion" || token.startsWith("wechat") ->
          return ChatImportSource.WECHAT
        token == "qq" || token == "qqimage" || token == "qq_images" || token == "qqminiapp" ||
          token == "qqfile_recv" || token == "mobileqq" || token == "qq_favorite" ||
          token == "com.tencent.mobileqq" || token == "personal-emoji" || token == "fav_emoji" ->
          return ChatImportSource.QQ
        token == "tim" || token == "tim_images" || token == "timfile_recv" || token == "com.tencent.tim" ->
          return ChatImportSource.TIM
        token == "telegram" || token.startsWith("telegram") || token.startsWith("org.telegram.messenger") ->
          return ChatImportSource.TELEGRAM
        token == "discord" || token == "com.discord" ->
          return ChatImportSource.DISCORD
        token.startsWith("whatsapp") || token.startsWith("com.whatsapp") ->
          return ChatImportSource.WHATSAPP
        token == "lark" || token == "feishu" || token == "feishu_image" || token == "com.ss.android.lark" ->
          return ChatImportSource.FEISHU
        token == "wework" || token == "wxwork" || token == "com.tencent.wework" ->
          return ChatImportSource.WEWORK
        token == "dingtalk" || token == "rimet" || token == "com.alibaba.android.rimet" ->
          return ChatImportSource.DINGTALK
        token == "line" || token == "line_images" || token == "jp.naver.line.android" ->
          return ChatImportSource.LINE
        token == "kook" || token == "kaiheila" || token == "cn.kaiheila" ->
          return ChatImportSource.KOOK
        token == "bilibili" || token == "bili" || token.startsWith("tv.danmaku.bili") ->
          return ChatImportSource.BILIBILI
        token == "xiaohongshu" || token == "xhs" || token == "rednote" || token == "com.xingin.xhs" ->
          return ChatImportSource.XIAOHONGSHU
        token == "weibo" || token == "sina" || token == "weibo_intl" || token == "com.sina.weibo" ->
          return ChatImportSource.WEIBO
        token == "twitter" || token == "com.twitter.android" ->
          return ChatImportSource.X_TWITTER
        token == "pixiv" || token == "jp.pxv.android" ->
          return ChatImportSource.PIXIV
        token == "esticker" || token == "sticker" || token == "stickers" ||
          token == "meme" || token == "memes" || token == "emoji" || token == "emojis" ->
          return ChatImportSource.STICKERS
      }
    }

    // Also include Download/ only for likely stickers (GIF/WebP) or explicitly named meme files
    if (allTokens.any { it == "download" || it == "downloads" }) {
      val ext = name.substringAfterLast('.', "")
      if (ext == "gif" || ext == "webp" || ext == "png") {
        return ChatImportSource.STICKERS
      }
    }

    return null
  }

  /**
   * Smart heuristic distinguishing real meme stickers from full-screen phone screenshots or
   * high-megapixel camera photos inside chat folders.
   */
  fun isLikelyMeme(
    width: Int,
    height: Int,
    mimeType: String,
    fileSize: Long,
    displayName: String = ""
  ): Boolean {
    val mime = mimeType.lowercase()
    val name = displayName.lowercase()
    if (mime == "image/gif" || mime == "image/webp" || name.endsWith(".gif") || name.endsWith(".webp")) {
      return true
    }
    if (name.startsWith("screenshot") || name.startsWith("screen_")) return false
    if (width <= 0 || height <= 0) {
      return fileSize in 1_024L..4_500_000L
    }
    val maxEdge = maxOf(width, height)
    val minEdge = minOf(width, height)
    if (minEdge < 48) return false
    // Tall phone screenshots (e.g. 1080x2400 -> ratio 2.22) or ultra-wide banners
    val aspect = maxEdge.toFloat() / minEdge.toFloat()
    if (aspect > 1.95f) return false
    // Exclude huge DSLR/camera shots (> 2048px or > 4MB JPEG)
    if (maxEdge > 2048 && (mime == "image/jpeg" || mime == "image/jpg")) return false
    if (fileSize > 5 * 1024 * 1024L && mime != "image/png") return false
    return true
  }

  /**
   * Queries Android MediaStore off the Main thread for images saved by QQ, WeChat, Telegram,
   * Discord, Feishu, Bilibili, Xiaohongshu, etc.
   */
  suspend fun scanChatMedia(
    context: Context,
    maxResults: Int = 600
  ): List<ChatMediaCandidate> = withContext(Dispatchers.IO) {
    if (checkMediaAccess(context) == MediaAccessLevel.NONE) return@withContext emptyList()

    val projection = buildList {
      add(MediaStore.Images.Media._ID)
      add(MediaStore.Images.Media.DISPLAY_NAME)
      add(MediaStore.Images.Media.MIME_TYPE)
      add(MediaStore.Images.Media.WIDTH)
      add(MediaStore.Images.Media.HEIGHT)
      add(MediaStore.Images.Media.SIZE)
      add(MediaStore.Images.Media.DATE_MODIFIED)
      add(MediaStore.Images.Media.BUCKET_DISPLAY_NAME)
      if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
        add(MediaStore.Images.Media.RELATIVE_PATH)
      }
    }.toTypedArray()

    val out = ArrayList<ChatMediaCandidate>(128)
    val sortOrder = "${MediaStore.Images.Media.DATE_MODIFIED} DESC"

    runCatching {
      context.contentResolver.query(
        MediaStore.Images.Media.EXTERNAL_CONTENT_URI,
        projection,
        null,
        null,
        sortOrder
      )?.use { cursor ->
        val idCol = cursor.getColumnIndexOrThrow(MediaStore.Images.Media._ID)
        val nameCol = cursor.getColumnIndexOrThrow(MediaStore.Images.Media.DISPLAY_NAME)
        val mimeCol = cursor.getColumnIndexOrThrow(MediaStore.Images.Media.MIME_TYPE)
        val wCol = cursor.getColumnIndexOrThrow(MediaStore.Images.Media.WIDTH)
        val hCol = cursor.getColumnIndexOrThrow(MediaStore.Images.Media.HEIGHT)
        val sizeCol = cursor.getColumnIndexOrThrow(MediaStore.Images.Media.SIZE)
        val dateCol = cursor.getColumnIndexOrThrow(MediaStore.Images.Media.DATE_MODIFIED)
        val bucketCol = cursor.getColumnIndexOrThrow(MediaStore.Images.Media.BUCKET_DISPLAY_NAME)
        val relCol = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
          cursor.getColumnIndex(MediaStore.Images.Media.RELATIVE_PATH)
        } else {
          -1
        }

        while (cursor.moveToNext() && out.size < maxResults) {
          val id = cursor.getLong(idCol)
          val displayName = cursor.getString(nameCol).orEmpty()
          val mimeType = cursor.getString(mimeCol).orEmpty()
          val width = cursor.getInt(wCol)
          val height = cursor.getInt(hCol)
          val size = cursor.getLong(sizeCol)
          val dateMod = cursor.getLong(dateCol)
          val bucket = cursor.getString(bucketCol).orEmpty()
          val relPath = if (relCol >= 0) cursor.getString(relCol).orEmpty() else ""

          if (size <= 0L || size > 25 * 1024 * 1024L) continue
          val source = classifyMediaPath(relPath, bucket, displayName) ?: continue
          val uri = ContentUris.withAppendedId(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, id)

          out += ChatMediaCandidate(
            mediaId = id,
            uriString = uri.toString(),
            displayName = displayName,
            mimeType = mimeType,
            width = width,
            height = height,
            fileSize = size,
            dateModifiedSec = dateMod,
            source = source,
            folderLabel = bucket.ifBlank { relPath.trim('/') },
            isLikelyMeme = isLikelyMeme(width, height, mimeType, size, displayName)
          )
        }
      }
    }
    out
  }

  /**
   * Reads any image URI currently placed on the Android clipboard (e.g. after "Copy Image" in QQ,
   * WeChat, Telegram, Discord, or Chrome).
   */
  fun readClipboardImageUris(context: Context): List<Uri> {
    val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager ?: return emptyList()
    val clip = cm.primaryClip ?: return emptyList()
    val result = mutableListOf<Uri>()
    for (i in 0 until clip.itemCount) {
      val uri = clip.getItemAt(i)?.uri ?: continue
      val mime = runCatching { context.contentResolver.getType(uri) }.getOrNull().orEmpty()
      if (mime.startsWith("image/") || mime.isBlank() || mime == "application/octet-stream") {
        result += uri
      }
    }
    return result.distinct()
  }

  /**
   * Recursively discovers all image URIs inside a user-authorized SAF directory tree (including
   * extension-less QQ/WeChat emoji cache files and WeChat PC `.dat` XOR-encoded images, verified
   * by magic-byte header probing so non-image files are cleanly ignored).
   */
  suspend fun collectImageUrisFromTree(
    context: Context,
    treeUri: Uri,
    maxDepth: Int = 4,
    maxFiles: Int = 400
  ): Pair<String, List<Uri>> = withContext(Dispatchers.IO) {
    val rootDocId = runCatching { DocumentsContract.getTreeDocumentId(treeUri) }.getOrNull()
      ?: return@withContext "" to emptyList()
    val fullPathHint = rootDocId.substringAfterLast(':').trim('/')
    val uris = ArrayList<Uri>(64)

    fun probeHeaderLooksLikeImage(fileUri: Uri): Boolean {
      val header = runCatching {
        context.contentResolver.openInputStream(fileUri)?.use { input ->
          val buf = ByteArray(16)
          val n = input.read(buf)
          if (n >= 12) buf.copyOf(n) else null
        }
      }.getOrNull() ?: return false
      return decodeRawOrWeChatXorImage(header) != null
    }

    fun walk(parentDocId: String, depth: Int) {
      if (depth > maxDepth || uris.size >= maxFiles) return
      val childrenUri = DocumentsContract.buildChildDocumentsUriUsingTree(treeUri, parentDocId)
      val projection = arrayOf(
        DocumentsContract.Document.COLUMN_DOCUMENT_ID,
        DocumentsContract.Document.COLUMN_DISPLAY_NAME,
        DocumentsContract.Document.COLUMN_MIME_TYPE,
        DocumentsContract.Document.COLUMN_SIZE
      )
      runCatching {
        context.contentResolver.query(childrenUri, projection, null, null, null)?.use { cursor ->
          val idCol = cursor.getColumnIndexOrThrow(DocumentsContract.Document.COLUMN_DOCUMENT_ID)
          val nameCol = cursor.getColumnIndexOrThrow(DocumentsContract.Document.COLUMN_DISPLAY_NAME)
          val mimeCol = cursor.getColumnIndexOrThrow(DocumentsContract.Document.COLUMN_MIME_TYPE)
          val sizeCol = cursor.getColumnIndexOrThrow(DocumentsContract.Document.COLUMN_SIZE)
          while (cursor.moveToNext() && uris.size < maxFiles) {
            val docId = cursor.getString(idCol) ?: continue
            val name = cursor.getString(nameCol).orEmpty()
            val mime = cursor.getString(mimeCol).orEmpty()
            val size = cursor.getLong(sizeCol)
            when {
              mime == DocumentsContract.Document.MIME_TYPE_DIR -> {
                if (!name.startsWith(".")) walk(docId, depth + 1)
              }
              size in 1L..(25 * 1024 * 1024L) || size <= 0L -> {
                val ext = if ('.' in name) name.substringAfterLast('.', "").lowercase() else ""
                val docUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, docId)
                when {
                  mime.startsWith("image/") || ext in IMAGE_EXTENSIONS -> uris += docUri
                  // Extension-less QQ/WeChat emoji cache files or WeChat PC `.dat` files -> probe 16-byte header
                  ext.isEmpty() || ext == "dat" || ext == "0" || ext == "tmp" || mime == "application/octet-stream" -> {
                    if (!name.startsWith(".") && probeHeaderLooksLikeImage(docUri)) {
                      uris += docUri
                    }
                  }
                }
              }
            }
          }
        }
      }
    }

    walk(rootDocId, 0)
    fullPathHint to uris
  }

  /**
   * Extracts genuine image entries (including extension-less emoji caches and WeChat `.dat` XOR
   * images) directly from a `.zip` sticker archive with strict entry & size safety bounds.
   */
  suspend fun extractImagesFromZip(
    context: Context,
    zipUri: Uri,
    maxEntries: Int = 300,
    maxEntryBytes: Int = 20 * 1024 * 1024
  ): List<RawImportedEntry> = withContext(Dispatchers.IO) {
    val results = ArrayList<RawImportedEntry>(32)
    runCatching {
      context.contentResolver.openInputStream(zipUri)?.use { raw ->
        ZipInputStream(raw.buffered()).use { zis ->
          var entry = zis.nextEntry
          val buffer = ByteArray(16 * 1024)
          while (entry != null && results.size < maxEntries) {
            val baseName = entry.name.substringAfterLast('/').trim()
            if (!entry.isDirectory && baseName.isNotBlank() && !baseName.startsWith(".") && !entry.name.startsWith("__MACOSX/")) {
              val baos = ByteArrayOutputStream()
              var total = 0
              var exceeded = false
              while (true) {
                val read = zis.read(buffer)
                if (read <= 0) break
                total += read
                if (total > maxEntryBytes) {
                  exceeded = true
                  break
                }
                baos.write(buffer, 0, read)
              }
              if (!exceeded && total >= 12) {
                val decoded = decodeRawOrWeChatXorImage(baos.toByteArray())
                if (decoded != null) {
                  results += RawImportedEntry(bytes = decoded, displayName = baseName)
                }
              }
            }
            zis.closeEntry()
            entry = zis.nextEntry
          }
        }
      }
    }
    results
  }
}
