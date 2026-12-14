# 开发进度

2026-12-14 从空目录创建工程。当前为开发验证版，交付范围和验收结果如下。

|工作项|本机结果|待完成|
|---|---|---|
|环境与研究|Windows x64、JDK 17、Gradle 8.11.1、SDK 35、Build Tools 35.0.0、ADB、WHPX 和 Android TV 34 x86 模拟器可用，三个仓库浅克隆并对比|实体电视兼容性验证|
|P0 内容|公开样片三种格式经 Retrofit 校验，Windows 解码各 30 帧。实现样片及 JSON 目录适配器|真实短剧服务授权、契约、备用源映射和真机验证|
|P0 播放|模拟器实测 MP4、HLS、DASH 出画，遥控器暂停、快进、续播、自动连播、过期地址重新解析、媒体连接失败恢复及诊断通过|实体电视、真实业务续签、物理断网、性能及长稳实测|
|P0 远程配置|同一 0.1.4 安装实例通过模拟器 HTTPS 回环验收。字段变化后自动应用签名配置并重试，错误候选拒绝、断网恢复和历史回滚通过|真实 GitHub 分支、缓存和 Actions 发布链路|
|P1 电视交互|遥控器控制、基础导航、设置及日志复制已接入|焦点恢复、不同分辨率、低内存和实体遥控器验证|
|P2 界面与发布|基础 UI 和三个 Actions 工作流。同签名 Debug 覆盖安装保留了进度、收藏和倍速|正式推荐与分类、完整播放面板、正式签名及线上发布验证|

## 验证边界

- 2026-12-14 全量 test-all.ps1 成功。6 项核心测试、2 项 Android Robolectric API 34 测试通过，覆盖 Leanback 入口、启动与内置验签、Room 关闭重开后的配置记录和进度。0.1.4 Android Lint 零错误，10 条 GradleDependency 版本更新提示。Debug 及未签名 Release 构建通过。
- 当前交付文件 release/HonggTV-0.1.4-debug.apk 共 13,466,861 字节，SHA-256 为 25FDD9913E856A24AE85E1958C300659AB1719FCFCD8F73D4502F0834575D21C。已校验 APK v2 签名，客户端未包含测试配置和签名私钥。
- 0.1.4 同一安装实例验收共 71.112 秒。配置端在错误出现后提供修复版本，58.225 秒后客户端自动应用。真实 Media3 播放、不中断更新、切集过期地址重取、HTTP 503 和断开连接均已测试。记录见 release/HonggTV-0.1.4-config.txt。
- 实际执行了 check-environment、test-all -CoreOnly、sign-config、validate-config 和 publish-config 默认预检。PowerShell 文件通过语法检查，JSON、XML 及工作流 YAML 均可解析。发布操作未触发。
- 修复 Windows 的批处理参数拆分，安装清单按行传入，完成后核对 SDK 文件。已在 Windows PowerShell 复跑 -WithEmulator，五项组件完整。项目脚本直接使用本地工具路径。
- 已实际运行 Room KSP、资源链接及 DEX 打包。Debug 版 tv.hongg 0.1.1 通过 apksigner v2 校验。核对 APK 内 Leanback 入口、配置公钥、清单及六个文件摘要。该构建使用公开测试片，未绑定 GitHub 仓库。正式 APK 签名材料待提供。
- 重启后 WHPX 10.0.26300 可用，模拟器 37.3.10 成功运行。0.1.4 通过正常入口启动后仍使用内置 v1，播放样片出画，诊断显示 video/avc 和 1.25 倍速。截图保存在 release/HonggTV-0.1.4-playback.png 和 release/HonggTV-0.1.4-diagnostics.png。测试结束确认无全局代理，后台模拟器已关闭。可用 [启动脚本](scripts/start-tv.ps1) 再次运行。线上配置和 Actions 等待目标仓库及发布授权，详见 [同一客户端验收](docs/config-tests.md)。

详见 [内容接入](docs/content-sources.md)、[播放测试](docs/playback-tests.md) 和 [发布说明](docs/publishing.md)。
