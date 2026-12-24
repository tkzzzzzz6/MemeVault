# Contributing to MemeVault

感谢关注并参与 **MemeVault** 的开发与维护！本项目采用一套轻量、标准的现代开源工程规范，以保持主干稳定、历史清晰与发布自动化。

## 1. 开发协作流程（GitHub Flow）

所有功能开发与缺陷修复均遵循 **先 Issue，再分支，后 PR** 的流程：

1. **创建或认领 Issue**：先在 GitHub 提交 Bug 反馈或功能建议，明确目标与验收标准。
2. **切出独立分支**：始终从最新 `main` 切分支，命名建议：
   - 新功能：`feat/<short-name>`
   - 缺陷修复：`fix/<short-name>`
   - 文档或工程配置：`docs/<short-name>` / `chore/<short-name>`
3. **规范提交**：遵守 [Conventional Commits](#2-提交信息规范conventional-commits)。
4. **发起 Pull Request**：
   - PR 标题必须同样符合 Conventional Commits（CI 会校验 PR 标题）。
   - PR 正文写上 `Closes #<issue编号>`，合入后自动关闭对应 Issue。
5. **通过 CI 并合并**：等待 `Android CI`（Commit 规范检查 + 单元测试 + Android Lint + Debug APK 构建）全部变绿后，使用 **Squash and merge** 合入 `main` 并删除特性分支。

> **社区表情包投稿**：如仅需向「表情包广场」推荐公开 GitHub 表情包仓库，请直接参考 [registry/README.md](registry/README.md) 并使用对应 Issue 模板。

---

## 2. 提交信息规范（Conventional Commits）

格式：`<type>(<scope>): <subject>`（首行 ≤ 100 字符，末尾不加句号，可使用中文或英文简洁描述）

- **常用 `type`**：`feat`、`fix`、`perf`、`refactor`、`docs`、`style`、`test`、`build`、`ci`、`chore`、`revert`
- **推荐 `scope`**：`ui`、`ocr`、`search`、`share`、`import`、`plaza`、`registry`、`backup`、`updater`、`data`、`build`、`ci`、`docs`、`config`

### 首次克隆启用本地 Hook 与提交模板

仓库内置了零依赖的 `.githooks/commit-msg` 校验脚本与 `.gitmessage` 模板，克隆后运行一次即可生效：

```bash
git config core.hooksPath .githooks
git config commit.template .gitmessage
```

---

## 3. 版本号规范（SemVer 2.0.0 & Android `versionCode`）

本项目严格遵循 **SemVer 2.0.0（语义化版本）**：`MAJOR.MINOR.PATCH[-prerelease]`

- **`MAJOR`**：不向下兼容的破坏性变更。
- **`MINOR`**：向下兼容的新增功能（对应 `feat:` 提交）。
- **`PATCH`**：向下兼容的问题修复（对应 `fix:` 提交）。
- **`-rcN`**：正式发版前的候选测试包（`1.1.0 < 1.2.0-rc1 < 1.2.0-rc4 < 1.2.0`）。

### Android `versionCode` 换算规则

```text
versionCode = MAJOR * 10000 + MINOR * 100 + PATCH
```

- 例：`v1.1.0` -> `10100`，`v1.2.0` -> `10200`。
- 本地或预发布候选包（如 `v1.2.0-rc4`）应使用介于上一正式版与下一正式版之间的递增编号（如 `10199`），确保覆盖安装不降级，且正式版发布后 App 内更新仍可平滑升级。

### 正式发版流程

在 `main` 上推送符合 `vX.Y.Z` 的 Annotated Tag 后，`.github/workflows/release.yml` 会自动运行：
1. 构建签名版 `arm64-v8a` 与 `universal` Release APK，并生成 `.sha256` 校验文件；
2. 通过 `scripts/generate_changelog.py` 按类型自动生成中文 Release Notes；
3. 发布 GitHub Release 并同步更新 `plaza-thumbs-cdn` 分支的 `latest-release.json`（供 App 内自动更新消费）。

---

## 4. 本地构建与验收命令

环境要求：**JDK 21**、Android SDK（`compileSdk = 36`、`minSdk = 28`）。

```powershell
# 单元测试 + Android Lint（提交代码前必跑）
.\gradlew.bat testDebugUnitTest lintDebug

# 验证 R8 混淆压缩与分架构 Release 构建（PowerShell 需给 -P 参数加双引号）
.\gradlew.bat assembleRelease "-PenableAbiSplits=true"

# 修改 registry/packs.json 后校验索引合法性
python scripts/validate_registry.py
```

---

## 5. 安全与隐私约定

- 请勿提交签名密钥（`keystore/`、`keystore.properties`）、`local.properties` 或包含本机用户路径的配置。
- 如使用 AI 编程助手协作，请先阅读仓库根目录的 [AGENTS.md](AGENTS.md)。
