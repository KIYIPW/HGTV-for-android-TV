# 参考工程与内容依赖

2026-12-14 检查默认分支浅克隆、README、构建文件、源码、许可证及 GitHub 公开记录。快照仅供本地查阅，Git 忽略 references。没有把第三方业务代码、媒体或解析脚本编入应用。

## N3urda

[hongguoTV · 1727044](https://github.com/N3urda/hongguoTV/tree/1727044/kotlin-tv) 的原生入口在 kotlin-tv/app/src/main/kotlin/com/hongguotv/nativeapp/MainActivity.kt。仓库另有旧客户端目录。该入口直接管理视图、焦点、按键和播放任务。TvSearchPanel、HomeFeedScreen 和 PlaybackRecoveryUi 分管搜索、推荐和播放恢复。账户状态见 AccountController、AccountCipher，播放设备状态另有 PreferencesPlayerDeviceStore。

kotlin-tv/core/src/main/kotlin/com/hongguotv/core 下 ContentRepository、SearchPayload、DramaDiscovery、EpisodeDirectory 负责红果相关目录和分集。目录查询成功只说明拿到了剧集标识。播放阶段还要取得可用模型和候选清晰度，关联 PlaybackDeviceSession、PlaybackModels、PlayerSource，再交给 app 的 VideoDataSource 和 Media3。PlaybackStallGuard、PlaybackDecoderRecovery 与 VideoDecoderSupport 覆盖卡顿、解码和能力判断。MainActivity 的 maybePrefetch、cancelPrefetch 与 PreparedSlot 配合，计费网络或切集时取消预取。FeedStartupCache 和视频预取有不同生命周期。安装更新可查 AppUpdater、UpdateInstallSession 和签名测试。

[PR 212](https://github.com/N3urda/hongguoTV/pull/212) 记录搜索 HTTP 444 和分页修复，[PR 214](https://github.com/N3urda/hongguoTV/pull/214) 与 kotlin-v0.16.36 涉及分集解码和虚标高清。[Issue 219](https://github.com/N3urda/hongguoTV/issues/219) 是设备反馈，根因待复现。项目标注 GPL-3.0，若分发包含受该许可约束代码的派生作品，应履行对应源码、版权告知及许可义务。代码许可不提供第三方内容授权。

## aston314

[hongguo-tv · 89fec52](https://github.com/aston314/hongguo-tv/tree/89fec52) 采用 Android Java 壳、WebView 和 Go 本地服务。core/cmd/hongguotv/main.go 处理本地路由，hongguo_client.go、minireel.go、playback_preparation.go 处理目录与播放准备。minireel_range.go 保留 MP4 初始化区和样本索引，按 Range 获取分段，具备有限重试。media_cache_test.go、episode_prefetch_test.go 和 ui/episode-prefetch.js 提供缓存及预取证据。Android 的 PlayerBridge.java、standard 和 mpv 源集中的 PlayerFactory.java 体现 HTML5、原生 Media3 与 MPV 的差别。[下一集验证文档](https://github.com/aston314/hongguo-tv/blob/89fec52/docs/media3-next-queue-validation.md) 有机型和格式前提，不能外推至所有版本。

playback_profile.go 为请求保留独立配置快照。core/internal/playbackprofile、jsupdate 和 jsresolver 分别涉及原生规则、更新和可选脚本运行时。本工程仅采纳快照和独立版本思路。AppUpdater.java、UpdatePolicy.java 与 [发布库 · 18cdea3](https://github.com/aston314/hongguo-tv-releases/tree/18cdea3) 对应。发布库分列 resolver-profile/manifest.json、resolver-js、update.json、update-mpv.json 和 update-android5.json。标准版元数据 0.2.188 包含包名、版本码、大小、摘要和下载地址。[PR 114](https://github.com/aston314/hongguo-tv/pull/114) 记录后续集目录与统计修复。检查了[主库发布页](https://github.com/aston314/hongguo-tv/releases)、[发布库 Issues](https://github.com/aston314/hongguo-tv-releases/issues)、[PR](https://github.com/aston314/hongguo-tv-releases/pulls) 和 [Releases](https://github.com/aston314/hongguo-tv-releases/releases)。GitHub API 后续请求触发 403 限流，网页仅作补充，未逐条审计。两份 aston314 快照根目录均未见统一授权全部源码再分发的 LICENSE，第三方 notices 和子组件许可分别适用。

## 采用范围

两套实现均依赖红果相关服务。同一平台的设备身份、目录路径、播放路径和不同 CDN 不能计作独立授权来源。未获得官方接口授权、可转授的剧目清单或跨来源映射，未访问受限播放链路。采用客户端本地状态、预取取消、更新包校验和规则版本独立的思路，独立实现适配器、签名协议、播放控制和诊断。未确认服务端内部实现、线上持续可用性或第三方 APK 的设备表现。
