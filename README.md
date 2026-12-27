<div align="center">

# WearBridge

**把三星手机专属的 Galaxy Watch 全生态能力带到小米 / 非三星 Android 手机：双向勿扰睡眠与影院模式、闹钟/倒计时/世界时钟/日历联动、21 类健康数据静默桥接、9 项三星生态解锁、WatchLink 手表特权工具箱与无线 APK 安装、手表录音与遥控相机、系统蓝牙电量与焦点通知、DexKit 多版本静态兼容诊断、Root Wi-Fi 同步与进程保活。**

基于 **LSPosed (libxposed API 102+)** 与 **[miuix](https://github.com/compose-miuix-ui/miuix)** 打造的现代化全功能伴侣套件。

![Android](https://img.shields.io/badge/Android-14%2B-3DDC84?logo=android&logoColor=white)
![libxposed](https://img.shields.io/badge/libxposed-API%20102%2B-blue)
![Kotlin](https://img.shields.io/badge/Kotlin-2.5-7F52FF?logo=kotlin&logoColor=white)
![Jetpack Compose](https://img.shields.io/badge/UI-miuix%200.9.4-4285F4)
[![License: CC BY-NC-SA 4.0](https://img.shields.io/badge/License-CC%20BY--NC--SA%204.0-lightgrey.svg)](LICENSE)
[![Release](https://img.shields.io/github/v/release/799953468/WearBrigde?include_prereleases)](https://github.com/799953468/WearBrigde/releases)

</div>

---

## 项目简介

在非三星手机（如小米 HyperOS、一加、Pixel 等）上使用 Galaxy Watch 时，Galaxy Wearable 插件、三星健康（Samsung Health）、健康监测器（SHM）与三星智能卡会检测手机厂商与地区，静默禁用大量原生联动功能。

**WearBridge** 通过 LSPosed Hook 补齐系统级协议桥接，在不修改系统框架的前提下，将 Galaxy Watch 的核心生态体验完整还原到非三星 Android 设备上，并提供可视化伴侣 App 进行实时配置、状态遥测与 Root 守护。

---

## 核心功能一览

### 1. 勿扰、睡眠、影院模式与戴表静音（联动中心）

- **双向勿扰与睡眠模式同步**：手表进入睡眠模式或手动开启勿扰时，手机自动开启勿扰（支持选择「仅限优先打扰 / 仅限闹钟 / 完全静音」）；手机切换勿扰时反向同步至手表
- **影院模式联动**：手表开启/关闭影院模式时自动联动手机勿扰与静音状态
- **戴表熄屏自动静音手机**：佩戴手表且手机锁屏/熄屏时自动静音手机通知音量，摘表或亮屏后自动恢复，减少重复响铃打扰
- **智能防抖与回传保护**：支持醒来防抖（0–10 秒）、回传抑制窗口（关闭–30 秒）以及「仅恢复本模块开启的勿扰」，绝不误关手动设置的勿扰

### 2. 闹钟、倒计时、世界时钟与日历增强（联动中心）

- **小米时钟闹钟双向同步**：同步手机闹钟到 Galaxy Watch 原生闹钟，支持响铃提醒推送、手表端关闭/贪睡，以及在手表端直接开关、修改时间与删除手机闹钟
- **倒计时双向同步与 Now Bar 实况读秒**：小米时钟（DeskClock）与 Galaxy Watch 原生倒计时状态互通，启动倒计时自动推送手表 Now Bar 实时读秒卡片并支持手表端暂停/恢复/关闭控制
- **世界时钟同步**：自动同步小米时钟城市列表至手表世界时钟
- **三星日历增强**：解锁中国节假日、增量与跨配置同步及手表端日程提醒消除

### 3. 21 类健康数据无头静默桥接（三星健康 → 小米运动健康）

全程通过 `ContentProvider` 后台无头增量导出并写入小米运动健康，**不打扰前台应用**，支持事件监听自动触发与自定义定时兜底周期（仅事件触发 / 30 分钟 / 1 小时 / 2 小时 / 6 小时）：

| 分组 | 支持桥接的数据类型（共 21 类） |
|---|---|
| **核心体征（9 类）** | 心率、血氧、压力、步数、热量（卡路里）、楼层（爬楼）、站立、活动阶段、中高强度 |
| **运动与轨迹（1 类）** | 运动报告与 GPS 轨迹 |
| **体成分与血压（2 类）** | 体重 & BIA 体成分、血压 |
| **体温与恢复（6 类）** | 皮肤温度、体温趋势、静息心率、训练负荷、VO2 Max 最大摄氧量、能量得分 |
| **睡眠与告警（3 类）** | 夜间睡眠（含阶段、心率、血氧、呼吸率与 HRV）、零星小睡、异常心率/血氧告警 |

### 4. 三星生态功能解锁（9 项开关）

按宿主应用清晰分组管理，均支持按需开关：

- **Galaxy Wearable 与手表插件（3 项）**
  - **手表端厂商伪装**：向手表报告手机为三星设备，避免手表端提示需要三星手机
  - **三星智能穿戴设备解锁**：按三星手机逻辑运行，解锁手表端钱包与智能卡入口
  - **三星智能穿戴地区解锁**：按非中国机型处理，表盘与商店访问全球内容
- **三星健康与健康监测器（4 项）**
  - **SHM 地区解锁**：绕过 CSC / 地区与 Root 检测（适配 SHM 1.5.4+，采用 `HK` 地区策略同时解锁血压、ECG2 + IHRN 与睡眠呼吸暂停 2.0）
  - **SHM 年龄限制解除（22 岁，可选）**：按需解除健康监测器 22 岁年龄门槛
  - **三星健康地区解锁**：忽略中国区账号限制与 GMS 穿戴传输拦截，同时支持在国际版（Global）三星健康 APK 上使用国行三星账号正常开启云同步
  - **三星健康进阶解锁**：调用方感知解锁 `FlavorUtil` 与进阶能力开关（冥想、睡眠指导+、心脏健康评分、PHR、Health Connect 等），不影响云同步与策略校验
- **三星智能卡 Samsung Pay Gear（2 项 + 修复工具）**
  - **去除智能卡更新检测**：跳过启动与开通时的强制版本检测
  - **修复智能卡账号登录与令牌刷新**：修复国行认证域名缺失及缓存账号转圈问题
  - **5.x 数据库一键修复（Root）**：自动补建缺失的 `inbox_message` 表，修复降级/覆盖安装闪退并保留已有卡片

> [!WARNING]
> ECG 心电图与血压监测属于医疗参考功能，在未获所在地区监管批准时使用可能存在合规与测量准确性风险，请自行评估。

### 5. 手表生态工具与伴侣插件控制台（工具与插件）

- **手表录音增强与跨品牌归档**：解锁手表录音机 Wi-Fi Direct 高速传输、去除 VoiceNote 更新弹窗，支持自动归档至小米录音机、ColorOS 录音机（支持「标准录音」与原生「手表录音」`Watch Recordings` 预设）或任意自定义外部存储目录并触发媒体扫描
- **手表遥控相机与实时取景**：解锁手表端相机控制器 App，通用适配小米相机、ColorOS 相机与系统默认相机，支持远程快门、定时拍摄、录像、变焦控制、实时缩略图回传以及**蓝牙 RFCOMM H.264 实时取景预览与点击对焦**
- **无线 APK 推送安装**：支持通过手表插件 Wi-Fi Direct（含握手防死锁与高速 TCP 流传输优化）或蓝牙通道（兼容 `watch7plugin` 遗留蓝牙通道直推与 Android 11+ `FileProvider` 可见性预热）及 Wear OS Data Layer 将手机本地 APK 直接无线安装至手表，同时支持手表伴侣插件在线检查更新与一键安装
- **WatchLink v2 手表特权工具箱**：搭配同签名手表伴侣插件（证书 SHA-256 + HMAC 双向鉴权），在手机端可视化执行 **12 项手表特权工具**（睡眠呼吸暂停解锁、SHM 深度解锁与 28 天血压校准续期、三星健康实验室开关、省电与后台压制、应用管理与精简、免点击静默安装 APK、原生隐藏应用开启、系统参数调优、手表模式直控、运行时 CSC 地区伪装、OTA 更新保护、免电脑诊断与权限授予）

### 6. 平台解耦、静态兼容引擎、手表遥测、Root Wi-Fi 同步、进程保活与更新通道（系统中心）

- **跨品牌 ROM 能力解耦与软件适配检查器**：内置 `DeviceProfile` / `DeviceCapabilities` 平台探测与 14 态应用版本适配矩阵，自动按宿主 ROM 适配相机、录音机、电源/自启动与蓝牙包（同时支持 `com.android.bluetooth` 与 `com.google.android.bluetooth`），在非小米机型上自动隐藏小米专属功能，避免无效后台任务与误报
- **DexKit 多版本 APK 静态兼容扫描与熔断保护**：伴侣端内置 DexKit 2.0 声明式静态扫描引擎与电路熔断器，自动校验各宿主 APK 版本（含 R8 混淆目标）的 Hook 兼容性，不兼容项自动禁用并在界面给出诊断详情，避免宿主升级导致闪退
- **手表电量遥测、系统蓝牙公告、融合设备中心与焦点通知**：实时展示手表电量百分比、充电状态、省电模式、佩戴状态与蓝牙/云端连接状态；支持向系统蓝牙公告手表电量与充电状态（供蓝牙设置、状态栏与电量小部件显示）、将手表卡片接入澎湃 OS 融合设备控制中心、充电时自动推送 HyperOS 实时焦点通知/超级岛，并支持自定义满电提醒阈值（85% / 95% / 100%）与蓝牙断连即时提醒
- **Root Wi-Fi 密码一键同步**：通过 Root 读取系统 `WifiConfigStore.xml` 中已保存的个人 Wi-Fi 配置（自动跳过企业网与临时热点），推送至手表插件同步给 Galaxy Watch；**凭据明文全程不落盘、不写入日志**
- **Root 进程保活守护**：实时监测手表插件、Wearable、三星健康与本应用进程状态，一键配置 Doze 白名单、待机分桶、后台定期拉活守护，并针对 HyperOS/MIUI 与 ColorOS/realme UI（含 ColorOS 17 单应用耗电控制、自启动与关联启动 Root 直达）提供专属系统跳转与防冻结指引
- **双更新通道与应用内更新器**：支持在 **稳定版（Stable）** 与 **测试版（Beta）** 通道间自由切换，自动对比 GitHub Releases 并支持应用内直接下载、校验与安装 APK 更新

---

## 环境要求

| 项目 | 要求 |
|---|---|
| **手机系统** | Android 14+（API 34+），任意非三星机型（深度适配小米 HyperOS 与 ColorOS / realme UI） |
| **Root 方案** | Magisk / KernelSU / APatch |
| **Xposed 框架** | [LSPosed](https://github.com/LSPosed/LSPosed)（Vector / Zygisk，需支持 libxposed API 102+） |
| **手表设备** | 通过 Galaxy Wearable 配对的 Galaxy Watch（已安装对应手表插件） |

---

## 安装与配置

1. 前往 [Releases](https://github.com/799953468/WearBrigde/releases) 下载最新 APK，或按下方说明[自行构建](#构建说明)。
2. 安装 APK。如 HyperOS/MIUI 限制 `adb install`，可通过 Root 安装：
   ```bash
   adb push app-release.apk /data/local/tmp/
   adb shell su -c 'pm install -r /data/local/tmp/app-release.apk'
   ```
3. 在 **LSPosed 管理器** 中启用 **WearBridge**，并按需勾选以下 **12 个目标作用域包名**：

   | 目标包名 | 作用说明 |
   |---|---|
   | `com.samsung.wearable.watchuniteplugin` | Galaxy Watch8 / Ultra 通用手表插件（勿扰/睡眠/影院/电量/Wi-Fi/闹钟/倒计时/世界时钟/日历/录音/相机） |
   | `com.samsung.wearable.watch7plugin` | Galaxy Watch7 专用插件（同上，按实际已安装的插件勾选） |
   | `com.samsung.wearable.watch6plugin` | Galaxy Watch6 专用插件（同上，按实际已安装的插件勾选） |
   | `com.samsung.android.heartplugin` | Galaxy Watch5 / 5 Pro 专用插件（同上，按实际已安装的插件勾选） |
   | `com.samsung.android.waterplugin` | Galaxy Watch4 / FE 插件（同上，按实际已安装的插件勾选） |
   | `com.samsung.android.samsungpay.gear` | 可选：三星智能卡去更新检测与账号登录修复 |
   | `com.samsung.android.shealthmonitor` | 可选：三星健康监测器地区解锁与 22 岁年龄限制解除 |
   | `com.sec.android.app.shealth` | 可选：三星健康地区/进阶解锁与 21 类健康数据无头导出 |
   | `com.mi.health` | 可选：将 21 类健康数据静默写入小米运动健康，并接入 HyperOS 融合设备控制中心 |
   | `com.android.deskclock` | 可选：小米时钟闹钟、倒计时与世界时钟双向同步 |
   | `com.android.bluetooth` | 可选：向系统蓝牙公告手表实时电量与充电状态（蓝牙设置、状态栏与电量小部件） |
   | `com.google.android.bluetooth` | 可选：Pixel / AOSP / Android 14+ Google 蓝牙栈系统电量公告（按设备实际蓝牙包勾选其一） |

   > 模块本应用（`cn.com.nameidi.wearbridge`）**无需**勾选进自身作用域，配置通过 libxposed 远程偏好服务实时下发。

4. 重启手机（或重启对应宿主应用）。
5. 打开 WearBridge，按引导完成权限检查（支持 **Root 一键修复**）。

---

## 应用导航结构

WearBridge 2.0 采用 HyperOS 精密遥测 Bento 界面设计（原生适配小米 miuix 浅色 / 深色 / Monet 动态取色主题）：

- **总览**：实时连接、直立式电量仪表与佩戴状态主卡片、能力矩阵快捷入口、支持内联筛选的最近同步事件时间线与 7 日趋势图
- **联动**（「勿扰与模式 / 时钟与日历」双分段）：双向勿扰与睡眠同步、影院模式与戴表熄屏静音、小米时钟闹钟/倒计时/世界时钟同步与三星日历增强
- **生态**（「生态解锁 / 健康桥接 / 工具与插件」三段工作台）：9 项按宿主分组并联动兼容状态的解锁开关、21 类健康数据无头桥接与诊断、手表录音/遥控相机、无线 APK 安装器与 WatchLink 手表插件控制台
- **系统**（双列二级控制台）：运行环境与多版本 APK 兼容诊断、Root 进程保活与防冻结、手表遥测与系统蓝牙电量/融合设备中心/焦点通知、Root Wi-Fi 密码同步、4 模式外观主题、双通道应用内更新与 12 包名作用域清单

---

## 构建说明

构建环境要求：**JDK 17**、**Android SDK 37**。

```bash
git clone https://github.com/799953468/WearBrigde.git
cd WearBrigde
./gradlew testDebugUnitTest assembleRelease
# 输出：app/build/outputs/apk/release/app-release.apk
```

未配置签名环境变量时，Release 构建默认回退使用 Debug 签名方便本地直接安装。

| 技术栈组件 | 版本 |
|---|---|
| Gradle | 9.9.3 |
| Android Gradle Plugin | 9.5.3 |
| Kotlin / Compose Compiler | 2.5.0 |
| miuix | 0.9.4 |
| libxposed API / Service | 102.0.0 |

---

## 常见问题排查

<details>
<summary><b>总览页提示「插件 Hook 尚未收到上报」</b></summary>

- 确认 LSPosed 作用域已勾选当前设备实际安装的手表插件（`watchuniteplugin`、`watch7plugin`、`watch6plugin`、`heartplugin` 或 `waterplugin`）。
- 在 **系统 → 系统环境** 中执行「重启手表插件」或直接重启手机。
- 检查 LSPosed 日志中是否存在 `[WearBridge]` 关键日志行。
</details>

<details>
<summary><b>健康数据桥接提示超时或未导入</b></summary>

- 确认 `com.sec.android.app.shealth` 与 `com.mi.health` 均已勾选在 LSPosed 作用域中且手机已授予 Root 权限。
- 若三星健康开启了应用锁，或小米运动健康尚未登录/选择地区，请先手动打开对应应用完成一次解锁或登录。
</details>

---

## 免责声明

WearBridge 为独立开源项目，与三星电子（Samsung）或小米科技（Xiaomi）无任何关联或背书关系。"Galaxy"、"Galaxy Watch"、"Galaxy Wearable" 与 "HyperOS" 分别为其各自所有者的商标。请合理合法使用，自行承担相关风险。

## 许可协议

Copyright © 2026 [799953468](https://github.com/799953468)

本项目采用 **[知识共享 署名-非商业性使用-相同方式共享 4.0 国际许可协议 (CC BY-NC-SA 4.0)](https://creativecommons.org/licenses/by-nc-sa/4.0/deed.zh-hans)**，详见 [LICENSE](LICENSE)。

- **署名（BY）**：使用、复制、分发或修改本项目时，必须显著标明原作者（799953468）及原始仓库来源，并说明所做的修改。
- **非商业性使用（NC）**：严禁将本项目及其衍生作品用于任何商业用途。
- **相同方式共享（SA）**：如果对本项目进行修改、转换或二次创作，必须以相同的 **CC BY-NC-SA 4.0** 协议分发衍生作品。
