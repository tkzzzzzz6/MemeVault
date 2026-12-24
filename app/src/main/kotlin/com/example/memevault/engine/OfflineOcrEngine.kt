package com.example.memevault.engine

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ImageDecoder
import android.graphics.Rect
import android.os.Build
import android.util.Log
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.chinese.ChineseTextRecognizerOptions
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withContext

/**
 * 100% offline on-device Chinese + English OCR engine powered by bundled Google ML Kit
 * (`com.google.mlkit:text-recognition-chinese`, zero runtime model download required).
 *
 * Sticker-specific enhancements:
 * - Composites transparent PNG/WebP stickers onto a clean white canvas with quiet padding so
 *   dark-on-transparent captions don't turn black-on-black when alpha is dropped.
 * - Falls back to a dark canvas on transparent stickers if white-background OCR finds nothing
 *   (handles pure white captions on transparent stickers).
 * - Upscales tiny stickers (< 320px) and adds a 16px quiet border so edge-hugging captions are read cleanly.
 */
class OfflineOcrEngine {
  private val recognizer by lazy {
    TextRecognition.getClient(ChineseTextRecognizerOptions.Builder().build())
  }

  suspend fun recognizeText(file: File): Result<String> = withContext(Dispatchers.Default) {
    runCatching {
      val bitmap = decodeSafeBitmap(file, maxEdge = 1280)
        ?: error("无法解码图片：${file.name}")
      try {
        val hasAlpha = bitmap.hasAlpha()
        val whitePrepared = prepareForOcr(bitmap, bgColor = Color.WHITE)
        val primaryText = try {
          runRecognizer(whitePrepared)
        } finally {
          if (whitePrepared !== bitmap) whitePrepared.recycle()
        }

        if (primaryText.isNotEmpty() || !hasAlpha) {
          primaryText
        } else {
          // Transparent sticker with no text on white canvas -> retry on dark canvas for white captions
          val darkPrepared = prepareForOcr(bitmap, bgColor = Color.rgb(32, 32, 32))
          try {
            runRecognizer(darkPrepared)
          } finally {
            if (darkPrepared !== bitmap) darkPrepared.recycle()
          }
        }
      } finally {
        bitmap.recycle()
      }
    }.onFailure { err ->
      Log.e(TAG, "Offline Chinese OCR failed for ${file.name}: ${err.javaClass.simpleName}: ${err.message}", err)
    }
  }

  private suspend fun runRecognizer(bitmap: Bitmap): String {
    val image = InputImage.fromBitmap(bitmap, 0)
    val visionText = recognizer.process(image).await()
    val rawLines = visionText.textBlocks.flatMap { it.lines }.map { it.text }
    return normalizeRecognizedLines(rawLines)
  }

  /**
   * Flattens alpha onto [bgColor], upscales small stickers so Chinese strokes meet ML Kit's
   * minimum character height, and adds a 16px quiet margin around edge-hugging meme captions.
   */
  private fun prepareForOcr(source: Bitmap, bgColor: Int): Bitmap {
    val minDim = minOf(source.width, source.height).coerceAtLeast(1)
    val maxDim = maxOf(source.width, source.height).coerceAtLeast(1)
    val scale = when {
      minDim < MIN_OCR_EDGE && maxDim * 2 <= MAX_OCR_EDGE ->
        (MIN_OCR_EDGE.toFloat() / minDim.toFloat()).coerceAtMost(2.5f)
      else -> 1f
    }
    val targetW = (source.width * scale).toInt().coerceIn(1, MAX_OCR_EDGE)
    val targetH = (source.height * scale).toInt().coerceIn(1, MAX_OCR_EDGE)
    val pad = QUIET_MARGIN_PX
    val out = Bitmap.createBitmap(targetW + pad * 2, targetH + pad * 2, Bitmap.Config.ARGB_8888)
    val canvas = Canvas(out)
    canvas.drawColor(bgColor)
    canvas.drawBitmap(source, null, Rect(pad, pad, pad + targetW, pad + targetH), null)
    return out
  }

  companion object {
    private const val TAG = "MemeVaultOCR"
    private const val MIN_OCR_EDGE = 360
    private const val MAX_OCR_EDGE = 1280
    private const val QUIET_MARGIN_PX = 16

    fun normalizeRecognizedLines(lines: List<String>): String =
      lines
        .asSequence()
        .map { it.trim() }
        .filter { it.isNotEmpty() }
        .joinToString(" ")
        .replace(Regex("\\s+"), " ")
        .trim()

    /**
     * Safely decodes a static image or first frame of GIF/WebP downsampled to [maxEdge].
     */
    fun decodeSafeBitmap(file: File, maxEdge: Int = 1024): Bitmap? {
      if (!file.exists()) return null
      val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
      BitmapFactory.decodeFile(file.absolutePath, bounds)
      if (bounds.outWidth > 0 && bounds.outHeight > 0) {
        var sample = 1
        val maxDim = maxOf(bounds.outWidth, bounds.outHeight)
        while (maxDim / sample > maxEdge) sample *= 2
        val opts = BitmapFactory.Options().apply {
          inSampleSize = sample
          inPreferredConfig = Bitmap.Config.ARGB_8888
        }
        BitmapFactory.decodeFile(file.absolutePath, opts)?.let { return it }
      }
      if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
        return runCatching {
          val src = ImageDecoder.createSource(file)
          ImageDecoder.decodeBitmap(src) { decoder, info, _ ->
            decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
            val maxDim = maxOf(info.size.width, info.size.height)
            if (maxDim > maxEdge) {
              val scale = maxEdge.toFloat() / maxDim.toFloat()
              decoder.setTargetSize(
                (info.size.width * scale).toInt().coerceAtLeast(1),
                (info.size.height * scale).toInt().coerceAtLeast(1)
              )
            }
          }
        }.getOrNull()
      }
      return null
    }
  }
}
