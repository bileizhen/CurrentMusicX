<div align="center">

<img src=".github/img/icon.svg" width="88" height="88" alt="CurrentMusicX icon">

# CurrentMusicX (流声音乐)

**Listen to NetEase Cloud Music, QQ Music, KuGou Music, and your own library on Android**

[简体中文](README.md) · **English**

[![Latest stable release](https://img.shields.io/github/v/release/bileizhen/CurrentMusicX?label=Release&style=flat-square&color=1677FF)](https://github.com/bileizhen/CurrentMusicX/releases/latest)
![Android 8.0 or later](https://img.shields.io/badge/Android-8.0%2B-247A54?style=flat-square)

**[Download APK](https://github.com/bileizhen/CurrentMusicX/releases/latest)** · [Release notes](https://github.com/bileizhen/CurrentMusicX/releases) · [Report an issue](https://github.com/bileizhen/CurrentMusicX/issues)

</div>

## Screenshots

<p align="center">
  <a href=".github/img/home.jpg"><img src=".github/img/home.jpg" width="28%" alt="Home with daily recommendations and the platform switcher"></a>
  <a href=".github/img/discover.jpg"><img src=".github/img/discover.jpg" width="28%" alt="Discover page with daily picks and genre categories"></a>
  <a href=".github/img/player.jpg"><img src=".github/img/player.jpg" width="28%" alt="Player with full-screen artwork and playback controls"></a>
</p>
<p align="center">
  <a href=".github/img/lyrics.jpg"><img src=".github/img/lyrics.jpg" width="28%" alt="Lyrics with word-by-word highlighting and a Chinese translation"></a>
  <a href=".github/img/mine.jpg"><img src=".github/img/mine.jpg" width="28%" alt="Profile page with listening stats"></a>
</p>
<p align="center"><sub>Home · Discover · Player · Lyrics · Profile — captured on version 1.3.8. Select an image to enlarge it.</sub></p>

## Features

| Feature | What you can do |
| --- | --- |
| Library | Switch between NetEase Cloud Music, QQ Music, KuGou Music, Qishui Music, and Bilibili, scan local audio, or connect a Navidrome or Emby server. |
| Lyrics | Find word-timed lyrics and translations automatically. If the match is wrong, choose another result or import a lyric file. |
| Listen together | Invite a friend through NetEase to share a queue and change tracks in sync. |

## Download and setup

1. Download the APK from the release page and install it on **Android 8.0 or later**. To upgrade in place, both versions must use the same signing key.
2. Choose a music platform at the top left of the home screen. For QQ Music, sign in with a phone number or scan a QR code with QQ or QQ Music. On Qishui Music, scan to sign in with the Qishui Music app; you can browse and search while signed out, and sign-in is required to play tracks and sync your liked songs. On KuGou Music, search for tracks and browse charts without signing in, or sign in to sync liked tracks and cloud playlists. On Bilibili, sign in by QR code; some videos require sign-in to play.
3. Choose audio and lyric sources separately under **Settings → Sources & Network**. To connect your own server, open **Self-hosted libraries** on that page and add Navidrome or Emby. Your library then appears under **Me → Music services**.

## Build from source

CurrentMusicX is a native Android client for [CurrentMusic](https://github.com/backrooms-yrc/CurrentMusic), built with Kotlin, Jetpack Compose, and COUI. To build, use JDK 21, Android SDK Platform 37.0, Build Tools 35.0.0, NDK 30.0.16248370, and CMake 4.1.2.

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
