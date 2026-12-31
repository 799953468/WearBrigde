# Security Policy / 安全策略

## Supported Versions / 支持范围

Security fixes are provided for the latest **Stable** release and active **Beta** pre-release of WearBridge.

仅对最新 **正式版（Stable）** 与当前活跃 **测试版（Beta）** 提供安全修复。

## High-Sensitivity Areas / 重点安全边界

WearBridge operates with elevated privileges on rooted Android devices. Please pay special attention to vulnerabilities in:

- **Root & Shell Execution** (`ShellExecutor`, `SystemGateway`, Keep-Alive / Root DB repair): command injection, privilege escalation, or unintended file modification.
- **Wi-Fi Credential Sync** (`WifiConfigStoreParser`, `WatchWifiSyncHook`): credential leakage to disk, logs, broadcasts, or untrusted receivers.
- **WatchLink v2 Authentication** (`WatchLinkAuth`, `ApkSignatureVerifier`): certificate pinning bypass, HMAC replay/forgery, or unauthorized privileged command execution.
- **IPC & LSPosed Boundaries** (`BridgeContract`, remote preference / ContentProvider exposure): cross-app spoofing or unauthorized data access.
- **CI / Release Supply Chain** (`.github/workflows/`): untrusted fork PR execution (`pull_request_target`) or signing secret exposure.

## Reporting a Vulnerability / 报告安全漏洞

**Please do NOT open a public GitHub Issue for security vulnerabilities.**

**请勿通过公开 Issue 披露安全漏洞。**

1. Report privately via GitHub Security Advisories:
   **https://github.com/799953468/WearBrigde/security/advisories/new**
2. Include affected WearBridge version, reproduction steps or PoC, potential impact, and any suggested mitigation.
3. Initial acknowledgment is targeted within 72 hours; once verified, a fix will be prepared and coordinated before public disclosure.
