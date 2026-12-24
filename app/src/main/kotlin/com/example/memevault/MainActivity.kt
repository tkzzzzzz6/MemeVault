package com.example.memevault

import android.content.Intent
import android.graphics.Color
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.core.view.WindowCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.memevault.data.ThemeMode
import com.example.memevault.engine.ChatAppMediaImporter
import com.example.memevault.ui.main.MainScreen
import com.example.memevault.ui.main.MemeVaultViewModel
import com.example.memevault.ui.theme.MemeVaultTheme

class MainActivity : ComponentActivity() {
  private val viewModel: MemeVaultViewModel by viewModels {
    MemeVaultViewModel.Factory((application as MemeVaultApp).repository)
  }

  override fun onCreate(savedInstanceState: Bundle?) {
    super.onCreate(savedInstanceState)
    requestHighestRefreshRate()
    enableEdgeToEdge()
    handleLaunchIntent(intent)

    setContent {
      val state by viewModel.uiState.collectAsStateWithLifecycle()
      val isDark = when (state.settings.themeMode) {
        ThemeMode.DARK -> true
        ThemeMode.LIGHT -> false
        ThemeMode.SYSTEM -> isSystemInDarkTheme()
      }
      LaunchedEffect(isDark) {
        if (isDark) {
          enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(Color.TRANSPARENT)
          )
        } else {
          enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.light(Color.TRANSPARENT, Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.light(Color.TRANSPARENT, Color.TRANSPARENT)
          )
        }
        val controller = WindowCompat.getInsetsController(window, window.decorView)
        controller.isAppearanceLightStatusBars = !isDark
        controller.isAppearanceLightNavigationBars = !isDark
      }
      MemeVaultTheme(
        themeMode = state.settings.themeMode,
        paletteSeed = state.settings.paletteSeed
      ) {
        Surface(
          modifier = Modifier.fillMaxSize(),
          color = MaterialTheme.colorScheme.background
        ) {
          MainScreen(viewModel = viewModel)
        }
      }
    }
  }

  override fun onNewIntent(intent: Intent) {
    super.onNewIntent(intent)
    setIntent(intent)
    handleLaunchIntent(intent)
  }

  override fun onStart() {
    super.onStart()
    viewModel.onActivityStarted()
  }

  override fun onResume() {
    super.onResume()
    viewModel.onActivityResumed(this)
  }

  override fun onStop() {
    viewModel.onActivityStopped()
    super.onStop()
  }

  /** Requests the highest refresh rate supported at the current display resolution (e.g. 120Hz on ColorOS). */
  private fun requestHighestRefreshRate() {
    runCatching {
      val currentDisplay = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
        display
      } else {
        @Suppress("DEPRECATION")
        windowManager.defaultDisplay
      } ?: return

      val activeMode = currentDisplay.mode
      val bestMode = currentDisplay.supportedModes
        .filter { it.physicalWidth == activeMode.physicalWidth && it.physicalHeight == activeMode.physicalHeight }
        .maxByOrNull { it.refreshRate }
        ?: return

      val attrs: WindowManager.LayoutParams = window.attributes
      if (attrs.preferredDisplayModeId != bestMode.modeId) {
        attrs.preferredDisplayModeId = bestMode.modeId
        window.attributes = attrs
      }
    }
  }

  private fun handleLaunchIntent(intent: Intent?) {
    if (intent == null) return
    when (intent.action) {
      ACTION_QUICK_SEARCH -> {
        viewModel.openQuickSearch()
        intent.action = Intent.ACTION_MAIN
        return
      }
      ACTION_OPEN_CHAT_IMPORT -> {
        viewModel.openChatImport(this)
        intent.action = Intent.ACTION_MAIN
        return
      }
      ACTION_OPEN_PLAZA -> {
        viewModel.openGitHubRepos()
        intent.action = Intent.ACTION_MAIN
        return
      }
    }
    handleShareIntent(intent)
  }

  private fun handleShareIntent(intent: Intent?) {
    if (intent == null) return
    val uris = LinkedHashSet<Uri>()
    when (intent.action) {
      Intent.ACTION_SEND -> {
        val uri = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
          intent.getParcelableExtra(Intent.EXTRA_STREAM, Uri::class.java)
        } else {
          @Suppress("DEPRECATION")
          intent.getParcelableExtra(Intent.EXTRA_STREAM)
        }
        if (uri != null) uris += uri
        collectClipDataUris(intent, uris)
      }
      Intent.ACTION_SEND_MULTIPLE -> {
        val list = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
          intent.getParcelableArrayListExtra(Intent.EXTRA_STREAM, Uri::class.java)
        } else {
          @Suppress("DEPRECATION")
          intent.getParcelableArrayListExtra(Intent.EXTRA_STREAM)
        }
        if (list != null) uris += list
        collectClipDataUris(intent, uris)
      }
    }
    if (uris.isNotEmpty()) {
      val callerPkg = runCatching { referrer?.host }.getOrNull()
      val source = ChatAppMediaImporter.sourceFromReferrerPackage(callerPkg)
      viewModel.importFromExternalShare(uris.toList(), source)
      // Clear action so configuration changes don't re-import
      intent.action = Intent.ACTION_MAIN
    }
  }

  private fun collectClipDataUris(intent: Intent, out: MutableSet<Uri>) {
    val clip = intent.clipData ?: return
    for (i in 0 until clip.itemCount) {
      clip.getItemAt(i)?.uri?.let { out += it }
    }
  }

  companion object {
    const val ACTION_QUICK_SEARCH = "com.example.memevault.action.QUICK_SEARCH"
    const val ACTION_OPEN_CHAT_IMPORT = "com.example.memevault.action.OPEN_CHAT_IMPORT"
    const val ACTION_OPEN_PLAZA = "com.example.memevault.action.OPEN_PLAZA"
  }
}
