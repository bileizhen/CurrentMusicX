<div align="center">

<img src=".github/img/icon.svg" width="88" height="88" alt="流声音乐图标">

# 流声音乐
**CurrentMusicX**

**流声音乐，让每一份热爱，都有回响。**

**简体中文** · [English](README-en.md)

  [![Downloads](https://img.shields.io/github/downloads/bileizhen/CurrentMusicX/total?style=social)](https://github.com/bileizhen/CurrentMusicX/releases)
  [![Stable release](https://img.shields.io/github/v/release/bileizhen/CurrentMusicX?label=Release)](https://github.com/bileizhen/CurrentMusicX/releases/latest)
  [![Language: Kotlin](https://img.shields.io/badge/Language-Kotlin-7F52FF?style=flat&amp;logo=kotlin&amp;logoColor=white)](https://kotlinlang.org/)
  [![COUI](https://img.shields.io/badge/UI-COUI%202.3.0-0A59F7.svg)](https://github.com/suqi8/coui)
  [![Android Min SDK](<https://img.shields.io/badge/Android-8.0%2B%20-brightgreen.svg?logo=android>)](https://android.com)
  [![QQ群](https://img.shields.io/badge/QQ群-946064821-blue)](https://qm.qq.com/q/TwdlgEQMk6)


**[下载 APK](https://github.com/bileizhen/CurrentMusicX/releases/latest)** · [更新记录](https://github.com/bileizhen/CurrentMusicX/releases) · [反馈问题](https://github.com/bileizhen/CurrentMusicX/issues)

</div>

## 界面预览

<p align="center">
  <a href=".github/img/home.jpg"><img src=".github/img/home.jpg" width="28%" alt="首页：每日推荐与多平台入口"></a>
  <a href=".github/img/discover.jpg"><img src=".github/img/discover.jpg" width="28%" alt="发现页：每日推荐与曲风分类"></a>
  <a href=".github/img/player.jpg"><img src=".github/img/player.jpg" width="28%" alt="播放页：沉浸式封面与播放控件"></a>
</p>
<p align="center">
  <a href=".github/img/lyrics.jpg"><img src=".github/img/lyrics.jpg" width="28%" alt="歌词页：逐字高亮与中文翻译"></a>
  <a href=".github/img/mine.jpg"><img src=".github/img/mine.jpg" width="28%" alt="我的：个人主页与听歌统计"></a>
</p>
<p align="center"><sub>首页 · 发现 · 播放 · 歌词 · 我的｜截自 1.3.8 版，点图可放大。</sub></p>

## 主要功能

| 功能 | 使用场景 |
| --- | --- |
| 音乐库 | 在网易云音乐、QQ 音乐、酷狗音乐、汽水音乐和哔哩哔哩之间切换，扫描本地音乐，或连接 Navidrome / Emby。 |
| 歌词 | 自动匹配逐字歌词和翻译；匹配不准时，可手动选词或导入歌词文件。 |
| 一起听 | 通过网易云邀请好友，共享播放队列，同步切歌。 |

## 下载与使用

1. 从发布页下载 APK，在 **Android 8.0 或更高版本**上安装。覆盖升级需要新旧版本签名一致。
2. 在首页左上角选择音乐平台。QQ 音乐支持手机号登录，也可用 QQ 或 QQ 音乐扫码；汽水音乐用汽水音乐 App 扫码登录，未登录仍可浏览和搜索，登录后才能播放并同步「我喜欢」。酷狗音乐无需登录即可搜索歌曲、浏览榜单，登录后可同步「我喜欢」和云歌单。哔哩哔哩支持扫码登录，部分视频登录后才能播放。
3. 音源和歌词可在「设置 → 音源与网络」分别选择。使用自己的服务器时，在同一页打开「自建曲库」连接 Navidrome 或 Emby，之后从「我的 → 音乐服务」进入。

## 从源码构建

流声音乐是 [CurrentMusic](https://github.com/backrooms-yrc/CurrentMusic) 的原生 Android 客户端，界面使用 Kotlin、Jetpack Compose 和 COUI。构建需要 JDK 21、Android SDK Platform 37.0、Build Tools 35.0.0、NDK 30.0.16248370 和 CMake 4.1.2。

```bash
./gradlew :app:assembleDebug
```

Windows PowerShell 请将 `./gradlew` 换为 `.\gradlew.bat`。生成的 APK 位于 `app/build/outputs/apk/debug/app-debug.apk`；如需与正式版并存，构建时加上 `-PisolatedDebug=true`。

## 开源与隐私

项目代码采用 [GPL-3.0-only](LICENSE)，移植自 Folia 的歌词动画和播放转场组件采用 [AGPL-3.0-only](app/src/main/assets/legal/AGPL-3.0.txt)。详见[第三方声明](THIRD_PARTY_NOTICES.md)与[隐私说明](PRIVACY.md)。

[![由流声引擎驱动](https://music.20110208.xyz/cm/badges/powered-by.svg?v=3)](https://music.20110208.xyz/home/engine/)

## 浏览量

<div align="center">

![访问统计](https://count.getloli.com/@bileizhen_CurrentMusicX?name=bileizhen_CurrentMusicX&theme=original-new&padding=7&offset=0&align=center&scale=1&pixelated=1&darkmode=auto)

</div>

## Star 历史

<div align="center">
<a href="https://www.star-history.com/?repos=bileizhen%2Fcurrentmusicx&type=date&legend=bottom-right">
 <picture>
   <source media="(prefers-color-scheme: dark)" srcset="https://api.star-history.com/chart?repos=bileizhen/currentmusicx&type=date&theme=dark&legend=bottom-right" />
   <source media="(prefers-color-scheme: light)" srcset="https://api.star-history.com/chart?repos=bileizhen/currentmusicx&type=date&legend=bottom-right" />
   <img alt="CurrentMusicX 的 GitHub Star 历史" src="https://api.star-history.com/chart?repos=bileizhen/currentmusicx&type=date&legend=bottom-right" />
 </picture>
</a>
</div>
