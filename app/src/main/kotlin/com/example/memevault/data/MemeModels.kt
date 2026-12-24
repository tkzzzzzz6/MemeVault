package com.example.memevault.data

enum class OcrStatus(val value: Int) {
  PENDING(0),
  DONE(1),
  EMPTY(2),
  FAILED(3);

  companion object {
    fun fromInt(v: Int): OcrStatus = entries.firstOrNull { it.value == v } ?: PENDING
  }
}

enum class SortMode(val label: String) {
  RECENT_ADDED("最新入库"),
  MOST_USED("最常使用"),
  RECENT_USED("最近发送"),
  NAME_ASC("名称排序")
}

enum class ThemeMode(val label: String) {
  SYSTEM("跟随系统"),
  LIGHT("浅色"),
  DARK("深色")
}

enum class M3PaletteSeed(val label: String, val previewHex: Long) {
  DYNAMIC("跟随壁纸", 0xFF3D6649),
  SAGE("鼠尾草绿", 0xFF3D6649),
  INDIGO("暮光靛蓝", 0xFF475896),
  TERRACOTTA("暖陶橘", 0xFF964932),
  ROSE("柔雾樱", 0xFF8A4660)
}

enum class GridContentMode(val label: String) {
  CONTAIN("完整留白"),
  CROP("满铺裁切")
}

enum class DirectShareTarget(
  val label: String,
  val packageName: String,
  val activityClass: String = "",
  val altPackages: List<String> = emptyList()
) {
  WECHAT("微信", "com.tencent.mm", "com.tencent.mm.ui.tools.ShareImgUI"),
  QQ("QQ", "com.tencent.mobileqq", "com.tencent.mobileqq.activity.JumpActivity"),
  TIM("TIM", "com.tencent.tim", "com.tencent.mobileqq.activity.JumpActivity"),
  WEWORK("企业微信", "com.tencent.wework", "com.tencent.wework.launch.AppSchemeLaunchActivity"),
  DINGTALK("钉钉", "com.alibaba.android.rimet", "com.alibaba.android.rimet.biz.BokuiActivity"),
  FEISHU("飞书", "com.ss.android.lark"),
  TELEGRAM(
    "Telegram",
    "org.telegram.messenger",
    "org.telegram.ui.LaunchActivity",
    altPackages = listOf("org.telegram.messenger.web")
  ),
  DISCORD("Discord", "com.discord", "com.discord.share.ShareActivity"),
  KOOK("KOOK", "cn.kaiheila"),
  WHATSAPP("WhatsApp", "com.whatsapp"),
  LINE("LINE", "jp.naver.line.android"),
  SLACK("Slack", "com.Slack"),
  XIAOHONGSHU("小红书", "com.xingin.xhs"),
  WEIBO("微博", "com.sina.weibo", "com.sina.weibo.composerinde.ComposerDispatchActivity"),
  BILIBILI("B站", "tv.danmaku.bili"),
  X_TWITTER("X", "com.twitter.android"),
  INSTAGRAM("Instagram", "com.instagram.android"),
  REDDIT("Reddit", "com.reddit.frontpage"),
  LOCALSEND("LocalSend", "org.localsend.localsend_app"),
  COLOROS_DOCK(
    "中转站",
    "com.coloros.smartsidebar",
    "com.oplus.smartsidebar.panelview.transferdock.view.TransferDockReceiveActivity"
  ),
  SYSTEM_CHOOSER("系统分享", "", "")
}

data class ShareTargetUsage(
  val count: Int = 0,
  val lastUsedAt: Long = 0L
)

enum class ChatImportSource(
  val label: String,
  val shareTarget: DirectShareTarget?,
  val emoji: String
) {
  WECHAT("微信", DirectShareTarget.WECHAT, "💬"),
  QQ("QQ", DirectShareTarget.QQ, "🐧"),
  TIM("TIM", DirectShareTarget.TIM, "💼"),
  TELEGRAM("Telegram", DirectShareTarget.TELEGRAM, "✈️"),
  DISCORD("Discord", DirectShareTarget.DISCORD, "🎮"),
  WHATSAPP("WhatsApp", DirectShareTarget.WHATSAPP, "📱"),
  FEISHU("飞书", DirectShareTarget.FEISHU, "🪶"),
  WEWORK("企业微信", DirectShareTarget.WEWORK, "🏢"),
  DINGTALK("钉钉", DirectShareTarget.DINGTALK, "🔔"),
  LINE("LINE", DirectShareTarget.LINE, "💚"),
  KOOK("KOOK", DirectShareTarget.KOOK, "🎧"),
  BILIBILI("B站", DirectShareTarget.BILIBILI, "📺"),
  XIAOHONGSHU("小红书", DirectShareTarget.XIAOHONGSHU, "📕"),
  WEIBO("微博", DirectShareTarget.WEIBO, "🔥"),
  X_TWITTER("X", DirectShareTarget.X_TWITTER, "✖️"),
  PIXIV("Pixiv", null, "🎨"),
  STICKERS("贴纸与下载", null, "✨"),
  OTHER_CHAT("其他应用", null, "📥");

  val collectionName: String get() = "来自 $label"
}

enum class MediaAccessLevel {
  NONE,
  PARTIAL,
  FULL
}

data class ChatMediaCandidate(
  val mediaId: Long,
  val uriString: String,
  val displayName: String,
  val mimeType: String,
  val width: Int,
  val height: Int,
  val fileSize: Long,
  val dateModifiedSec: Long,
  val source: ChatImportSource,
  val folderLabel: String,
  val isLikelyMeme: Boolean
) {
  val isAnimatedFormat: Boolean
    get() = mimeType.equals("image/gif", ignoreCase = true) ||
      displayName.endsWith(".gif", ignoreCase = true)
}

enum class ShizukuState {
  NOT_INSTALLED,
  NOT_RUNNING,
  NEEDS_PERMISSION,
  READY
}

data class ShizukuCacheEntry(
  val path: String,
  val size: Long,
  val modifiedSec: Long,
  val root: String,
  val source: ChatImportSource,
  val categoryLabel: String,
  val folderLabel: String
) {
  val fileName: String get() = path.substringAfterLast('/')
}

sealed interface FilterMode {
  data object All : FilterMode
  data object Favorites : FilterMode
  data object Recent : FilterMode
  data object Animated : FilterMode
  data object Ungrouped : FilterMode
  data class ByCollection(val collectionId: Long) : FilterMode
}

data class MemeItem(
  val id: Long,
  val fileName: String,
  val displayName: String,
  val mimeType: String,
  val isAnimated: Boolean,
  val width: Int,
  val height: Int,
  val fileSize: Long,
  val sha256: String,
  val pHash: Long,
  val ocrText: String,
  val pinyinFull: String,
  val pinyinInitials: String,
  val tags: String,
  val isFavorite: Boolean,
  val useCount: Int,
  val lastUsedAt: Long,
  val createdAt: Long,
  val ocrStatus: OcrStatus,
  val collectionIds: Set<Long> = emptySet()
) {
  /** Compact caption used for accessibility and sorting. */
  val cardTitle: String
    get() {
      if (displayName.isNotBlank()) return displayName
      val ocrLine = ocrText.lineSequence().map { it.trim() }.firstOrNull { it.isNotEmpty() }
      if (!ocrLine.isNullOrBlank()) return ocrLine.take(18)
      val tag = tags.split(',', '，', ' ').firstOrNull { it.isNotBlank() }
      if (!tag.isNullOrBlank()) return "#$tag"
      return fileName.substringBeforeLast('.')
    }

  val formatBadge: String
    get() = when {
      mimeType.equals("image/gif", ignoreCase = true) -> "GIF"
      mimeType.equals("image/webp", ignoreCase = true) && isAnimated -> "动图"
      else -> ""
    }

  /** Multi-term AND search across display name, OCR text, tags, full pinyin & pinyin initials. */
  fun matchesQuery(rawQuery: String): Boolean {
    val tokens = rawQuery.trim().lowercase().split(Regex("\\s+")).filter { it.isNotEmpty() }
    if (tokens.isEmpty()) return true
    val nameLower = displayName.lowercase()
    val ocrLower = ocrText.lowercase()
    val tagsLower = tags.lowercase()
    val fileLower = fileName.lowercase()
    return tokens.all { token ->
      nameLower.contains(token) ||
        ocrLower.contains(token) ||
        tagsLower.contains(token) ||
        pinyinFull.contains(token) ||
        pinyinInitials.contains(token) ||
        fileLower.contains(token)
    }
  }
}

data class MemeCollection(
  val id: Long,
  val name: String,
  val emoji: String,
  val createdAt: Long,
  val memeCount: Int = 0
)

data class BoundGitHubRepo(
  val id: String,
  val owner: String,
  val repo: String,
  val branch: String = "main",
  val subpath: String = "",
  val title: String,
  val emoji: String = "📦",
  val styleTag: String = "GitHub 表情包仓库",
  val license: String = "以原仓库协议为准",
  val bundledCount: Int = 0,
  val isCustom: Boolean = false,
  val description: String = "",
  val author: String = "",
  val tags: List<String> = emptyList(),
  val previewPaths: List<String> = emptyList(),
  val bundledPreviewAssets: List<String> = emptyList(),
  val approxCount: Int = 0,
  val isFeatured: Boolean = false,
  val isFromRegistry: Boolean = false
) {
  val repoSlug: String get() = "$owner/$repo"
  val htmlUrl: String
    get() = if (subpath.isBlank()) {
      "https://github.com/$owner/$repo"
    } else {
      "https://github.com/$owner/$repo/tree/$branch/$subpath"
    }
}

data class RegistrySyncState(
  val isLoading: Boolean = false,
  val sourceLabel: String = "本地预置",
  val lastUpdatedAt: Long = 0L,
  val errorMessage: String? = null
)

data class RemotePackSticker(
  val remoteKey: String,
  val fileName: String,
  val repoPath: String,
  val category: String,
  val sizeBytes: Long,
  val isAnimated: Boolean,
  val candidateUrls: List<String>,
  val bundledAssetPath: String? = null,
  val bundledDisplayName: String? = null,
  val bundledTags: String? = null
) {
  val cacheExt: String
    get() = fileName.substringAfterLast('.', "png").lowercase()
      .takeIf { it in setOf("png", "gif", "webp", "jpg", "jpeg") } ?: "png"
}

data class PackDetailState(
  val repoId: String = "",
  val isLoading: Boolean = false,
  val stickers: List<RemotePackSticker> = emptyList(),
  val sourceLabel: String = "",
  val errorMessage: String? = null
)

data class RepoSyncProgress(
  val isRunning: Boolean = false,
  val repoId: String = "",
  val repoTitle: String = "",
  val completed: Int = 0,
  val total: Int = 0
)

data class SimilarGroup(
  val id: Int,
  val memes: List<MemeItem>,
  val maxDistance: Int
)

data class ImportResult(
  val imported: Int,
  val duplicates: Int,
  val failed: Int,
  val errorMessage: String? = null
)

data class OcrProgress(
  val isRunning: Boolean = false,
  val completed: Int = 0,
  val total: Int = 0
)

enum class IndexingPauseReason {
  NONE,
  USER_DISABLED,
  LOW_BATTERY
}

data class AppVersionInfo(
  val versionName: String = "1.0.0",
  val versionCode: Long = 10000L,
  val signingSha256: String = "",
  val isDebugBuild: Boolean = false
) {
  val displayVersion: String get() = "v${versionName.removePrefix("v")}"
}

data class AppReleaseInfo(
  val tagName: String,
  val versionName: String,
  val versionCode: Long = 0L,
  val title: String,
  val changelog: String,
  val apkName: String,
  val apkDownloadUrl: String,
  val apkSizeBytes: Long = 0L,
  val sha256Url: String? = null,
  val expectedSha256: String? = null,
  val htmlUrl: String,
  val publishedAt: String = "",
  val sourceLabel: String = "GitHub Releases"
)

enum class ReleaseNoteCategory(val badgeLabel: String, val sectionTitle: String) {
  ADDED("新增", "新增功能"),
  FIXED("修复", "问题修复"),
  IMPROVED("优化", "性能与优化"),
  OTHER("其他", "文档与其他")
}

data class ReleaseNoteItem(
  val scopeLabel: String?,
  val description: String
)

data class ReleaseNoteSection(
  val category: ReleaseNoteCategory,
  val items: List<ReleaseNoteItem>
)

enum class UpdateDownloadChannel(val label: String) {
  DIRECT("GitHub 直连"),
  MIRROR_GHPROXY("国内镜像加速")
}

enum class UpdatePhase {
  IDLE,
  CHECKING,
  UP_TO_DATE,
  UPDATE_AVAILABLE,
  DOWNLOADING,
  VERIFYING,
  READY_TO_INSTALL,
  NEEDS_INSTALL_PERMISSION,
  SIGNING_MISMATCH,
  ERROR
}

data class AppUpdateState(
  val currentVersion: AppVersionInfo = AppVersionInfo(),
  val phase: UpdatePhase = UpdatePhase.IDLE,
  val latestRelease: AppReleaseInfo? = null,
  val hasNewerRelease: Boolean = false,
  val downloadedApkPath: String? = null,
  val downloadedBytes: Long = 0L,
  val totalBytes: Long = 0L,
  val downloadChannel: UpdateDownloadChannel = UpdateDownloadChannel.DIRECT,
  val lastCheckedAt: Long = 0L,
  val statusDetail: String? = null,
  val errorMessage: String? = null,
  val showDialog: Boolean = false,
  val awaitingMeteredConfirm: Boolean = false
) {
  val progressFraction: Float
    get() = if (totalBytes > 0L) (downloadedBytes.toFloat() / totalBytes.toFloat()).coerceIn(0f, 1f) else 0f
}

data class BackupExportResult(
  val exportedMemes: Int,
  val exportedCollections: Int,
  val totalBytes: Long,
  val errorMessage: String? = null
)

data class BackupRestoreResult(
  val restoredMemes: Int,
  val mergedExisting: Int,
  val restoredCollections: Int,
  val failed: Int,
  val errorMessage: String? = null
)

data class BackupProgressState(
  val isRunning: Boolean = false,
  val isRestore: Boolean = false,
  val completed: Int = 0,
  val total: Int = 0
)

enum class SemanticModelChannel(val label: String, val baseUrl: String) {
  HF_MIRROR("HF 国内镜像加速", "https://hf-mirror.com"),
  HUGGINGFACE("HuggingFace 官方", "https://huggingface.co")
}

enum class SemanticModelPhase {
  NOT_INSTALLED,
  DOWNLOADING,
  VERIFYING,
  READY,
  ERROR
}

data class SemanticSearchState(
  val phase: SemanticModelPhase = SemanticModelPhase.NOT_INSTALLED,
  val channel: SemanticModelChannel = SemanticModelChannel.HF_MIRROR,
  val downloadedBytes: Long = 0L,
  val totalBytes: Long = 0L,
  val modelSizeBytes: Long = 0L,
  val indexedCount: Int = 0,
  val totalMemes: Int = 0,
  val isIndexing: Boolean = false,
  val indexCompleted: Int = 0,
  val indexTotal: Int = 0,
  val statusDetail: String? = null,
  val errorMessage: String? = null
) {
  val isReady: Boolean get() = phase == SemanticModelPhase.READY
  val downloadProgress: Float
    get() = if (totalBytes > 0L) (downloadedBytes.toFloat() / totalBytes.toFloat()).coerceIn(0f, 1f) else 0f
}

data class AppSettings(
  val themeMode: ThemeMode = ThemeMode.SYSTEM,
  val paletteSeed: M3PaletteSeed = M3PaletteSeed.DYNAMIC,
  val gridContentMode: GridContentMode = GridContentMode.CONTAIN,
  val defaultShareTarget: DirectShareTarget = DirectShareTarget.WECHAT,
  val tapForDirectSend: Boolean = false,
  val longPressDragToChat: Boolean = false,
  val convertStaticToRealGif: Boolean = false,
  val animateGridGifs: Boolean = true,
  val similarityThreshold: Int = 8,
  val autoCheckUpdates: Boolean = true,
  val autoBackgroundIndexing: Boolean = true
)
