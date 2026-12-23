# MemeVault 表情包广场索引（Registry）

MemeVault 采用类似 AstrBot 插件商店的**轻量化 GitHub 索引机制**：本仓库仅收录公开、合规的 GitHub 表情包仓库元数据（[`packs.json`](packs.json)），**不直接托管第三方表情原图**。

审核通过并合入 `registry/packs.json` 后，所有 MemeVault 客户端无需更新 APK，打开「表情包广场」即可直接浏览预览并一键拉取。

---

## 如何投稿你的表情包？

### 方式 1：填写 GitHub Issue 表单（推荐，无需懂 Git）
点击 [**提交表情包收录申请**](https://github.com/tkzzzzzz6/MemeVault/issues/new?template=submit_meme_pack.yml)，按模板填写你的公开 GitHub 仓库地址、简介、分类标签与版权/画师声明即可。

### 方式 2：直接向 `registry/packs.json` 提交 Pull Request
在 [`registry/packs.json`](packs.json) 的 `packs` 数组末尾追加一条 JSON 记录：

```json
{
  "id": "my-sticker-pack",
  "title": "你的表情包标题",
  "emoji": "🐱",
  "description": "一句话介绍这套表情包的风格和适用场景",
  "author": "画师或整理者署名",
  "owner": "github-username",
  "repo": "your-sticker-repo",
  "branch": "main",
  "subpath": "stickers",
  "tags": ["动漫角色", "动图"],
  "license": "MIT / CC-BY-NC-4.0 / 画师允许非商分发",
  "approxCount": 30,
  "previews": [
    "sample_1.png",
    "sample_2.gif"
  ],
  "safeForWork": true,
  "featured": false
}
```

提交 PR 后，GitHub Actions 会自动运行 [`scripts/validate_registry.py`](../scripts/validate_registry.py) 完成格式检查、体积分级审计并在 PR 下自动贴出抽样缩略图预览。

---

## 收录规范与图片体积分级策略

1. **版权与署名（必填）**
   - 必须如实填写 `author` 与 `license`（开源协议或画师允许非商分发说明）。
   - 严禁收录明确禁止转载的画师作品、盗版搬运的商业付费贴纸（如 LINE 付费贴纸直接扒包）或涉及侵权的内容。
   - 若您是版权方并希望撤下某条索引，请提交 [**版权异议 / 下架申请**](https://github.com/tkzzzzzz6/MemeVault/issues/new?template=takedown_request.yml)，我们会在核实后第一时间移除索引。
2. **内容合规（SFW）**
   - 仅收录全年龄（`safeForWork: true`）健康有趣的表情包；拒绝色情低俗、暴力血腥、政治敏感或人身攻击类素材。
3. **单图体积分级限制（支持高画质动图，兼顾 CDN 与微信/QQ 体验）**
   - 支持格式：`PNG` / `GIF` / `WebP` / `JPG` / `JPEG`
   - 🟢 **≤ 5 MB**：推荐体积，jsDelivr 加速秒开且各大聊天软件兼容性最佳（提示：微信存自定义表情上限约 1 MB，超 1 MB 将以普通图片发送）
   - 🟡 **5 MB ~ 20 MB**：允许收录，PR 机器人会标注偏大文件供参考
   - 🟠 **20 MB ~ 25 MB**：允许收录，客户端拉取时自动绕过 jsDelivr（CDN 单文件上限 20 MB），回退至 `raw.githubusercontent.com` 直连下载
   - 🔴 **> 25 MB**：**CI 自动拦截**，请适当压缩分辨率或帧率后再提交
