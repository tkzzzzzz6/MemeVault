package com.example.memevault

import com.example.memevault.engine.IndexingPolicy
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class IndexingPolicyTest {

  @Test
  fun lowBatteryUnplugged_pausesBelow20PercentOnlyWhenNotCharging() {
    assertTrue(IndexingPolicy.isLowBatteryUnplugged(batteryPct = 15, isCharging = false))
    assertTrue(IndexingPolicy.isLowBatteryUnplugged(batteryPct = 19, isCharging = false))
    assertFalse(IndexingPolicy.isLowBatteryUnplugged(batteryPct = 20, isCharging = false))
    assertFalse(IndexingPolicy.isLowBatteryUnplugged(batteryPct = 10, isCharging = true))
    assertFalse(IndexingPolicy.isLowBatteryUnplugged(batteryPct = -1, isCharging = false))
  }

  @Test
  fun selectNextTask_prioritizesOcrBeforeSemanticAndRespectsGuards() {
    // OCR always runs before heavier CLIP embeddings
    assertEquals(
      IndexingPolicy.NextTask.OCR,
      IndexingPolicy.selectNextTask(
        pendingOcrCount = 5,
        pendingSemanticCount = 120,
        semanticModelInstalled = true,
        autoIndexingEnabled = true,
        lowBatteryUnplugged = false
      )
    )

    // Once OCR is drained, CLIP runs when model is installed
    assertEquals(
      IndexingPolicy.NextTask.SEMANTIC,
      IndexingPolicy.selectNextTask(
        pendingOcrCount = 0,
        pendingSemanticCount = 120,
        semanticModelInstalled = true,
        autoIndexingEnabled = true,
        lowBatteryUnplugged = false
      )
    )

    // Without CLIP model installed, pending semantic count is ignored -> IDLE
    assertEquals(
      IndexingPolicy.NextTask.IDLE,
      IndexingPolicy.selectNextTask(
        pendingOcrCount = 0,
        pendingSemanticCount = 120,
        semanticModelInstalled = false,
        autoIndexingEnabled = true,
        lowBatteryUnplugged = false
      )
    )

    // Low battery pauses active work
    assertEquals(
      IndexingPolicy.NextTask.PAUSED_LOW_BATTERY,
      IndexingPolicy.selectNextTask(
        pendingOcrCount = 2,
        pendingSemanticCount = 10,
        semanticModelInstalled = true,
        autoIndexingEnabled = true,
        lowBatteryUnplugged = true
      )
    )

    // Disabled toggle pauses automatic runs, but manual override still runs
    assertEquals(
      IndexingPolicy.NextTask.PAUSED_DISABLED,
      IndexingPolicy.selectNextTask(
        pendingOcrCount = 3,
        pendingSemanticCount = 10,
        semanticModelInstalled = true,
        autoIndexingEnabled = false,
        lowBatteryUnplugged = false,
        allowWhenAutoDisabled = false
      )
    )
    assertEquals(
      IndexingPolicy.NextTask.OCR,
      IndexingPolicy.selectNextTask(
        pendingOcrCount = 3,
        pendingSemanticCount = 0,
        semanticModelInstalled = false,
        autoIndexingEnabled = false,
        lowBatteryUnplugged = false,
        allowWhenAutoDisabled = true
      )
    )
  }

  @Test
  fun shouldEnqueueBackgroundWork_onlyWhenEnabledAndWorkRemains() {
    assertTrue(IndexingPolicy.shouldEnqueueBackgroundWork(3, 0, semanticModelInstalled = false, autoIndexingEnabled = true))
    assertTrue(IndexingPolicy.shouldEnqueueBackgroundWork(0, 50, semanticModelInstalled = true, autoIndexingEnabled = true))
    assertFalse(IndexingPolicy.shouldEnqueueBackgroundWork(0, 50, semanticModelInstalled = false, autoIndexingEnabled = true))
    assertFalse(IndexingPolicy.shouldEnqueueBackgroundWork(0, 0, semanticModelInstalled = true, autoIndexingEnabled = true))
    assertFalse(IndexingPolicy.shouldEnqueueBackgroundWork(10, 50, semanticModelInstalled = true, autoIndexingEnabled = false))
  }
}
