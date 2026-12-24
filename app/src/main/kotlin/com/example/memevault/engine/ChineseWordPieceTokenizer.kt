package com.example.memevault.engine

import java.io.File
import java.util.Locale

/**
 * Pure-Kotlin Chinese BERT WordPiece tokenizer matching `OFA-Sys/chinese-clip-vit-base-patch16`
 * (`BertTokenizer`, `do_lower_case=true`, `tokenize_chinese_chars=true`, `vocab_size=21128`).
 *
 * Zero external tokenizer dependencies; loads `vocab.txt` on demand after the user downloads
 * the optional offline semantic model.
 */
class ChineseWordPieceTokenizer(
  private val vocab: Map<String, Int>,
  private val unkId: Int = vocab[UNK_TOKEN] ?: 100,
  private val clsId: Int = vocab[CLS_TOKEN] ?: 101,
  private val sepId: Int = vocab[SEP_TOKEN] ?: 102
) {
  data class EncodedText(
    val inputIds: LongArray,
    val attentionMask: LongArray
  ) {
    override fun equals(other: Any?): Boolean {
      if (this === other) return true
      if (other !is EncodedText) return false
      return inputIds.contentEquals(other.inputIds) && attentionMask.contentEquals(other.attentionMask)
    }

    override fun hashCode(): Int = 31 * inputIds.contentHashCode() + attentionMask.contentHashCode()
  }

  val vocabSize: Int get() = vocab.size

  fun encode(text: String, maxLength: Int = DEFAULT_MAX_LENGTH): EncodedText {
    val safeMax = maxLength.coerceAtLeast(2)
    val basicTokens = basicTokenize(text)
    val wordPieceIds = ArrayList<Long>(minOf(basicTokens.size + 4, safeMax))
    wordPieceIds += clsId.toLong()

    val maxBodyTokens = safeMax - 2
    outer@ for (token in basicTokens) {
      val subIds = wordPieceTokenize(token)
      for (id in subIds) {
        if (wordPieceIds.size - 1 >= maxBodyTokens) break@outer
        wordPieceIds += id.toLong()
      }
    }
    wordPieceIds += sepId.toLong()

    val ids = LongArray(wordPieceIds.size) { wordPieceIds[it] }
    val mask = LongArray(ids.size) { 1L }
    return EncodedText(inputIds = ids, attentionMask = mask)
  }

  private fun basicTokenize(raw: String): List<String> {
    val cleaned = buildString(raw.length + 16) {
      raw.forEach { ch ->
        when {
          ch == '\u0000' || ch == '\uFFFD' || isControl(ch) -> Unit
          isWhitespace(ch) -> append(' ')
          isChineseChar(ch.code) -> {
            append(' ')
            append(ch)
            append(' ')
          }
          else -> append(ch)
        }
      }
    }

    val out = ArrayList<String>()
    cleaned.split(' ').forEach { part ->
      if (part.isEmpty()) return@forEach
      val lower = part.lowercase(Locale.ROOT)
      splitOnPunctuation(lower, out)
    }
    return out
  }

  private fun splitOnPunctuation(token: String, out: MutableList<String>) {
    var start = 0
    val len = token.length
    var i = 0
    while (i < len) {
      val ch = token[i]
      if (isPunctuation(ch)) {
        if (i > start) out += token.substring(start, i)
        out += ch.toString()
        start = i + 1
      }
      i++
    }
    if (start < len) {
      out += token.substring(start, len)
    }
  }

  private fun wordPieceTokenize(token: String): List<Int> {
    if (token.isEmpty()) return emptyList()
    if (token.length > MAX_INPUT_CHARS_PER_WORD) return listOf(unkId)
    vocab[token]?.let { return listOf(it) }

    val subIds = ArrayList<Int>()
    var start = 0
    val len = token.length
    var isBad = false

    while (start < len) {
      var end = len
      var matchedId: Int? = null
      while (start < end) {
        val piece = if (start > 0) "##${token.substring(start, end)}" else token.substring(start, end)
        val id = vocab[piece]
        if (id != null) {
          matchedId = id
          break
        }
        end--
      }
      if (matchedId == null) {
        isBad = true
        break
      }
      subIds += matchedId
      start = end
    }

    return if (isBad || subIds.isEmpty()) listOf(unkId) else subIds
  }

  companion object {
    const val DEFAULT_MAX_LENGTH = 52
    private const val MAX_INPUT_CHARS_PER_WORD = 100
    private const val UNK_TOKEN = "[UNK]"
    private const val CLS_TOKEN = "[CLS]"
    private const val SEP_TOKEN = "[SEP]"

    fun fromFile(vocabFile: File): ChineseWordPieceTokenizer {
      require(vocabFile.isFile) { "词表文件不存在：${vocabFile.name}" }
      val map = LinkedHashMap<String, Int>(22_000)
      vocabFile.bufferedReader(Charsets.UTF_8).useLines { lines ->
        lines.forEachIndexed { idx, line ->
          val token = line.trimEnd('\r', '\n')
          if (token.isNotEmpty() && token !in map) {
            map[token] = idx
          }
        }
      }
      require(map.size >= 1000) { "词表文件不完整（仅 ${map.size} 个词元）" }
      return ChineseWordPieceTokenizer(map)
    }

    fun fromVocabList(tokens: List<String>): ChineseWordPieceTokenizer {
      val map = LinkedHashMap<String, Int>(tokens.size)
      tokens.forEachIndexed { idx, token ->
        if (token.isNotEmpty() && token !in map) map[token] = idx
      }
      return ChineseWordPieceTokenizer(map)
    }

    private fun isWhitespace(ch: Char): Boolean =
      ch == ' ' || ch == '\t' || ch == '\n' || ch == '\r' ||
        Character.getType(ch) == Character.SPACE_SEPARATOR.toInt()

    private fun isControl(ch: Char): Boolean {
      if (ch == '\t' || ch == '\n' || ch == '\r') return false
      val type = Character.getType(ch)
      return type == Character.CONTROL.toInt() || type == Character.FORMAT.toInt()
    }

    private fun isPunctuation(ch: Char): Boolean {
      val cp = ch.code
      if ((cp in 33..47) || (cp in 58..64) || (cp in 91..96) || (cp in 123..126)) return true
      val type = Character.getType(ch)
      return type == Character.CONNECTOR_PUNCTUATION.toInt() ||
        type == Character.DASH_PUNCTUATION.toInt() ||
        type == Character.START_PUNCTUATION.toInt() ||
        type == Character.END_PUNCTUATION.toInt() ||
        type == Character.INITIAL_QUOTE_PUNCTUATION.toInt() ||
        type == Character.FINAL_QUOTE_PUNCTUATION.toInt() ||
        type == Character.OTHER_PUNCTUATION.toInt()
    }

    private fun isChineseChar(cp: Int): Boolean =
      (cp in 0x4E00..0x9FFF) ||
        (cp in 0x3400..0x4DBF) ||
        (cp in 0x20000..0x2A6DF) ||
        (cp in 0x2A700..0x2B73F) ||
        (cp in 0x2B740..0x2B81F) ||
        (cp in 0x2B820..0x2CEAF) ||
        (cp in 0xF900..0xFAFF) ||
        (cp in 0x2F800..0x2FA1F)
  }
}
