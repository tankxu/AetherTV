# Aether TV

[![License: AGPL-3.0](https://img.shields.io/github/license/tankxu/AetherTV?color=blue)](LICENSE)
![Platform](https://img.shields.io/badge/platform-Fire%20TV%20%C2%B7%20Android%20TV-FF9900?logo=android&logoColor=white)
![Kotlin](https://img.shields.io/badge/Kotlin-7F52FF?logo=kotlin&logoColor=white)
![Min SDK](https://img.shields.io/badge/minSdk-25-brightgreen)
[![Last commit](https://img.shields.io/github/last-commit/tankxu/AetherTV)](https://github.com/tankxu/AetherTV/commits/main)

Fire TV Stick / Android TV 上看 YouTube 的盒子 App：一个全屏 WebView 直接打开 YouTube 官方 TV 网页（`https://www.youtube.com/tv`），全程遥控器操作。

- applicationId：`com.tankxu.aethertv`
- 最低系统：Android 7.1 / API 25（Fire OS 6）
- 依赖：`androidx.webkit`（在页面脚本之前注入去广告脚本）和 ZXing core（首页显示手机遥控地址的二维码）
- 姊妹项目：[Aether](https://github.com/tankxu/Aether)，追求沉浸感的 iOS 浏览器

## 下载

直接安装包：[release/AetherTV-0.2.1.apk](https://github.com/tankxu/AetherTV/raw/main/release/AetherTV-0.2.1.apk)（正式签名，Android 7.1 及以上的手机、平板、Fire TV、Android TV 均可安装）。在设备浏览器里打开链接下载，打开后允许"安装未知应用"即可。

## 首页

- 网站：YouTube、YouTube Music、哔哩哔哩。YouTube Music 没有单独的电视网页（电视上只是 YouTube 电视界面里的「音乐」标签），这里直接打开 music.youtube.com，遥控优先时默认飞鼠。
- 右上角「遥控优先」开关（默认开）：开着时 YouTube 用电视界面，B 站和 YouTube Music 默认飞鼠；在平板上用触屏就关掉，不再自动出光标。YouTube 两种模式都用电视界面：手指左右 / 上下滑会转成方向键，滑得越远翻得越多，甩一下多翻几格，轻点照常点击。

## 遥控器

| 遥控器按键 | 行为 |
| --- | --- |
| 方向键 / 确认键 | 原样交给网页（TV 页面原生支持焦点导航） |
| 返回键 | 不在首页时转成 Escape（keyCode 27）交给网页；在首页时连按两次退出 |
| 播放/暂停 | 网页收到 MediaPlayPause（keyCode 179） |
| 快进 / 快退 | WebView 转成 keyCode 228 / 227（与 YouTube 官方 Cobalt 客户端一致） |

## 构建

依赖下载和构建分开：先联网只下载依赖，再断网构建，构建期间第三方代码碰不到网络。下面的 `safe-build` 是作者本机的断网沙箱包装脚本，没有它时直接运行后面的 `./gradlew` 命令即可：

```bash
export JAVA_HOME=/opt/homebrew/opt/openjdk@17

# 1. 联网：只下载依赖（新增或修改依赖后才需要）
./gradlew --no-daemon -I gradle/fetch-deps.init.gradle :app:fetchDeps

# 2. 断网构建。Gradle 的 client 和 daemon 之间走 127.0.0.1 的 TCP，所以要用 --loopback（外网仍然全断）
safe-build --loopback -- ./gradlew --no-daemon assembleDebug --offline
```

构建产物：`app/build/outputs/apk/debug/app-debug.apk`

## 发布

推送 `v*` 标签（如 `git tag v0.1.1 && git push origin v0.1.1`）会触发 `.github/workflows/release.yml`：用正式签名构建 APK，并发布到 [Releases](https://github.com/tankxu/AetherTV/releases)。发布前先把 `versionCode` / `versionName` 调高。

需要在仓库 Settings → Secrets and variables → Actions 中配置：

| Secret | 内容 |
| --- | --- |
| `AETHERTV_KEYSTORE_B64` | release keystore 的 base64（`base64 -w0 aethertv-release.jks`） |
| `AETHERTV_KEYSTORE_PASSWORD` | keystore 与 key 的密码（key alias 为 `aethertv`） |

手机、平板可以直接在浏览器里打开 Releases 页面下载 APK 安装（需允许"安装未知应用"）。

## 安装到 Fire TV

### 1. 在 Fire TV 上打开 ADB 调试

1. 设置 → **我的 Fire TV**（My Fire TV）→ **关于**（About）。
2. 选中设备名（如 "Fire TV Stick 4K"），连按 **7 次** 确认键，直到提示"您已成为开发者"。
3. 返回 **我的 Fire TV** → **开发者选项**（Developer Options）：
   - 打开 **ADB 调试**（ADB debugging）；
   - 打开 **安装未知来源应用**（Apps from Unknown Sources / Install unknown apps）。
4. 设置 → **我的 Fire TV** → **关于** → **网络**，记下 IP 地址。

> 旧版 Fire OS 的路径可能是 设置 → 设备 → 开发者选项。

### 2. 从电脑连接并安装

```bash
adb connect <Fire TV 的 IP>:5555
# 第一次连接时电视上会弹出"允许 USB 调试？"，用遥控器选择"允许"（建议勾选"始终允许"）
adb devices                 # 状态应为 device，若为 unauthorized 说明还没在电视上点允许
adb install -r app-debug.apk
```

安装后在 Fire TV 主页的"应用"列表里找到 **Aether TV**（可以移到首页第一排）。也可以用命令行启动：

```bash
adb shell am start -n com.tankxu.aethertv/.MainActivity
```

### macOS 上 adb 报 "No route to host"

`ping` 和 `nc -z <IP> 5555` 都通、只有 adb 报 `No route to host` 时，通常是 macOS 的"本地网络"权限拦住了 adb：
到 系统设置 → 隐私与安全性 → 本地网络，允许运行 adb 的终端 App，然后执行 `adb kill-server` 再连接。

## 调试

- debug 包可以临时换 UA 或起始地址：
  `adb shell am start -n com.tankxu.aethertv/.MainActivity --es ua "<UA>" --es url "https://www.youtube.com/tv#/watch?v=<id>"`
- 查看 WebView 版本：`adb shell dumpsys package com.amazon.webview.chromium | grep versionName`
  （Android TV 上是 `com.google.android.webview`）
- debug 包的 WebView 可用 Chrome `chrome://inspect` 远程调试；控制台执行 `__aetherTvPruned()` 可以看去广告脚本剥掉了多少次广告字段。

## 许可证

[GNU AGPL-3.0](https://www.gnu.org/licenses/agpl-3.0.html)，全文见 [LICENSE](LICENSE)。

Copyright (C) 2026 Tank Xu
