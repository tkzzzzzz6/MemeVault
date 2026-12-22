package com.example.memevault.engine

import android.graphics.Bitmap
import com.example.memevault.data.MemeItem
import com.example.memevault.data.SimilarGroup
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sqrt

/**
 * 64-bit 2D DCT Perceptual Hash (pHash) for fast, resize/recompression-tolerant duplicate detection.
 */
object PerceptualHash {
  private const val SIZE = 32
  private const val LOW_FREQ = 8

  private val cosTable: Array<DoubleArray> = Array(LOW_FREQ) { u ->
    DoubleArray(SIZE) { x -> cos(((2.0 * x + 1.0) * u * PI) / (2.0 * SIZE)) }
  }

  private val alpha: DoubleArray = DoubleArray(LOW_FREQ) { k ->
    if (k == 0) sqrt(1.0 / SIZE) else sqrt(2.0 / SIZE)
  }

  fun computeFromBitmap(source: Bitmap): Long {
    val scaled = Bitmap.createScaledBitmap(source, SIZE, SIZE, true)
    val pixels = IntArray(SIZE * SIZE)
    scaled.getPixels(pixels, 0, SIZE, 0, 0, SIZE, SIZE)
    if (scaled !== source) scaled.recycle()

    val gray = Array(SIZE) { y ->
      DoubleArray(SIZE) { x ->
        val p = pixels[y * SIZE + x]
        val r = (p shr 16) and 0xFF
        val g = (p shr 8) and 0xFF
        val b = p and 0xFF
        0.299 * r + 0.587 * g + 0.114 * b
      }
    }

    // Separable 2D DCT (only top-left 8x8 frequencies needed -> O(32*32*8))
    val temp = Array(SIZE) { y ->
      DoubleArray(LOW_FREQ) { u ->
        var sum = 0.0
        for (x in 0 until SIZE) {
          sum += gray[y][x] * cosTable[u][x]
        }
        alpha[u] * sum
      }
    }

    val dct = DoubleArray(LOW_FREQ * LOW_FREQ)
    for (v in 0 until LOW_FREQ) {
      for (u in 0 until LOW_FREQ) {
        var sum = 0.0
        for (y in 0 until SIZE) {
          sum += temp[y][u] * cosTable[v][y]
        }
        dct[v * LOW_FREQ + u] = alpha[v] * sum
      }
    }

    // Exclude DC component [0] when computing median for brightness invariance
    val acValues = dct.copyOfRange(1, dct.size).sorted()
    val median = acValues[acValues.size / 2]

    var hash = 0L
    for (i in 0 until 64) {
      if (i > 0 && dct[i] > median) {
        hash = hash or (1L shl i)
      }
    }
    return hash
  }

  fun hammingDistance(a: Long, b: Long): Int = java.lang.Long.bitCount(a xor b)

  /**
   * Clusters memes into connected similarity groups where edges connect pairs with
   * Hamming distance <= [maxDistance].
   */
  fun findSimilarGroups(memes: List<MemeItem>, maxDistance: Int): List<SimilarGroup> {
    val valid = memes.filter { it.pHash != 0L }
    val n = valid.size
    if (n < 2) return emptyList()

    val parent = IntArray(n) { it }
    fun find(x: Int): Int {
      var r = x
      while (parent[r] != r) r = parent[r]
      var cur = x
      while (cur != r) {
        val nxt = parent[cur]
        parent[cur] = r
        cur = nxt
      }
      return r
    }

    fun union(a: Int, b: Int) {
      val ra = find(a)
      val rb = find(b)
      if (ra != rb) parent[ra] = rb
    }

    for (i in 0 until n) {
      val hi = valid[i].pHash
      for (j in i + 1 until n) {
        if (hammingDistance(hi, valid[j].pHash) <= maxDistance) {
          union(i, j)
        }
      }
    }

    val clusters = mutableMapOf<Int, MutableList<MemeItem>>()
    for (i in 0 until n) {
      clusters.getOrPut(find(i)) { mutableListOf() }.add(valid[i])
    }

    return clusters.values
      .filter { it.size >= 2 }
      .mapIndexed { idx, items ->
        var maxDist = 0
        for (i in items.indices) {
          for (j in i + 1 until items.size) {
            val d = hammingDistance(items[i].pHash, items[j].pHash)
            if (d > maxDist) maxDist = d
          }
        }
        // Sort largest resolution / file size first so the highest-quality copy is easy to spot
        val sorted = items.sortedWith(
          compareByDescending<MemeItem> { it.width.toLong() * it.height.toLong() }
            .thenByDescending { it.fileSize }
        )
        SimilarGroup(id = idx + 1, memes = sorted, maxDistance = maxDist)
      }
      .sortedBy { it.maxDistance }
  }
}
