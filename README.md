<div align="center">

# WearBridge

**Galaxy Watch features on any non-Samsung Android phone: two-way Do Not Disturb & Sleep-mode sync, Samsung Health data export, Health Monitor region unlock and watch vendor spoof.**

An LSPosed module + companion app with a [miuix](https://github.com/compose-miuix-ui/miuix) UI.

![Android](https://img.shields.io/badge/Android-14%2B-3DDC84?logo=android&logoColor=white)
![libxposed](https://img.shields.io/badge/libxposed-API%20102%2B-blue)
![Kotlin](https://img.shields.io/badge/Kotlin-2.5-7F52FF?logo=kotlin&logoColor=white)
![Jetpack Compose](https://img.shields.io/badge/UI-miuix-4285F4)
[![License: GPL v3](https://img.shields.io/badge/License-GPLv3-blue.svg)](LICENSE)
[![Release](https://img.shields.io/github/v/release/799953468/WearBrigde?include_prereleases)](https://github.com/799953468/WearBrigde/releases)

English | [中文说明](#中文简介)

</div>

---

## Why

Galaxy Wearable can sync your watch's Sleep mode and Do Not Disturb with the phone, but **only on Samsung phones**. On Xiaomi, OnePlus, Pixel or any other phone, the plugin checks the phone brand and quietly turns the feature off.

WearBridge hooks into the Galaxy Wearable plugin with LSPosed and restores the sync with standard Android APIs:

| Direction | What happens |
|---|---|
| ⌚ → 📱 | The watch enters **Sleep mode** (or you turn on watch DND) → the phone turns on Do Not Disturb |
| ⌚ → 📱 | The watch wakes up → phone DND is turned off again (only if WearBridge turned it on) |
| 📱 → ⌚ | You toggle DND on the phone → the watch follows |

DND is the core of the module, but not all of it: WearBridge also brings back **Samsung Health data export**, **Samsung Health Monitor region unlock** and **watch vendor spoof**, so ECG and blood-pressure onboarding work and your watch data is no longer trapped on a Samsung phone.

## Features

### DND & sleep-mode sync

- **Two-way DND sync** with separate switches for each direction, plus a master switch
- **Configurable DND level**: priority only, alarms only, or total silence
- **Wake-up debounce** (instant to 10 s) so a flickering watch state doesn't make DND flash on and off
- **Respects manual changes**: DND you turned on yourself is never turned off by the module
- **Echo filter**: a configurable window (off to 30 s) stops a phone DND change caused by WearBridge from being pushed back to the watch
- **Survives aggressive battery managers**: DND is switched inside the plugin process, so it still works when HyperOS/MIUI freezes the companion app
- **Live settings**: changes in the app reach the hooked process right away, no reboot needed

### Extensions

Each extension has its own switch under **Features → Legacy extensions**:

- **Samsung Health data export**: grabs the decrypted database from Samsung Health and writes every table to JSONL
- **Samsung Health Monitor region unlock**: lifts the CSC / network-country check so ECG and blood-pressure onboarding works outside Samsung's approved regions
- **Watch vendor spoof**: makes the watch see the phone as a Samsung device, which is what Health Monitor on the watch checks

### App

- **First-run permission check** with one-tap fixes over root
- **Sync dashboard**: module status, an app log of recent syncs, and a 7-day trend chart
- **Optional sync toasts** when the module changes DND
- **Extra tools**: battery whitelisting, opening the watch firmware update screen, restarting the plugin, simulating sleep for testing
- Light, dark and Monet themes, under **Features → Appearance**

## Requirements

| | |
|---|---|
| Phone | Android 14+ (API 34), any brand other than Samsung |
| Root | Magisk or KernelSU |
| Framework | [LSPosed](https://github.com/LSPosed/LSPosed) (Vector / Zygisk) with libxposed API 102+ |
| Watch | Galaxy Watch paired through **Galaxy Wearable** (`com.samsung.wearable.watchuniteplugin` or `com.samsung.wearable.watch7plugin` installed) |

## Installation

1. Download the APK from [Releases](https://github.com/799953468/WearBrigde/releases), or [build it yourself](#building).
2. Install it. If HyperOS/MIUI blocks `adb install`, install it with root:
   ```bash
   adb push app-release.apk /data/local/tmp/
   adb shell su -c 'pm install -r /data/local/tmp/app-release.apk'
   ```
3. In **LSPosed**, enable WearBridge and tick these apps in its scope:
   | Package | Why |
   |---|---|
   | `com.samsung.wearable.watchuniteplugin` / `com.samsung.wearable.watch7plugin` | The Galaxy Wearable plugin, where the sync hooks run |
   | `com.sec.android.app.shealth` | Optional: Samsung Health data export |
   | `com.samsung.android.shealthmonitor` | Optional: Health Monitor region unlock |
   | `com.mi.health` | Optional: write the exported data into Mi Health |

   The module app does not need to be in its own scope: it talks to the framework through the libxposed service.
4. Reboot the phone.
5. Open WearBridge and finish the permission check. **One-tap grant (root)** handles most of it.

> [!NOTE]
> The package was renamed from `com.alfred.watchsleepdnd`. If the old WatchSleepDnd module is installed, disable or uninstall it so the two don't fight over DND.

## Usage

The app has three tabs:

| Tab | Contents |
|---|---|
| **Home** | Module status, an app log of recent syncs and a 7-day trend chart |
| **Features** | Master switch, then sub-pages for watch → phone triggers, phone → watch sync and echo filter, DND behavior, notifications/history, appearance and legacy extensions |
| **Tools** | Re-run the permission check, grant DND access, battery whitelist, firmware update, restart the plugin, debug actions |

Most settings take effect on the next sync. Turning **Phone DND → watch** from off to on needs a plugin restart (**Tools → Restart watch plugin**), because the phone DND observer is registered when the plugin starts. Legacy extension switches are read when the target app (Samsung Health, Samsung Health Monitor or the watch plugin) starts, so restart that app after changing them.

### Permissions

| Check | Required | Purpose |
|---|---|---|
| Root | ✅ | Granting permissions, battery whitelisting, opening the firmware update screen |
| LSPosed module active | ✅ | The hooks only run while the module is active |
| Galaxy Wearable plugin | ✅ | The process WearBridge hooks into |
| DND access: plugin or app | At least one | Plugin access is the main path; app access is the fallback |
| Battery whitelist: plugin and app | Recommended | Keeps HyperOS/MIUI from freezing them and delaying syncs |

## How it works

```
 Galaxy Watch
     │  Wearable Data Layer
     ▼
 Galaxy Wearable plugin process ──── hooked by WearBridge (LSPosed)
     │
     ├─ SleepSignalHook   reads the sleep / DND data items the watch sends
     │     └─ DndController → NotificationManager.setInterruptionFilter()
     │           └─ no DND access in the plugin? → broadcast → WearBridge app (fallback)
     │
     └─ ReverseDndHook    lifts the Samsung-only check on DND sync and registers a zen_mode
                          observer, so phone DND changes are pushed to the watch by the
                          plugin's own sync code
```

- **Watch → phone.** The watch writes its state to the plugin through the Wearable Data Layer: `/w_module_sec_watch_setting/bedtime/turn_on_now` for Sleep mode and `/w_module_sec_watch_setting/phone/dnd/dnd_turn_on_now` for watch DND. WearBridge reads these values in `SettingsWearableListenerService.processDataItem()`, before any brand check, and switches DND with the public API.
- **Phone → watch.** Samsung's `SettingsCompanion.registerDNDObserver()` only listens for DND changes on Samsung phones. WearBridge registers the observer anyway and turns on the watch-side *Sync DND* flag. After that, the plugin's own code pushes phone DND changes to the watch.
- **State tracking.** A persisted *DND turned on by WearBridge* flag (written with `commit()`) means the module still knows who turned DND on after the plugin process is killed.
- **No sync echo.** When WearBridge switches DND for the watch, it records a short-lived marker (adjustable from off to 30 s); the phone→watch observer skips that resulting change, so the watch never gets its own sleep state pushed back to it.
- **Settings.** The app publishes its switches as libxposed remote preferences through the framework service (`XposedServiceHelper`); hook processes read the same group live, so changes take effect without restarting the host.
- **Status reporting.** The hook sends explicit broadcasts to the app with the plugin's load state, the watch state and each sync result. The app keeps these for the dashboard.

### Extensions

The three optional hooks live in `extra/` and each can be switched off on its own:

- **Samsung Health data export.** `SHealthDumpHook` hooks the encrypted database open in `com.sec.android.app.shealth` and exports every table to JSONL in Samsung Health's private directory, which the app reads as root.
- **Health Monitor region unlock.** `ShmRegionHook` pins `com.samsung.android.shealthmonitor.util.q.j()` to `ALL_SUPPORT`, bypassing the CSC / network-country table check.
- **Watch vendor spoof.** `WatchStatusVendorHook` rewrites the `vender` field of the capability-exchange message in the watch plugin to `samsung`, so the watch's Health Monitor treats the phone as a Galaxy device.

> [!WARNING]
> ECG and blood pressure are medical features. Using them in regions where Samsung has not approved them carries compliance and measurement-accuracy risks.

## Building

Requirements: JDK 17, Android SDK 37.

```bash
git clone https://github.com/799953468/WearBrigde.git && cd WearBrigde
./gradlew assembleRelease
# → app/build/outputs/apk/release/app-release.apk  (~2 MB)
```

Release builds use R8. If no release signing config is set, they are signed with the debug key so they install directly. Configure your own `signingConfig` before you publish.

| Component | Version |
|---|---|
| Gradle | 9.9.3 |
| Android Gradle Plugin | 9.5.3 (built-in Kotlin) |
| Kotlin / Compose compiler | 2.5.0 |
| miuix | 0.9.4 |
| libxposed API | 102.0.0 (`compileOnly`) |

### Project layout

```
app/src/main/java/com/alfred/wearbridge/
├── core/    Shared by the hook and the app: constants, SyncConfig, DndController, RootShell, Bridge
├── hook/    LSPosed entry point and DND hooks: HookEntry, SleepSignalHook, ReverseDndHook, HookConfig
├── data/    App side: permission checks, preferences, sync status, sync history, system/root actions
├── ui/      miuix screens: permission check, Home, Features, Tools
└── extra/   Optional extension hooks: Samsung Health export, Health Monitor region unlock, watch vendor spoof
```

## Troubleshooting

<details>
<summary><b>Home shows "Plugin hook: no report received yet"</b></summary>

- Make sure `com.samsung.wearable.watchuniteplugin` (or `com.samsung.wearable.watch7plugin` for Galaxy Watch7) is ticked in the LSPosed scope.
- Restart the plugin (**Tools → Restart watch plugin**) or reboot the phone.
- Look for `[WearBridge]` lines in the LSPosed log (`/data/adb/lspd/log/modules_*.log`):
  ```
  [WearBridge] sleep signal hook installed in com.samsung.wearable.watchuniteplugin
  [WearBridge] reverse DND hooks installed
  [WearBridge] /w_module_sec_watch_setting/bedtime/turn_on_now = true
  [WearBridge] sleeping=true -> TURNED_ON
  ```
</details>

<details>
<summary><b>The phone switches DND late, or not at all</b></summary>

- Run **Tools → One-tap battery whitelist** and set both WearBridge and the watch plugin to *No restrictions* in the HyperOS/MIUI battery saver.
- Check that the plugin has DND access. If only the app has it, syncs go through the slower fallback path.
</details>

<details>
<summary><b>Phone DND doesn't reach the watch</b></summary>

- Turn on **Features → Phone DND → watch**, then restart the plugin.
- Keep the watch connected. The watch-side *Sync DND* flag is turned on every time the watch connects.
</details>

<details>
<summary><b>Everything stopped working after a Galaxy Wearable update</b></summary>

The hooks depend on class and method names inside the plugin, and an update may rename them. The LSPosed log shows which hook failed. Each hook is isolated, so one failure doesn't take down the others.
</details>

## Disclaimer

WearBridge is an independent project and is not affiliated with or endorsed by Samsung or Xiaomi. "Galaxy", "Galaxy Watch" and "Galaxy Wearable" are trademarks of Samsung Electronics. Use at your own risk.

## Contributing

Issues and pull requests are welcome at [GitHub](https://github.com/799953468/WearBrigde). When reporting a bug, please include your phone model, Android/ROM version, the Galaxy Wearable plugin version (shown on the Home tab) and the `[WearBridge]` lines from the LSPosed log.

## License

```
WearBridge

This program is free software: you can redistribute it and/or modify
it under the terms of the GNU General Public License as published by
the Free Software Foundation, either version 3 of the License, or
(at your option) any later version.

This program is distributed in the hope that it will be useful,
but WITHOUT ANY WARRANTY; without even the implied warranty of
MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
GNU General Public License for more details.
```

See [LICENSE](LICENSE) for the full text.

---

## 中文简介

WearBridge 是一个 LSPosed 模块，把三星手机专属的 Galaxy Watch 功能带到任意非三星安卓手机上：

- **双向勿扰 / 睡眠模式同步**：手表进入睡眠时手机自动勿扰，手机勿扰也会同步到手表
- **三星健康数据导出**：把三星健康里的手表数据导出为 JSONL
- **Samsung Health Monitor 区域解锁**：解除地区限制，ECG、血压等功能的引导流程在未支持地区也能使用
- **手表厂商伪装**：向手表报告手机厂商为三星，让手表的 Health Monitor 接受非三星手机

勿扰同步支持两个方向分别开关、总开关、勿扰级别、醒来防抖和回传过滤，也不会关闭你自己手动开启的勿扰。扩展功能各自有开关，位于 **功能 → 旧版扩展**。

使用要求：Android 14+，Root（Magisk / KernelSU）+ LSPosed（Vector，libxposed API 102+）+ Galaxy Wearable。安装后在 LSPosed 中启用模块，作用域勾选 `com.samsung.wearable.watchuniteplugin`（Galaxy Watch7 为 `com.samsung.wearable.watch7plugin`；使用扩展功能时再勾选对应的三星健康 / 健康监测器 / 小米运动健康），重启手机，然后打开 App 完成权限检查即可。模块启用状态通过 libxposed 服务检测，不需要把 App 自己加入作用域。
