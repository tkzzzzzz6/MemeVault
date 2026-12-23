<div align="center">
  <img src="docs/branding/app_icon_1024.png" alt="MemeVault Icon" width="96" style="border-radius: 24px;" />
  <h1>MemeVault</h1>
  <p><strong>本地离线中文 OCR · 拼音首字母秒搜 · 一步直发微信/QQ/Telegram · Shizuku 私有缓存直扫</strong></p>
  <p>基于 Jetpack Compose + Material 3 Expressive 打造的 120Hz 现代 Android 表情包宝库</p>

  <p>
    <a href="https://github.com/tkzzzzzz6/MemeVault/actions/workflows/ci.yml">
      <img src="https://github.com/tkzzzzzz6/MemeVault/actions/workflows/ci.yml/badge.svg" alt="Android CI" />
    </a>
    <a href="https://github.com/tkzzzzzz6/MemeVault/releases/latest">
      <img src="https://img.shields.io/github/v/release/tkzzzzzz6/MemeVault?label=Release&color=2A5CE8" alt="Latest Release" />
    </a>
    <img src="https://img.shields.io/badge/Android-9.0%2B%20(API%2028%E2%80%9336)-3DDC84?logo=android&logoColor=white" alt="Android 9+" />
    <img src="https://img.shields.io/badge/Kotlin-2.3.20-7F52FF?logo=kotlin&logoColor=white" alt="Kotlin" />
  </p>

  <img src="docs/branding/mascot_chibi_transparent.png" alt="MemeVault Mascot 小鲸宝" width="160" />
</div>

---

## 实机截图

> 实机环境：OnePlus PKG110（Android 16 · ColorOS · 深色模式 · 120Hz）

<table align="center">
  <tr>
    <td align="center" width="25%">
      <img src="docs/screenshots/01_home.webp" alt="主界面瀑布流与拼音秒搜" width="210" />
    </td>
    <td align="center" width="25%">
      <img src="docs/screenshots/02_viewer.webp" alt="大图无边框预览与原生图标一键直发" width="210" />
    </td>
    <td align="center" width="25%">
      <img src="docs/screenshots/03_import.webp" alt="全渠道导入与 Shizuku 深度缓存" width="210" />
    </td>
    <td align="center" width="25%">
      <img src="docs/screenshots/04_github.webp" alt="GitHub 真实开源动漫表情仓库" width="210" />
    </td>
  </tr>
  <tr>
    <td align="center"><strong>主界面与拼音秒搜</strong><br /><sub>M3 Expressive 无边框瀑布流</sub></td>
    <td align="center"><strong>大图一键直发</strong><br /><sub>20+ 聊天软件原生图标高频排序</sub></td>
    <td align="center"><strong>全渠道表情导入</strong><br /><sub>Shizuku 缓存 · SAF .dat · .zip</sub></td>
    <td align="center"><strong>GitHub 动漫仓库</strong><br /><sub>内置开源贴纸包与自定义绑定</sub></td>
  </tr>
</table>

---

## 核心功能

- **零描边 Material 3 Expressive 现代界面 + 120Hz 流畅动效**
  - 动态取色（Android 12+ 跟随壁纸 + 4 套精选色板）、全应用无灰边色调分层、设置页分段胶囊卡片。
  - 常驻画廊底层 + 弹簧浮层转场、全绘制期（0 重组）双击缩放与下拉透视关闭、Android 14–16 原生预测性返回（Predictive Back）及自动锁定 120Hz 高刷模式。
- **全本地离线中文 OCR 与拼音秒搜**
  - 内置 ML Kit 中文文字识别 + Pinyin4j 索引，支持中文台词、全拼、拼音首字母、角色标签多词组合查询，**零联网上传隐私**。
- **20+ 聊天与社交软件一步直发**
  - 支持直接拉起 **微信（`ShareImgUI`）、QQ（`JumpActivity`）、TIM、企业微信、钉钉、飞书、Telegram、Discord、KOOK、WhatsApp、LINE、小红书、微博、B站、X、LocalSend、ColorOS 中转站**。
  - 大图页原生应用图标横滑栏按使用频率自动排序（**仅在退出当前图片后重排**，连续转发不跳位误触）。
  - 支持长按表情直接拖入系统自由浮窗/分屏聊天框；默认保留原格式（静态 WebP 自动转无损 PNG 兼容微信/QQ），也提供可选的**真·单帧 GIF89a 编码器**方便微信存自定义表情。
- **全渠道多应用表情导入**
  - **Shizuku 深度缓存直扫（参照 OhMyMeme 架构）**：授权 Shizuku 后可直接扫描 **QQ（`QQ_Favorite` / `chatpic` / `.emotionsm` / `diskcache` / `nt_qq`）、TIM、微信（`MicroMsg/*/emoji` / `image2` / `WeiXin`）、Telegram、WhatsApp 贴纸与 Discord 缓存**，提供**实时缩略图网格预览**与目录筛选。
  - **聊天相册智能扫描**：按微信/QQ/Telegram/飞书/B站/小红书等目录分组扫描，内置「仅表情包尺寸」过滤手机长截图与高像素相机照。
  - **无后缀缓存 & 微信 `.dat` 解码 & `.zip` 压缩包直导**：通过文件头魔数探测与单字节 XOR 自动还原，支持直接导入电脑端 QQ NT `personal-emoji` 或微信 `CustomEmotion` 导出的目录与压缩包。
  - **系统分享直收 & 剪贴板一键粘贴**：在任意聊天软件点「分享 → 存进 MemeVault」自动识别来源软件打标签并建合集。
- **感知哈希（pHash）相似表情去重**
  - 本地 64-bit pHash + 可调汉明距离阈值聚类，自动按分辨率排序并一键勾选低清副本，永不自动误删。
- **开源表情包广场（AstrBot 同款 GitHub 索引商店）**
  - 客户端动态拉取 [`registry/packs.json`](registry/packs.json)（内置 jsDelivr CDN → GitHub Raw 自动回退与离线缓存），提供封面缩略图预览、分类标签筛选、搜索与最高 **25 MB** 单图分级下载（≤ 20 MB 走 jsDelivr 加速，20~25 MB 自动走直连 Raw）。
  - 欢迎社区通过 [**Issue 表单投稿表情包**](https://github.com/tkzzzzzz6/MemeVault/issues/new?template=submit_meme_pack.yml) 或直接向 `registry/packs.json` 提 PR（详见 [收录规范](registry/README.md)），PR 自动运行校验脚本并生成抽样缩略图预览。

---

## 本地构建与签名

### 环境要求
- JDK 21
- Android SDK 36（`minSdk = 28`, `targetSdk = 36`）

### 编译命令
```bash
# 运行单元测试
./gradlew testDebugUnitTest

# 构建 Debug APK
./gradlew assembleDebug

# 构建 R8 压缩优化 Release APK（无正式密钥时自动回退 debug 签名）
./gradlew assembleRelease
```

### 配置正式 Release 签名（本地 / GitHub Actions）
在项目根目录创建 `keystore.properties`（已被 `.gitignore` 隔离，**切勿提交**）：
```properties
storeFile=keystore/memevault-release.jks
storePassword=YOUR_STORE_PASSWORD
keyAlias=memevault
keyPassword=YOUR_KEY_PASSWORD
```

或在 GitHub 仓库 **Settings → Secrets and variables → Actions** 中配置以下 4 个加密 Secret 后，推送 `v*.*.*` 标签即可自动编译签名 APK 并发布 GitHub Release：

| Secret 名称 | 说明 |
| :--- | :--- |
| `KEYSTORE_BASE64` | 正式 `.jks` 签名文件的 Base64 编码字符串 |
| `KEYSTORE_PASSWORD` | Keystore 密码 |
| `KEY_ALIAS` | 密钥别名 |
| `KEY_PASSWORD` | 密钥密码 |

---

## 致谢与内置开源表情仓库署名
- Shizuku 私有缓存直扫架构参考自 [OhMyMeme/OhMyMeme-Android](https://github.com/OhMyMeme/OhMyMeme-Android) 与 [RikkaApps/Shizuku](https://github.com/RikkaApps/Shizuku)。
- 预置离线测试表情包均来源于真实开源 GitHub 仓库（详见 [`app/src/main/assets/github_memes/manifest.json`](app/src/main/assets/github_memes/manifest.json)）：
  - `aliccc1315/dafeiyu-stickers` (MIT)
  - `AstrBotDevs/astrbot-seio-stickers`
  - `arccat-114/gpt-dragon-girl-stickers`
  - `walinejs/emojis` (`hoyoverse-hi3`)
  - `NooAcc/astrbot-meme-IzumiHiyori` (CC-BY-NC-SA-4.0)

## License

[MIT License](LICENSE)
