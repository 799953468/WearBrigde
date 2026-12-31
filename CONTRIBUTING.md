# Contributing to WearBridge / 贡献指南

感谢关注并参与 **WearBridge** 开发！以下指南帮助你快速完成本地构建、测试与 Pull Request 提交。

Thanks for contributing to **WearBridge**! This guide summarizes local setup, testing, and PR conventions.

---

## 开发环境 / Development Setup

| 组件 | 要求 |
|---|---|
| JDK | 17 (Temurin) |
| Android SDK | `compileSdk = 37` / `minSdk = 34` |
| Gradle / Kotlin | Gradle 9.9.3 / AGP 9.5.3 / Kotlin 2.5.0 |
| Python (仅修改机器人脚本时) | Python 3.12+（仅使用标准库，无额外依赖） |

```bash
git clone https://github.com/799953468/WearBrigde.git
cd WearBrigde
./gradlew testDebugUnitTest lintDebug assembleDebug
```

未配置签名环境变量时，`assembleRelease` 自动回退 Debug 签名，便于本地直装验证。

---

## 代码分层约定 / Architecture Overview

- `app/src/main/java/com/alfred/wearbridge/core/` — 纯 Kotlin 领域逻辑、协议编解码、策略与模型（优先补充 JVM 单元测试）。
- `app/src/main/java/com/alfred/wearbridge/data/` — Android 平台适配、Root Shell 封装、DexKit 兼容扫描、仓库与调度器。
- `app/src/main/java/com/alfred/wearbridge/hook/` — LSPosed (`libxposed` API 102+) 宿主 Hook 模块，严格遵循故障隔离与兼容熔断原则。
- `app/src/main/java/com/alfred/wearbridge/ui/` & `presentation/` — Compose + `miuix` 伴侣 App 界面与 ViewModel 状态管理。
- `.github/scripts/` — 发布镜像与 Issue/PR 自动化机器人脚本。

---

## 提交前检查 / Pre-PR Checks

1. **Android 单元测试与 Lint**：
   ```bash
   ./gradlew --no-daemon testDebugUnitTest lintDebug
   ```
2. **如修改了 `.github/` 机器人脚本或标签配置**：
   ```bash
   PYTHONDONTWRITEBYTECODE=1 python3 -m unittest discover -s .github/scripts -p "test_*.py" -v
   ```
3. **安全与隐私底线**：
   - 严禁将明文 Wi-Fi 密码、签名密钥、Token 或个人健康隐私写入日志或落盘。
   - 如新增或调整 Xposed 目标包名（`app/src/main/resources/META-INF/xposed/scope.list`），请同步更新 `README.md` 作用域清单。

---

## PR 标题与自动化机器人 / PR Conventions & Bot

- **PR 标题需符合 Conventional Commits**（由 `PR Title Check` 自动校验；Draft 阶段仅警告，转为 Ready 后强校验）：
  - 格式：`type(scope): concise summary`
  - 常用 `type`：`feat` / `fix` / `docs` / `refactor` / `perf` / `test` / `style` / `build` / `ci` / `chore`
  - 示例：`fix(apk): support watch7plugin BT fallback`、`feat(coloros): add Watch Recordings preset`
- **关联 Issue**：在 PR 正文使用 `Closes #N` 或 `Fixes #N` 以便合并时自动关闭对应 Issue。
- **自动测试包**：PR 触发 `CI` 构建通过后，机器人会自动把构建状态与 `WearBridge-<sha>` 测试 APK 下载链接回写到 PR 摘要评论，方便跨机型测试者下载验证。

---

## 许可协议 / License

提交至本仓库的代码与文档将遵循本项目的 **[CC BY-NC-SA 4.0](LICENSE)** 许可协议。
