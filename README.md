# 流声音乐桌面客户端（macOS）

本分支为 CurrentMusicX 的 **macOS Apple Silicon 独立维护分支**（自 [PR #424](https://github.com/bileizhen/CurrentMusicX/pull/424) 拆分）。

- Android 客户端请切换至 `main` 分支
- Windows x64 客户端请切换至 `desktop/windows` 分支

根目录为独立的 macOS Gradle 工程，共享业务逻辑与资源位于 `shared/src/main`，运行所需字体已内置于 `shared/src/main/resources/fonts/`，无需依赖 Android 工程即可独立构建。

在搜索框左侧切换网易云音乐、QQ 音乐、酷狗音乐、汽水音乐或哔哩哔哩。在「设置 → 第三方账号登录」管理各平台账号。选择登录平台不会切换播放音源。网易云音乐需先登录流声账号。部分曲目需要登录或会员权限。首次测试请使用独立的系统用户，避免改动日常曲库和账号状态。

## 构建与打包

在 Apple Silicon Mac 上安装 Xcode 命令行工具和 JDK 21，设置 `JAVA_HOME`。以下命令从仓库根目录运行：

```sh
export PATH="$JAVA_HOME/bin:$PATH"
bash native.sh
bash gradlew releaseDist
bash package.sh
O="$PWD/outputs" bash dmg.sh
```

产物位于 `outputs/Mac-1.6.31`。本地构建使用临时签名，未公证。再次打包请使用空输出目录。

## 自动构建与三端合一发版（GitHub Actions）

- **CI 校验**：推送或向 `desktop/macos` 提交 PR 时，自动触发 `macOS Desktop CI`（`macos-15` Apple Silicon），校验版本号一致性、编译 `libCurrentAudio.dylib` 与 Gradle `releaseDist` / `testClasses`。
- **统一 CI 预发布版**：合入或推送至 `desktop/macos` 通过 CI 后，会自动唤醒 `main` 的统一 CI 流水线，与 Android 和 Windows 共同打包到同一个最新 `CurrentMusic CI #N` 预发布版中（不单独发布桌面 Release，且始终只保留最新一个 CI Release）。
- **统一正式版**：在 `main` 分支手动运行 **Prepare release draft**（`vX.Y.Z`）时，会自动从 `desktop/macos` 一并打包 `CurrentMusic-X.Y.Z-arm64.dmg`，与 Android 正式签名 APK、Windows 安装包和统一 `SHA256SUMS.txt` 一起上传至同一个 `CurrentMusic vX.Y.Z` 草稿 Release。

## 验证范围与许可

建议分别检查切换平台、刷新二维码、登录恢复、搜索点播、暂停和切歌。QQ 音乐登录后的播放与各平台真人扫码授权仍需实机测试。

保留本分支的 `LICENSE`、`THIRD_PARTY_NOTICES.md` 和 `shared/src/main/resources/legal/` 中的许可证。移植代码沿用上游对应许可。

### 1.6.31 播放与桌面控制

- 队列支持不同平台的同 ID 歌曲。酷狗自建和收藏歌单按顺序读完所有分页。汽水直连续播等待车机与移动授权续期结束。
- 网易云直连续播会等待本机账号恢复。第三方歌曲在缓冲和播放期间使用所属平台的喜欢状态。状态未知时点击只查询，不修改收藏。
- 清空歌曲缓存包含已完成的第三方和 LX 音频，保留当前播放和传输中的文件。
- QQ 音乐在顺序播放时支持下一首预载。已知总长度且超过 1 MiB 的完整 MP3、FLAC 可在缓冲 192 KiB 后交给解码器。切换音质、启用均衡器、试听和其他格式仍等待完整下载。
- 哔哩哔哩直接使用视频 AI 字幕，优先中文，不搜索其他平台的歌词。
- 默认启用 macOS 系统媒体控制，保留已保存的开关选择。
- 在「设置 → 桌面悬浮歌词」启用透明叠层。悬停可锁定、关闭，锁定后鼠标穿透，在设置中解锁。字体设置可分别调整界面和歌词字重，实际效果取决于字体可用字重。

### 桌面版 1.6.31

- 播放设置可开启「关闭窗口时后台运行」，通过 macOS Dock 恢复。退出后重新打开会暂停在上次播放位置，在线歌曲需要重新获取播放地址。
- 在音源设置通过 HTTPS 或本地 JS 导入可信的 LX 音源。只保留一个脚本，导入成功后自动启用。脚本保存在应用数据目录，可能包含个人密钥，请勿分享。支持的平台优先用此音源解析，其他平台仍用原来的方式。脚本会收到所请求歌曲的信息并可访问公网。
- 歌曲菜单的「下载选项」可分别保存歌曲、封面、LRC 歌词或组合 ZIP。音质独立选择，实际可用性取决于歌曲和账号权限。视频只提供封面和可用字幕。仅下载有权保存的内容。
- 在「设置 → 关于」管理桌面更新，支持切换**正式版 / CI 预发布版**双通道（按构建来源自动默认）、选择优先下载源并自动回退备用镜像、查看 Markdown 更新日志、启动自动检查与按版本忽略。安装包下载至应用数据目录 `Updates`，自动复用本地已校验包并清理旧包，强制校验官方 GitHub SHA-256 摘要后可一键打开磁盘映像或在访达中显示。
- 点击曲名旁或沉浸模式底部的音量按钮可展开滑杆，点击空白处收起。普通窗口可从标题栏拖动。
