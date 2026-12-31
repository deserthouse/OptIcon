<div align="center">

<picture>
  <source media="(prefers-color-scheme: dark)" srcset="assets/icon_dark.png">
  <img src="assets/icon_light.png" width="96" alt="OptIcon">
</picture>

# OptIcon

用 LSPosed 将应用的彩色通知图标统一为 Material You 风格。

[安装使用](#-安装使用) · [界面预览](#-界面预览) · [兼容性](#-兼容性)

[![License](https://img.shields.io/badge/License-AGPL%20v3-blue.svg)](LICENSE) [![Platform](https://img.shields.io/badge/Platform-Android%2012%2B-green.svg)](#-兼容性) [![API](https://img.shields.io/badge/LSPosed-API%20102-orange.svg)](https://github.com/libxposed/api) [![Release](https://img.shields.io/github/v/release/deserthouse/OptIcon?include_prereleases&color=yellow&style=flat-square)](https://github.com/deserthouse/OptIcon/releases)

**简体中文** · [English](README_EN.md)

</div>

---

## 📸 界面预览

<p align="center">
  <img src="docs/screenshots/list_current.png" width="30%" alt="应用列表"/>
  <img src="docs/screenshots/detail.png" width="30%" alt="应用详情"/>
  <img src="docs/screenshots/list_dark.png" width="30%" alt="深色模式"/>
</p>

## ✨ 功能特性

### 三级图标供给策略

| 策略 | 说明 | 来源 |
|---|---|---|
| **通知图标适配** | 国内主流应用的适配规则库，开箱即用 | [Android Notification Icon Project](https://github.com/BetterAndroid/android-notification-icon-project)（ANIP，前 ANIA） |
| **资产导入提取** | 从第三方图标包或系统自适应图标分层提取 | 本地 + [完美图标补全计划](https://github.com/pzcn/Perfect-Icons-Completion-Project) (PICP) |
| **智能算法重绘** | 四角采样自过滤算法，无规则也能生成规范图标；五种来源（应用自身图标/抓取原图/本地上传/Material 图标库/Emoji 文字）与滑杆微调，扁平来源选择一步切换 | 内置引擎 |

### 运行时合规检测

应用发送通知时自动评估其原生图标是否合规，并在列表中以「符合规范 / 不符合规范」标签呈现——你可以清楚地知道哪些 App 正在破坏你的状态栏一致性。

### 其他特性

- 🔴 **Heads-up 三路径** —— 悬浮横幅、下拉列表、锁屏图标替换（覆盖以各版本已验证路径为准）
- 🎨 **Material You 动态取色** —— 深浅色双主题，跟随系统壁纸配色
- ⚡ **热生效** —— 修改图标无需重启，FileObserver 实时监听
- 🌐 **多语言就绪** —— 中文/英文，架构支持任意语言扩展
- 🔒 **可选联网** —— 规则库按需下载，后台自动更新需你手动开启；无订阅、无遥测、不上传数据

## 🚀 安装使用

[下载稳定版](https://github.com/deserthouse/OptIcon/releases/latest) · [查看全部版本（含测试版）](https://github.com/deserthouse/OptIcon/releases) · [更新日志](CHANGELOG.md)

### 环境要求

- Android 12+（API 31，Material You 起始版本）
- 已 root 并安装 [Magisk](https://github.com/topjohnwu/Magisk)（Zygisk）/ KernelSU / SukiSU
- [LSPosed](https://github.com/LSPosed/LSPosed) v2.0+（libxposed API 102）

### 步骤

1. 安装 OptIcon APK
2. 在 LSPosed Manager 中启用模块，作用域勾选**系统界面（SystemUI）**
3. 重启系统界面（或整机重启）
4. 打开 OptIcon，在设置中同步图标规则库
5. 在应用列表中选择应用 → 选择策略 → 保存

## ❓ 常见问题

**Q：启用后没有效果？**

A：依次检查：① LSPosed Manager 中模块是否已启用；② 作用域是否勾选了**系统界面（SystemUI）**——覆盖安装或更新模块后作用域勾选可能掉落，这是失效的第一嫌疑；③ 作用域变更后需重启系统界面（或整机重启）。

**Q：修改图标后需要重启吗？**

A：不需要。规则与烘焙产物通过 FileObserver 实时监听，保存即热生效；若个别 ROM 上未生效，重启系统界面即可。

**Q：小米 / 一加等定制 ROM 上表现异常？**

A：项目以 AOSP 为主线开发，OOS（一加 15）为第一真机环境；定制 ROM 的私有行为（MIUI / HyperOS / ColorOS 等）可能造成差异，不作逐家适配承诺。

**Q：会联网吗？上传数据吗？**

A：仅在你主动同步规则库或下载图标资产时访问对应仓库；如启用「规则库自动更新（后台）」设置（默认关闭），SystemUI 进程会定期检查**上游官方规则库**有没有新版本——每次只取一份很小的清单，有新版本才下载资源包（下载的是官方规则库，与当前选中的规则源无关；模块总开关关闭时不更新）。除此之外不发起任何网络请求；无订阅推送、无遥测、无崩溃上报、不上传任何数据。

**Q：图标为什么用夜鹭？**

A：我乐意。

## 📊 兼容性

| 项目 | 支持情况 |
|---|---|
| 最低版本 | Android 12 (API 31) |
| 目标版本 | Android 17 (API 37) |
| 已验证 | API 36 端到端（AOSP 模拟器 + LSPosed v2.2.0）；Android 17（OOS 真机）验收中 |
| 定制 ROM | 以 AOSP 为主线开发；OOS（一加 15）为第一真机环境，其余理论可用不保证 |

## 🛠️ 工作原理

```
┌────────────┐    规则/烘焙产物     ┌──────────────────┐
│  OptIcon   │ ──────────────────▶ │  Download/OptIcon │ (共享公共目录)
│  (App 进程) │    MediaStore 写入   │    (图标/开关/合规)  │
└────────────┘                     └────────┬─────────┘
                                            │ File API 直读
┌────────────┐   hook createIcons           ▼
│  SystemUI  │ ◀──── 替换 smallIcon ── IconManager 管线
└────────────┘   (含 heads-up/列表/锁屏全路径)
```

- **App 端写入方案**：App 端 MediaStore 写入公共目录，SystemUI hook 端直读（[Iconify](https://github.com/MohamedRejworkshop/Iconify) 量产验证模式）
- **SystemUI 进程内方案**：SystemUI 进程内自下载规则库（ANIP 架构，零跨进程）
- **合规检测**：寄生在已有的 createIcons hook 中（无额外调用点），评估原始图标单色性，开销低

## 🤝 致谢

本项目的诞生离不开以下项目与开发者（与应用内致谢同序同文）：

- **[BetterAndroid / Android Notification Icon Project](https://github.com/BetterAndroid/android-notification-icon-project)**（前 AndroidNotifyIconAdapt / ANIA）—— 特别感谢：fankes 慷慨地授权本项目使用其团队《Android 通知图标规范适配计划》的适配规则库，该计划现已由 BetterAndroid 组织延续维护。
- **[pzcn / Perfect-Icons-Completion-Project](https://github.com/pzcn/Perfect-Icons-Completion-Project)** —— 感谢《完美图标补全计划》团队对丰富 Android 图标生态的无私贡献。
- **[Howard20181 / NotificationIconFix](https://github.com/Howard20181/NotificationIconFix)** —— 感谢 Howard20181，其技术路径为本项目提供了重要的灵感与参考。
- **[MohamedRejworkshop / Iconify](https://github.com/MohamedRejworkshop/Iconify)** —— 感谢 Iconify，其跨进程图标配送管线（共享目录模式）为本项目的生产配送方案提供了架构参考。
- **[LSPosed Team](https://github.com/LSPosed)** —— 一切的基石，谢谢你们。

## 🔐 权限说明（QUERY_ALL_PACKAGES 豁免声明 / Permission Disclosure）

OptIcon 申请 `QUERY_ALL_PACKAGES`（查询全部应用）权限。**该权限仅用于在应用列表中枚举设备上已安装、可能发送通知的应用**，以供用户逐个配置图标策略——通知并不只来自带桌面图标的应用（实测一台设备上 41% 的包没有 launcher 入口，其中包括 Play 服务等高频通知来源）。OptIcon 不收集、不上传任何数据，无遥测、无网络回传。


## ⚠️ 免责声明 / Disclaimer

> 本项目为**兴趣使然的个人作品**，按“现状”提供，不含任何明示或默示的担保。
>
> - **功能不保证**：作者不保证任何功能在您的设备、ROM 或系统版本上正常运行；定制 ROM（MIUI / ColorOS / HyperOS 等）的私有行为可能造成无法预料的差异。
> - **无开发承诺**：作者不对后续的开发计划、排期、功能路线或是否继续维护作任何承诺；项目可能随时放缓、暂停或归档。
> - **风险自担**：使用本应用产生的任何后果（包括但不限于系统界面异常、通知丢失、功耗变化）由使用者自行承担；启用 root / Xposed 模块本身存在风险，请自行评估。
> - **无关联声明**：本项目与 Google、Android、一加及文中提及的任何厂商/项目无隶属关系；各商标归其各自所有者所有。
> - **用途自决**：项目用途由使用者自行决定，开发者不对任何滥用行为负责。

<a name="-ai-使用声明--ai-disclosure"></a>

## AI 使用声明

本项目不含任何人类成分。本项目的绝大多数代码和文档由 AI 完成，维护者负责提出需求、审阅与验收。图标素材和上游规则保留各自的署名与许可。

## ⚖️ 开源协议

本项目采用 [AGPL-3.0](LICENSE) 协议开源。

- 通知图标规则资源来自 [ANIP](https://github.com/BetterAndroid/android-notification-icon-project)（前 ANIA）：ANIA 时期以 AGPL-3.0 授权，现 ANIP 以 Apache-2.0 授权；均以运行时下载方式使用，不内置分发
- PICP 图标资产按需下载供用户个人使用，不重分发（详见其仓库说明）

### 第三方开源组件

安装包（APK）里带有以下开源组件，版权归各自的作者所有，均以 [Apache-2.0](https://www.apache.org/licenses/LICENSE-2.0) 授权。清单取自正式构建的运行时依赖，每个模块都核对过它的 POM 声明或包内许可文件；这里按项目归并：

| 组件 | 用途 | 项目 |
|---|---|---|
| AndroidX / Jetpack Compose（Material 3、Navigation、Lifecycle、Activity、AppCompat、Core 等） | 界面与基础组件 | [developer.android.com/jetpack](https://developer.android.com/jetpack) |
| Kotlin 标准库、协程库与序列化库 | 语言运行时、异步与数据解析 | [kotlinlang.org](https://kotlinlang.org)、[github.com/Kotlin/kotlinx.coroutines](https://github.com/Kotlin/kotlinx.coroutines) |
| OkHttp / Okio | 网络请求 | [square.github.io/okhttp](https://square.github.io/okhttp/) |
| Coil | 图片加载 | [coil-kt.github.io/coil](https://coil-kt.github.io/coil/) |
| AndroidSVG | 渲染规则库里的 SVG 图标 | [BigBadaboom/androidsvg](https://github.com/BigBadaboom/androidsvg) |
| Accompanist | Compose 里显示 Drawable | [google/accompanist](https://github.com/google/accompanist) |
| Guava（listenablefuture）、JetBrains Annotations、JSpecify | 依赖库带入的并发工具与注解 | [google/guava](https://github.com/google/guava)、[JetBrains/java-annotations](https://github.com/JetBrains/java-annotations)、[jspecify/jspecify](https://github.com/jspecify/jspecify) |

编译期还引用了 [libxposed API](https://github.com/libxposed/api)（Apache-2.0）：它由 LSPosed 在运行时提供，不随安装包分发。

---

<div align="center">

如果这个项目对你有帮助，欢迎 ⭐ Star 支持

</div>
