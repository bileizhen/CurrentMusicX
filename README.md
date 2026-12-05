<div align="center">

<img src=".github/img/icon.svg" width="88" height="88" alt="流声音乐图标">

# 流声音乐（CurrentMusicX）

**简体中文** · [English](README-en.md)

[CurrentMusic](https://github.com/backrooms-yrc/CurrentMusic) 的原生 Android 客户端，支持网易云音乐、QQ 音乐和 Navidrome / Emby 自建曲库。听歌时可查看逐字歌词，也能邀请好友一起听。

**[下载 Android 版](https://github.com/bileizhen/CurrentMusicX/releases/latest)** · [更新记录](https://github.com/bileizhen/CurrentMusicX/releases) · [反馈问题](https://github.com/bileizhen/CurrentMusicX/issues)

</div>

## 开始使用

1. 从发布页下载 APK，在 **Android 8.0 或更高版本**上安装。覆盖升级需要新旧版本签名一致。
2. 在首页左上角切换网易云或 QQ 音乐。QQ 音乐支持手机号登录，也可用 QQ 或 QQ 音乐扫码。
3. 音源和歌词可在「设置 → 音源与网络」分别选择。使用自己的服务器时，在同一页打开「自建曲库」连接 Navidrome 或 Emby，之后从「我的 → 音乐服务」进入。

## 从源码构建

界面使用 Kotlin、Jetpack Compose 和 COUI。构建需要 JDK 21、Android SDK Platform 37.0、Build Tools 35.0.0、NDK 30.0.16248370 和 CMake 4.1.2。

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
