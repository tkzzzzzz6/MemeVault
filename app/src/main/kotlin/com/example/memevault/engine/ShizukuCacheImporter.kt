package com.example.memevault.engine

import android.annotation.SuppressLint
import android.graphics.BitmapFactory
import android.util.Log
import android.util.LruCache
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import com.example.memevault.data.ChatImportSource
import com.example.memevault.data.ShizukuCacheEntry
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext

/**
 * Multi-app private cache scanner & visual thumbnail loader backed by user-consented Shizuku IPC.
 * Modeled after OhMyMeme/OhMyMeme-Android's QqCacheImporter and expanded across:
 * - QQ (QQ_Favorite, chatpic, .emotionsm, diskcache, QQfile_recv, nt_qq)
 * - TIM (TIM_Favorite, chatpic, TIMfile_recv)
 * - WeChat (MicroMsg/<hash>/emoji, MicroMsg/<hash>/image2, MicroMsg/WeiXin)
 * - Telegram Play & Web (Android/media Telegram Images, Android/data cache & files)
 * - WhatsApp (WhatsApp Stickers, Sticker Packs, Animated Gifs, Images)
 * - Discord (image_manager_disk_cache, fresco_cache)
 */
object ShizukuCacheImporter {
  private const val TAG = "MemeVault/ShizukuCache"
  private const val MAX_FILE_BYTES = 20L * 1024 * 1024
  private const val MIN_FILE_BYTES = 1024L
  private const val MAX_ENTRIES_PER_ROOT = 400

  @SuppressLint("SdCardPath")
  val STORAGE_BASES = listOf("/storage/emulated/0", "/sdcard")

  data class CacheRootSpec(
    val source: ChatImportSource,
    val label: String,
    val suffix: String,
    /** Optional shell glob/path filter for nested hash dirs (e.g. WeChat MicroMsg/<32hex>/emoji). */
    val expandSubglob: String? = null
  )

  val ROOT_SPECS = listOf(
    // QQ (matching OhMyMeme-Android + QQ NT / diskcache / QQfile_recv)
    CacheRootSpec(ChatImportSource.QQ, "QQ 收藏表情", "/Android/data/com.tencent.mobileqq/Tencent/QQ_Favorite"),
    CacheRootSpec(ChatImportSource.QQ, "QQ 聊天缓存", "/Android/data/com.tencent.mobileqq/Tencent/chatpic"),
    CacheRootSpec(ChatImportSource.QQ, "QQ 表情缓存", "/Android/data/com.tencent.mobileqq/files/tencent/MicroMsg/.emotionsm"),
    CacheRootSpec(ChatImportSource.QQ, "QQ 磁盘缓存", "/Android/data/com.tencent.mobileqq/Tencent/MobileQQ/diskcache"),
    CacheRootSpec(ChatImportSource.QQ, "QQ 接收文件", "/Android/data/com.tencent.mobileqq/Tencent/QQfile_recv"),
    CacheRootSpec(ChatImportSource.QQ, "QQ NT 表情", "/Android/data/com.tencent.mobileqq/files/nt_qq"),

    // TIM
    CacheRootSpec(ChatImportSource.TIM, "TIM 收藏表情", "/Android/data/com.tencent.tim/Tencent/TIM_Favorite"),
    CacheRootSpec(ChatImportSource.TIM, "TIM 聊天缓存", "/Android/data/com.tencent.tim/Tencent/chatpic"),
    CacheRootSpec(ChatImportSource.TIM, "TIM 接收文件", "/Android/data/com.tencent.tim/Tencent/TIMfile_recv"),

    // WeChat (MicroMsg/<32-char hash>/emoji & image2 + WeiXin)
    CacheRootSpec(ChatImportSource.WECHAT, "微信收藏表情", "/Android/data/com.tencent.mm/MicroMsg", expandSubglob = "*/emoji"),
    CacheRootSpec(ChatImportSource.WECHAT, "微信图片缓存", "/Android/data/com.tencent.mm/MicroMsg", expandSubglob = "*/image2"),
    CacheRootSpec(ChatImportSource.WECHAT, "微信保存目录", "/Android/data/com.tencent.mm/MicroMsg/WeiXin"),

    // Telegram (Web APK & Play Store)
    CacheRootSpec(ChatImportSource.TELEGRAM, "TG 媒体图片", "/Android/media/org.telegram.messenger.web/Telegram/Telegram Images"),
    CacheRootSpec(ChatImportSource.TELEGRAM, "TG 缓存表情", "/Android/data/org.telegram.messenger.web/cache"),
    CacheRootSpec(ChatImportSource.TELEGRAM, "TG 媒体图片", "/Android/media/org.telegram.messenger/Telegram/Telegram Images"),
    CacheRootSpec(ChatImportSource.TELEGRAM, "TG 缓存表情", "/Android/data/org.telegram.messenger/cache"),
    CacheRootSpec(ChatImportSource.TELEGRAM, "TG 文件图片", "/Android/data/org.telegram.messenger.web/files/Telegram/Telegram Images"),
    CacheRootSpec(ChatImportSource.TELEGRAM, "TG 文件图片", "/Android/data/org.telegram.messenger/files/Telegram/Telegram Images"),

    // WhatsApp
    CacheRootSpec(ChatImportSource.WHATSAPP, "WA 贴纸", "/Android/media/com.whatsapp/WhatsApp/Media/WhatsApp Stickers"),
    CacheRootSpec(ChatImportSource.WHATSAPP, "WA 贴纸包", "/Android/media/com.whatsapp/WhatsApp/Media/WhatsApp Sticker Packs"),
    CacheRootSpec(ChatImportSource.WHATSAPP, "WA 动图", "/Android/media/com.whatsapp/WhatsApp/Media/WhatsApp Animated Gifs"),
    CacheRootSpec(ChatImportSource.WHATSAPP, "WA 图片", "/Android/media/com.whatsapp/WhatsApp/Media/WhatsApp Images"),

    // Discord
    CacheRootSpec(ChatImportSource.DISCORD, "Discord 缓存", "/Android/data/com.discord/cache/image_manager_disk_cache"),
    CacheRootSpec(ChatImportSource.DISCORD, "Discord 图片", "/Android/data/com.discord/cache/fresco_cache")
  )

  /** Skip definitely non-image file extensions while preserving extension-less & `.dat` files for magic-byte probing. */
  val SKIP_EXT = setOf(
    ".mp4", ".3gp", ".mov", ".avi", ".mkv", ".webm", ".amr", ".mp3", ".m4a", ".aac", ".ogg", ".opus",
    ".apk", ".zip", ".rar", ".7z", ".db", ".db-wal", ".db-shm", ".db-journal", ".sqlite", ".json",
    ".xml", ".log", ".txt", ".pdf", ".doc", ".docx", ".xls", ".xlsx", ".tgs", ".lottie", ".so",
    ".dex", ".odex", ".vdex", ".jar", ".idx", ".bin", ".lock", ".lck", ".cfg", ".ini", ".nomedia",
    ".crypt14", ".crypt15", ".bak", ".tmp"
  )

  private data class ThumbEntry(val bitmap: ImageBitmap?)
  private val thumbCache = LruCache<String, ThumbEntry>(160)
  private val thumbSemaphore = Semaphore(4)

  fun clearThumbnailCache() {
    thumbCache.evictAll()
  }

  /**
   * Scans all existing private & media cache roots across QQ, WeChat, Telegram, WhatsApp,
   * TIM, and Discord via Shizuku, returning entries sorted newest-first.
   */
  suspend fun scanAll(): List<ShizukuCacheEntry> = withContext(Dispatchers.IO) {
    if (!ShizukuBridge.hasPermission()) return@withContext emptyList()
    val bases = storageBases()
    val resolvedRoots = resolveExistingRoots(bases)
    if (resolvedRoots.isEmpty()) return@withContext emptyList()

    val all = ArrayList<ShizukuCacheEntry>(256)
    val seenPaths = HashSet<String>(512)

    for ((spec, realRoot) in resolvedRoots) {
      val result = ShizukuBridge.exec(listCommand(realRoot, MAX_ENTRIES_PER_ROOT)) ?: continue
      if (result.code != 0 && result.out.isBlank()) {
        Log.w(TAG, "list $realRoot rc=${result.code}")
        continue
      }
      val parsed = parseStatOutput(result.out, realRoot, spec.source, spec.label)
      for (entry in parsed) {
        if (seenPaths.add(entry.path)) {
          all += entry
        }
      }
    }

    all.sortedByDescending { it.modifiedSec }
  }

  /**
   * Loads and caches a downsampled 192px visual thumbnail for a Shizuku-readable cache file
   * (automatically probing standard image headers & WeChat `.dat` XOR encoding).
   * Returns `null` if the file is not a valid image (cached as null to avoid re-reading).
   */
  suspend fun loadThumbnail(path: String): ImageBitmap? {
    thumbCache.get(path)?.let { return it.bitmap }
    return withContext(Dispatchers.IO) {
      thumbSemaphore.withPermit {
        thumbCache.get(path)?.let { return@withPermit it.bitmap }
        val raw = ShizukuBridge.readFile(path)
        val decoded = raw?.let { ChatAppMediaImporter.decodeRawOrWeChatXorImage(it) }
        val bmp = if (decoded != null) decodeDownsampled(decoded, targetEdge = 192) else null
        thumbCache.put(path, ThumbEntry(bmp))
        bmp
      }
    }
  }

  private fun decodeDownsampled(bytes: ByteArray, targetEdge: Int): ImageBitmap? = runCatching {
    val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeByteArray(bytes, 0, bytes.size, opts)
    if (opts.outWidth <= 0 || opts.outHeight <= 0) return null
    var sample = 1
    var halfW = opts.outWidth / 2
    var halfH = opts.outHeight / 2
    while ((halfW / sample) >= targetEdge && (halfH / sample) >= targetEdge) {
      sample *= 2
    }
    val decodeOpts = BitmapFactory.Options().apply {
      inSampleSize = sample
      inPreferredConfig = android.graphics.Bitmap.Config.RGB_565
    }
    BitmapFactory.decodeByteArray(bytes, 0, bytes.size, decodeOpts)?.asImageBitmap()
  }.getOrNull()

  internal fun storageBases(): List<String> {
    val bases = linkedSetOf<String>()
    bases.addAll(STORAGE_BASES)
    runCatching {
      File("/storage").listFiles()?.forEach { f ->
        if (f.isDirectory && !f.name.startsWith(".") && f.name != "emulated" && f.name != "self") {
          bases.add("/storage/${f.name}")
        }
      }
    }
    return bases.toList()
  }

  private fun resolveExistingRoots(bases: List<String>): List<Pair<CacheRootSpec, String>> {
    // Emit "<index>\t<canonicalPath>" in a single shell invocation so discovery takes < 50ms
    val script = StringBuilder()
    ROOT_SPECS.forEachIndexed { idx, spec ->
      for (base in bases) {
        val candidate = base + spec.suffix
        if (spec.expandSubglob != null) {
          script.append("for d in ").append(shellQuote(candidate)).append('/').append(spec.expandSubglob)
            .append("; do if [ -d \"\$d\" ]; then printf '%d\\t%s\\n' ").append(idx)
            .append(" \"\$(readlink -f \"\$d\" 2>/dev/null || echo \"\$d\")\"; fi; done; ")
        } else {
          script.append("if [ -d ").append(shellQuote(candidate)).append(" ]; then printf '%d\\t%s\\n' ")
            .append(idx).append(" \"\$(readlink -f ").append(shellQuote(candidate))
            .append(" 2>/dev/null || echo ").append(shellQuote(candidate)).append(")\"; fi; ")
        }
      }
    }

    val exec = ShizukuBridge.exec(script.toString()) ?: return emptyList()
    val seenCanonical = HashSet<String>()
    val out = mutableListOf<Pair<CacheRootSpec, String>>()
    for (line in exec.out.lineSequence()) {
      val tab = line.indexOf('\t')
      if (tab <= 0) continue
      val idx = line.substring(0, tab).toIntOrNull() ?: continue
      val path = line.substring(tab + 1).trim()
      if (idx in ROOT_SPECS.indices && path.startsWith("/") && seenCanonical.add(path)) {
        out += ROOT_SPECS[idx] to path
      }
    }
    return out
  }

  /** Fast batched stat listing (`mtime<TAB>size<TAB>path`), sorted newest first and capped per root. */
  internal fun listCommand(root: String, maxEntries: Int = MAX_ENTRIES_PER_ROOT): String {
    val q = shellQuote(root)
    return "find $q -maxdepth 4 -type f -size +${MIN_FILE_BYTES}c -size -${MAX_FILE_BYTES}c " +
      "-exec stat -c '%Y\t%s\t%n' {} + 2>/dev/null | sort -rn | head -n $maxEntries"
  }

  internal fun parseStatOutput(
    out: String,
    root: String,
    source: ChatImportSource,
    categoryLabel: String
  ): List<ShizukuCacheEntry> {
    val entries = ArrayList<ShizukuCacheEntry>()
    for (line in out.lineSequence()) {
      if (line.isBlank()) continue
      val firstTab = line.indexOf('\t')
      if (firstTab <= 0) continue
      val secondTab = line.indexOf('\t', firstTab + 1)
      if (secondTab <= firstTab + 1 || secondTab >= line.length - 1) continue

      val mtime = line.substring(0, firstTab).toLongOrNull() ?: 0L
      val size = line.substring(firstTab + 1, secondTab).toLongOrNull() ?: continue
      val path = line.substring(secondTab + 1)
      if (!path.startsWith("/") || size < MIN_FILE_BYTES || size > MAX_FILE_BYTES || isSkippedFile(path)) continue

      entries += ShizukuCacheEntry(
        path = path,
        size = size,
        modifiedSec = mtime,
        root = root,
        source = source,
        categoryLabel = categoryLabel,
        folderLabel = dirLabel(path, root, categoryLabel)
      )
    }
    return entries
  }

  internal fun isSkippedFile(path: String): Boolean {
    val name = path.substringAfterLast('/')
    if (name.isEmpty() || name.startsWith(".") || name == ".nomedia") return true
    val dot = name.lastIndexOf('.')
    if (dot <= 0) return false // Keep extension-less QQ/WeChat emoji cache files!
    return name.substring(dot).lowercase() in SKIP_EXT
  }

  internal fun dirLabel(path: String, root: String, fallbackCategory: String): String {
    val parent = path.substringBeforeLast('/', "")
    val rel = when {
      parent.startsWith("$root/") -> parent.substring(root.length + 1)
      else -> ""
    }
    val sub = rel.substringBefore('/').takeIf { it.isNotBlank() && it.length <= 20 }
    return if (sub != null) "$fallbackCategory · $sub" else fallbackCategory
  }

  internal fun shellQuote(value: String): String =
    "'" + value.replace("'", "'\\''") + "'"
}
