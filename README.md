# Orbit EasyTier for Android

[![GitHub release](https://img.shields.io/github/v/release/amelia4angela/orbit-easytier-android)](https://github.com/amelia4angela/orbit-easytier-android/releases)
[![Platform](https://img.shields.io/badge/Android_6+-6a0dad?logo=android&label=minSdk)](https://developer.android.com/about/versions/marshmallow)
[![UI](https://img.shields.io/badge/UI-Jetpack_Compose-7C3AED?logo=jetpackcompose)](https://developer.android.com/jetpack/compose)
[![License](https://img.shields.io/badge/license-Apache_2.0-blue.svg)](LICENSE)
[![Downloads](https://img.shields.io/github/downloads/amelia4angela/orbit-easytier-android/total?color=success)](https://github.com/amelia4angela/orbit-easytier-android/releases)


---

## 📱 按你的系统选版本（先看这里）

| 你的 Android 版本 | 安装哪个 | 下载 |
|:---|:---|:---|
| **Android 13 及以上** | **1.0.x 液态玻璃分支**（视觉重构主线） | [⬇ 前往 Releases](https://github.com/amelia4angela/orbit-easytier-android/releases) |
| **Android 6.0 ~ 12** | **0.1.x 老设备分支**（当前最新 v0.1.8，长期维护） | **➡️ [直接下载 Orbit-v0.1.8.apk](https://github.com/amelia4angela/orbit-easytier-android/releases/download/v0.1.8/Orbit-v0.1.8.apk)** |

> ⚠️ **安卓 6 ~ 12 请留在 0.1.x 分支**
> 从 **v1.0.0** 起项目专注 iOS 26 Liquid Glass 渲染（`minSdk` 提升到 **33**），安卓 6~12 安装会直接失败（提示「应用未安装」）。**0.1.x 是老设备的长期支持分支**，会继续维护修 bug，请跟随这一支更新。
>
> ✅ **网络体验完全一致，两条分支只差视觉**
> **1.0.x** 只是把界面重做成液态玻璃质感（玻璃折射、色散、弹性动效、可拖拽胶囊导航），**不会让网络更快，也不会更慢**。EasyTier 组网、P2P 打洞、节点管理、DNS 下发、配置导入导出、通知栏快捷开关——与 0.1.x 一模一样。
>
> 📌 **一句话**：老设备锁定 **0.1.x（当前 v0.1.8）**，功能上零损失。

---

[EasyTier](https://github.com/EasyTier/EasyTier) 的 Android 客户端，**不是简单套壳** —— 界面从头重做，补上官方版本缺的几块实用功能，网络核心仍是官方那套 Rust 引擎。

> **关于版本**：本项目**没有 2.0 计划**，不要在等 2.0。所有开发都在 1.0.x（稳定版）和 0.1.x（开发版）上持续进行。
>
> **关于 Android 6**：**会一直更新 Android 6（API 23）支持**。不会为了追新特性把老设备踢下车，minSdk 长期保持 23。

---

## 和官方版本的区别

官方 EasyTier 已有 Android 客户端（要求 **Android 7.0+ / API 24**）。Orbit 在它的基础上做的是「补齐 + 重做」：

| | 官方 Android | **Orbit** |
|:--|:--:|:--:|
| 最低系统 | 7.0+ (API 24) | **6.0+ (API 23)** |
| 界面 | 系统默认控件 | **全新设计的 Compose UI**，双主题 |
| 材质 | — | **液态玻璃引擎**（Android 13+ 可用，12 及以下自动降级） |
| **出口 IP 展示** | — | **有**：直接看到设备公网出口 IP |
| **DNS 下发** | — | **有**：自定义 DNS 直接推进 TUN 接口 |
| 配置编辑 | 基础 | **完整表单 + TOML 双向编辑** |
| P2P 状态 | 纯文字 | **标签化区分 P2P / 中继** |
| 实时面板 | — | **速率、延迟、节点、日志** |

**最核心的一句话**：官方是能跑，Orbit 是能用得舒服。

---

## 三个重点功能

### 出口 IP 展示

不是隧道里的虚拟 IP，而是**手机浏览网页时在公网上露出的那个地址**。

排查问题特别有用：接了代理/组网之后，到底是从哪出去的、走的哪个出口节点，一眼能看到，不用另外开网页查 IP。

### DNS 下发

把自定义 DNS 直接下发进 TUN 接口，**整台设备的 DNS 走你指定的地址**，不用每台设备单独设。

配置里是一张独立的功能卡，带总开关。默认值 `10.144.144.1` 就是照着这个思路留的 —— 把 DNS 指到组网内的 DNS 服务（比如 AdGuard Home），全组设备共享去广告规则。

### 全新设计的界面

不是换个配色。整套 UI 是重写的：

- **双主题**（浅色 / 深色），跟随系统
- **液态玻璃材质引擎** —— 真实背景透射、高光描边、中性玻璃不带蓝染
- **按系统能力自动降级**：Android 13+ 用玻璃，12 及以下自动回落普通 Material —— 老设备不会为了好看而卡
- **可以手动关掉**：不想耗电就在设置里关掉玻璃，全 App 退回普通外观
- **尊重系统「减弱动画」**：关闭动画或进省电模式时，弹性/呼吸动画自动收敛
- **四个页面重新排布**：仪表盘 / 配置 / 日志 / 设置
- **折叠式卡片** —— 不常用的信息收起来，主界面只留当前需要的
- 中英双语，跟随系统语言

---

## 功能一览

- 📱 **Android 6.0 ~ 15** —— 从 2015 年的设备到最新的都能装
- 🎨 **全新 Compose UI** —— 双主题 + 液态玻璃（13+ 生效，可关闭）
- 🌐 **出口 IP 展示** —— 公网出口地址实时可见
- 🔧 **DNS 下发** —— 自定义 DNS 推进 TUN，整机生效
- 🛡️ **基于 VpnService** —— 标准 tun 虚拟网卡，免 root
- 🔒 **加密 P2P 组网** —— NAT 穿透、中继回退、端到端加密
- 🟢 **P2P / 中继识别** —— 实时标签区分
- 📊 **实时状态** —— IP、延迟、带宽、运行时长
- 📝 **日志查看** —— 可滚动、可暂停、可分享
- 🔄 **后台常驻** —— 前台服务，退出界面不掉线
- 🔋 **电池优化白名单** —— 不受 Doze 限制
- 🚨 **VPN 冲突检测** —— 检测到别的 VPN 会提示
- 📋 **多配置管理** —— 导入、导出、编辑、切换

---

## 版本与更新通道

两个通道，各自独立，互不干扰：

| 通道 | 当前版本 | 说明 |
|:--|:--|:--|
| **稳定版** | `v1.0.1` | 只推正式版，默认通道 |
| **开发版** | `v0.1.98` | 推开发中的构建，功能可能不稳定 |

App 内「设置 → 检查更新」可以切换通道，**默认通道跟随你装的包本身** —— 装稳定版包就默认查稳定版，装开发版包就默认查开发版。

[**⬇️ 下载最新版本**](https://github.com/amelia4angela/orbit-easytier-android/releases)

---

## 构建

```bash
git clone https://github.com/amelia4angela/orbit-easytier-android.git
cd orbit-easytier-android
./gradlew :orbit:assembleDebug
```

产物：`orbit/build/outputs/apk/debug/Orbit-v*.apk`

**环境**：Android SDK 34、JDK 17、NDK（或直接用仓库内预编译的 jniLibs）

---

## 技术栈

| 层 | 技术 |
|:--|:--|
| UI | Jetpack Compose + Material3 |
| 材质 | 自建液态玻璃渲染引擎（可关闭降级） |
| VPN | `VpnService.Builder` + tun 接口 |
| 核心 | EasyTier Rust 引擎，通过 JNI 调用（`libeasytier_jni.so`） |
| 通知 | 前台服务 + `NotificationCompat` |
| 构建 | Gradle + Kotlin |

---

## 友情链接

| 项目 | 说明 |
|:--|:--|
| [EasyTier](https://github.com/EasyTier/EasyTier) | 底层引擎，轻量级跨平台 P2P Mesh VPN |
| [Moonlight V+](https://github.com/qiin2333/moonlight-vplus/releases) | 增强版 Moonlight 游戏串流客户端 |
| [Sunshine 基地版](https://github.com/AlkaidLab/foundation-sunshine/releases) | 增强版 Sunshine 游戏串流服务端 |

---

## 致谢

网络核心完全来自 [EasyTier](https://github.com/EasyTier/EasyTier) —— NAT 穿透、加密、虚拟网卡都是他们的工作，本项目做的是把它包进一个用得顺手的 Android 界面。

## License

Apache 2.0
