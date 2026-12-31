> 提交前请阅读 [贡献指南 / Contributing Guide](CONTRIBUTING.md)。

## 变更摘要 / Summary

<!-- 请简明说明本次 PR 解决了什么问题或新增了什么能力 / Briefly explain what this PR changes and why. -->

## 关联 Issue / Linked Issue

<!-- 例如: Fixes #123 或 Refs #123 / e.g. Fixes #123 or Refs #123 -->

## 变更类型 / Change Type

- [ ] `fix` — 问题修复 / Bug fix
- [ ] `feat` — 新功能 / New feature
- [ ] `compat` — 机型 / ROM / 宿主版本适配 / Compatibility
- [ ] `refactor` / `perf` — 重构或性能优化 / Refactor or performance
- [ ] `docs` / `ci` / `chore` — 文档、CI 或工程维护 / Docs, CI, or maintenance

## 测试与验证 / Testing & Verification

- [ ] `./gradlew testDebugUnitTest`
- [ ] `./gradlew lintDebug`
- [ ] 真机验证 / On-device verification（请注明机型、ROM、手表型号与宿主插件版本）：
  - Device / ROM:
  - Watch / Plugin:

## 提交清单 / Checklist

- [ ] PR 标题符合 Conventional Commits 规范（例如 `feat(coloros): ...` / `fix(apk): ...`）
- [ ] 未将个人敏感信息、密钥或明文 Wi-Fi 凭据写入日志或代码
- [ ] 若修改了 Xposed 作用域（`scope.list`）或用户可见行为，已同步更新相关文档
