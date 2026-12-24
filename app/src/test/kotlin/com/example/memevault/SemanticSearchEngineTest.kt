package com.example.memevault

import com.example.memevault.data.MemeItem
import com.example.memevault.data.OcrStatus
import com.example.memevault.engine.ChineseWordPieceTokenizer
import com.example.memevault.engine.SemanticMatch
import com.example.memevault.engine.SemanticSearchMath
import com.example.memevault.engine.SemanticVectorCodec
import kotlin.math.abs
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SemanticSearchEngineTest {

  private fun sampleTokenizer(): ChineseWordPieceTokenizer {
    val vocab = MutableList(120) { "[unused$it]" }
    vocab[0] = "[PAD]"
    vocab[100] = "[UNK]"
    vocab[101] = "[CLS]"
    vocab[102] = "[SEP]"
    vocab[103] = "[MASK]"
    vocab[104] = "委"
    vocab[105] = "屈"
    vocab[106] = "猫"
    vocab[107] = "cat"
    vocab[108] = "##s"
    vocab[109] = "!"
    return ChineseWordPieceTokenizer.fromVocabList(vocab)
  }

  private fun dummyMeme(id: Long, title: String = ""): MemeItem = MemeItem(
    id = id,
    fileName = "m_$id.png",
    displayName = title,
    mimeType = "image/png",
    isAnimated = false,
    width = 256,
    height = 256,
    fileSize = 1024L,
    sha256 = "sha_$id",
    pHash = id,
    ocrText = "",
    pinyinFull = "",
    pinyinInitials = "",
    tags = "",
    isFavorite = false,
    useCount = 0,
    lastUsedAt = 0L,
    createdAt = id * 1000L,
    ocrStatus = OcrStatus.EMPTY
  )

  @Test
  fun chineseWordPieceTokenizer_splitsCjkAndEnglishSubwordsWithClsSep() {
    val tok = sampleTokenizer()
    val encoded = tok.encode("委屈猫猫 CATS!")
    assertArrayEquals(
      longArrayOf(101, 104, 105, 106, 106, 107, 108, 109, 102),
      encoded.inputIds
    )
    assertArrayEquals(LongArray(9) { 1L }, encoded.attentionMask)
  }

  @Test
  fun chineseWordPieceTokenizer_truncatesLongInputPreservingClsAndSep() {
    val tok = sampleTokenizer()
    val encoded = tok.encode("委屈猫猫委屈猫猫", maxLength = 5)
    assertEquals(5, encoded.inputIds.size)
    assertEquals(101L, encoded.inputIds.first())
    assertEquals(102L, encoded.inputIds.last())
    assertArrayEquals(longArrayOf(101, 104, 105, 106, 102), encoded.inputIds)
  }

  @Test
  fun semanticVectorCodec_roundTripsFloatArrayLosslessly() {
    val original = floatArrayOf(-0.75f, 0f, 0.123456f, 0.9999f, -1.5f)
    val bytes = SemanticVectorCodec.encode(original)
    assertEquals(original.size * 4, bytes.size)
    val decoded = SemanticVectorCodec.decode(bytes)
    assertEquals(original.size, decoded.size)
    for (i in original.indices) {
      assertEquals(original[i], decoded[i], 1e-6f)
    }
  }

  @Test
  fun cosineRanking_ordersDescendingAndFiltersThreshold() {
    val q = SemanticSearchMath.l2Normalize(floatArrayOf(1f, 0f, 0f))
    val embeddings = mapOf(
      1L to SemanticSearchMath.l2Normalize(floatArrayOf(0.95f, 0.31f, 0f)),
      2L to SemanticSearchMath.l2Normalize(floatArrayOf(0.10f, 0.99f, 0f)),
      3L to SemanticSearchMath.l2Normalize(floatArrayOf(1.0f, 0f, 0f)),
      4L to SemanticSearchMath.l2Normalize(floatArrayOf(-0.5f, 0.86f, 0f))
    )
    val ranked = SemanticSearchMath.rankByCosine(q, embeddings, minScore = 0.25f, maxResults = 10)
    assertEquals(listOf(3L, 1L), ranked.map { it.memeId })
    assertTrue(abs(ranked[0].score - 1.0f) < 1e-5f)
    assertTrue(ranked[0].score > ranked[1].score)
  }

  @Test
  fun hybridMerge_keepsLexicalFirstAndAppendsUnseenVisualHits() {
    val m1 = dummyMeme(1L, "委屈猫")
    val m2 = dummyMeme(2L, "")
    val m3 = dummyMeme(3L, "")
    val candidates = listOf(m1, m2, m3).associateBy { it.id }

    val (merged, extraCount) = SemanticSearchMath.mergeHybridResults(
      lexicalHits = listOf(m1),
      candidatesById = candidates,
      semanticMatches = listOf(
        SemanticMatch(memeId = 1L, score = 0.42f),
        SemanticMatch(memeId = 3L, score = 0.38f),
        SemanticMatch(memeId = 2L, score = 0.31f),
        SemanticMatch(memeId = 999L, score = 0.90f) // outside active filter -> ignored
      )
    )

    assertEquals(listOf(1L, 3L, 2L), merged.map { it.id })
    assertEquals(2, extraCount)
  }
}
