# CurrentMusic Windows 安装器

应用版本 1.6.29，目标平台为 Windows 10 / 11 x64，使用 .NET Framework 4.8。以当前用户身份安装。默认路径为当前用户的 LocalAppData 下的 Programs/CurrentMusic。用户可以在文本框指定完整路径，通过文件夹选择器选择父目录会追加 CurrentMusic。

运行 Build.sh 需要把 O 设为输出根目录，放入 Windows-1.6.29/CurrentMusic-1.6.29-Windows-x64.zip。图标取自上一级的 CurrentMusic.ico。编译工具按以下路径配置。

- tools/runtime/dotnet 来自 Microsoft .NET Runtime 8.0.34
- tools/tasks/netcore/bincore/csc.dll 来自 Microsoft.Net.Compilers.Toolset 4.8.0
- tools/build/.NETFramework/v4.8 来自 Microsoft.NETFramework.ReferenceAssemblies.net48 1.0.3

构建会重新生成文件校验清单和卸载器，然后把它们与便携版打包成独立的 x64 安装程序。发布文件未使用代码签名证书。卸载请使用 Windows 设置中的“应用”。升级时先从托盘退出程序，直接运行新安装包即可在原位置更新。原有快捷方式、设置、登录资料和本地歌曲保留。

### 中文路径启动器

在 desktop/windows 目录运行 python3 -m venv toolsenv 和 toolsenv/bin/python -m pip install ziglang==0.13.0。进入 installer 后执行 bash Build.sh。hostbuild.sh 从上级目录读取 launcher.c 和 launcher.res，生成携带 UTF-8 清单的 CurrentMusicHost.exe，并替换安装包内的启动入口和诊断脚本。请使用原始便携版作为输入。Windows 10 1903 以前的系统不保证支持此清单。

安装后可在安装目录运行 Check-Windows.cmd 做诊断。启动器以安装目录为工作目录，直接调用内置运行时的 JLI_Launch。
