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

产物位于 `outputs/Mac-1.6.22`。本地构建使用临时签名，未公证。再次打包请使用空输出目录。

## Windows

在 macOS 上按 [交叉构建说明](windows/README-Build.md) 生成便携版。安装器另需 [.NET 构建工具](windows/installer/README.md)。Windows 设备上可运行便携版的 `Check-Windows.cmd` 进行基础检查。

## 验证范围与许可

建议分别检查切换平台、刷新二维码、登录恢复、搜索点播、暂停和切歌。QQ 音乐登录后的播放、各平台真人扫码授权、Windows 设备输出仍需实机测试。

保留各端 LICENSE、THIRD_PARTY_NOTICES.md、Windows 额外声明和 shared/src/main/resources/legal 中的许可证。移植代码沿用上游对应许可，涉及 Folia 的组件请参阅仓库根目录的第三方声明。
