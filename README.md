# 流声音乐桌面客户端

本目录包含 macOS Apple Silicon 与 Windows x64 客户端。两个独立的 Gradle 工程共用 `shared/src/main` 下的 Kotlin 代码及资源。构建时从仓库的 `app/src/main/res/font` 读取字体。请保留仓库目录结构。Android 的构建入口保持不变。

在搜索框左侧切换网易云音乐、QQ 音乐、酷狗音乐、汽水音乐或哔哩哔哩。在「设置 → 第三方账号登录」管理各平台账号。选择登录平台不会切换播放音源。网易云音乐需先登录流声账号。部分曲目需要登录或会员权限。首次测试请使用独立的系统用户，避免改动日常曲库和账号状态。

## macOS

在 Apple Silicon Mac 上安装 Xcode 命令行工具和 JDK 21，设置 JAVA_HOME。以下命令从仓库根目录运行。

```sh
cd desktop/macos
export PATH="$JAVA_HOME/bin:$PATH"
bash native.sh
bash gradlew releaseDist
bash package.sh
O="$PWD/outputs" bash dmg.sh
```

产物位于 `outputs/Mac-1.6.26`。本地构建使用临时签名，未公证。再次打包请使用空输出目录。

## Windows

在 macOS 上按 [交叉构建说明](windows/README-Build.md) 生成便携版。安装器另需 [.NET 构建工具](windows/installer/README.md)。Windows 设备上可运行便携版的 `Check-Windows.cmd` 进行基础检查。

## 验证范围与许可

建议分别检查切换平台、刷新二维码、登录恢复、搜索点播、暂停和切歌。QQ 音乐登录后的播放、各平台真人扫码授权、Windows 设备输出仍需实机测试。

保留各端 LICENSE、THIRD_PARTY_NOTICES.md、Windows 额外声明和 shared/src/main/resources/legal 中的许可证。移植代码沿用上游对应许可，涉及 Folia 的组件请参阅仓库根目录的第三方声明。

### 1.6.26 播放与桌面控制

- QQ 音乐在顺序播放时支持下一首预载。已知总长度且超过 1 MiB 的完整 MP3、FLAC 可在缓冲 192 KiB 后交给解码器。切换音质、启用均衡器、试听和其他格式仍等待完整下载。
- 哔哩哔哩直接使用视频 AI 字幕，优先中文，不搜索其他平台的歌词。
- Windows 默认使用 WASAPI 共享模式，输出为 48 kHz 双声道。初始化不可用时回退 Java Sound。Mac 默认启用系统媒体控制，保留已保存的开关选择。
- 在「设置 → 桌面悬浮歌词」启用透明叠层。悬停可锁定、关闭，锁定后鼠标穿透，在设置中解锁。字体设置可分别调整界面和歌词字重，实际效果取决于字体可用字重。

### 桌面版 1.6.26

- Windows 运行新版安装程序可在原路径更新。先从托盘退出正在运行的程序。安装时保留快捷方式和用户资料，文件替换过程中遇到错误会尝试回滚。
- 播放设置可开启「关闭窗口时后台运行」，通过系统托盘或 macOS Dock 恢复。退出后重新打开会暂停在上次播放位置，在线歌曲需要重新获取播放地址。
- 在音源设置通过 HTTPS 或本地 JS 导入可信的 LX 音源。只保留一个脚本，导入成功后自动启用。脚本保存在应用数据目录，可能包含个人密钥，请勿分享。支持的平台优先用此音源解析，其他平台仍用原来的方式。脚本会收到所请求歌曲的信息并可访问公网。
- 歌曲菜单的「下载选项」可分别保存歌曲、封面、LRC 歌词或组合 ZIP。音质独立选择，实际可用性取决于歌曲和账号权限。视频只提供封面和可用字幕。仅下载有权保存的内容。
