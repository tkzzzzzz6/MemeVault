package com.example.memevault.data

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray
import org.json.JSONObject

class MemePreferences(context: Context) {
  private val prefs = context.applicationContext.getSharedPreferences("memevault_prefs", Context.MODE_PRIVATE)

  private val _settings = MutableStateFlow(loadSettings())
  val settings: StateFlow<AppSettings> = _settings.asStateFlow()

  private val _customRepos = MutableStateFlow(loadCustomRepos())
  val customRepos: StateFlow<List<BoundGitHubRepo>> = _customRepos.asStateFlow()

  private val _shareUsage = MutableStateFlow(loadShareUsage())
  val shareUsage: StateFlow<Map<DirectShareTarget, ShareTargetUsage>> = _shareUsage.asStateFlow()

  private val _importedRemoteMap = MutableStateFlow(loadImportedRemoteMap())
  val importedRemoteMap: StateFlow<Map<String, String>> = _importedRemoteMap.asStateFlow()

  private val _seenPlazaPackIds = MutableStateFlow(loadSeenPlazaPackIds())
  val seenPlazaPackIds: StateFlow<Set<String>> = _seenPlazaPackIds.asStateFlow()

  private val _seenPlazaInitialized = MutableStateFlow(prefs.getBoolean(KEY_SEEN_PLAZA_INIT, false))
  val seenPlazaInitialized: StateFlow<Boolean> = _seenPlazaInitialized.asStateFlow()

  private fun loadSettings(): AppSettings {
    val migrated = prefs.getBoolean(KEY_V3_M3_MIGRATED, false)
    val theme = if (!migrated) {
      prefs.edit()
        .putString(KEY_THEME, ThemeMode.SYSTEM.name)
        .putString(KEY_PALETTE_SEED, M3PaletteSeed.DYNAMIC.name)
        .putString(KEY_GRID_CONTENT_MODE, GridContentMode.CONTAIN.name)
        .putBoolean(KEY_V3_M3_MIGRATED, true)
        .apply()
      ThemeMode.SYSTEM
    } else {
      val themeName = prefs.getString(KEY_THEME, ThemeMode.SYSTEM.name) ?: ThemeMode.SYSTEM.name
      ThemeMode.entries.firstOrNull { it.name == themeName } ?: ThemeMode.SYSTEM
    }
    val seedName = prefs.getString(KEY_PALETTE_SEED, M3PaletteSeed.DYNAMIC.name) ?: M3PaletteSeed.DYNAMIC.name
    val seed = M3PaletteSeed.entries.firstOrNull { it.name == seedName } ?: M3PaletteSeed.DYNAMIC

    val gridModeName = prefs.getString(KEY_GRID_CONTENT_MODE, GridContentMode.CONTAIN.name) ?: GridContentMode.CONTAIN.name
    val gridMode = GridContentMode.entries.firstOrNull { it.name == gridModeName } ?: GridContentMode.CONTAIN

    val targetName = prefs.getString(KEY_DEFAULT_SHARE_TARGET, DirectShareTarget.WECHAT.name)
      ?: DirectShareTarget.WECHAT.name
    val defaultTarget = DirectShareTarget.entries.firstOrNull { it.name == targetName }
      ?: DirectShareTarget.WECHAT

    return AppSettings(
      themeMode = theme,
      paletteSeed = seed,
      gridContentMode = gridMode,
      defaultShareTarget = defaultTarget,
      tapForDirectSend = prefs.getBoolean(KEY_TAP_DIRECT_SEND, false),
      longPressDragToChat = prefs.getBoolean(KEY_LONG_PRESS_DRAG, false),
      convertStaticToRealGif = prefs.getBoolean(KEY_CONVERT_STATIC_GIF, false),
      animateGridGifs = prefs.getBoolean(KEY_ANIMATE_GIFS, true),
      similarityThreshold = prefs.getInt(KEY_SIM_THRESHOLD, 8).coerceIn(0, 16),
      autoCheckUpdates = prefs.getBoolean(KEY_AUTO_CHECK_UPDATES, true),
      autoBackgroundIndexing = prefs.getBoolean(KEY_AUTO_BG_INDEXING, true)
    )
  }

  fun update(transform: (AppSettings) -> AppSettings) {
    val next = transform(_settings.value)
    prefs.edit()
      .putString(KEY_THEME, next.themeMode.name)
      .putString(KEY_PALETTE_SEED, next.paletteSeed.name)
      .putString(KEY_GRID_CONTENT_MODE, next.gridContentMode.name)
      .putString(KEY_DEFAULT_SHARE_TARGET, next.defaultShareTarget.name)
      .putBoolean(KEY_TAP_DIRECT_SEND, next.tapForDirectSend)
      .putBoolean(KEY_LONG_PRESS_DRAG, next.longPressDragToChat)
      .putBoolean(KEY_CONVERT_STATIC_GIF, next.convertStaticToRealGif)
      .putBoolean(KEY_ANIMATE_GIFS, next.animateGridGifs)
      .putInt(KEY_SIM_THRESHOLD, next.similarityThreshold)
      .putBoolean(KEY_AUTO_CHECK_UPDATES, next.autoCheckUpdates)
      .putBoolean(KEY_AUTO_BG_INDEXING, next.autoBackgroundIndexing)
      .apply()
    _settings.value = next
  }

  private fun loadCustomRepos(): List<BoundGitHubRepo> {
    val raw = prefs.getString(KEY_CUSTOM_GITHUB_REPOS, null) ?: return emptyList()
    return runCatching {
      val arr = JSONArray(raw)
      buildList {
        for (i in 0 until arr.length()) {
          val obj = arr.getJSONObject(i)
          add(
            BoundGitHubRepo(
              id = obj.getString("id"),
              owner = obj.getString("owner"),
              repo = obj.getString("repo"),
              branch = obj.optString("branch", "main"),
              subpath = obj.optString("subpath", ""),
              title = obj.optString("title", "${obj.getString("owner")}/${obj.getString("repo")}"),
              emoji = obj.optString("emoji", "📦"),
              styleTag = obj.optString("styleTag", "自定义绑定 GitHub 仓库"),
              license = obj.optString("license", "以原仓库协议为准"),
              bundledCount = 0,
              isCustom = true
            )
          )
        }
      }
    }.getOrDefault(emptyList())
  }

  fun addCustomRepo(repo: BoundGitHubRepo) {
    val current = _customRepos.value.filterNot {
      it.owner.equals(repo.owner, ignoreCase = true) &&
        it.repo.equals(repo.repo, ignoreCase = true) &&
        it.subpath.equals(repo.subpath, ignoreCase = true)
    }
    val next = current + repo.copy(isCustom = true)
    saveCustomRepos(next)
  }

  fun removeCustomRepo(repoId: String) {
    val next = _customRepos.value.filterNot { it.id == repoId }
    saveCustomRepos(next)
  }

  private fun saveCustomRepos(list: List<BoundGitHubRepo>) {
    val arr = JSONArray()
    list.forEach { r ->
      arr.put(
        JSONObject().apply {
          put("id", r.id)
          put("owner", r.owner)
          put("repo", r.repo)
          put("branch", r.branch)
          put("subpath", r.subpath)
          put("title", r.title)
          put("emoji", r.emoji)
          put("styleTag", r.styleTag)
          put("license", r.license)
        }
      )
    }
    prefs.edit().putString(KEY_CUSTOM_GITHUB_REPOS, arr.toString()).apply()
    _customRepos.value = list
  }

  fun recordShareTargetUse(target: DirectShareTarget) {
    recordShareTargetUses(listOf(target))
  }

  fun recordShareTargetUses(targets: Collection<DirectShareTarget>) {
    val valid = targets.filter { it != DirectShareTarget.SYSTEM_CHOOSER }
    if (valid.isEmpty()) return
    val current = _shareUsage.value.toMutableMap()
    val now = System.currentTimeMillis()
    valid.forEachIndexed { idx, target ->
      val prev = current[target] ?: ShareTargetUsage()
      current[target] = ShareTargetUsage(
        count = prev.count + 1,
        lastUsedAt = now + idx
      )
    }
    saveShareUsage(current)
    _shareUsage.value = current
  }

  fun mergeShareUsage(incoming: Map<DirectShareTarget, ShareTargetUsage>) {
    if (incoming.isEmpty()) return
    val current = _shareUsage.value.toMutableMap()
    incoming.forEach { (target, stats) ->
      if (target == DirectShareTarget.SYSTEM_CHOOSER) return@forEach
      val prev = current[target] ?: ShareTargetUsage()
      current[target] = ShareTargetUsage(
        count = maxOf(prev.count, stats.count),
        lastUsedAt = maxOf(prev.lastUsedAt, stats.lastUsedAt)
      )
    }
    saveShareUsage(current)
    _shareUsage.value = current
  }

  private fun loadShareUsage(): Map<DirectShareTarget, ShareTargetUsage> {
    val raw = prefs.getString(KEY_SHARE_TARGET_USAGE, null) ?: return emptyMap()
    return runCatching {
      val root = JSONObject(raw)
      buildMap {
        val keys = root.keys()
        while (keys.hasNext()) {
          val name = keys.next()
          val target = DirectShareTarget.entries.firstOrNull { it.name == name } ?: continue
          val obj = root.optJSONObject(name) ?: continue
          put(
            target,
            ShareTargetUsage(
              count = obj.optInt("count", 0),
              lastUsedAt = obj.optLong("lastUsedAt", 0L)
            )
          )
        }
      }
    }.getOrDefault(emptyMap())
  }

  private fun saveShareUsage(map: Map<DirectShareTarget, ShareTargetUsage>) {
    val root = JSONObject()
    map.forEach { (target, stats) ->
      root.put(
        target.name,
        JSONObject().apply {
          put("count", stats.count)
          put("lastUsedAt", stats.lastUsedAt)
        }
      )
    }
    prefs.edit().putString(KEY_SHARE_TARGET_USAGE, root.toString()).apply()
  }

  fun getCachedRegistryJson(): String? = prefs.getString(KEY_CACHED_REGISTRY_JSON, null)

  fun getCachedRegistryUpdatedAt(): Long = prefs.getLong(KEY_CACHED_REGISTRY_TIME, 0L)

  fun saveCachedRegistry(rawJson: String, updatedAt: Long = System.currentTimeMillis()) {
    prefs.edit()
      .putString(KEY_CACHED_REGISTRY_JSON, rawJson)
      .putLong(KEY_CACHED_REGISTRY_TIME, updatedAt)
      .apply()
  }

  fun recordImportedRemotes(entries: Map<String, String>) {
    if (entries.isEmpty()) return
    val merged = _importedRemoteMap.value.toMutableMap()
    merged.putAll(entries)
    val root = JSONObject()
    merged.forEach { (k, sha) -> root.put(k, sha) }
    prefs.edit().putString(KEY_IMPORTED_REMOTE_MAP, root.toString()).apply()
    _importedRemoteMap.value = merged
  }

  private fun loadImportedRemoteMap(): Map<String, String> {
    val raw = prefs.getString(KEY_IMPORTED_REMOTE_MAP, null) ?: return emptyMap()
    return runCatching {
      val root = JSONObject(raw)
      buildMap {
        val keys = root.keys()
        while (keys.hasNext()) {
          val k = keys.next()
          val v = root.optString(k)
          if (k.isNotBlank() && v.isNotBlank()) put(k, v)
        }
      }
    }.getOrDefault(emptyMap())
  }

  fun getLastUpdateCheckAt(): Long = prefs.getLong(KEY_UPDATE_LAST_CHECK_AT, 0L)

  fun setLastUpdateCheckAt(timestampMs: Long) {
    prefs.edit().putLong(KEY_UPDATE_LAST_CHECK_AT, timestampMs).apply()
  }

  fun getUpdateReleaseEtag(): String? = prefs.getString(KEY_UPDATE_ETAG, null)

  fun getCachedLatestReleaseJson(): String? = prefs.getString(KEY_UPDATE_CACHED_JSON, null)

  fun saveCachedLatestRelease(etag: String?, rawJson: String?) {
    prefs.edit().apply {
      if (!etag.isNullOrBlank()) putString(KEY_UPDATE_ETAG, etag)
      if (!rawJson.isNullOrBlank()) putString(KEY_UPDATE_CACHED_JSON, rawJson)
    }.apply()
  }

  fun getIgnoredUpdateTag(): String? = prefs.getString(KEY_UPDATE_IGNORED_TAG, null)

  fun setIgnoredUpdateTag(tag: String?) {
    prefs.edit().apply {
      if (tag.isNullOrBlank()) remove(KEY_UPDATE_IGNORED_TAG) else putString(KEY_UPDATE_IGNORED_TAG, tag)
    }.apply()
  }

  fun getSnoozedUpdateTag(): String? = prefs.getString(KEY_UPDATE_SNOOZED_TAG, null)

  fun getSnoozedUpdateUntilMs(): Long = prefs.getLong(KEY_UPDATE_SNOOZED_UNTIL, 0L)

  fun setSnoozedUpdate(tag: String?, untilMs: Long) {
    prefs.edit().apply {
      if (tag.isNullOrBlank() || untilMs <= 0L) {
        remove(KEY_UPDATE_SNOOZED_TAG)
        remove(KEY_UPDATE_SNOOZED_UNTIL)
      } else {
        putString(KEY_UPDATE_SNOOZED_TAG, tag)
        putLong(KEY_UPDATE_SNOOZED_UNTIL, untilMs)
      }
    }.apply()
  }

  fun seedSeenPlazaPacksIfNeeded(packIds: Collection<String>) {
    if (_seenPlazaInitialized.value || packIds.isEmpty()) return
    val clean = packIds.map { it.trim() }.filter { it.isNotEmpty() }.toSet()
    if (clean.isEmpty()) return
    prefs.edit()
      .putStringSet(KEY_SEEN_PLAZA_PACK_IDS, clean)
      .putBoolean(KEY_SEEN_PLAZA_INIT, true)
      .apply()
    _seenPlazaPackIds.value = clean
    _seenPlazaInitialized.value = true
  }

  fun markPlazaPacksSeen(packIds: Collection<String>) {
    val merged = (_seenPlazaPackIds.value + packIds.map { it.trim() }.filter { it.isNotEmpty() }).toSet()
    prefs.edit()
      .putStringSet(KEY_SEEN_PLAZA_PACK_IDS, merged)
      .putBoolean(KEY_SEEN_PLAZA_INIT, true)
      .apply()
    _seenPlazaPackIds.value = merged
    _seenPlazaInitialized.value = true
  }

  fun getSemanticModelChannel(): SemanticModelChannel {
    val raw = prefs.getString(KEY_SEMANTIC_CHANNEL, SemanticModelChannel.HF_MIRROR.name)
    return SemanticModelChannel.entries.firstOrNull { it.name == raw } ?: SemanticModelChannel.HF_MIRROR
  }

  fun setSemanticModelChannel(channel: SemanticModelChannel) {
    prefs.edit().putString(KEY_SEMANTIC_CHANNEL, channel.name).apply()
  }

  private fun loadSeenPlazaPackIds(): Set<String> =
    prefs.getStringSet(KEY_SEEN_PLAZA_PACK_IDS, emptySet())?.toSet().orEmpty()

  companion object {
    private const val KEY_THEME = "theme_mode"
    private const val KEY_PALETTE_SEED = "palette_seed"
    private const val KEY_GRID_CONTENT_MODE = "grid_content_mode"
    private const val KEY_V3_M3_MIGRATED = "v3_m3_expressive_migrated"
    private const val KEY_DEFAULT_SHARE_TARGET = "default_share_target"
    private const val KEY_TAP_DIRECT_SEND = "tap_for_direct_send"
    private const val KEY_LONG_PRESS_DRAG = "long_press_drag_to_chat"
    private const val KEY_CONVERT_STATIC_GIF = "convert_static_to_real_gif"
    private const val KEY_ANIMATE_GIFS = "animate_grid_gifs"
    private const val KEY_SIM_THRESHOLD = "similarity_threshold"
    private const val KEY_CUSTOM_GITHUB_REPOS = "custom_github_repos"
    private const val KEY_SHARE_TARGET_USAGE = "share_target_usage_v1"
    private const val KEY_CACHED_REGISTRY_JSON = "cached_meme_registry_json_v1"
    private const val KEY_CACHED_REGISTRY_TIME = "cached_meme_registry_time_v1"
    private const val KEY_IMPORTED_REMOTE_MAP = "imported_remote_sha_map_v1"
    private const val KEY_AUTO_CHECK_UPDATES = "auto_check_updates_v1"
    private const val KEY_AUTO_BG_INDEXING = "auto_background_indexing_v1"
    private const val KEY_UPDATE_LAST_CHECK_AT = "update_last_check_at_v1"
    private const val KEY_UPDATE_ETAG = "update_release_etag_v1"
    private const val KEY_UPDATE_CACHED_JSON = "update_cached_release_json_v1"
    private const val KEY_UPDATE_IGNORED_TAG = "update_ignored_tag_v1"
    private const val KEY_UPDATE_SNOOZED_TAG = "update_snoozed_tag_v1"
    private const val KEY_UPDATE_SNOOZED_UNTIL = "update_snoozed_until_v1"
    private const val KEY_SEEN_PLAZA_PACK_IDS = "seen_plaza_pack_ids_v1"
    private const val KEY_SEEN_PLAZA_INIT = "seen_plaza_pack_ids_init_v1"
    private const val KEY_SEMANTIC_CHANNEL = "semantic_model_channel_v1"
  }
}
