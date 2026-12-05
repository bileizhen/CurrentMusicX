<div align="center">

<img src=".github/img/icon.svg" width="88" height="88" alt="CurrentMusicX icon">

# CurrentMusicX (流声音乐)

[简体中文](README.md) · **English**

A native Android client for [CurrentMusic](https://github.com/backrooms-yrc/CurrentMusic). Play music from NetEase Cloud Music, QQ Music, or your own Navidrome or Emby library. Follow word-by-word lyrics or invite a friend to listen together.

**[Download for Android](https://github.com/bileizhen/CurrentMusicX/releases/latest)** · [Release notes](https://github.com/bileizhen/CurrentMusicX/releases) · [Report an issue](https://github.com/bileizhen/CurrentMusicX/issues)

</div>

## Getting started

1. Download the APK from the release page and install it on **Android 8.0 or later**. To upgrade in place, both versions must use the same signing key.
2. Switch between NetEase and QQ Music at the top left of the home screen. For QQ Music, sign in with a phone number or scan a QR code with QQ or QQ Music.
3. Choose audio and lyric sources separately under **Settings → Sources & Network**. To connect your own server, open **Self-hosted libraries** on that page and add Navidrome or Emby. Your library then appears under **Me → Music services**.

## Build from source

The interface uses Kotlin, Jetpack Compose, and COUI. To build, use JDK 21, Android SDK Platform 37.0, Build Tools 35.0.0, NDK 30.0.16248370, and CMake 4.1.2.

```bash
./gradlew :app:assembleDebug
```

In Windows PowerShell, use `.\gradlew.bat` instead of `./gradlew`. The APK is written to `app/build/outputs/apk/debug/app-debug.apk`. Add `-PisolatedDebug=true` to install it alongside the official app.

## License and privacy

The project uses [GPL-3.0-only](LICENSE). The lyric animation and play/pause transitions ported from Folia use [AGPL-3.0-only](app/src/main/assets/legal/AGPL-3.0.txt). See the [third-party notices](THIRD_PARTY_NOTICES.md) and [privacy notice](PRIVACY.md).

[![Powered by CurrentMusic Engine](https://music.20110208.xyz/cm/badges/powered-by.svg?lang=en&v=3)](https://music.20110208.xyz/home/engine/)

## Visitor count

<div align="center">

![Visitor count](https://count.getloli.com/@bileizhen_CurrentMusicX?name=bileizhen_CurrentMusicX&theme=original-new&padding=7&offset=0&align=center&scale=1&pixelated=1&darkmode=auto)

</div>

## Star history

<div align="center">
<a href="https://www.star-history.com/?repos=bileizhen%2Fcurrentmusicx&type=date&legend=bottom-right">
 <picture>
   <source media="(prefers-color-scheme: dark)" srcset="https://api.star-history.com/chart?repos=bileizhen/currentmusicx&type=date&theme=dark&legend=bottom-right" />
   <source media="(prefers-color-scheme: light)" srcset="https://api.star-history.com/chart?repos=bileizhen/currentmusicx&type=date&legend=bottom-right" />
   <img alt="GitHub star history for CurrentMusicX" src="https://api.star-history.com/chart?repos=bileizhen/currentmusicx&type=date&legend=bottom-right" />
 </picture>
</a>
</div>
