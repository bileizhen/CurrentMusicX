# 流声音乐桌面客户端（Windows）

本分支为 CurrentMusicX 的 **Windows x64 独立维护分支**（自 [PR #424](https://github.com/bileizhen/CurrentMusicX/pull/424) 拆分）。

- Android 客户端请切换至 `main` 分支
- macOS Apple Silicon 客户端请切换至 `desktop/macos` 分支

根目录为独立的 Windows Gradle 工程，共享业务逻辑与资源位于 `shared/src/main`，运行所需字体已内置于 `shared/src/main/resources/fonts/`，无需依赖 Android 工程即可独立构建。

在搜索框左侧切换网易云音乐、QQ 音乐、酷狗音乐、汽水音乐或哔哩哔哩。在「设置 → 第三方账号登录」管理各平台账号。选择登录平台不会切换播放音源。网易云音乐需先登录流声账号。部分曲目需要登录或会员权限。首次测试请使用独立的系统用户，避免改动日常曲库和账号状态。

## 构建与打包

请按 [构建说明](README-Build.md) 生成便携版；安装器另需 [.NET 构建工具](installer/README.md)。在 Windows 上可直接运行 `gradlew.bat dist`（或在 Bash 环境运行 `bash gradlew dist`）构建核心产物，并在便携版中运行 `Check-Windows.cmd` 进行基础检查。

## 自动发版（GitHub Actions）

- **CI 校验**：推送或向 `desktop/windows` 提交 PR 时，自动触发 `Windows Desktop CI`（`windows-2022` x64），校验版本号一致性、编译原生启动器/文件对话框 DLL、构建便携版 `.zip` 与 `.NET 4.8` 安装器 `Setup.exe`，并在真机 Windows Runner 上运行 `verify_pe.py` 与 `WindowsSmoke` 冒烟测试。
- **正式版草稿发布**：
  - 方式一：在 GitHub Actions 页面手动运行 **Release Windows Desktop**（`workflow_dispatch`），可留空 `tag` 自动按源码版本号推导 `windows-vX.Y.Z`；也可取消勾选 `create_release` 做纯构建试运行。
  - 方式二：在 `desktop/windows` 分支打并推送 `windows-vX.Y.Z` 标签，自动构建 `CurrentMusic-X.Y.Z-Windows-x64-Setup.exe`、`CurrentMusic-X.Y.Z-Windows-x64.zip` 与 `SHA256SUMS.txt` 并创建 **Draft Release**。
- **防冲突提醒**：桌面端正式版采用独立标签 `windows-vX.Y.Z` 并固定设置 `make_latest=false`。在 GitHub 页面人工核对草稿并点击 **Publish release** 时，请确认**取消勾选 "Set as the latest release"**，以免覆盖 Android 正式版的 `Latest` 更新通道；桌面端应用内更新会自动识别已发布的非草稿正式版。

## 验证范围与许可

建议分别检查切换平台、刷新二维码、登录恢复、搜索点播、暂停和切歌。QQ 音乐登录后的播放、各平台真人扫码授权、Windows 实体设备音频输出仍需实机测试。

保留本分支的 `LICENSE`、`THIRD_PARTY_NOTICES.md`、`WINDOWS-NOTICES.txt` 和 `shared/src/main/resources/legal/` 中的许可证。移植代码沿用上游对应许可。

### 1.6.31 播放与桌面控制

- 队列支持不同平台的同 ID 歌曲。酷狗自建和收藏歌单按顺序读完所有分页。汽水直连续播等待车机与移动授权续期结束。
- 网易云直连续播会等待本机账号恢复。第三方歌曲在缓冲和播放期间使用所属平台的喜欢状态。状态未知时点击只查询，不修改收藏。
- 清空歌曲缓存包含已完成的第三方和 LX 音频，保留当前播放和传输中的文件。
- QQ 音乐在顺序播放时支持下一首预载。已知总长度且超过 1 MiB 的完整 MP3、FLAC 可在缓冲 192 KiB 后交给解码器。切换音质、启用均衡器、试听和其他格式仍等待完整下载。
- 哔哩哔哩直接使用视频 AI 字幕，优先中文，不搜索其他平台的歌词。
- 默认使用 WASAPI 共享模式，输出为 48 kHz 双声道。初始化不可用时回退 Java Sound。
- 在「设置 → 桌面悬浮歌词」启用透明叠层。悬停可锁定、关闭，锁定后鼠标穿透，在设置中解锁。字体设置可分别调整界面和歌词字重，实际效果取决于字体可用字重。

### 桌面版 1.6.31

- 运行新版安装程序可在原路径更新。先从托盘退出正在运行的程序。安装时保留快捷方式和用户资料，文件替换过程中遇到错误会尝试回滚。
- 播放设置可开启「关闭窗口时后台运行」，通过系统托盘恢复。退出后重新打开会暂停在上次播放位置，在线歌曲需要重新获取播放地址。
- 在音源设置通过 HTTPS 或本地 JS 导入可信的 LX 音源。只保留一个脚本，导入成功后自动启用。脚本保存在应用数据目录，可能包含个人密钥，请勿分享。支持的平台优先用此音源解析，其他平台仍用原来的方式。脚本会收到所请求歌曲的信息并可访问公网。
- 歌曲菜单的「下载选项」可分别保存歌曲、封面、LRC 歌词或组合 ZIP。音质独立选择，实际可用性取决于歌曲和账号权限。视频只提供封面和可用字幕。仅下载有权保存的内容。
- 在「设置 → 关于」检查桌面更新。仅识别原仓库 GitHub Releases 最近 30 条中的正式版，文件名遵循当前打包脚本，须有 GitHub 提供的 SHA-256 摘要。下载到应用数据目录 `Updates`，校验后可打开安装包。未发布桌面包时不会推荐 Android 安装包。
- 点击曲名旁或沉浸模式底部的音量按钮可展开滑杆，点击空白处收起。普通窗口可从标题栏拖动。
