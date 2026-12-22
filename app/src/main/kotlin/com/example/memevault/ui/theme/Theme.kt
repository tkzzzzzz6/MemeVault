package com.example.memevault.ui.theme

import android.os.Build
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.LocalContext
import com.example.memevault.data.M3PaletteSeed
import com.example.memevault.data.ThemeMode

@Composable
fun MemeVaultTheme(
  themeMode: ThemeMode = ThemeMode.SYSTEM,
  paletteSeed: M3PaletteSeed = M3PaletteSeed.DYNAMIC,
  content: @Composable () -> Unit
) {
  val isDark = when (themeMode) {
    ThemeMode.DARK -> true
    ThemeMode.LIGHT -> false
    ThemeMode.SYSTEM -> isSystemInDarkTheme()
  }

  val context = LocalContext.current
  val colorScheme = if (paletteSeed == M3PaletteSeed.DYNAMIC && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
    if (isDark) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)
  } else {
    staticColorSchemeFor(paletteSeed, isDark)
  }

  MaterialTheme(
    colorScheme = colorScheme,
    typography = Typography,
    content = content
  )
}
