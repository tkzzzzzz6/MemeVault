package com.example.memevault.engine

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.util.Log
import com.example.memevault.data.ShizukuState
import rikka.shizuku.Shizuku

/**
 * User-consented Shizuku IPC bridge modeled after OhMyMeme-Android's ShizukuBridge.
 * Allows reading private Android/data sticker caches (QQ / WeChat / Telegram / Discord / TIM)
 * strictly after the user installs, starts, and explicitly grants Shizuku permission.
 */
object ShizukuBridge {
  private const val TAG = "MemeVault/Shizuku"
  const val SHIZUKU_PACKAGE = "moe.shizuku.privileged.api"
  const val PERMISSION_REQUEST_CODE = 0x5351

  data class ExecResult(val code: Int, val out: String)

  fun isInstalled(context: Context): Boolean = runCatching {
    val pm = context.packageManager
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
      pm.getPackageInfo(SHIZUKU_PACKAGE, PackageManager.PackageInfoFlags.of(0))
    } else {
      @Suppress("DEPRECATION")
      pm.getPackageInfo(SHIZUKU_PACKAGE, 0)
    }
    true
  }.getOrDefault(false)

  fun isBinderAlive(): Boolean = try {
    Shizuku.pingBinder()
  } catch (_: Throwable) {
    false
  }

  fun hasPermission(): Boolean = try {
    isBinderAlive() && Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED
  } catch (_: Throwable) {
    false
  }

  fun getState(context: Context): ShizukuState = when {
    !isInstalled(context) -> ShizukuState.NOT_INSTALLED
    !isBinderAlive() -> ShizukuState.NOT_RUNNING
    !hasPermission() -> ShizukuState.NEEDS_PERMISSION
    else -> ShizukuState.READY
  }

  fun requestPermission(requestCode: Int = PERMISSION_REQUEST_CODE): Boolean = try {
    if (isBinderAlive()) {
      Shizuku.requestPermission(requestCode)
      true
    } else {
      false
    }
  } catch (e: Throwable) {
    Log.w(TAG, "requestPermission failed: $e")
    false
  }

  fun openShizukuApp(context: Context): Boolean {
    val intent = context.packageManager.getLaunchIntentForPackage(SHIZUKU_PACKAGE) ?: return false
    intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    return runCatching {
      context.startActivity(intent)
      true
    }.getOrDefault(false)
  }

  fun addPermissionListener(listener: Shizuku.OnRequestPermissionResultListener) {
    runCatching { Shizuku.addRequestPermissionResultListener(listener) }
  }

  fun removePermissionListener(listener: Shizuku.OnRequestPermissionResultListener) {
    runCatching { Shizuku.removeRequestPermissionResultListener(listener) }
  }

  fun addBinderListener(
    onReceived: Shizuku.OnBinderReceivedListener,
    onDead: Shizuku.OnBinderDeadListener
  ) {
    runCatching {
      Shizuku.addBinderReceivedListenerSticky(onReceived)
      Shizuku.addBinderDeadListener(onDead)
    }
  }

  fun removeBinderListener(
    onReceived: Shizuku.OnBinderReceivedListener,
    onDead: Shizuku.OnBinderDeadListener
  ) {
    runCatching {
      Shizuku.removeBinderReceivedListener(onReceived)
      Shizuku.removeBinderDeadListener(onDead)
    }
  }

  /** Runs a shell command via Shizuku's user-granted shell binder; returns null when unavailable. */
  fun exec(command: String): ExecResult? {
    val process = start(arrayOf("sh", "-c", command)) ?: return null
    return try {
      val drain = drainStderr(process)
      val out = process.inputStream.bufferedReader().use { it.readText() }
      val code = process.waitFor()
      joinDrain(drain)
      ExecResult(code, out)
    } catch (e: Throwable) {
      Log.w(TAG, "exec failed: $e")
      null
    } finally {
      destroy(process)
    }
  }

  /** Reads raw bytes of a file via Shizuku `cat`; returns null on error or missing permission. */
  fun readFile(path: String): ByteArray? {
    val process = start(arrayOf("cat", path)) ?: return null
    return try {
      val drain = drainStderr(process)
      val bytes = process.inputStream.use { it.readBytes() }
      val code = process.waitFor()
      joinDrain(drain)
      if (code != 0) null else bytes
    } catch (e: Throwable) {
      Log.w(TAG, "readFile $path failed: $e")
      null
    } finally {
      destroy(process)
    }
  }

  private fun start(argv: Array<String>): Process? {
    if (!hasPermission()) return null
    return try {
      val method = Shizuku::class.java.getDeclaredMethod(
        "newProcess",
        Array<String>::class.java,
        Array<String>::class.java,
        String::class.java
      )
      method.isAccessible = true
      method.invoke(null, argv, null, null) as? Process
    } catch (e: Throwable) {
      Log.w(TAG, "Shizuku.newProcess failed: $e")
      null
    }
  }

  private fun drainStderr(process: Process): Thread {
    val thread = Thread {
      try {
        process.errorStream.use { stream ->
          val buffer = ByteArray(8192)
          while (stream.read(buffer) != -1) {
            // discard stderr to avoid pipe buffer deadlock
          }
        }
      } catch (_: Throwable) {
      }
    }
    thread.isDaemon = true
    thread.start()
    return thread
  }

  private fun joinDrain(thread: Thread) {
    try {
      thread.join(2_000)
    } catch (_: InterruptedException) {
      Thread.currentThread().interrupt()
    }
  }

  private fun destroy(process: Process) {
    try {
      process.destroy()
    } catch (_: Throwable) {
    }
  }
}
