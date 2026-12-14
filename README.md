# 映集 TV · HGTV-for-android-TV

个人与朋友使用的 Android TV 客户端。电视直接访问获授权的目录和媒体服务器。GitHub 负责静态配置和安装包分发，Windows 电脑只在开发、签名或发布时使用。

当前版本面向播放验证。内置公开 MP4、HLS、DASH 样片，真实短剧接口待授权。已经完成的测试和设备验收缺口见 [PROGRESS.md](PROGRESS.md)。

## Windows 快速开始

使用 PowerShell 7。在 Android Studio 中打开 android-tv 目录。使用 JDK 17、Gradle Wrapper 8.11.1、AGP 8.9.2、Kotlin 2.1.20、SDK 35、Build Tools 35.0.0。最低 Android 8.0，包名 tv.hongg。当前电脑的 .tools 下已准备便携 JDK、命令行工具及 Gradle 缓存。新电脑可运行安装脚本的 -InstallStudio 选项，在 Android Studio SDK Manager 中安装 Android SDK Command-line Tools (latest)，设置 JAVA_HOME 和 ANDROID_HOME 后使用以下命令。

```powershell
.\scripts\check-environment.ps1
.\scripts\test-all.ps1 -CoreOnly
.\scripts\setup-dev.ps1 -WithEmulator
```

setup-dev 只安装缺少的组件并逐项核对文件。Google 提示许可时请本人阅读并选择。使用已有电视时省略 -WithEmulator，启用电视调试并确认 ADB 配对。若 Android Studio 使用项目内工具链，将 Gradle JDK 指向 .tools 下的 JDK 17，SDK Location 指向 .tools/sdk。

使用模拟器时，在“启用或关闭 Windows 功能”中勾选“Windows 虚拟机监控程序平台”（Windows Hypervisor Platform），确认后重启电脑。执行以下命令启动项目专用的 Android TV API 34、720p 设备，另开一个 PowerShell 窗口执行安装。脚本会检测加速状态，并在需要时创建 .tools/avds 下的 HonggTV_API34。[Android 官方加速说明](https://developer.android.com/studio/run/emulator-acceleration#vm-windows)

```powershell
.\scripts\start-tv.ps1
```

需要检验同一安装实例的配置恢复时，参见 [模拟器验收步骤](docs/config-tests.md)。首次运行 `test-config-tv.ps1 -Serial emulator-5564 -Prepare`，复测去掉 `-Prepare`。序列号请用实际模拟器编号。该测试需要与开发公钥匹配的本地开发签名密钥。

## 构建与安装

默认绑定 [KIYIPW/HGTV-for-android-TV](https://github.com/KIYIPW/HGTV-for-android-TV)。电视匿名读取 config-live 分支中的 [签名清单](https://raw.githubusercontent.com/KIYIPW/HGTV-for-android-TV/config-live/remote-config/manifest.json)，独立检查 GitHub Releases。派生项目可设置 TV_REPOSITORY 为自己的 owner/repo，并替换验签公钥及初始签名配置。客户端不需要 GitHub 凭据。

```powershell
.\scripts\test-all.ps1
.\scripts\build-debug.ps1
.\scripts\install-apk.ps1
```

Debug 输出为 android-tv/app/build/outputs/apk/debug/app-debug.apk。脚本使用 adb install -r，可传 -Serial 和 -Apk。电视打开“映集 TV”，进入公开测试片。左右键每次跳转 10 秒，上下切集，确认键暂停、继续或重试，返回键退出当前页面，菜单键打开设置。设置可手动检查配置、回滚、管理缓存及复制本地诊断。

- [架构及更新边界](ARCHITECTURE.md)
- [参考项目核查](docs/reference-analysis.md)
- [来源验证及接口契约](docs/content-sources.md)
- [配置签名、发布和维护](docs/publishing.md)
- [播放稳定性实测](docs/playback-tests.md)
- [远程修复验收](docs/config-tests.md)
- [变更记录](CHANGELOG.md)
