package com.example.memevault.engine

import com.example.memevault.data.BoundGitHubRepo
import com.example.memevault.data.DirectShareTarget
import com.example.memevault.data.MemeCollection
import com.example.memevault.data.MemeItem
import com.example.memevault.data.OcrStatus
import com.example.memevault.data.ShareTargetUsage
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.InputStream
import java.io.OutputStream
import java.security.MessageDigest
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.zip.Deflater
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream
import org.json.JSONArray
import org.json.JSONObject

/**
 * Lossless full backup & restore engine for MemeVault:
 * - Packs all original meme image files (`memes/<fileName>`) plus full SQLite metadata
 *   (displayName, OCR text, Pinyin index, tags, favorites, usage counts, timestamps, collections,
 *   direct-share frequency stats, custom bound GitHub repos, and Plaza imported-key map) into a
 *   single portable `.zip` archive.
 * - Uses streaming IO (16 KB buffers) and Zip-Slip path sanitization so 500+ meme vaults export
 *   and restore cleanly with minimal RAM and zero destructive overwrite.
 */
object MemeBackupEngine {
  const val MANIFEST_ENTRY = "backup_manifest.json"
  const val MEMES_PREFIX = "memes/"
  const val BACKUP_FORMAT = "memevault-backup"
  const val SCHEMA_VERSION = 1
  private const val MAX_RESTORE_ENTRIES = 25_000
  private const val MAX_SINGLE_FILE_BYTES = 35L * 1024L * 1024L

  data class BackupCollectionRecord(
    val name: String,
    val emoji: String,
    val createdAt: Long
  )

  data class BackupMemeRecord(
    val fileName: String,
    val displayName: String,
    val mimeType: String,
    val isAnimated: Boolean,
    val width: Int,
    val height: Int,
    val fileSize: Long,
    val sha256: String,
    val pHash: Long,
    val ocrText: String,
    val pinyinFull: String,
    val pinyinInitials: String,
    val tags: String,
    val isFavorite: Boolean,
    val useCount: Int,
    val lastUsedAt: Long,
    val createdAt: Long,
    val ocrStatus: OcrStatus,
    val collectionNames: List<String>
  )

  data class BackupManifest(
    val schemaVersion: Int,
    val exportedAt: Long,
    val appVersion: String,
    val collections: List<BackupCollectionRecord>,
    val memes: List<BackupMemeRecord>,
    val shareUsage: Map<DirectShareTarget, ShareTargetUsage>,
    val customRepos: List<BoundGitHubRepo>,
    val importedRemoteMap: Map<String, String>
  )

  fun suggestBackupFileName(nowMs: Long = System.currentTimeMillis()): String {
    val stamp = SimpleDateFormat("yyyyMMdd-HHmm", Locale.US).format(Date(nowMs))
    return "MemeVault-Backup-$stamp.zip"
  }

  fun suggestCollectionShareFileName(collectionName: String): String {
    val safe = collectionName.trim()
      .replace(Regex("[\\\\/:*?\"<>|\\s]+"), "_")
      .trim('_')
      .take(24)
      .ifBlank { "MemePack" }
    return "MemeVault_$safe.zip"
  }

  /**
   * Computes newly added Plaza pack IDs not yet seen by the user.
   * Returns empty before first initialization so existing packs don't falsely flood NEW badges.
   */
  fun computeNewPlazaPackIds(
    currentPackIds: Collection<String>,
    seenPackIds: Set<String>,
    initialized: Boolean
  ): Set<String> {
    if (!initialized) return emptySet()
    return currentPackIds
      .asSequence()
      .map { it.trim() }
      .filter { it.isNotEmpty() && it !in seenPackIds }
      .toSet()
  }

  /**
   * Streams all memes in a single collection into a friend-friendly portable `.zip`
   * (`<CollectionFolder>/<readableName>.<ext>`) with zero recompression so friends can either
   * unzip directly or import into MemeVault in one tap.
   */
  fun writeCollectionShareZip(
    outputStream: OutputStream,
    collectionName: String,
    memesDir: File,
    memes: List<MemeItem>
  ): Pair<Int, Long> {
    val folder = collectionName.trim()
      .replace(Regex("[\\\\/:*?\"<>|]+"), "_")
      .trim('_', '.')
      .take(28)
      .ifBlank { "MemeVault" }
    var exportedCount = 0
    var totalBytes = 0L
    val usedNames = HashSet<String>()
    val buf = ByteArray(16 * 1024)

    ZipOutputStream(BufferedOutputStream(outputStream)).use { zos ->
      zos.setLevel(Deflater.NO_COMPRESSION)
      memes.forEachIndexed { idx, meme ->
        val safeSrc = sanitizeSingleFileName(meme.fileName) ?: return@forEachIndexed
        val src = File(memesDir, safeSrc)
        if (!src.isFile || src.length() <= 0L) return@forEachIndexed

        val ext = safeSrc.substringAfterLast('.', "png").lowercase(Locale.ROOT)
        val rawStem = meme.cardTitle
          .replace(Regex("[\\\\/:*?\"<>|\\r\\n]+"), "_")
          .trim('_', '.', ' ')
          .take(36)
          .ifBlank { "meme_${idx + 1}" }
        var candidate = "$rawStem.$ext"
        var suffix = 2
        while (!usedNames.add(candidate.lowercase(Locale.ROOT))) {
          candidate = "${rawStem}_$suffix.$ext"
          suffix++
        }

        zos.putNextEntry(ZipEntry("$folder/$candidate"))
        FileInputStream(src).use { input ->
          while (true) {
            val read = input.read(buf)
            if (read == -1) break
            zos.write(buf, 0, read)
            totalBytes += read
          }
        }
        zos.closeEntry()
        exportedCount++
      }
      zos.finish()
    }
    return exportedCount to totalBytes
  }

  fun buildManifestJson(
    appVersion: String,
    collections: List<MemeCollection>,
    memes: List<MemeItem>,
    shareUsage: Map<DirectShareTarget, ShareTargetUsage>,
    customRepos: List<BoundGitHubRepo>,
    importedRemoteMap: Map<String, String>,
    exportedAt: Long = System.currentTimeMillis()
  ): String {
    val colIdToName = collections.associate { it.id to it.name }
    val root = JSONObject().apply {
      put("format", BACKUP_FORMAT)
      put("schemaVersion", SCHEMA_VERSION)
      put("exportedAt", exportedAt)
      put("appVersion", appVersion)
    }

    val colArr = JSONArray()
    collections.forEach { col ->
      colArr.put(
        JSONObject().apply {
          put("name", col.name)
          put("emoji", col.emoji)
          put("createdAt", col.createdAt)
        }
      )
    }
    root.put("collections", colArr)

    val memeArr = JSONArray()
    memes.forEach { m ->
      val colNames = JSONArray()
      m.collectionIds.mapNotNull { colIdToName[it] }.distinct().forEach { colNames.put(it) }
      memeArr.put(
        JSONObject().apply {
          put("fileName", m.fileName)
          put("displayName", m.displayName)
          put("mimeType", m.mimeType)
          put("isAnimated", m.isAnimated)
          put("width", m.width)
          put("height", m.height)
          put("fileSize", m.fileSize)
          put("sha256", m.sha256)
          put("pHash", m.pHash)
          put("ocrText", m.ocrText)
          put("pinyinFull", m.pinyinFull)
          put("pinyinInitials", m.pinyinInitials)
          put("tags", m.tags)
          put("isFavorite", m.isFavorite)
          put("useCount", m.useCount)
          put("lastUsedAt", m.lastUsedAt)
          put("createdAt", m.createdAt)
          put("ocrStatus", m.ocrStatus.value)
          put("collectionNames", colNames)
        }
      )
    }
    root.put("memes", memeArr)

    val shareObj = JSONObject()
    shareUsage.forEach { (target, stats) ->
      shareObj.put(
        target.name,
        JSONObject().apply {
          put("count", stats.count)
          put("lastUsedAt", stats.lastUsedAt)
        }
      )
    }
    root.put("shareUsage", shareObj)

    val customArr = JSONArray()
    customRepos.forEach { r ->
      customArr.put(
        JSONObject().apply {
          put("id", r.id)
          put("owner", r.owner)
          put("repo", r.repo)
          put("branch", r.branch)
          put("subpath", r.subpath)
          put("title", r.title)
          put("emoji", r.emoji)
          put("styleTag", r.styleTag)
          put("license", r.license)
        }
      )
    }
    root.put("customRepos", customArr)

    val remoteObj = JSONObject()
    importedRemoteMap.forEach { (k, v) -> remoteObj.put(k, v) }
    root.put("importedRemoteMap", remoteObj)

    return root.toString(2)
  }

  fun parseManifestJson(rawJson: String): BackupManifest? {
    return runCatching {
      val root = JSONObject(rawJson)
      if (root.optString("format") != BACKUP_FORMAT) return null
      val schemaVersion = root.optInt("schemaVersion", 0)
      if (schemaVersion <= 0) return null

      val collections = buildList {
        val arr = root.optJSONArray("collections") ?: JSONArray()
        for (i in 0 until arr.length()) {
          val obj = arr.optJSONObject(i) ?: continue
          val name = obj.optString("name").trim()
          if (name.isEmpty()) continue
          add(
            BackupCollectionRecord(
              name = name,
              emoji = obj.optString("emoji", "📁").ifBlank { "📁" },
              createdAt = obj.optLong("createdAt", 0L)
            )
          )
        }
      }

      val memes = buildList {
        val arr = root.optJSONArray("memes") ?: JSONArray()
        for (i in 0 until arr.length()) {
          val obj = arr.optJSONObject(i) ?: continue
          val fileName = sanitizeSingleFileName(obj.optString("fileName")) ?: continue
          val sha = obj.optString("sha256").trim().lowercase(Locale.ROOT)
          val colNames = buildList {
            val cArr = obj.optJSONArray("collectionNames") ?: JSONArray()
            for (j in 0 until cArr.length()) {
              val cn = cArr.optString(j).trim()
              if (cn.isNotEmpty()) add(cn)
            }
          }
          add(
            BackupMemeRecord(
              fileName = fileName,
              displayName = obj.optString("displayName"),
              mimeType = obj.optString("mimeType", "image/png"),
              isAnimated = obj.optBoolean("isAnimated", false),
              width = obj.optInt("width", 0),
              height = obj.optInt("height", 0),
              fileSize = obj.optLong("fileSize", 0L),
              sha256 = sha,
              pHash = obj.optLong("pHash", 0L),
              ocrText = obj.optString("ocrText"),
              pinyinFull = obj.optString("pinyinFull"),
              pinyinInitials = obj.optString("pinyinInitials"),
              tags = obj.optString("tags"),
              isFavorite = obj.optBoolean("isFavorite", false),
              useCount = obj.optInt("useCount", 0),
              lastUsedAt = obj.optLong("lastUsedAt", 0L),
              createdAt = obj.optLong("createdAt", 0L),
              ocrStatus = OcrStatus.fromInt(obj.optInt("ocrStatus", OcrStatus.PENDING.value)),
              collectionNames = colNames
            )
          )
        }
      }

      val shareUsage = buildMap {
        val obj = root.optJSONObject("shareUsage") ?: JSONObject()
        val keys = obj.keys()
        while (keys.hasNext()) {
          val name = keys.next()
          val target = DirectShareTarget.entries.firstOrNull { it.name == name } ?: continue
          val item = obj.optJSONObject(name) ?: continue
          put(
            target,
            ShareTargetUsage(
              count = item.optInt("count", 0).coerceAtLeast(0),
              lastUsedAt = item.optLong("lastUsedAt", 0L).coerceAtLeast(0L)
            )
          )
        }
      }

      val customRepos = buildList {
        val arr = root.optJSONArray("customRepos") ?: JSONArray()
        for (i in 0 until arr.length()) {
          val obj = arr.optJSONObject(i) ?: continue
          val id = obj.optString("id").trim()
          val owner = obj.optString("owner").trim()
          val repo = obj.optString("repo").trim()
          if (id.isEmpty() || owner.isEmpty() || repo.isEmpty()) continue
          add(
            BoundGitHubRepo(
              id = id,
              owner = owner,
              repo = repo,
              branch = obj.optString("branch", "main"),
              subpath = obj.optString("subpath", ""),
              title = obj.optString("title", "$owner/$repo"),
              emoji = obj.optString("emoji", "📦"),
              styleTag = obj.optString("styleTag", "自定义绑定 GitHub 仓库"),
              license = obj.optString("license", "以原仓库协议为准"),
              bundledCount = 0,
              isCustom = true
            )
          )
        }
      }

      val importedRemoteMap = buildMap {
        val obj = root.optJSONObject("importedRemoteMap") ?: JSONObject()
        val keys = obj.keys()
        while (keys.hasNext()) {
          val k = keys.next()
          val v = obj.optString(k)
          if (k.isNotBlank() && v.isNotBlank()) put(k, v)
        }
      }

      BackupManifest(
        schemaVersion = schemaVersion,
        exportedAt = root.optLong("exportedAt", 0L),
        appVersion = root.optString("appVersion"),
        collections = collections,
        memes = memes,
        shareUsage = shareUsage,
        customRepos = customRepos,
        importedRemoteMap = importedRemoteMap
      )
    }.getOrNull()
  }

  /** Streams `backup_manifest.json` + all existing meme image files into a `.zip` output stream. */
  fun writeBackupZip(
    outputStream: OutputStream,
    manifestJson: String,
    memesDir: File,
    memes: List<MemeItem>,
    onProgress: (completed: Int, total: Int) -> Unit = { _, _ -> }
  ): Pair<Int, Long> {
    var exportedCount = 0
    var totalPayloadBytes = 0L
    val buf = ByteArray(16 * 1024)

    ZipOutputStream(BufferedOutputStream(outputStream)).use { zos ->
      // Compress JSON manifest normally
      zos.setLevel(Deflater.DEFAULT_COMPRESSION)
      val manifestBytes = manifestJson.toByteArray(Charsets.UTF_8)
      zos.putNextEntry(ZipEntry(MANIFEST_ENTRY))
      zos.write(manifestBytes)
      zos.closeEntry()
      totalPayloadBytes += manifestBytes.size

      // Store binary images with fastest level (PNG/GIF/WebP/JPG are already compressed)
      zos.setLevel(Deflater.NO_COMPRESSION)
      val total = memes.size
      memes.forEachIndexed { idx, meme ->
        val safeName = sanitizeSingleFileName(meme.fileName) ?: return@forEachIndexed
        val src = File(memesDir, safeName)
        if (!src.isFile || src.length() <= 0L) return@forEachIndexed
        zos.putNextEntry(ZipEntry("$MEMES_PREFIX$safeName"))
        FileInputStream(src).use { input ->
          while (true) {
            val read = input.read(buf)
            if (read == -1) break
            zos.write(buf, 0, read)
            totalPayloadBytes += read
          }
        }
        zos.closeEntry()
        exportedCount++
        if (idx == total - 1 || idx % 8 == 0) {
          onProgress(idx + 1, total)
        }
      }
      zos.finish()
    }
    return exportedCount to totalPayloadBytes
  }

  data class UnpackedBackup(
    val manifest: BackupManifest,
    val extractedFilesByName: Map<String, File>
  )

  /**
   * Safely extracts a MemeVault backup `.zip` into `stagingDir` with strict Zip-Slip protection
   * and per-entry size guards.
   */
  fun unpackBackupZip(
    inputStream: InputStream,
    stagingDir: File
  ): UnpackedBackup? {
    stagingDir.mkdirs()
    val canonicalRoot = stagingDir.canonicalFile
    var manifestJson: String? = null
    val extracted = LinkedHashMap<String, File>()
    val buf = ByteArray(16 * 1024)
    var entryCount = 0

    ZipInputStream(BufferedInputStream(inputStream)).use { zis ->
      while (true) {
        val entry = zis.nextEntry ?: break
        entryCount++
        if (entryCount > MAX_RESTORE_ENTRIES) break
        if (entry.isDirectory) {
          zis.closeEntry()
          continue
        }
        val name = entry.name.replace('\\', '/').trimStart('/')
        if (name == MANIFEST_ENTRY) {
          manifestJson = zis.readBytes().toString(Charsets.UTF_8)
        } else if (name.startsWith(MEMES_PREFIX)) {
          val relName = name.removePrefix(MEMES_PREFIX)
          val safeName = sanitizeSingleFileName(relName)
          if (safeName != null) {
            val outFile = File(canonicalRoot, safeName).canonicalFile
            if (outFile.parentFile == canonicalRoot) {
              var written = 0L
              var oversized = false
              FileOutputStream(outFile).use { fos ->
                while (true) {
                  val read = zis.read(buf)
                  if (read == -1) break
                  written += read
                  if (written > MAX_SINGLE_FILE_BYTES) {
                    oversized = true
                    break
                  }
                  fos.write(buf, 0, read)
                }
              }
              if (oversized || written <= 0L) {
                outFile.delete()
              } else {
                extracted[safeName] = outFile
              }
            }
          }
        }
        zis.closeEntry()
      }
    }

    val parsed = manifestJson?.let { parseManifestJson(it) } ?: return null
    return UnpackedBackup(parsed, extracted)
  }

  fun sanitizeSingleFileName(raw: String): String? {
    val trimmed = raw.trim()
    if (trimmed.isEmpty()) return null
    if (trimmed.contains('/') || trimmed.contains('\\') || trimmed.contains("..") || trimmed.startsWith('.')) {
      return null
    }
    return trimmed
  }

  fun sha256OfFile(file: File): String {
    val digest = MessageDigest.getInstance("SHA-256")
    val buf = ByteArray(16 * 1024)
    FileInputStream(file).use { input ->
      while (true) {
        val read = input.read(buf)
        if (read == -1) break
        digest.update(buf, 0, read)
      }
    }
    return digest.digest().joinToString("") { "%02x".format(it) }
  }
}
