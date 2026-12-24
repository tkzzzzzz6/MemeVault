## 关联 Issue
Closes #

## 改动摘要
- 

## 本地验证清单
- [ ] `.\gradlew.bat testDebugUnitTest lintDebug` 通过（0 错误、0 新增警告）
- [ ] （如涉及依赖 / Manifest / ProGuard / OCR / ONNX）`.\gradlew.bat assembleRelease "-PenableAbiSplits=true"` 通过
- [ ] （如涉及 `registry/packs.json`）`python scripts/validate_registry.py` 通过
- [ ] PR 标题符合 Conventional Commits（如 `feat(ui): ...` / `fix(ocr): ...`）
- [ ] 未包含密钥、个人路径或无关文件改动
