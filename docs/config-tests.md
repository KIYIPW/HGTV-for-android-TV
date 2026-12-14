# 同一客户端配置修复验收

## 已实测

执行 `.\scripts\test-all.ps1 -CoreOnly`。CoreTest 使用同一个 RuleStore 与同一个 JsonCatalog 实现。测试目录只返回 media 字段。初始配置读取 old 时失败。更新签名版本后读取 media 成功，已取得的旧规则快照仍为 v1。重新载入持久化数据并模拟断网时继续使用 v2。后续已签名但映射无效的候选配置被健康探测拦截，损坏的文件被摘要校验拒绝。手动回退 v1 后重放 v2 被拦截。

TransportTest 用临时回环 HTTP 服务和真实 Retrofit 客户端读取同一组文件，依次模拟 503、文件版本混杂和恢复。前两次保存次数为零，完整版本仅保存一次。测试结束立即关闭服务。应用运行时使用 GitHub HTTPS。

## Android TV 同一安装实例验收

在项目专用模拟器启动后，用 adb devices 查看序列号。下面的准备命令使用本地开发配置密钥，在构建目录生成签名样本，构建并覆盖安装 Debug 客户端和独立测试包，然后运行测试。第二条命令直接复测，跳过 Gradle 和安装步骤。若使用其他序列号，替换示例中的 emulator-5564。

```powershell
.\scripts\test-config-tv.ps1 -Serial emulator-5564 -Prepare
.\scripts\test-config-tv.ps1 -Serial emulator-5564
```

Android 仪器测试使用独立 Room 数据库，使用 APK 公钥验证本机开发签名。只在测试进程内把配置和合成目录请求送到回环 HTTPS 服务。临时证书仅受该测试客户端信任。测试包只包含签好的 JSON，不能用来签署新版本。正式目录、系统代理和系统信任库均无需变更。播放器直接访问 Google 公开 MP4 样片。模拟器需要联网，重连功能需处于开启状态。

- 0.1.3 实测启动加载 v2，把目录播放地址从 url 改为 media。通过测试时钟跨过限频窗口。遥控器选片后，真实 MainActivity、RuleStore 和 TvEngine 自动加载 v3 并恢复 H.264 播放。
- 验签失败以及签名正确但映射不可用的 v4 都未生效。播放中切换缓冲策略至 v5，再让配置端返回 HTTP 503，原播放器继续播放。第二集第一次返回已过期时间戳，应用重新获取有效地址并恢复播放。
- 手动回滚 v3，新的 Room 连接读取相同数据库。配置连接在请求后被断开，缓存规则仍能解析同一集，恢复连接后拒绝重放 v5。这里验证了新建服务实例的持久化恢复，尚未覆盖电视断电重启。

## 0.1.4 真实限频复验

Android TV 34 模拟器运行 0.1.4，先让 v2 目录丢失 url 字段，确认客户端进入 CONTENT_API_ERROR 后才提供事先签好的 v3。此后不按确认键。实测 58,225 ms 后应用新映射，播放器自动重试一次，恢复 video/avc 播放。此数值是从发现故障到配置生效的时长，包含启动检查后的剩余限频时间。

后续快速验证使用测试时钟跳过多轮检查间隔。错误签名和错误映射均被拒绝，v5 缓冲配置生效且配置端返回 503 时，原播放器从 0 播到 3,037 ms。下一集过期地址刷新、断开连接、重新载入 Room、回滚及阻止重放均通过。

本轮共 71.112 秒，客户端版本码 4、安装时间、更新时间和 SHA-256 前后一致。仅准备阶段构建安装，故障出现至验收结束没有编译、下载或安装 APK。原始输出见本机 release/HonggTV-0.1.4-config.txt。

复核时使用 release/HonggTV-0.1.4-debug.apk。设备测试完成后另行运行 test-all.ps1 重建的 build 目录 APK 摘要不同。比对 375 个包内文件，仅 classes2.dex 存在差异。除 DEX 头校验信息外，差异集中在 History 的校验值字符串，设备验收摘要以归档文件为准。

## 0.1.5 真实 GitHub 启动更新

2026-12-14 在 Android TV API 34 模拟器安装一次本机 Debug 包。发布前云端清单返回 404，应用正常显示内置 v1 的公开测试片。随后由 [配置工作流](https://github.com/KIYIPW/HGTV-for-android-TV/actions/runs/49278607316) 验签并发布 [v2 快照](https://github.com/KIYIPW/HGTV-for-android-TV/tree/8b73aef14dd71f9df7ab3f47aa094731e365fee4/remote-config)。分支只有七个 JSON 文件，通过 raw.githubusercontent.com 逐一匿名下载均返回 HTTP 200，七个 SHA-256 与本地签名版本匹配。

强制停止后重新打开同一应用，只用菜单键查看设置，未点击检查更新。诊断页显示“GitHub 已应用 v2 · 配置 v2”。版本码 5，安装更新时间保持不变。更新期间没有重新构建、下载或安装 APK。配置将预取窗口从 25 秒调至 20 秒，并修改样片公告。此项实测覆盖启动检查。字段故障修复由上文回环测试验证，APK Releases 另行验收。

## 真实内容目录联调步骤

1. 准备可控且获授权的 HTTPS 测试目录，按 [接口契约](content-sources.md) 使用 url 字段。以指向该目录、绑定测试仓库和验签公钥的配置构建并安装一次 APK。记录包名、版本、lastUpdateTime、签名和 SHA-256。
2. 在测试目录把 url 改成 media。重新选择剧集以绕过已解析结果，记录失败阶段、时间和配置版本。
3. 将 resolver-profile.json 的 url 属性值改为 media，递增 manifest 版本。运行 sign-config、validate-config 和发布工作流。在远程分支核实文件和签名。
4. 等待启动、异常触发或定时检查生效，确认设置页版本前进，原剧集恢复播放。再单独验证手动检查。检查前后安装时间、APK 摘要与签名一致，全程禁止重新编译、下载或安装 APK。
5. 保持视频播放并更新缓冲策略，检查当前播放不中断、下次解析采用新参数。只阻断 GitHub 连接，重启应用验证使用缓存，保持媒体服务可达。
6. 在隔离测试仓库模拟篡改、未来生效时间、不兼容客户端、无效映射及部分文件缺失，逐项确认拒绝、原版本可用和手动回滚。正式发布通道应阻止错误签名上线。
7. 按 [播放测试](playback-tests.md) 做断网及播放器恢复。保存脱敏报告，记录失败次数和实际恢复结果。

```powershell
. .\scripts\env.ps1
& "$env:ANDROID_HOME/platform-tools/adb.exe" shell dumpsys package tv.hongg | Select-String 'versionCode|lastUpdateTime'
& "$env:ANDROID_HOME/platform-tools/adb.exe" shell pm path tv.hongg
```

0.1.4 及更早的本地 Debug APK 未绑定 GitHub 仓库。0.1.5 起默认读取 config-live 分支。回环测试不能验证真实 GitHub 分支发布、缓存刷新、访问性及 Actions 权限。媒体连接故障恢复另见 [播放记录](playback-tests.md)。
