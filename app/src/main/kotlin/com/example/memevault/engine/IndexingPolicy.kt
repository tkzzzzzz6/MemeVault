package com.example.memevault.engine

/**
 * Pure scheduling policy for staggered foreground + WorkManager background OCR & CLIP indexing.
 * Kept Android-free so every branch is verifiable via fast JVM unit tests.
 */
object IndexingPolicy {
  const val LOW_BATTERY_THRESHOLD_PCT = 20

  enum class NextTask {
    OCR,
    SEMANTIC,
    IDLE,
    PAUSED_DISABLED,
    PAUSED_LOW_BATTERY
  }

  fun isLowBatteryUnplugged(batteryPct: Int, isCharging: Boolean): Boolean =
    batteryPct in 0 until LOW_BATTERY_THRESHOLD_PCT && !isCharging

  /**
   * Decides the next indexing unit:
   * - Respects user pause toggle and unplugged low-battery protection (< 20%).
   * - Always prioritizes lightweight OCR over heavier Chinese-CLIP embeddings so newly imported
   *   memes become searchable by text/Pinyin immediately, avoiding simultaneous CPU saturation.
   */
  fun selectNextTask(
    pendingOcrCount: Int,
    pendingSemanticCount: Int,
    semanticModelInstalled: Boolean,
    autoIndexingEnabled: Boolean,
    lowBatteryUnplugged: Boolean,
    allowWhenAutoDisabled: Boolean = false
  ): NextTask {
    if (!autoIndexingEnabled && !allowWhenAutoDisabled) return NextTask.PAUSED_DISABLED
    val hasOcr = pendingOcrCount > 0
    val hasSemantic = semanticModelInstalled && pendingSemanticCount > 0
    if (!hasOcr && !hasSemantic) return NextTask.IDLE
    if (lowBatteryUnplugged) return NextTask.PAUSED_LOW_BATTERY
    return if (hasOcr) NextTask.OCR else NextTask.SEMANTIC
  }

  fun shouldEnqueueBackgroundWork(
    pendingOcrCount: Int,
    pendingSemanticCount: Int,
    semanticModelInstalled: Boolean,
    autoIndexingEnabled: Boolean
  ): Boolean {
    if (!autoIndexingEnabled) return false
    return pendingOcrCount > 0 || (semanticModelInstalled && pendingSemanticCount > 0)
  }
}
