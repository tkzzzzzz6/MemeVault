package com.example.memevault

import android.annotation.SuppressLint
import android.app.PendingIntent
import android.content.Intent
import android.os.Build
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService

/**
 * Android Quick Settings Tile ("MemeVault 搜图") allowing 1-tap launch straight into the
 * focused search box while chatting in WeChat / QQ / Telegram.
 */
class MemeVaultTileService : TileService() {

  override fun onStartListening() {
    super.onStartListening()
    val tile = qsTile ?: return
    tile.state = Tile.STATE_INACTIVE
    tile.label = getString(R.string.qs_tile_label)
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
      tile.subtitle = getString(R.string.qs_tile_subtitle)
    }
    tile.updateTile()
  }

  override fun onClick() {
    super.onClick()
    val launchIntent = Intent(this, MainActivity::class.java).apply {
      action = MainActivity.ACTION_QUICK_SEARCH
      addFlags(
        Intent.FLAG_ACTIVITY_NEW_TASK or
          Intent.FLAG_ACTIVITY_CLEAR_TOP or
          Intent.FLAG_ACTIVITY_SINGLE_TOP
      )
    }
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
      val pendingIntent = PendingIntent.getActivity(
        this,
        REQUEST_CODE_TILE_LAUNCH,
        launchIntent,
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
      )
      startActivityAndCollapse(pendingIntent)
    } else {
      startLegacyActivityAndCollapse(launchIntent)
    }
  }

  @Suppress("DEPRECATION")
  @SuppressLint("StartActivityAndCollapseDeprecated")
  private fun startLegacyActivityAndCollapse(intent: Intent) {
    startActivityAndCollapse(intent)
  }

  companion object {
    private const val REQUEST_CODE_TILE_LAUNCH = 1001
  }
}
