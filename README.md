# Tailscale 安卓中文版

个人维护的非官方客户端，包名为 `com.tailscale.ipn.zh`。简体中文随系统语言启用，深色主题跟随系统。首次使用需要单独授权 VPN 和登录。同一用户空间只能启用一个 VPN。

## 下载与更新

[下载最新正式版 APK](https://github.com/NingNuo08/tailscale-android-zh/releases/latest) · [查看上游兼容检查](https://github.com/NingNuo08/tailscale-android-zh/actions/workflows/upstream.yml)

**客户端 1.0.0 · 官方内核 1.106.7**。沿用此前 zh 测试版的包名和签名，可直接覆盖安装。请勿卸载旧版。与官方应用可同时安装，账号数据各自独立。

在「设置 → 关于 → 检查更新」手动查询正式版。此操作会连接 GitHub API，GitHub 可见请求 IP。检查不附带节点列表、账号或日志。需要更新时打开对应发布页，由用户下载并确认安装。

发布签名证书 SHA-256 为 `e8759b8802b9f985de6d2a1da9c8a2245f72deaf97f3c131afb87973dfe7f5b7`。第三方自行构建的安装包使用自己的密钥。

本项目与 Tailscale Inc. 无隶属关系。代码采用 [BSD-3-Clause](LICENSE)，保留上游版权及第三方许可。提交问题时请隐去设备、地址和凭据。

## 功能与历史版本

基于官方 Android 标签 `1.106.7-t6e0a772fa-gcadacfb78`。Android 8.0 及以上可安装。首页采用手机纵向布局，点击本机 IP 可复制，长按设备可打开操作菜单。
### 1.106.7-zh.3

底部保留仪表盘、设备、拓扑和日志。点击右上角齿轮打开设置。点按或横拖滑块切换页面，再点当前页面回到顶部。

底栏使用 [Kyant0 AndroidLiquidGlass](https://github.com/Kyant0/AndroidLiquidGlass) 的 Backdrop 2.0.1 和 Shapes 1.2.1，适配本项目的四页导航。Android 13 起支持折射，Android 12 支持背景模糊，更早版本使用高不透明度底色。许可见 android/src/main/assets/kyant。

### 1.106.7-zh.2

- 仪表盘每页最多六台在线对端，横滑翻页。蓝色上半圈为接收，绿色下半圈为发送。轻点某个节点查看它的速率，再点恢复总览。
- 采样只在界面处于前台时进行。速率由本机可见且在线的对端收发字节差计算，通常约 1.5 秒一次。计数重置或采样中断后重新建立基线。前台累计量不作为计费依据。
- 拓扑以手机为中心。线条表示对端在线，移动光点表示最近采样有流量。设备卡片只在内核报告近期活动时标注直连或中继。
- 在设备页按名称或 IP 搜索，点击在线状态测单台延迟，或对全部在线对端发起 Ping。结果为最近一次测量值，不表示下载带宽。长按卡片可打开原有菜单。
- 日志仅记录当前仪表盘会话的设备状态和测速事件，最多 150 条。离开页面后可能重置。眼睛按钮遮挡仪表盘的设备名和地址，其他页面及系统弹窗不在遮挡范围内。
- 保留官方出口选择、健康检查和设置入口。隐私遮挡开启时隐藏出口卡片。

## 跟进上游

GitHub Actions 每周一和提交变更时检查已固定版本的源码能否复原，并对更新的官方 Android 稳定版试应用补丁、检查翻译。结果见运行摘要。检查仅有读取权限，不自动合并、签名或发布。原版工作流保存在 .github/upstream-workflows 供参考。

版本配置在 `zh/version.properties`。客户端用独立的 X.Y.Z，主版本 1–999，次版本与修订号各 0–99。每次发包都要增加客户端版本，包括只升级内核时。内核更新后将通过验证的源码差异和 CORE_VERSION 一同提交。正式版标签用 vX.Y.Z，先上传 APK 再公开 Release。手机端只查询正式版。

在 Windows PowerShell 7 下准备 JDK 21、Go、Git、Python 3.10+ 和 Android SDK，将 JAVA_HOME、ANDROID_HOME 及 PATH 指向相应工具。当前需要 Android 37.0 平台和 36.0.0 构建工具。自行构建首次运行会生成个人签名，后续使用同一个 Windows 账号。

```powershell
pwsh -File zh/rebuild.ps1 -Version 1.106.7 -CheckOnly
pwsh -File zh/rebuild.ps1 -Version 1.106.7
```

将版本号换成官方稳定版。脚本在 .rebuild 下创建独立目录，匹配官方源码标签、应用界面补丁并检查中文资源。完整构建还会校验官方 APK 签名、用上游 Go 绑定生成 Java 接口、直接复用各架构 libgojni.so、执行单元测试、签名和比对内核哈希。输出目录在终端显示。上游改变接口、签名或资源键时需人工检查。脚本不会提交代码或自行发布。

本地签名保存在用户目录的 .android/tailscale-zh 中，密码使用 Windows DPAPI 保护。请保留密钥并在迁移电脑前妥善备份可恢复的密钥和口令。丢失签名会影响覆盖升级。官方商店不会更新此包。

## 维护范围

- zh/interface.patch 包含原有文件的差异。修改原有界面后需要同步此补丁。
- PhoneDashboard.kt、ui/dashboard、TrafficTest.kt、UpdateTest.kt、values/dashboard.xml 和 values-zh 为独立增量。
- 保留上游许可及原文说明。下文中的官方构建和下载说明适用于上游项目，中文版按上面的流程生成。

---

# Tailscale Android Client

https://tailscale.com

Private WireGuard® networks made easy

## Overview

This repository contains the open source Tailscale Android client.

## Using

#### Tailscale Packages

The latest stable release APK can be obtained from the [Tailscale Packages Stable Track](https://pkgs.tailscale.com/stable/#android).

Unstable releases can be obtained from the [Tailscale Packages Unstable Track](https://pkgs.tailscale.com/unstable/#android).

These APKs include all supported platforms and architectures.  For installing compact APKs, Android TV, or if you want automatic updates, visit the [Google Play Store](https://play.google.com/store/apps/details?id=com.tailscale.ipn).

#### Google Playstore

[<img src="https://play.google.com/intl/en_us/badges/images/generic/en-play-badge.png"
     alt="Get it on Google Play"
     height="80">](https://play.google.com/store/apps/details?id=com.tailscale.ipn)

Help us test new features and bug-fixes before they ship to all users! A [beta testing track](https://play.google.com/apps/testing/com.tailscale.ipn) is available on the Play Store. 

#### Amazon Appstore

The app can be downloaded from the [Amazon Appstore](https://www.amazon.com/dp/B0D38TRB3N) for Amazon Fire tablets and Fire TV devices.

#### F-Droid

The [F-Droid](https://f-droid.org/packages/com.tailscale.ipn/) project builds the source code in this repository and maintains independently-built APKs. Note that F-Droid builds are not released, updated, or verified by the Tailscale team.

## Preparing a build environment

There are several options for setting up a build environment. The Android Studio
path is the most useful path for longer term development.

In all cases you will need:

- Go runtime
- Android SDK
- Android SDK components (`make androidsdk` will install them)

### Android Studio

1. Install a Go runtime (https://go.dev/dl/).
2. Install Android Studio (https://developer.android.com/studio).
3. Start Android Studio, from the Welcome screen select "More Actions" and "SDK Manager".
4. In the SDK manager, select the "SDK Tools" tab and install the "Android SDK Command-line Tools (latest)".
3. Run `make androidsdk` to install the necessary SDK components.

If you would prefer to avoid Android Studio, you can also install an Android
SDK. The makefile detects common paths, so `sudo apt install android-sdk` is
sufficient on Debian / Ubuntu systems. To use an Android SDK installed in a
non-standard location, set the `ANDROID_SDK_ROOT` environment variable to the
path to the SDK.

If you installed Android Studio the tools may not be in your path. To get the
correct tool path, run `make androidpath` and export the provided path in your
shell.

#### Code Formatting

The ktmft plugin on the default setting should be used to autoformat all Java, Kotlin
and XML files in Android Studio.  Enable "Format on Save".

### Docker

If you wish to avoid installing software on your host system, a Docker based development strategy is available, you can build and start a shell with:

```sh
make docker-shell
```

Several other makefile recipes are available for setting up the proper build environment and running builds.

Note that the docker makefile recipes s will preserve the image and remove container on completion.
If changes are made to the build environment or toolchain, cached docker images may need to be rebuilt.
The docker build image name is parameterized in the makefile and changing it provides a simple means to do this.

### Nix

If you have Nix 2.4 or later installed, a Nix development environment can
be set up with:

```sh
alias nix='nix --extra-experimental-features "nix-command flakes"'
nix develop
```

The flake provides host tools such as Java, `make`, `curl`, and `git`, and
points the build at a repo-local Android SDK in `./android-sdk`. The SDK
directory is ignored by Git and is reused across builds.

On first use, install the Android SDK components:

```sh
make androidsdk
```

Then build normally:

```sh
make tailscale-debug
```

The debug APK is written to `./tailscale-debug.apk`.

For one-shot commands without entering an interactive shell:

```sh
nix develop --command make androidsdk
nix develop --command make tailscale-debug
```

For faster Kotlin-only iteration while avoiding the `gomobile bind` step:

```sh
nix develop --command bash -lc 'cd android && ./gradlew ktfmtCheck compileDebugKotlin'
```

  ## Integration tests
    
  In GitHub Actions, integration tests run automatically for pull requests that change relevant Android, Go, or build/test infrastructure code. They can also be triggered by adding the run-integration-test label to a pull request or manually through the Integration Test workflow. The UI smoke test runs as its own Smoke Test check on every pull request, and both checks also run three times a night on main.

## Building

```sh
make apk
make install
```

## Building a release

Use `make tag_release` to stamp the Play Store version code, update the version
name, and tag the current commit. The version code is derived from wall-clock
time (minutes since the Unix epoch) at release time and committed into
`android/build.gradle`, so it increases monotonically across all builds and
branches while staying fixed for any given commit.

We only guarantee to support the latest Go release and any Go beta or
release candidate builds (currently Go 1.14) in module mode. It might
work in earlier Go versions or in GOPATH mode, but we're making no
effort to keep those working.

## Developing on a Fire Stick TV

On the Fire Stick:

* Settings > My Fire TV > Developer Options > ADB Debugging > ON

Then some useful commands:
```
adb connect 10.2.200.213:5555
adb install -r tailscale-fdroid.apk
adb shell am start -n com.tailscale.ipn/com.tailscale.ipn.MainActivity
adb shell pm uninstall com.tailscale.ipn
```

## Bugs

Please file any issues about this code or the hosted service on
[the tailscale issue tracker](https://github.com/tailscale/tailscale/issues).

## Contributing

`under_construction.gif`

PRs welcome, but we are still working out our contribution process and
tooling.

We require [Developer Certificate of
Origin](https://en.wikipedia.org/wiki/Developer_Certificate_of_Origin)
`Signed-off-by` lines in commits.

## About Us

We are [Tailscale](https://tailscale.com). See
https://tailscale.com/company for more about us and what we're
building.

WireGuard is a registered trademark of Jason A. Donenfeld.
