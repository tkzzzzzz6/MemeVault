package com.example.memevault.engine

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.os.Build
import java.io.File
import java.io.FileOutputStream
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.max
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext

/**
 * Ultra-lightweight local static WebP thumbnail cache (`cacheDir/vault_thumbs/`) for the Main Gallery.
 *
 * Turning 1080x1080 PNGs and 1-8 MB animated GIFs into 256px first-frame WebP thumbnails (~5-15 KB each)
 * lets 500-2000 memes fit effortlessly inside Coil's RAM cache with 0-latency 120Hz scrolling.
 */
object LocalThumbCache {
  private const val THUMB_DIR = "vault_thumbs"
  private const val THUMB_MAX_EDGE = 256
  private const val THUMB_QUALITY = 80

  /** In-memory index so Compose grid items never perform blocking File.exists() on the Main thread. */
  private val readyThumbs = ConcurrentHashMap<String, File>()
  private val genSemaphore = Semaphore(permits = 4)

  private fun thumbDir(context: Context): File =
    File(context.applicationContext.cacheDir, THUMB_DIR).apply { mkdirs() }

  private fun thumbFileFor(context: Context, sha256: String): File =
    File(thumbDir(context), "${sha256.take(16)}.webp")

  /** Fast O(1) non-blocking memory lookup safe to call directly during Compose composition. */
  fun getReadyThumb(sha256: String): File? = readyThumbs[sha256]

  /** Scans existing disk thumbnails on IO thread at app startup so readyThumbs is hot immediately. */
  suspend fun warmIndexFromDisk(context: Context, shas: Collection<String>) = withContext(Dispatchers.IO) {
    val dir = thumbDir(context)
    val existing = dir.listFiles()?.associateBy { it.name } ?: return@withContext
    for (sha in shas) {
      val name = "${sha.take(16)}.webp"
      val f = existing[name]
      if (f != null && f.length() > 0L) {
        readyThumbs[sha] = f
      }
    }
  }

  /** Creates a 256px WebP thumbnail directly from an already-decoded bitmap (used during import). */
  fun writeFromBitmap(context: Context, sha256: String, sourceBitmap: Bitmap): File? {
    val target = thumbFileFor(context, sha256)
    if (target.isFile && target.length() > 0L) {
      readyThumbs[sha256] = target
      return target
    }
    return runCatching {
      val scaled = scaleDownIfNeeded(sourceBitmap, THUMB_MAX_EDGE)
      try {
        saveWebpAtomic(target, scaled)
      } finally {
        if (scaled !== sourceBitmap) scaled.recycle()
      }
      readyThumbs[sha256] = target
      target
    }.getOrNull()
  }

  /** Generates a 256px static WebP thumbnail from [sourceFile] off the Main thread (throttled). */
  suspend fun ensureThumb(context: Context, sha256: String, sourceFile: File): File? {
    readyThumbs[sha256]?.let { return it }
    val target = thumbFileFor(context, sha256)
    if (target.isFile && target.length() > 0L) {
      readyThumbs[sha256] = target
      return target
    }
    return genSemaphore.withPermit {
      withContext(Dispatchers.IO) {
        if (target.isFile && target.length() > 0L) {
          readyThumbs[sha256] = target
          return@withContext target
        }
        if (!sourceFile.isFile || sourceFile.length() == 0L) return@withContext null
        runCatching {
          val bmp = decodeSampled(sourceFile, THUMB_MAX_EDGE) ?: return@withContext null
          try {
            val scaled = scaleDownIfNeeded(bmp, THUMB_MAX_EDGE)
            try {
              saveWebpAtomic(target, scaled)
            } finally {
              if (scaled !== bmp) scaled.recycle()
            }
          } finally {
            bmp.recycle()
          }
          readyThumbs[sha256] = target
          target
        }.getOrNull()
      }
    }
  }

  fun deleteThumb(context: Context, sha256: String) {
    readyThumbs.remove(sha256)
    runCatching { thumbFileFor(context, sha256).delete() }
  }

  private fun decodeSampled(file: File, maxEdge: Int): Bitmap? {
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeFile(file.absolutePath, bounds)
    val w = bounds.outWidth
    val h = bounds.outHeight
    if (w <= 0 || h <= 0) return null

    var sample = 1
    while (max(w / sample, h / sample) > maxEdge * 2) {
      sample *= 2
    }
    val opts = BitmapFactory.Options().apply {
      inSampleSize = sample
      inPreferredConfig = Bitmap.Config.ARGB_8888
    }
    return BitmapFactory.decodeFile(file.absolutePath, opts)
  }

  private fun scaleDownIfNeeded(src: Bitmap, maxEdge: Int): Bitmap {
    val longest = max(src.width, src.height)
    if (longest <= maxEdge) return src
    val scale = maxEdge.toFloat() / longest.toFloat()
    val tw = (src.width * scale).toInt().coerceAtLeast(1)
    val th = (src.height * scale).toInt().coerceAtLeast(1)
    return Bitmap.createScaledBitmap(src, tw, th, true)
  }

  @Suppress("DEPRECATION")
  private fun saveWebpAtomic(target: File, bitmap: Bitmap) {
    val tmp = File(target.parentFile, "${target.name}.${System.nanoTime()}.tmp")
    val fmt = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
      Bitmap.CompressFormat.WEBP_LOSSY
    } else {
      Bitmap.CompressFormat.WEBP
    }
    FileOutputStream(tmp).use { out ->
      bitmap.compress(fmt, THUMB_QUALITY, out)
    }
    if (target.exists()) target.delete()
    if (!tmp.renameTo(target)) {
      tmp.copyTo(target, overwrite = true)
      tmp.delete()
    }
  }
}
