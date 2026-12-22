package com.example.memevault.engine

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ImageDecoder
import android.os.Build
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.chinese.ChineseTextRecognizerOptions
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withContext

/**
 * 100% offline on-device Chinese + English OCR engine powered by Google ML Kit.
 */
class OfflineOcrEngine {
  private val recognizer by lazy {
    TextRecognition.getClient(ChineseTextRecognizerOptions.Builder().build())
  }

  suspend fun recognizeText(file: File): Result<String> = withContext(Dispatchers.Default) {
    runCatching {
      val bitmap = decodeSafeBitmap(file, maxEdge = 1280)
        ?: error("Unable to decode bitmap from ${file.name}")
      try {
        val image = InputImage.fromBitmap(bitmap, 0)
        val visionText = recognizer.process(image).await()
        visionText.textBlocks
          .flatMap { it.lines }
          .map { it.text.trim() }
          .filter { it.isNotEmpty() }
          .joinToString(" ")
          .replace(Regex("\\s+"), " ")
          .trim()
      } finally {
        bitmap.recycle()
      }
    }
  }

  companion object {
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
