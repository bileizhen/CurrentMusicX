# Windows x64 桌面版 1.6.27

Mac 桌面版 1.6.11 的独立移植，源自 CurrentMusicX d9bd105eea1b6d79c6b7f7ad4429ed3000bebe86。保留上游和 Mac 版既有版权、许可证及声明。Windows 特有的实现见 WindowsAudio.kt、WindowsVideo.kt、WindowsMedia.kt、LocalSessions.kt 和 launcher.c。保留 Mac 用户界面层，Windows 优先使用 WASAPI 共享模式，无可用端点时回退 Java Sound。通过 FFmpeg 和 JNA 调用系统设备与本机登录保护。FFmpeg 通过未静态链接的 JavaCPP 库加载。

## 从 macOS Apple Silicon 交叉构建

使用 JDK 21，设置 JAVA_HOME 和 PATH。需要 Python 3.9+、curl 和可联网的 Gradle。输出目录必须为空。

```sh
python3 -m venv toolsenv
toolsenv/bin/pip install ziglang==0.13.0 pillow==11.3.0 pefile
python3 deps.py
python3 fetch.py
bash exe.sh
bash gradlew dist
javac -cp 'build/dist/*' -d build WindowsSmoke.java
toolsenv/bin/python verify_pe.py
toolsenv/bin/python pack.py
```

默认输出到 outputs/Windows-1.6.27。adopt.json 记录所用的 Windows x64 JRE 的下载地址及 SHA-256。JRE 原始许可保留在 runtime/legal。deps.py 同时获取开发机用的 macOS FFmpeg 库，发行时只取 deps/common 和 deps/win。

## 验证

发行包中提供 Check-Windows.cmd，使用随机生成的测试数据调用 DPAPI，并检查 FFmpeg、Skia 和主界面类。此检查不会改动现有登录。仍需在 Windows 真机确认设备输出、系统媒体键、DPAPI 登录恢复、DPI 和显卡驱动兼容性。
