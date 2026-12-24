package com.example.memevault

import com.example.memevault.engine.OfflineOcrEngine
import org.junit.Assert.assertEquals
import org.junit.Test

class OfflineOcrEngineTest {
  @Test
  fun normalizeRecognizedLines_mergesChineseAndEnglishCleanly() {
    val lines = listOf("  委屈巴巴  ", "", "   ", "我不干了   OK  ", "  下班! ")
    assertEquals("委屈巴巴 我不干了 OK 下班!", OfflineOcrEngine.normalizeRecognizedLines(lines))
  }

  @Test
  fun normalizeRecognizedLines_returnsEmptyForBlankInput() {
    assertEquals("", OfflineOcrEngine.normalizeRecognizedLines(listOf(" ", "\t", "\n")))
  }
}
