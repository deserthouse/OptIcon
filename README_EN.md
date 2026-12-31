<div align="center">

<picture>
  <source media="(prefers-color-scheme: dark)" srcset="assets/icon_dark.png">
  <img src="assets/icon_light.png" width="96" alt="OptIcon">
</picture>

# OptIcon

An LSPosed module that gives Android notification icons a consistent Material You style.

[Installation](#-installation) · [Screenshots](#-screenshots) · [Compatibility](#-compatibility)

[![License](https://img.shields.io/badge/License-AGPL%20v3-blue.svg)](LICENSE) [![Platform](https://img.shields.io/badge/Platform-Android%2012%2B-green.svg)](#-compatibility) [![API](https://img.shields.io/badge/LSPosed-API%20102-orange.svg)](https://github.com/libxposed/api) [![Release](https://img.shields.io/github/v/release/deserthouse/OptIcon?include_prereleases&color=yellow&style=flat-square)](https://github.com/deserthouse/OptIcon/releases)

[简体中文](README.md) · **English**

</div>

---

## 📸 Screenshots

<p align="center">
  <img src="docs/screenshots/list_current.png" width="30%" alt="App list"/>
  <img src="docs/screenshots/detail.png" width="30%" alt="App detail"/>
  <img src="docs/screenshots/list_dark.png" width="30%" alt="Dark mode"/>
</p>

## ✨ Features

### Three-tier icon supply strategy

| Strategy | Description | Source |
|---|---|---|
| **Notification icon adaptation** | Ready-to-use rule set covering mainstream apps | [Android Notification Icon Project](https://github.com/BetterAndroid/android-notification-icon-project) (ANIP, formerly ANIA) |
| **Adaptive asset import** | Layered extraction from third-party icon packs or system adaptive icons | Local + [Perfect-Icons-Completion-Project](https://github.com/pzcn/Perfect-Icons-Completion-Project) (PICP) |
| **Algorithmic redraw** | Corner-sampling self-filter algorithm — generates compliant icons even without rules; five sources (app own icon / captured original / local upload / Material icon library / Emoji text) with slider fine-tuning, switchable in one flat source picker | Built-in engine |

### Runtime compliance detection

Whenever an app posts a notification, OptIcon automatically evaluates whether its native icon is compliant and tags it as "Compliant / Non-compliant" in the app list — so you can see exactly which apps are breaking your status bar consistency.

### More

- 🔴 **Heads-up, three paths** — replacement across the shade list, heads-up banners, and lock screen (coverage as verified per release)
- 🎨 **Material You dynamic color** — light & dark themes following the system wallpaper palette
- ⚡ **Hot reload** — icon changes apply without restarting; monitored by FileObserver
- 🌐 **Multilingual ready** — Chinese/English out of the box, extensible to any language
- 🔒 **Optional networking** — rule sets are downloaded on demand, and background auto-update is opt-in; no subscription, no telemetry, nothing uploaded

## 🚀 Installation

[Download the stable release](https://github.com/deserthouse/OptIcon/releases/latest) · [All releases, including prereleases](https://github.com/deserthouse/OptIcon/releases) · [Changelog](CHANGELOG.md)

### Requirements

- Android 12+ (API 31, the first Material You release)
- Rooted device with [Magisk](https://github.com/topjohnwu/Magisk) (Zygisk) / KernelSU / SukiSU
- [LSPosed](https://github.com/LSPosed/LSPosed) v2.0+ (libxposed API 102)

### Steps

1. Install the OptIcon APK
2. Enable the module in LSPosed Manager and check **System UI** as its scope
3. Restart SystemUI (or reboot)
4. Open OptIcon and sync the rule set in Settings
5. Pick an app in the list → choose a strategy → save

## ❓ FAQ

**Q: Enabled but nothing changes?**

A: Check in order: ① is the module enabled in LSPosed Manager; ② is **System UI** checked as its scope — the scope checkbox can silently drop after reinstalling or updating the module, and this is the number-one suspect; ③ after changing the scope, restart SystemUI (or reboot).

**Q: Do icon changes require a restart?**

A: No. Rules and baked icons are watched by FileObserver in real time and apply on save; if it doesn't take effect on a particular ROM, restarting SystemUI is enough.

**Q: Something looks off on MIUI / OnePlus / other custom ROMs?**

A: The project is developed against AOSP as the mainline, with OOS (OnePlus 15) as the primary real-device environment; vendor-specific behavior (MIUI / HyperOS / ColorOS, etc.) may cause differences, and per-vendor adaptation is not guaranteed.

**Q: Does it phone home?**

A: It only accesses the corresponding repositories when you explicitly sync the rule set or download icon assets; if you enable "Auto lib update (background)" in settings (off by default), the SystemUI process periodically checks whether the **official upstream rule library** has a new version — each check fetches a tiny manifest, and the bundle is downloaded only when there is something new (it always uses the official library, whatever rule source is selected; not while the module's master switch is off). Beyond that it makes no network requests; no subscriptions, no telemetry, no crash reporting, nothing uploaded.

**Q: Why a night heron as the icon?**

A: Because I want to.

## 📊 Compatibility

| Item | Support |
|---|---|
| Minimum | Android 12 (API 31) |
| Target | Android 17 (API 37) |
| Verified | API 36 end-to-end (AOSP emulator + LSPosed v2.2.0); Android 17 (OOS real device): in verification |
| Custom ROMs | AOSP as the mainline; OOS (OnePlus 15) as the primary real-device environment — others theoretically work, untested |

## 🛠️ How it works

```
┌────────────┐   rules / baked icons    ┌──────────────────┐
│  OptIcon   │ ───────────────────────▶ │  Download/OptIcon │  (shared public dir)
│ (app proc) │     MediaStore writes    │ (icons / switches) │
└────────────┘                          └────────┬─────────┘
                                                 │ direct File API reads
┌────────────┐   hook createIcons                ▼
│  SystemUI  │ ◀──── replace smallIcon ── IconManager pipeline
└────────────┘   (heads-up / shade / lock screen)
```

- **In-app write path**: the app writes to a shared public directory via MediaStore; the SystemUI hook reads it directly (the mass-deployment pattern proven by [Iconify](https://github.com/MohamedRejworkshop/Iconify))
- **In-SystemUI path**: the SystemUI process downloads the rule set by itself (ANIP architecture, zero cross-process traffic)
- **Compliance detection**: piggybacks on the existing createIcons hook (no extra call sites), measuring the original icon's monochromaticity at low cost

## 🤝 Credits

Special thanks to the following projects and developers (mirrors the in-app credits):

- **[BetterAndroid / Android Notification Icon Project](https://github.com/BetterAndroid/android-notification-icon-project)** (formerly AndroidNotifyIconAdapt / ANIA) — special thanks to fankes for generously authorizing this project to use the adaptation rule set of the "Android Notification Icon Standard Adaptation" project, which is now maintained by the BetterAndroid organization.
- **[pzcn / Perfect-Icons-Completion-Project](https://github.com/pzcn/Perfect-Icons-Completion-Project)** — thanks to the PICP team for their selfless contribution to the Android icon ecosystem.
- **[Howard20181 / NotificationIconFix](https://github.com/Howard20181/NotificationIconFix)** — thanks to Howard20181; the technical approach was an important source of inspiration.
- **[MohamedRejworkshop / Iconify](https://github.com/MohamedRejworkshop/Iconify)** — thanks to Iconify; its cross-process icon delivery pipeline (shared-directory pattern) served as an architecture reference.
- **[LSPosed Team](https://github.com/LSPosed)** — the foundation of everything. Thank you.

## 🔐 Permission disclosure (QUERY_ALL_PACKAGES)

OptIcon requests the `QUERY_ALL_PACKAGES` permission **solely to enumerate installed apps that may send notifications**, so the user can configure icon strategies per app — notifications do not only come from apps with launcher entries (on a real device, 41% of packages lack a launcher activity, including high-frequency notifiers like Play services). OptIcon collects nothing, uploads nothing, and contains no telemetry.

## ⚠️ Disclaimer

> This is a **hobby project** provided "as is", without any express or implied warranty.
>
> - **No functional guarantees**: the author makes no promise that any feature works on your device, ROM, or OS version; vendor-specific behavior (MIUI / ColorOS / HyperOS, etc.) may cause unpredictable differences.
> - **No development commitments**: the author makes no commitments regarding future plans, schedules, roadmaps, or continued maintenance; the project may slow down, pause, or be archived at any time.
> - **Use at your own risk**: any consequence of using it (including but not limited to SystemUI issues, lost notifications, or battery impact) is at the user's own risk. Enabling root / Xposed modules carries inherent risks.
> - **No affiliation**: this project is not affiliated with Google, Android, OnePlus, or any vendor/project mentioned; all trademarks belong to their respective owners.
> - **Your call**: how you use it is entirely up to you; the developer is not responsible for any misuse.

<a name="-ai-disclosure"></a>

## AI disclosure

This project contains no human ingredients. AI produced the vast majority of the project’s code and documentation. The maintainer sets requirements and reviews the results. Upstream icon assets and rules retain their own credits and licenses.

## ⚖️ License

This project is open-sourced under the [AGPL-3.0](LICENSE) license.

- Notification icon rule resources come from [ANIP](https://github.com/BetterAndroid/android-notification-icon-project) (formerly ANIA): licensed AGPL-3.0 during the ANIA era and Apache-2.0 under ANIP; consumed via runtime download, never bundled or redistributed
- PICP icon assets are downloaded on demand for personal use and are not redistributed (see its repository for details)

### Third-party open-source components

The APK contains the following open-source components. They are copyright their respective authors and licensed under the [Apache-2.0](https://www.apache.org/licenses/LICENSE-2.0) license. The list is taken from the runtime dependencies of the release build; every module was checked against the license declared in its POM or embedded in the package, and they are grouped by project here:

| Component | Used for | Project |
|---|---|---|
| AndroidX / Jetpack Compose (Material 3, Navigation, Lifecycle, Activity, AppCompat, Core, …) | UI and core components | [developer.android.com/jetpack](https://developer.android.com/jetpack) |
| Kotlin standard library, coroutines and serialization | Language runtime, async, data parsing | [kotlinlang.org](https://kotlinlang.org), [Kotlin/kotlinx.coroutines](https://github.com/Kotlin/kotlinx.coroutines) |
| OkHttp / Okio | Networking | [square.github.io/okhttp](https://square.github.io/okhttp/) |
| Coil | Image loading | [coil-kt.github.io/coil](https://coil-kt.github.io/coil/) |
| AndroidSVG | Rasterizing the rule library's SVG icons | [BigBadaboom/androidsvg](https://github.com/BigBadaboom/androidsvg) |
| Accompanist | Drawing Drawables in Compose | [google/accompanist](https://github.com/google/accompanist) |
| Guava (listenablefuture), JetBrains Annotations, JSpecify | Concurrency helper and annotations pulled in by dependencies | [google/guava](https://github.com/google/guava), [JetBrains/java-annotations](https://github.com/JetBrains/java-annotations), [jspecify/jspecify](https://github.com/jspecify/jspecify) |

The [libxposed API](https://github.com/libxposed/api) (Apache-2.0) is referenced at compile time only: it is provided by LSPosed at runtime and not shipped in the APK.

---

<div align="center">

If this project helps you, a ⭐ is appreciated

</div>
