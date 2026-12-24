package com.example.memevault.engine

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtException
import ai.onnxruntime.OrtSession
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import com.example.memevault.data.MemeItem
import com.example.memevault.data.SemanticModelChannel
import java.io.File
import java.io.FileOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer
import java.nio.LongBuffer
import java.security.MessageDigest
import java.util.concurrent.TimeUnit
import kotlin.math.sqrt
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request

/**
 * Pure little-endian FloatArray <-> ByteArray codec for storing 512-d CLIP embeddings in SQLite BLOBs.
 */
object SemanticVectorCodec {
  fun encode(vector: FloatArray): ByteArray {
    val buf = ByteBuffer.allocate(vector.size * 4).order(ByteOrder.LITTLE_ENDIAN)
    for (v in vector) buf.putFloat(v)
    return buf.array()
  }

  fun decode(bytes: ByteArray): FloatArray {
    if (bytes.isEmpty() || bytes.size % 4 != 0) return FloatArray(0)
    val count = bytes.size / 4
    val buf = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
    return FloatArray(count) { buf.float }
  }
}

data class SemanticMatch(
  val memeId: Long,
  val score: Float
)

/**
 * Pure vector math and hybrid lexical+semantic ranking helpers (JVM unit-testable).
 */
object SemanticSearchMath {
  const val DEFAULT_MIN_SCORE = 0.22f
  const val DEFAULT_MAX_RESULTS = 36

  fun l2Normalize(vector: FloatArray): FloatArray {
    var sumSq = 0.0
    for (v in vector) sumSq += v.toDouble() * v.toDouble()
    val norm = sqrt(sumSq)
    if (norm <= 1e-12) return vector.copyOf()
    val inv = (1.0 / norm).toFloat()
    return FloatArray(vector.size) { vector[it] * inv }
  }

  /** Dot product of two L2-normalized vectors (equals cosine similarity). */
  fun cosineSimilarity(a: FloatArray, b: FloatArray): Float {
    val len = minOf(a.size, b.size)
    if (len == 0) return 0f
    var dot = 0f
    for (i in 0 until len) {
      dot += a[i] * b[i]
    }
    return dot
  }

  fun rankByCosine(
    queryVector: FloatArray,
    memeEmbeddings: Map<Long, FloatArray>,
    minScore: Float = DEFAULT_MIN_SCORE,
    maxResults: Int = DEFAULT_MAX_RESULTS
  ): List<SemanticMatch> {
    if (queryVector.isEmpty() || memeEmbeddings.isEmpty()) return emptyList()
    val normalizedQuery = l2Normalize(queryVector)
    val hits = ArrayList<SemanticMatch>()
    memeEmbeddings.forEach { (id, vec) ->
      if (vec.size == normalizedQuery.size) {
        val score = cosineSimilarity(normalizedQuery, vec)
        if (score >= minScore) {
          hits += SemanticMatch(memeId = id, score = score)
        }
      }
    }
    hits.sortByDescending { it.score }
    return if (hits.size > maxResults) hits.subList(0, maxResults) else hits
  }

  /**
   * Preserves exact lexical hits (OCR / name / tags / Pinyin) in their chosen sort order, then
   * appends visually matched memes from [semanticMatches] that were not already returned lexically.
   * Returns (mergedList, appendedSemanticCount).
   */
  fun mergeHybridResults(
    lexicalHits: List<MemeItem>,
    candidatesById: Map<Long, MemeItem>,
    semanticMatches: List<SemanticMatch>
  ): Pair<List<MemeItem>, Int> {
    if (semanticMatches.isEmpty()) return lexicalHits to 0
    val seenIds = lexicalHits.mapTo(HashSet(lexicalHits.size + semanticMatches.size)) { it.id }
    val extras = ArrayList<MemeItem>()
    for (match in semanticMatches) {
      if (match.memeId !in seenIds) {
        candidatesById[match.memeId]?.let { meme ->
          seenIds += meme.id
          extras += meme
        }
      }
    }
    return if (extras.isEmpty()) lexicalHits to 0 else (lexicalHits + extras) to extras.size
  }
}

/**
 * On-demand offline visual-semantic search engine powered by Chinese-CLIP ViT-B/16 INT8 ONNX
 * (`Xenova/chinese-clip-vit-base-patch16`).
 *
 * Design guarantees:
 * - Zero weights bundled in APK; model (~182 MB) & vocab (~110 KB) are downloaded on demand into
 *   app-private `filesDir/semantic_models/` and verified via SHA-256.
 * - Zero RAM / startup overhead until the user downloads the model and indexes/searches.
 * - Transparent PNG/WebP stickers are composited onto a clean white canvas before CLIP RGB
 *   normalization so dark-outlined anime stickers stay crisp and accurately embedded.
 */
class SemanticSearchEngine(private val appContext: Context) {
  private val sessionLock = Any()
  @Volatile private var ortEnv: OrtEnvironment? = null
  @Volatile private var ortSession: OrtSession? = null
  @Volatile private var tokenizer: ChineseWordPieceTokenizer? = null
  @Volatile private var requiresAllInputs: Boolean = false

  private val downloadClient: OkHttpClient by lazy {
    OkHttpClient.Builder()
      .connectTimeout(25, TimeUnit.SECONDS)
      .readTimeout(45, TimeUnit.SECONDS)
      .followRedirects(true)
      .followSslRedirects(true)
      .build()
  }

  private fun modelDir(): File = File(appContext.filesDir, "semantic_models/$MODEL_ID")
  private fun modelFile(): File = File(modelDir(), MODEL_FILE_NAME)
  private fun vocabFile(): File = File(modelDir(), VOCAB_FILE_NAME)

  fun isModelInstalled(): Boolean {
    val m = modelFile()
    val v = vocabFile()
    return m.isFile && m.length() >= MIN_MODEL_BYTES && v.isFile && v.length() >= MIN_VOCAB_BYTES
  }

  fun installedModelBytes(): Long {
    if (!isModelInstalled()) return 0L
    return modelFile().length() + vocabFile().length()
  }

  fun deleteModel() {
    synchronized(sessionLock) {
      closeSessionLocked()
      modelDir().deleteRecursively()
    }
  }

  fun closeSession() {
    synchronized(sessionLock) {
      closeSessionLocked()
    }
  }

  private fun closeSessionLocked() {
    runCatching { ortSession?.close() }
    ortSession = null
    tokenizer = null
  }

  suspend fun downloadModel(
    channel: SemanticModelChannel,
    onProgress: (downloadedBytes: Long, totalBytes: Long, statusDetail: String) -> Unit
  ): Result<Long> = withContext(Dispatchers.IO) {
    val dir = modelDir().apply { mkdirs() }
    val targetVocab = vocabFile()
    val targetModel = modelFile()
    val totalExpected = EXPECTED_VOCAB_BYTES + EXPECTED_MODEL_BYTES

    try {
      // 1. Download & verify vocab.txt (~110 KB)
      onProgress(0L, totalExpected, "正在下载中文词表 (vocab.txt)…")
      val vocabUrl = "${channel.baseUrl}/$HF_REPO_PATH/resolve/main/$VOCAB_FILE_NAME"
      downloadFileWithResume(
        url = vocabUrl,
        destFile = targetVocab,
        expectedSha256 = EXPECTED_VOCAB_SHA256,
        onChunk = { done, _ ->
          onProgress(done.coerceAtMost(EXPECTED_VOCAB_BYTES), totalExpected, "正在下载中文词表…")
        }
      )

      // 2. Download & verify model_quantized.onnx (~182 MB, supports HTTP Range resume)
      val modelUrl = "${channel.baseUrl}/$HF_REPO_PATH/resolve/main/onnx/$MODEL_FILE_NAME"
      downloadFileWithResume(
        url = modelUrl,
        destFile = targetModel,
        expectedSha256 = EXPECTED_MODEL_SHA256,
        onChunk = { done, modelTotal ->
          val total = EXPECTED_VOCAB_BYTES + (if (modelTotal > 0L) modelTotal else EXPECTED_MODEL_BYTES)
          onProgress(
            EXPECTED_VOCAB_BYTES + done,
            total,
            "正在从 ${channel.label} 下载 Chinese-CLIP INT8 模型…"
          )
        },
        onVerifying = {
          onProgress(totalExpected, totalExpected, "正在校验模型 SHA-256 完整性…")
        }
      )

      // Reset any stale session so the newly downloaded model loads cleanly on next use
      synchronized(sessionLock) {
        closeSessionLocked()
      }
      Result.success(installedModelBytes())
    } catch (ce: CancellationException) {
      // Keep `.part` file for Range resume if user retries, only close incomplete handles
      throw ce
    } catch (e: Exception) {
      // Clean up corrupt files if verification failed, keeping resumable .part only on transient IO
      if (e is IllegalStateException && e.message?.contains("SHA-256") == true) {
        File(dir, "$MODEL_FILE_NAME.part").delete()
        File(dir, "$VOCAB_FILE_NAME.part").delete()
      }
      Result.failure(e)
    }
  }

  private suspend fun downloadFileWithResume(
    url: String,
    destFile: File,
    expectedSha256: String,
    onChunk: (downloaded: Long, total: Long) -> Unit,
    onVerifying: (() -> Unit)? = null
  ) = withContext(Dispatchers.IO) {
    if (destFile.isFile && sha256OfFile(destFile).equals(expectedSha256, ignoreCase = true)) {
      onChunk(destFile.length(), destFile.length())
      return@withContext
    }

    val partFile = File(destFile.parentFile, "${destFile.name}.part")
    val existingBytes = if (partFile.isFile) partFile.length() else 0L

    val reqBuilder = Request.Builder()
      .url(url)
      .header("User-Agent", "MemeVault-Android/1.1")
    if (existingBytes > 0L) {
      reqBuilder.header("Range", "bytes=$existingBytes-")
    }

    downloadClient.newCall(reqBuilder.build()).execute().use { resp ->
      if (!resp.isSuccessful && resp.code != 206) {
        // Range invalid (416): wipe stale .part and fail cleanly so retry starts fresh
        if (resp.code == 416) partFile.delete()
        throw IllegalStateException("模型下载失败（HTTP ${resp.code}）")
      }

      val isResumed = resp.code == 206 && existingBytes > 0L
      val body = resp.body ?: throw IllegalStateException("模型下载响应体为空")
      val contentLen = body.contentLength()
      val totalBytes = if (contentLen > 0L) {
        if (isResumed) existingBytes + contentLen else contentLen
      } else {
        -1L
      }

      var written = if (isResumed) existingBytes else 0L
      var lastEmitAt = 0L

      body.byteStream().use { input ->
        FileOutputStream(partFile, isResumed).use { output ->
          val buf = ByteArray(64 * 1024)
          while (true) {
            coroutineContext.ensureActive()
            val n = input.read(buf)
            if (n < 0) break
            output.write(buf, 0, n)
            written += n
            val now = System.currentTimeMillis()
            if (now - lastEmitAt >= 180L) {
              lastEmitAt = now
              onChunk(written, totalBytes)
            }
          }
          output.flush()
        }
      }
      onChunk(written, totalBytes)
    }

    onVerifying?.invoke()
    coroutineContext.ensureActive()
    val actualSha = sha256OfFile(partFile)
    if (!actualSha.equals(expectedSha256, ignoreCase = true)) {
      partFile.delete()
      throw IllegalStateException("模型 SHA-256 校验失败，请重新下载")
    }
    if (destFile.exists()) destFile.delete()
    if (!partFile.renameTo(destFile)) {
      partFile.copyTo(destFile, overwrite = true)
      partFile.delete()
    }
  }

  private fun ensureLoadedLocked(): Pair<OrtSession, ChineseWordPieceTokenizer>? {
    if (!isModelInstalled()) return null
    val existingSession = ortSession
    val existingTokenizer = tokenizer
    if (existingSession != null && existingTokenizer != null) {
      return existingSession to existingTokenizer
    }
    val env = ortEnv ?: OrtEnvironment.getEnvironment().also { ortEnv = it }
    val opts = OrtSession.SessionOptions().apply {
      val threads = Runtime.getRuntime().availableProcessors().coerceIn(2, 4)
      setIntraOpNumThreads(threads)
      setOptimizationLevel(OrtSession.SessionOptions.OptLevel.BASIC_OPT)
    }
    val session = env.createSession(modelFile().absolutePath, opts)
    val tok = ChineseWordPieceTokenizer.fromFile(vocabFile())
    ortSession = session
    tokenizer = tok
    return session to tok
  }

  /**
   * Encodes a Chinese/English text query into an L2-normalized 512-d Chinese-CLIP vector.
   */
  suspend fun encodeText(query: String): FloatArray? = withContext(Dispatchers.Default) {
    val clean = query.trim()
    if (clean.isEmpty() || !isModelInstalled()) return@withContext null
    synchronized(sessionLock) {
      val (session, tok) = runCatching { ensureLoadedLocked() }.getOrNull() ?: return@synchronized null
      val env = ortEnv ?: return@synchronized null
      val encoded = tok.encode(clean)
      val outName = resolveOutputName(session, preferred = "text_embeds", fallbackHint = "text")
        ?: return@synchronized null
      val inputIdsName = resolveInputName(session, preferred = "input_ids", fallbackHint = "input_id")
        ?: return@synchronized null
      val maskName = resolveInputName(session, preferred = "attention_mask", fallbackHint = "mask")
      val pixelName = resolveInputName(session, preferred = "pixel_values", fallbackHint = "pixel")

      runCatching {
        runTextInference(env, session, encoded, inputIdsName, maskName, pixelName, outName, includeDummyImage = requiresAllInputs)
      }.recoverCatching { err ->
        if (!requiresAllInputs && err is OrtException && pixelName != null) {
          requiresAllInputs = true
          runTextInference(env, session, encoded, inputIdsName, maskName, pixelName, outName, includeDummyImage = true)
        } else {
          throw err
        }
      }.getOrNull()
    }
  }

  private fun runTextInference(
    env: OrtEnvironment,
    session: OrtSession,
    encoded: ChineseWordPieceTokenizer.EncodedText,
    inputIdsName: String,
    maskName: String?,
    pixelName: String?,
    outName: String,
    includeDummyImage: Boolean
  ): FloatArray? {
    val tensors = LinkedHashMap<String, OnnxTensor>()
    try {
      val shape = longArrayOf(1L, encoded.inputIds.size.toLong())
      tensors[inputIdsName] = OnnxTensor.createTensor(env, LongBuffer.wrap(encoded.inputIds), shape)
      if (maskName != null) {
        tensors[maskName] = OnnxTensor.createTensor(env, LongBuffer.wrap(encoded.attentionMask), shape)
      }
      if (includeDummyImage && pixelName != null) {
        tensors[pixelName] = OnnxTensor.createTensor(
          env,
          FloatBuffer.allocate(3 * IMAGE_SIZE * IMAGE_SIZE),
          longArrayOf(1L, 3L, IMAGE_SIZE.toLong(), IMAGE_SIZE.toLong())
        )
      }
      session.run(tensors, setOf(outName)).use { result ->
        val outTensor = (result.get(outName).orElse(null) ?: result[0]) as? OnnxTensor ?: return null
        val fb = outTensor.floatBuffer
        val raw = FloatArray(fb.remaining())
        fb.get(raw)
        if (raw.size != EMBEDDING_DIM) return null
        return SemanticSearchMath.l2Normalize(raw)
      }
    } finally {
      tensors.values.forEach { runCatching { it.close() } }
    }
  }

  /**
   * Encodes a meme image file (PNG/JPG/WebP/GIF first frame) into an L2-normalized 512-d vector.
   */
  suspend fun encodeImage(imageFile: File): FloatArray? = withContext(Dispatchers.Default) {
    if (!imageFile.isFile || !isModelInstalled()) return@withContext null
    val pixels = preprocessImageForClip(imageFile) ?: return@withContext null

    synchronized(sessionLock) {
      val (session, _) = runCatching { ensureLoadedLocked() }.getOrNull() ?: return@synchronized null
      val env = ortEnv ?: return@synchronized null
      val outName = resolveOutputName(session, preferred = "image_embeds", fallbackHint = "image")
        ?: return@synchronized null
      val pixelName = resolveInputName(session, preferred = "pixel_values", fallbackHint = "pixel")
        ?: return@synchronized null
      val inputIdsName = resolveInputName(session, preferred = "input_ids", fallbackHint = "input_id")
      val maskName = resolveInputName(session, preferred = "attention_mask", fallbackHint = "mask")

      runCatching {
        runImageInference(env, session, pixels, pixelName, inputIdsName, maskName, outName, includeDummyText = requiresAllInputs)
      }.recoverCatching { err ->
        if (!requiresAllInputs && err is OrtException && inputIdsName != null) {
          requiresAllInputs = true
          runImageInference(env, session, pixels, pixelName, inputIdsName, maskName, outName, includeDummyText = true)
        } else {
          throw err
        }
      }.getOrNull()
    }
  }

  private fun runImageInference(
    env: OrtEnvironment,
    session: OrtSession,
    pixels: FloatArray,
    pixelName: String,
    inputIdsName: String?,
    maskName: String?,
    outName: String,
    includeDummyText: Boolean
  ): FloatArray? {
    val tensors = LinkedHashMap<String, OnnxTensor>()
    try {
      tensors[pixelName] = OnnxTensor.createTensor(
        env,
        FloatBuffer.wrap(pixels),
        longArrayOf(1L, 3L, IMAGE_SIZE.toLong(), IMAGE_SIZE.toLong())
      )
      if (includeDummyText && inputIdsName != null) {
        val dummyIds = longArrayOf(101L, 102L)
        val dummyMask = longArrayOf(1L, 1L)
        tensors[inputIdsName] = OnnxTensor.createTensor(env, LongBuffer.wrap(dummyIds), longArrayOf(1L, 2L))
        if (maskName != null) {
          tensors[maskName] = OnnxTensor.createTensor(env, LongBuffer.wrap(dummyMask), longArrayOf(1L, 2L))
        }
      }
      session.run(tensors, setOf(outName)).use { result ->
        val outTensor = (result.get(outName).orElse(null) ?: result[0]) as? OnnxTensor ?: return null
        val fb = outTensor.floatBuffer
        val raw = FloatArray(fb.remaining())
        fb.get(raw)
        if (raw.size != EMBEDDING_DIM) return null
        return SemanticSearchMath.l2Normalize(raw)
      }
    } finally {
      tensors.values.forEach { runCatching { it.close() } }
    }
  }

  /**
   * Decodes image downsampled cleanly to 224x224, composites alpha onto white, and produces
   * NCHW float tensor normalized with exact `OFA-Sys/chinese-clip-vit-base-patch16` mean & std.
   */
  private fun preprocessImageForClip(file: File): FloatArray? = runCatching {
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeFile(file.absolutePath, bounds)
    if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null

    var sample = 1
    while (bounds.outWidth / (sample * 2) >= IMAGE_SIZE && bounds.outHeight / (sample * 2) >= IMAGE_SIZE) {
      sample *= 2
    }
    val decodeOpts = BitmapFactory.Options().apply {
      inSampleSize = sample
      inPreferredConfig = Bitmap.Config.ARGB_8888
    }
    val decoded = BitmapFactory.decodeFile(file.absolutePath, decodeOpts) ?: return null
    val flattened = Bitmap.createBitmap(IMAGE_SIZE, IMAGE_SIZE, Bitmap.Config.ARGB_8888)
    try {
      val canvas = Canvas(flattened)
      canvas.drawColor(Color.WHITE)
      val scaled = if (decoded.width == IMAGE_SIZE && decoded.height == IMAGE_SIZE) {
        decoded
      } else {
        Bitmap.createScaledBitmap(decoded, IMAGE_SIZE, IMAGE_SIZE, true)
      }
      try {
        canvas.drawBitmap(scaled, 0f, 0f, null)
      } finally {
        if (scaled !== decoded) scaled.recycle()
      }

      val pixelCount = IMAGE_SIZE * IMAGE_SIZE
      val argb = IntArray(pixelCount)
      flattened.getPixels(argb, 0, IMAGE_SIZE, 0, 0, IMAGE_SIZE, IMAGE_SIZE)

      val nchw = FloatArray(3 * pixelCount)
      val inv255 = 1f / 255f
      val rMean = CLIP_MEAN[0]
      val gMean = CLIP_MEAN[1]
      val bMean = CLIP_MEAN[2]
      val rInvStd = 1f / CLIP_STD[0]
      val gInvStd = 1f / CLIP_STD[1]
      val bInvStd = 1f / CLIP_STD[2]
      val gOffset = pixelCount
      val bOffset = pixelCount * 2

      for (i in 0 until pixelCount) {
        val c = argb[i]
        val r = ((c ushr 16) and 0xFF) * inv255
        val g = ((c ushr 8) and 0xFF) * inv255
        val b = (c and 0xFF) * inv255
        nchw[i] = (r - rMean) * rInvStd
        nchw[gOffset + i] = (g - gMean) * gInvStd
        nchw[bOffset + i] = (b - bMean) * bInvStd
      }
      nchw
    } finally {
      decoded.recycle()
      flattened.recycle()
    }
  }.getOrNull()

  private fun resolveInputName(session: OrtSession, preferred: String, fallbackHint: String): String? {
    val names = session.inputNames
    if (preferred in names) return preferred
    return names.firstOrNull { it.contains(fallbackHint, ignoreCase = true) }
  }

  private fun resolveOutputName(session: OrtSession, preferred: String, fallbackHint: String): String? {
    val names = session.outputNames
    if (preferred in names) return preferred
    return names.firstOrNull { it.contains(fallbackHint, ignoreCase = true) && it.contains("embed", ignoreCase = true) }
  }

  private fun sha256OfFile(file: File): String {
    val md = MessageDigest.getInstance("SHA-256")
    file.inputStream().buffered(64 * 1024).use { ins ->
      val buf = ByteArray(64 * 1024)
      while (true) {
        val n = ins.read(buf)
        if (n < 0) break
        md.update(buf, 0, n)
      }
    }
    return md.digest().joinToString("") { "%02x".format(it) }
  }

  companion object {
    const val MODEL_ID = "chinese-clip-vit-b16-int8"
    const val EMBEDDING_DIM = 512
    const val IMAGE_SIZE = 224
    const val HF_REPO_PATH = "Xenova/chinese-clip-vit-base-patch16"
    const val MODEL_FILE_NAME = "model_quantized.onnx"
    const val VOCAB_FILE_NAME = "vocab.txt"

    const val EXPECTED_MODEL_BYTES = 190_842_404L
    const val EXPECTED_VOCAB_BYTES = 109_540L
    private const val MIN_MODEL_BYTES = 150L * 1024L * 1024L
    private const val MIN_VOCAB_BYTES = 50L * 1024L

    const val EXPECTED_MODEL_SHA256 = "a2c2849329eafb24100acec5a9421a39f8cb445296444c5c98855b69e5e7a751"
    const val EXPECTED_VOCAB_SHA256 = "45bbac6b341c319adc98a532532882e91a9cefc0329aa57bac9ae761c27b291c"

    // Exact preprocessor_config.json values from OFA-Sys/chinese-clip-vit-base-patch16
    private val CLIP_MEAN = floatArrayOf(0.48145466f, 0.4578275f, 0.40821073f)
    private val CLIP_STD = floatArrayOf(0.26862954f, 0.26130258f, 0.27577711f)
  }
}
