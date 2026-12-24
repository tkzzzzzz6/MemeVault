package com.example.memevault.engine

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.ForegroundInfo
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.OutOfQuotaPolicy
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.example.memevault.MainActivity
import com.example.memevault.MemeVaultApp
import com.example.memevault.R
import kotlinx.coroutines.CancellationException

/**
 * WorkManager worker that seamlessly continues unfinished offline Chinese OCR and Chinese-CLIP
 * visual embedding indexing after the user switches away from MemeVault (preventing OEM app
 * freezing such as ColorOS tombstoning from stalling long batches).
 *
 * Shares the singleton [MemeVaultApp.repository] mutex, SQLite database, and ONNX Runtime session
 * so zero duplicate RAM is allocated and newly computed results appear instantly on return.
 */
class BackgroundIndexWorker(
  appContext: Context,
  params: WorkerParameters
) : CoroutineWorker(appContext, params) {

  override suspend fun doWork(): Result {
    val app = applicationContext as? MemeVaultApp ?: return Result.success()
    val repo = app.repository
    if (!repo.preferences.settings.value.autoBackgroundIndexing) {
      return Result.success()
    }

    ensureNotificationChannel(applicationContext)
    var lastNotifAt = 0L

    // Best-effort foreground promotion (keeps alive across OEM background freezing); safely degrades
    // to normal WorkManager background execution if Android 15/16 disallows FGS start.
    runCatching {
      setForeground(buildForegroundInfo("正在离线构建表情索引…", 0, 0))
    }.onFailure { err ->
      Log.d(TAG, "Proceeding without foreground promotion: ${err.javaClass.simpleName}: ${err.message}")
    }

    return try {
      val completedAll = repo.runBackgroundWorkerIndexingPass { stageLabel, done, total ->
        val now = System.currentTimeMillis()
        if (now - lastNotifAt >= 900L || done == total) {
          lastNotifAt = now
          runCatching {
            setForeground(buildForegroundInfo(stageLabel, done, total))
          }
        }
      }
      if (completedAll) Result.success() else Result.retry()
    } catch (ce: CancellationException) {
      throw ce
    } catch (e: Exception) {
      Log.w(TAG, "Background indexing pass failed: ${e.javaClass.simpleName}: ${e.message}")
      Result.retry()
    }
  }

  override suspend fun getForegroundInfo(): ForegroundInfo =
    buildForegroundInfo("正在离线构建表情索引…", 0, 0)

  private fun buildForegroundInfo(stageLabel: String, done: Int, total: Int): ForegroundInfo {
    ensureNotificationChannel(applicationContext)
    val openIntent = Intent(applicationContext, MainActivity::class.java).apply {
      flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
    }
    val pendingIntent = PendingIntent.getActivity(
      applicationContext,
      0,
      openIntent,
      PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
    )

    val title = if (total > 0) "$stageLabel ($done/$total)" else stageLabel
    val notification: Notification = NotificationCompat.Builder(applicationContext, CHANNEL_ID)
      .setSmallIcon(R.drawable.ic_tile_meme)
      .setContentTitle(title)
      .setContentText("纯离线处理，不上传任何图片；完成后自动关闭")
      .setOngoing(true)
      .setOnlyAlertOnce(true)
      .setSilent(true)
      .setPriority(NotificationCompat.PRIORITY_LOW)
      .setProgress(total, done, total <= 0)
      .setContentIntent(pendingIntent)
      .build()

    return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
      ForegroundInfo(NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
    } else {
      ForegroundInfo(NOTIFICATION_ID, notification)
    }
  }

  companion object {
    private const val TAG = "MemeVaultBgIndex"
    const val WORK_NAME = "memevault_background_indexing"
    private const val CHANNEL_ID = "memevault_indexing_progress"
    private const val NOTIFICATION_ID = 4102

    fun enqueue(context: Context) {
      runCatching {
        val constraints = Constraints.Builder()
          .setRequiresBatteryNotLow(true)
          .build()
        val request = OneTimeWorkRequestBuilder<BackgroundIndexWorker>()
          .setConstraints(constraints)
          .setExpedited(OutOfQuotaPolicy.RUN_AS_NON_EXPEDITED_WORK_REQUEST)
          .build()
        WorkManager.getInstance(context.applicationContext)
          .enqueueUniqueWork(WORK_NAME, ExistingWorkPolicy.KEEP, request)
      }.onFailure { err ->
        Log.w(TAG, "Unable to enqueue background indexing work: ${err.message}")
      }
    }

    fun cancel(context: Context) {
      runCatching {
        WorkManager.getInstance(context.applicationContext).cancelUniqueWork(WORK_NAME)
      }
    }

    private fun ensureNotificationChannel(context: Context) {
      val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
      if (nm.getNotificationChannel(CHANNEL_ID) != null) return
      val channel = NotificationChannel(
        CHANNEL_ID,
        "离线索引构建进度",
        NotificationManager.IMPORTANCE_LOW
      ).apply {
        description = "在后台继续构建离线中文 OCR 与视觉语义索引时显示静默进度条"
        setShowBadge(false)
        enableVibration(false)
        setSound(null, null)
      }
      nm.createNotificationChannel(channel)
    }
  }
}
