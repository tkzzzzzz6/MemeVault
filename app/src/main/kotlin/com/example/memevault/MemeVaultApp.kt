package com.example.memevault

import android.app.Application
import android.os.Build
import coil3.ImageLoader
import coil3.PlatformContext
import coil3.SingletonImageLoader
import coil3.disk.DiskCache
import coil3.gif.AnimatedImageDecoder
import coil3.gif.GifDecoder
import coil3.memory.MemoryCache
import com.example.memevault.data.MemeRepository
import okio.Path.Companion.toOkioPath

class MemeVaultApp : Application(), SingletonImageLoader.Factory {
  lateinit var repository: MemeRepository
    private set

  override fun onCreate() {
    super.onCreate()
    repository = MemeRepository(this)
  }

  override fun newImageLoader(context: PlatformContext): ImageLoader {
    return ImageLoader.Builder(context)
      .components {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
          add(AnimatedImageDecoder.Factory())
        } else {
          add(GifDecoder.Factory())
        }
      }
      .memoryCache {
        MemoryCache.Builder()
          .maxSizePercent(context, percent = 0.25)
          .build()
      }
      .diskCache {
        DiskCache.Builder()
          .directory(cacheDir.resolve("coil_image_cache").toOkioPath())
          .maxSizeBytes(64L * 1024L * 1024L)
          .build()
      }
      .build()
  }
}
