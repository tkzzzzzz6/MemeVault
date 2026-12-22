package com.example.memevault.engine

import net.sourceforge.pinyin4j.PinyinHelper
import net.sourceforge.pinyin4j.format.HanyuPinyinCaseType
import net.sourceforge.pinyin4j.format.HanyuPinyinOutputFormat
import net.sourceforge.pinyin4j.format.HanyuPinyinToneType
import net.sourceforge.pinyin4j.format.HanyuPinyinVCharType

data class PinyinIndex(
  val full: String,
  val initials: String
)

/**
 * Converts mixed Chinese + English text into searchable full pinyin & initial-letter sequences.
 * Example: "已老实求放过" -> full="yilaoshiqiufangguo", initials="ylsqfg".
 */
object PinyinIndexer {
  private val format = HanyuPinyinOutputFormat().apply {
    caseType = HanyuPinyinCaseType.LOWERCASE
    toneType = HanyuPinyinToneType.WITHOUT_TONE
    vCharType = HanyuPinyinVCharType.WITH_V
  }

  fun buildIndex(vararg fields: String): PinyinIndex {
    val combined = fields.filter { it.isNotBlank() }.joinToString(" ")
    if (combined.isBlank()) return PinyinIndex("", "")

    val fullBuilder = StringBuilder(combined.length * 3)
    val initialBuilder = StringBuilder(combined.length)

    for (ch in combined) {
      when {
        ch.code in 0x4E00..0x9FFF -> {
          val py = try {
            PinyinHelper.toHanyuPinyinStringArray(ch, format)?.firstOrNull()
          } catch (_: Throwable) {
            null
          }
          if (!py.isNullOrEmpty()) {
            fullBuilder.append(py)
            initialBuilder.append(py[0])
          }
        }
        ch.isLetterOrDigit() -> {
          val lower = ch.lowercaseChar()
          fullBuilder.append(lower)
          initialBuilder.append(lower)
        }
      }
    }
    return PinyinIndex(
      full = fullBuilder.toString(),
      initials = initialBuilder.toString()
    )
  }
}
